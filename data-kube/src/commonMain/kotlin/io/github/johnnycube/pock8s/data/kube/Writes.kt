package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.CreateOptions
import io.github.johnnycube.kubekmp.client.DeleteOptions
import io.github.johnnycube.kubekmp.client.DeleteResult
import io.github.johnnycube.kubekmp.client.Patch
import io.github.johnnycube.kubekmp.client.PatchOptions
import io.github.johnnycube.kubekmp.client.WriteOptions
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.TimeoutPhase
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.pock8s.data.kube.KubeResourcePort.Companion.resourceRef
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.port.WritePort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * The only place in the app that changes a cluster (`WritesArchitectureTest`). It sends what a [WriteTicket] carries
 * and nothing else: the ticket is claimed first, so a used, expired or outdated one (the app locked, the window closed)
 * sends nothing, a ticket for another cluster sends nothing either, and a dry-run ticket is sent with `dryRun=All`.
 *
 * One object per ticket: a delete, a patch of the object or of its `scale` or `status` subresource, or a create from a
 * JSON body whose kind and name must be the ones the guard confirmed. Bulk writes, server-side apply (M4-1), drain,
 * exec and port-forward are not sent here yet and answer [WriteResult.Unsupported] without a request.
 */
internal class KubeWritePort(
    private val cluster: ClusterId,
    private val holder: ClientHolder,
    private val discovery: DiscoveryPort,
    private val auth: AuthContext,
) : WritePort {
    override suspend fun send(ticket: WriteTicket): WriteResult {
        val request = ticket.claim() ?: return WriteResult.TicketRefused
        // Claimed first, so a ticket that reached the wrong session is spent and cannot be tried on the right one later.
        if (ticket.cluster != cluster) return WriteResult.TicketRefused
        val supported = when (request.verb) {
            ActionVerb.DELETE -> request.names.size == 1
            ActionVerb.CREATE -> request.names.size <= 1 && request.body != null
            ActionVerb.APPLY, ActionVerb.DRAIN, ActionVerb.EXEC, ActionVerb.PORT_FORWARD -> false
            else -> !request.verb.isRead && request.names.size == 1 && request.patchType != null && request.body != null
        }
        if (!supported) return WriteResult.Unsupported(request.verb)
        val type = when (val resolved = prepare(request.target)) {
            is Outcome.Success -> resolved.value
            is Outcome.Failure -> return WriteResult.Failed(resolved.failure)
        }
        if (type.namespaced != (request.namespace != null)) return WriteResult.Failed(KubeFailure.UnknownKind(request.target.toString()))
        return when (request.verb) {
            ActionVerb.DELETE -> delete(type, request, ticket.dryRun)
            ActionVerb.CREATE -> create(type, request, ticket.dryRun)
            else -> patch(type, request, ticket.dryRun)
        }
    }

    private suspend fun delete(type: ResourceType, request: ActionRequest, dryRun: Boolean): WriteResult {
        val name = request.names.single()
        val subject = subject("delete", type, request, name)
        return result(subject) {
            val answer = holder.get().delete(resourceRef(type).obj(name, request.namespace), DeleteOptions(dryRun = dryRun))
            WriteResult.Accepted(pending = answer is DeleteResult.Object && answer.stillExists)
        }
    }

    private suspend fun patch(type: ResourceType, request: ActionRequest, dryRun: Boolean): WriteResult {
        val name = request.names.single()
        val subresource = request.subresource
        if (subresource != null && subresource !in PATCHABLE_SUBRESOURCES) return WriteResult.Unsupported(request.verb)
        val body = checkNotNull(request.body)
        val patch = when (checkNotNull(request.patchType)) {
            PatchType.MERGE -> Patch.Merge(body)
            PatchType.JSON -> Patch.Json(body)
            PatchType.STRATEGIC -> Patch.StrategicMerge(body)
        }
        val target = resourceRef(type).obj(name, request.namespace).let { ref -> subresource?.let(ref::subresource) ?: ref }
        return result(subject("patch", type, request, name, subresource)) {
            holder.get().patch(target, patch, PatchOptions(WriteOptions(dryRun = dryRun, fieldManager = FIELD_MANAGER)))
            WriteResult.Accepted()
        }
    }

    private suspend fun create(type: ResourceType, request: ActionRequest, dryRun: Boolean): WriteResult {
        val subject = subject("create", type, request, request.names.singleOrNull())
        // Read before the request, so a body that is not an object is a failure and not an answer that cannot be read.
        val obj = try {
            KubeObject.parse(checkNotNull(request.body))
        } catch (invalid: KubeException.Decode) {
            return WriteResult.Failed(KubeFailure.Unexpected("The object to create is not a JSON object"))
        }
        // The guard confirmed a kind and a name; a body that creates something else is not what was confirmed.
        val sameKind = GroupKind.fromApiVersion(obj.apiVersion.orEmpty(), obj.kind.orEmpty()) == request.target
        val sameName = request.names.isEmpty() || obj.name == request.names.single()
        val sameNamespace = obj.namespace == null || obj.namespace == request.namespace
        if (!sameKind || !sameName || !sameNamespace) return WriteResult.Failed(KubeFailure.InvalidName(obj.name.orEmpty()))
        return result(subject) {
            val collection = request.namespace?.let { resourceRef(type).inNamespace(it) } ?: resourceRef(type).clusterWide()
            holder.get().create(collection, obj, CreateOptions(WriteOptions(dryRun = dryRun, fieldManager = FIELD_MANAGER)))
            WriteResult.Accepted()
        }
    }

    /**
     * Runs one request. A failure that leaves open whether the server applied it is [WriteResult.Unknown], never a
     * failure (review F1): the user must check the object before trying again, or a delete or create may run twice.
     */
    private suspend fun result(subject: RequestSubject, block: suspend () -> WriteResult): WriteResult = try {
        block()
    } catch (cancellation: CancellationException) {
        // The gate sends without interruption, so a cancellation of our own rethrows here. Any other one is the client
        // that the session closed under the request (lock, removal, eviction).
        currentCoroutineContext().ensureActive()
        WriteResult.Unknown(UnknownReason.SESSION_CLOSED)
    } catch (error: Exception) {
        unknownReason(error)?.let { WriteResult.Unknown(it) } ?: WriteResult.Failed(KubeFailures.of(error, subject, auth))
    }

    private fun subject(verb: String, type: ResourceType, request: ActionRequest, name: String?, subresource: String? = null) =
        RequestSubject(
            verb, type.group, type.plural, request.namespace, name, subresource,
            ref = name?.let { ObjectRef(request.target, request.namespace, it) },
        )

    /**
     * Everything before the request: the kind from discovery and an open client. Bounded by [PREPARE_WAIT], so the
     * gate's own bound on a send only catches a true hang. Nothing has gone out when this fails.
     */
    private suspend fun prepare(kind: GroupKind): Outcome<ResourceType> = withTimeoutOrNull(PREPARE_WAIT) {
        when (val resolved = resolve(kind)) {
            is Outcome.Failure -> resolved
            is Outcome.Success -> when (val opened = outcomeOf(null, auth) { holder.get() }) {
                is Outcome.Failure -> opened
                is Outcome.Success -> resolved
            }
        }
    } ?: Outcome.Failure(KubeFailure.Timeout)

    /**
     * Waits for the session's discovery, but not for ever: a session closed during its first discovery stays Loading,
     * and the gate sends without interruption (review M-A), so the wait ends when the session closes or after
     * [DISCOVERY_WAIT].
     */
    private suspend fun resolve(kind: GroupKind): Outcome<ResourceType> {
        val state = withTimeoutOrNull(DISCOVERY_WAIT) {
            merge(
                discovery.catalog().filter { it !is DiscoveryState.Loading },
                holder.closed.filter { it }.map { DiscoveryState.Failed(KubeFailure.SessionClosed) },
            ).first()
        } ?: DiscoveryState.Failed(KubeFailure.Timeout)
        return when (state) {
            is DiscoveryState.Ready -> state.catalog.find(kind)?.let { Outcome.Success(it) }
                ?: Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
            is DiscoveryState.Failed -> Outcome.Failure(state.failure)
            DiscoveryState.Loading -> Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
        }
    }

    internal companion object {
        /** The name in `managedFields`, so `kubectl` shows which fields pock8s set. */
        const val FIELD_MANAGER = "pock8s"
        val PATCHABLE_SUBRESOURCES = setOf("scale", "status")

        /** A slow discovery ends as a named failure, well before the gate's own bound on a send. */
        val DISCOVERY_WAIT = 30.seconds

        private val SERVER_ERRORS = 500..599
        private val NOT_APPLIED_SERVER_ERRORS = setOf(501, 505)

        /** Discovery and opening the client together. Part of the worst case `SEND_TIMEOUT` in `domain` is sized for. */
        val PREPARE_WAIT = 40.seconds

        /**
         * Whether [error] leaves the outcome open. A connect timeout, a refused connection or a TLS failure come before
         * the request was sent; a read or request timeout, a server timeout or server error, an answer that cannot be
         * read and a connection lost while the answer was read come after it.
         */
        fun unknownReason(error: Throwable): UnknownReason? = when (error) {
            is KubeException.Api -> when {
                error.isServerTimeout -> UnknownReason.SERVER_TIMEOUT
                // 501 and 505 refuse the request as such; every other 5xx may come after the change was stored.
                error.code in SERVER_ERRORS && error.code !in NOT_APPLIED_SERVER_ERRORS -> UnknownReason.SERVER_ERROR
                else -> null
            }
            // Only a success carries a body the client reads, so a write whose answer cannot be read was applied.
            is KubeException.Decode -> UnknownReason.UNREADABLE_ANSWER
            is KubeException.Transport -> when (val failure = error.failure) {
                is TransportFailure.Timeout -> when (failure.phase) {
                    TimeoutPhase.CONNECT -> null
                    TimeoutPhase.READ -> UnknownReason.READ_TIMEOUT
                    TimeoutPhase.REQUEST -> UnknownReason.REQUEST_TIMEOUT
                    // Watches only; a write is never one. Named so a new phase has to be decided here.
                    TimeoutPhase.WATCH_IDLE -> UnknownReason.READ_TIMEOUT
                }
                TransportFailure.ConnectionLost -> UnknownReason.CONNECTION_LOST
                else -> null
            }
            else -> null
        }
    }
}
