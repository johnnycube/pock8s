package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.client.CreateOptions
import io.github.johnnycube.kubekmp.client.DeleteResult
import io.github.johnnycube.kubekmp.client.FieldValidation
import io.github.johnnycube.kubekmp.client.Patch
import io.github.johnnycube.kubekmp.client.PatchOptions
import io.github.johnnycube.kubekmp.client.UpdateOptions
import io.github.johnnycube.kubekmp.client.WriteOptions
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeClientClosedException
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeFenceRefusedException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.core.TimeoutPhase
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.core.collectWarnings
import io.github.johnnycube.kubekmp.writes.KubeWriter
import io.github.johnnycube.kubekmp.writes.WriteKind
import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.StandardActions
import io.github.johnnycube.pock8s.domain.guard.StandardChange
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
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Duration.Companion.seconds

/**
 * The only place in the app that changes a cluster (`WritesArchitectureTest`). It sends what a [WriteTicket] carries
 * and nothing else: a ticket another guard issued sends nothing, the request is taken from the ticket once, so a used,
 * expired or outdated one (the app locked, the window closed) sends nothing, a ticket for another cluster sends nothing
 * either, and a dry-run ticket is sent with `dryRun=All`. Every write goes through the client's writer with a
 * [TicketCheck] ([writerFor]): kube-kmp asks it right before each attempt leaves, so a request that is not exactly the one
 * rendered here, that would go to another server than the confirmed one ([WriteTicket.server]), or whose ticket lapsed in
 * any wait (a read here, opening the client, the engine's queue) sends nothing. kube-kmp sends a write once (0.5.0): a 401
 * or a 429 is its failure, never sent again, and the check refuses the one further attempt the client would make after a
 * failed connect, so one confirmation is at most one request that can reach the cluster.
 *
 * One object per ticket: a delete, a patch of the object or of its `scale` or `status` subresource, a create from a
 * JSON body whose kind and name must be the ones the guard confirmed, an update or a server-side apply of an edited
 * object ([editObject], M4-1), or a standard action, whose request [StandardPatches] writes from the ticket's change. A
 * run now and an undo read their source (the CronJob, the ReplicaSet) first and send nothing when it is not the one the
 * user confirmed. Bulk writes, drain, exec and port-forward are not sent here and answer [WriteResult.Unsupported]
 * without a request.
 */
internal class KubeWritePort(
    private val cluster: ClusterId,
    private val connection: WriteConnection,
    private val discovery: DiscoveryPort,
    /** The app's one write authority, from its graph: a ticket another guard issued sends nothing here. */
    private val guard: ActionGuard,
    /** The process's key the answers of an update or an apply are masked with, the session's edit port's own. */
    private val fingerprints: MaskFingerprints,
) : WritePort {
    override suspend fun send(ticket: WriteTicket): WriteResult {
        if (!ticket.issuedBy(guard)) return WriteResult.TicketRefused
        val request = ticket.takeSend() ?: return WriteResult.TicketRefused
        // Taken first, so a ticket that reached the wrong session is spent and cannot be tried on the right one later.
        if (ticket.cluster != cluster) return WriteResult.TicketRefused
        val supported = when {
            request.verb == ActionVerb.DELETE -> request.names.size == 1
            request.verb == ActionVerb.CREATE -> request.names.size <= 1 && request.body != null
            // Checked in full once discovery named the kind, and refused as a ticket that is not what was confirmed.
            request.verb in EDIT_VERBS -> true
            request.verb in NOT_SENT_HERE -> false
            // The guard accepted the change only in the shape of its row; the adapter writes the request from it.
            StandardActions.isReviewed(request.verb) -> request.names.size == 1 && request.change != null && request.body == null
            else -> !request.verb.isRead && request.names.size == 1 && request.patchType != null && request.body != null
        }
        if (!supported) return WriteResult.Unsupported(request.verb)
        val type = when (val resolved = prepare(request.target)) {
            is Outcome.Success -> resolved.value
            is Outcome.Failure -> return WriteResult.Failed(resolved.failure)
        }
        if (type.namespaced != (request.namespace != null)) return WriteResult.Failed(KubeFailure.UnknownKind(request.target.toString()))
        val change = request.change
        return when {
            request.verb == ActionVerb.DELETE -> deleteObject(ticket, type, request)
            request.verb == ActionVerb.CREATE -> createObject(ticket, type, request)
            request.verb in EDIT_VERBS -> editObject(ticket, type, request)
            change is StandardChange.RunJob -> runNow(ticket, type, request, change)
            change is StandardChange.UndoTo -> undo(ticket, type, request, change)
            change is StandardChange.Restart && request.target == GroupKind.DEPLOYMENT -> restartDeployment(ticket, type, request, change)
            change != null -> StandardPatches.of(change)?.let { standard(ticket, type, request, it) }
                ?: WriteResult.Unsupported(request.verb)
            else -> patchObject(ticket, type, request)
        }
    }

    /**
     * A delete. One that a standard action prepared reads the object again first: its tier rested on the uid, the
     * controller and the finalizers `PrepareAction` read, and nothing is sent when any of them changed since (a
     * finalizer added, the owner gone). The uid goes out as a precondition as well, so the server refuses an object
     * recreated after this read. A descriptor's delete carries the uid the domain read before its dry run
     * ([ActionRequest.expectedUid]) as the same precondition (0.5 A4a review).
     */
    private suspend fun deleteObject(ticket: WriteTicket, type: ResourceType, request: ActionRequest): WriteResult {
        val name = request.names.single()
        val read = request.change as? StandardChange.Delete
        if (read != null) {
            val ref = ObjectRef(request.target, request.namespace, name)
            val now = when (val got = read(type, ref)) {
                is Outcome.Success -> got.value
                is Outcome.Failure -> return WriteResult.Failed(got.failure)
            }
            if (!StandardPatches.stillAsRead(now, read)) return WriteResult.Failed(KubeFailure.Changed(ref))
        }
        val uid = read?.uid ?: request.expectedUid
        val options = StandardPatches.deleteOptions(read, ticket.dryRun, uid)
        val expected = expected(
            WriteKind.DELETE,
            type,
            request.namespace,
            name,
            query = dryRunQuery(ticket),
            body = ExpectedBody.Exactly(JSON, StandardPatches.deleteBody(read, ticket.dryRun, uid).toString()),
        )
        val values = if (request.target == GroupKind.SECRET) SecretValues.NONE.overStored() else SecretValues.NONE
        return write(ticket, subject("delete", type, request, name), expected) { writer ->
            val answer = scrubbed(values) { writer.delete(resourceRef(type).obj(name, request.namespace), options) }
            when (answer) {
                is DeleteResult.Object -> WriteResult.Accepted(pending = answer.stillExists)
                // A status without details is what kube-kmp makes of a success that is no JSON, such as a proxy's login page.
                is DeleteResult.Deleted ->
                    if (answer.status.details == null) WriteResult.Unknown(UnknownReason.UNREADABLE_ANSWER) else WriteResult.Accepted()
            }
        }
    }

    /**
     * A declared patch or scale. One bound to the uid the domain read before its dry run ([ActionRequest.expectedUid])
     * reads the object right before the send and sends nothing to one recreated under the same name since (0.5 A4a
     * review): a patch has no precondition the server checks, and the patch's bytes are the ones the user confirmed.
     */
    private suspend fun patchObject(ticket: WriteTicket, type: ResourceType, request: ActionRequest): WriteResult {
        val name = request.names.single()
        val subresource = request.subresource
        if (subresource != null && subresource !in PATCHABLE_SUBRESOURCES) return WriteResult.Unsupported(request.verb)
        request.expectedUid?.let { uid ->
            val ref = ObjectRef(request.target, request.namespace, name)
            val now = when (val got = read(type, ref)) {
                is Outcome.Success -> got.value
                is Outcome.Failure -> return WriteResult.Failed(got.failure)
            }
            if (now.uid != uid) return WriteResult.Failed(KubeFailure.Changed(ref))
        }
        val body = checkNotNull(request.body)
        val patch = when (checkNotNull(request.patchType)) {
            PatchType.MERGE -> Patch.Merge(body)
            PatchType.JSON -> Patch.Json(body)
            PatchType.STRATEGIC -> Patch.StrategicMerge(body)
        }
        val target = resourceRef(type).obj(name, request.namespace).let { ref -> subresource?.let(ref::subresource) ?: ref }
        val expected = expected(WriteKind.PATCH, type, request.namespace, name, subresource, writeQuery(ticket), patchBody(patch))
        val values = if (request.target == GroupKind.SECRET) {
            SecretValues.ofPatch(body, json = patch is Patch.Json).overStored()
        } else {
            SecretValues.NONE
        }
        return write(ticket, subject("patch", type, request, name, subresource), expected) { writer ->
            scrubbed(values) { writer.patch(target, patch, patchOptions(ticket)) }
            WriteResult.Accepted()
        }
    }

    /** A standard action that is one patch of the object, as [StandardPatches] wrote it. */
    private suspend fun standard(ticket: WriteTicket, type: ResourceType, request: ActionRequest, patch: Patch): WriteResult {
        val name = request.names.single()
        val target = resourceRef(type).obj(name, request.namespace)
        val expected = expected(WriteKind.PATCH, type, request.namespace, name, query = writeQuery(ticket), body = patchBody(patch))
        // A standard action of a Secret changes labels or annotations: it carries no value, and a refusal may quote any.
        val values = if (request.target == GroupKind.SECRET) SecretValues.NONE.overStored() else SecretValues.NONE
        return write(ticket, subject("patch", type, request, name), expected) { writer ->
            scrubbed(values) { writer.patch(target, patch, patchOptions(ticket)) }
            WriteResult.Accepted()
        }
    }

    /**
     * `kubectl rollout restart` of a Deployment, which kubectl refuses while the rollout is paused: the new template would
     * wait, and roll out unasked at the next resume. The Deployment is read first, and nothing is sent when it is paused
     * now (M4-2 review L1).
     */
    private suspend fun restartDeployment(
        ticket: WriteTicket,
        type: ResourceType,
        request: ActionRequest,
        change: StandardChange.Restart,
    ): WriteResult {
        val ref = ObjectRef(request.target, request.namespace, request.names.single())
        val deployment = when (val got = read(type, ref)) {
            is Outcome.Success -> got.value
            is Outcome.Failure -> return WriteResult.Failed(got.failure)
        }
        if (deployment.boolean("spec", "paused") == true) return WriteResult.Failed(KubeFailure.Changed(ref))
        return standard(ticket, type, request, checkNotNull(StandardPatches.of(change)))
    }

    /**
     * A Job from the CronJob's template. The CronJob is read first, so the Job is built from what it holds now, and a
     * CronJob recreated under the same name since the confirmation (another uid) gets nothing. The read is not the
     * write: when it fails, nothing went out.
     */
    private suspend fun runNow(
        ticket: WriteTicket,
        type: ResourceType,
        request: ActionRequest,
        change: StandardChange.RunJob,
    ): WriteResult {
        val name = request.names.single()
        val namespace = request.namespace ?: return WriteResult.Unsupported(request.verb)
        val jobs = when (val resolved = prepare(GroupKind.JOB)) {
            is Outcome.Success -> resolved.value
            is Outcome.Failure -> return WriteResult.Failed(resolved.failure)
        }
        val ref = ObjectRef(request.target, namespace, name)
        val cronJob = when (val got = read(type, ref)) {
            is Outcome.Success -> got.value
            is Outcome.Failure -> return WriteResult.Failed(got.failure)
        }
        val job = StandardPatches.job(cronJob, change, namespace) ?: return WriteResult.Failed(KubeFailure.Changed(ref))
        val jobRef = ObjectRef(GroupKind.JOB, namespace, change.jobName)
        val subject = RequestSubject("create", jobs.group, jobs.plural, namespace, change.jobName, ref = jobRef)
        val expected = expected(
            WriteKind.CREATE,
            jobs,
            namespace,
            name = null,
            query = writeQuery(ticket),
            body = ExpectedBody.Exactly(JSON, job.raw.toString()),
        )
        return write(ticket, subject, expected) { writer ->
            writer.create(resourceRef(jobs).inNamespace(namespace), job, CreateOptions(writeOptions(ticket)))
            WriteResult.Accepted()
        }
    }

    /**
     * `kubectl rollout undo`: the Deployment is read, and refused while paused, as kubectl does; the ReplicaSet of the
     * chosen revision is read, and its template and annotations go back on the Deployment only while the Deployment the
     * user confirmed (by uid) still controls it and it still carries that revision. The JSON patch tests the
     * Deployment's uid first, so a Deployment recreated under the same name is refused by the server.
     */
    private suspend fun undo(ticket: WriteTicket, type: ResourceType, request: ActionRequest, change: StandardChange.UndoTo): WriteResult {
        val name = request.names.single()
        val namespace = request.namespace ?: return WriteResult.Unsupported(request.verb)
        val replicaSets = when (val resolved = prepare(GroupKind.REPLICA_SET)) {
            is Outcome.Success -> resolved.value
            is Outcome.Failure -> return WriteResult.Failed(resolved.failure)
        }
        val ref = ObjectRef(request.target, namespace, name)
        val deployment = when (val got = read(type, ref)) {
            is Outcome.Success -> got.value
            is Outcome.Failure -> return WriteResult.Failed(got.failure)
        }
        if (deployment.uid != change.deploymentUid || deployment.boolean("spec", "paused") == true) {
            return WriteResult.Failed(KubeFailure.Changed(ref))
        }
        val source = ObjectRef(GroupKind.REPLICA_SET, namespace, change.replicaSet)
        val replicaSet = when (val got = read(replicaSets, source)) {
            is Outcome.Success -> got.value
            is Outcome.Failure -> return WriteResult.Failed(got.failure)
        }
        val body = Rollbacks.undoBody(change.deploymentUid, deployment, change.revision, replicaSet)
            ?: return WriteResult.Failed(KubeFailure.Changed(source))
        val target = resourceRef(type).obj(name, namespace)
        val patch = Patch.Json(body)
        val expected = expected(WriteKind.PATCH, type, namespace, name, query = writeQuery(ticket), body = patchBody(patch))
        return write(ticket, subject("patch", type, request, name), expected) { writer ->
            writer.patch(target, patch, patchOptions(ticket))
            WriteResult.Accepted()
        }
    }

    /** One object read before a write, as the user's own GET. Nothing has gone out when it fails. */
    private suspend fun read(type: ResourceType, ref: ObjectRef): Outcome<KubeObject> {
        val subject = RequestSubject("get", type.group, type.plural, ref.namespace, ref.name, ref = ref)
        return connection.outcomeOf(subject) { connection.client().get(resourceRef(type).obj(ref.name, ref.namespace)) }
    }

    /**
     * Whether [ref] is there now, read as [read] reads it: a 404 says it is not, any other failure is a failure, and
     * nothing has gone out then.
     */
    private suspend fun exists(type: ResourceType, ref: ObjectRef): Outcome<Boolean> {
        val subject = RequestSubject("get", type.group, type.plural, ref.namespace, ref.name, ref = ref)
        return try {
            connection.client().get(resourceRef(type).obj(ref.name, ref.namespace))
            Outcome.Success(true)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (missing: KubeException.Api) {
            if (missing.isNotFound) Outcome.Success(false) else Outcome.Failure(connection.failure(missing, subject))
        } catch (error: Exception) {
            Outcome.Failure(connection.failure(error, subject))
        }
    }

    /**
     * [call], with the server's refusal cleaned for a Secret ([values]) before any mapping reads it (M4-5's open item,
     * closed in M4-8 A3): the answers of a create, a patch and a delete carry no object the domain sees, but a refusal's
     * message and causes reach it through the gateway's mapping.
     */
    private suspend fun <T> scrubbed(values: SecretValues, call: suspend () -> T): T = try {
        call()
    } catch (refused: KubeException.Api) {
        val shown = values.scrubbed(refused)
        // A webhook's or a policy's refusal is one, whatever its code (M4-8 A4b): never "no permission". Judged here, on
        // the server's own answer: the scrubbed one of a Secret that exists holds a note in place of RBAC's words.
        Admission.denial(refused, shown)?.let { throw Admission.Refused(it) }
        throw Admission.Judged(shown)
    } catch (rejected: KubeException.Unauthenticated) {
        // A webhook's 401 reaches here as a rejected credential (M4-8 A5); any other stays one.
        val refused = Admission.unauthenticated(rejected) ?: throw rejected
        throw Admission.Refused(checkNotNull(Admission.denial(refused, values.scrubbed(refused))))
    }

    private fun writeOptions(ticket: WriteTicket) = WriteOptions(dryRun = ticket.dryRun, fieldManager = FIELD_MANAGER)

    private fun patchOptions(ticket: WriteTicket) = PatchOptions(writeOptions(ticket))

    private suspend fun createObject(ticket: WriteTicket, type: ResourceType, request: ActionRequest): WriteResult {
        val subject = subject("create", type, request, request.names.singleOrNull())
        // Read before the request, so a body that is not an object is a failure and not an answer that cannot be read.
        val obj = try {
            KubeObject.parse(checkNotNull(request.body))
        } catch (@Suppress("SwallowedException") invalid: KubeException.Decode) {
            // detekt: the parser's message may quote the body, which may hold a Secret.
            return WriteResult.Failed(KubeFailure.Unexpected("The object to create is not a JSON object"))
        }
        // The guard confirmed a kind and a name; a body that creates something else is not what was confirmed.
        val sameKind = GroupKind.fromApiVersion(obj.apiVersion.orEmpty(), obj.kind.orEmpty()) == request.target
        val sameName = request.names.isEmpty() || obj.name == request.names.single()
        val sameNamespace = obj.namespace == null || obj.namespace == request.namespace
        if (!sameKind || !sameName || !sameNamespace) return WriteResult.Failed(KubeFailure.InvalidName(obj.name.orEmpty()))
        val collection = request.namespace?.let { resourceRef(type).inNamespace(it) } ?: resourceRef(type).clusterWide()
        val expected = expected(
            WriteKind.CREATE,
            type,
            request.namespace,
            name = null,
            query = writeQuery(ticket),
            body = ExpectedBody.Exactly(JSON, obj.raw.toString()),
        )
        val values = SecretValues.of(obj.raw, request.target)
        return write(ticket, subject, expected) { writer ->
            scrubbed(values) { writer.create(collection, obj, CreateOptions(writeOptions(ticket))) }
            WriteResult.Accepted()
        }
    }

    /**
     * An update (`PUT` carrying the `resourceVersion` and uid the edit was opened at) or a server-side
     * apply of one object (M4-1 design 3.9), sent as exactly the request's body: the bytes the dry run sent, the permit
     * binds and the user's diff was computed from. Nothing renders the object again. [EditBodies] first checks that the
     * body is its own canonical text, holds no token of a masked value and names the confirmed object, else nothing is
     * built ([WriteResult.TicketRefused]); [TicketCheck] then compares every attempt with these bytes, the method and the
     * whole query: `dryRun=All` exactly for a dry-run ticket, the field manager `pock8s`, strict field validation,
     * and `force=true` exactly when the request, which the permit binds, asks for it on an apply.
     *
     * The answer, a dry run's too, reaches the domain masked ([EditAnswers]) with the server's warnings (G1). A conflict,
     * a 422 and an apply's schema error become the domain's conflict and invalid failures ([EditAnswers.failure]);
     * anything else is told as for every write. For a Secret, every text the server sends back is scrubbed of the values
     * the request carried first, and the free text of a refusal is hidden unless the object is new ([SecretValues]).
     *
     * An apply without a `resourceVersion` (a manifest's new object, M4-8 design 7.3) reads its target first: server-side
     * apply would merge it into an object someone made since the preview, adding the manifest's fields to an object the
     * user never saw. When the object is there, nothing is built and the answer is [KubeFailure.Changed]; a 404 lets the
     * apply go; any other failure of the read is that failure, with nothing sent, and never an unknown outcome. A 403 is
     * such a failure: the user needs `get` on the kind to check the object is still new. A dry run takes the same path, so
     * the dry run and the send agree. The ticket is asked before the read, so one that lapsed does not even read, and
     * right after it, so a lock during the read is [WriteResult.Lapsed] also when it closed the client under it.
     *
     * The object can still appear between the read and the attempt that applies, which follows the read at once: kube-kmp
     * neither waits for a 429's `Retry-After` nor sends the apply again after a 401 (0.5.0), and the check refuses the
     * attempt after a failed connect. The channel does not see such an object; the answer's managers may tell.
     */
    private suspend fun editObject(ticket: WriteTicket, type: ResourceType, request: ActionRequest): WriteResult {
        val (obj, refusal) = EditBodies.check(request, type)
        if (obj == null || refusal != null) return WriteResult.TicketRefused
        val body = checkNotNull(request.body)
        val name = request.names.single()
        // An empty version is none to kube-kmp, as to the server.
        if (request.verb == ActionVerb.APPLY && obj.resourceVersion == null) {
            if (!ticket.stillAllowed()) return WriteResult.Lapsed
            val ref = ObjectRef(request.target, request.namespace, name)
            val found = exists(type, ref)
            // Before the read's own end: a full lock closes the client under it, and that failure is the lock's.
            if (!ticket.stillAllowed()) return WriteResult.Lapsed
            when (found) {
                is Outcome.Success -> if (found.value) return WriteResult.Failed(KubeFailure.Changed(ref))
                is Outcome.Failure -> return WriteResult.Failed(found.failure)
            }
        }
        val target = resourceRef(type).obj(name, request.namespace)
        val options = WriteOptions(dryRun = ticket.dryRun, fieldManager = FIELD_MANAGER, fieldValidation = FieldValidation.STRICT)
        val query = writeQuery(ticket) + ("fieldValidation" to FieldValidation.STRICT.value)
        return if (request.verb == ActionVerb.UPDATE) {
            val expected = expected(WriteKind.UPDATE, type, request.namespace, name, query = query, body = ExpectedBody.Exactly(JSON, body))
            write(ticket, subject("update", type, request, name), expected) { writer ->
                answered(request, obj) { writer.update(target, obj, UpdateOptions(options)) }
            }
        } else {
            val forced = if (request.force) listOf("force" to "true") else emptyList()
            val expected = expected(
                WriteKind.PATCH,
                type,
                request.namespace,
                name,
                query = query + forced,
                body = ExpectedBody.Exactly(APPLY_PATCH, body),
            )
            write(ticket, subject("patch", type, request, name), expected) { writer ->
                answered(request, obj) { writer.patch(target, Patch.Apply(body, FIELD_MANAGER, request.force), PatchOptions(options)) }
            }
        }
    }

    /**
     * The answer of an update or an apply, masked, with the warnings of every attempt; the server's refusals of an edit in
     * the domain's words, every other failure left to [write].
     */
    private suspend fun answered(request: ActionRequest, sent: KubeObject, call: suspend () -> KubeObject): WriteResult {
        // A Secret's values never reach the domain in the server's words either (review M1), whatever answer it was.
        val carried = SecretValues.of(sent.raw, request.target)
        // An apply without a version is a new object's: the existence read found none ([editObject]), so the request holds
        // the values a policy can quote. Not so if someone created the Secret after that read: a refusal that quotes a
        // value of theirs is only scrubbed of the request's.
        val isNew = request.verb == ActionVerb.APPLY && sent.resourceVersion == null
        val values = if (request.target == GroupKind.SECRET && !isNew) carried.overStored() else carried
        return try {
            val collected = collectWarnings { call() }
            val answer = EditAnswers.of(request.target, collected.value, collected.warnings, collected.truncated, fingerprints, values)
            WriteResult.Accepted(answer = answer)
        } catch (refused: KubeException.Api) {
            val scrubbed = values.scrubbed(refused)
            // Before the conflict mapping: a webhook's 409 is its refusal, never a stale version or owners to force over,
            // for every kind (M4-8 A4b), and its 403 or 422 names the webhook.
            Admission.denial(refused, scrubbed)?.let { return WriteResult.Failed(it) }
            EditAnswers.failure(scrubbed, request.verb, versioned = sent.resourceVersion != null)?.let { WriteResult.Failed(it) }
                ?: throw Admission.Judged(scrubbed) { subject -> named(subject, request, sent, refused) }
        } catch (rejected: KubeException.Unauthenticated) {
            // A webhook's 401 reaches here as a rejected credential (M4-8 A5); any other stays one.
            val refused = Admission.unauthenticated(rejected) ?: throw rejected
            WriteResult.Failed(checkNotNull(Admission.denial(refused, values.scrubbed(refused))))
        }
    }

    /**
     * What an update's or an apply's refusal was about, when the server's own answer says more than the request (M4-8 A5,
     * each seen on k3s 1.37), else [subject] as it is:
     *
     * - RBAC's 403 of a server-side apply names `create`: the API server checks `patch` first and `create` once the object
     *   turns out to be new, so a user who may patch and not create lacks `create` (no name: RBAC grants a create by none).
     *   Only this word is taken from the answer: an apply needs no other.
     * - RBAC's escalation check (`user "…" is attempting to grant RBAC permissions not currently held`): a Role or a
     *   ClusterRole that grants more than the user holds needs `escalate` on it; a binding to a role the user does not hold
     *   in full needs `bind` on that role, named in the binding's `roleRef` the user sent.
     * - A 404 of an apply says the namespace does not exist (`namespaces "<name>" not found`): an apply creates a missing
     *   object, so its 404 is never the object's. Only the request's own namespace.
     */
    private fun named(subject: RequestSubject, request: ActionRequest, sent: KubeObject, refused: KubeException.Api): RequestSubject {
        val namespace = request.namespace
        val details = refused.status.details
        val missingNamespace = refused.isNotFound && namespace != null && details != null && details.name == namespace &&
            details.kind in NAMESPACE_KINDS && details.group.isNullOrEmpty()
        return when {
            request.verb == ActionVerb.APPLY && SecretValues.rbacVerb(refused) == CREATE -> subject.copy(verb = CREATE, name = null)
            SecretValues.escalation(refused) && subject.group == RBAC_GROUP && subject.resource in ROLES -> subject.copy(verb = ESCALATE)
            SecretValues.escalation(refused) && subject.group == RBAC_GROUP && subject.resource in BINDINGS -> boundRole(subject, sent)
            missingNamespace -> subject.copy(ref = ObjectRef(GroupKind.NAMESPACE, null, namespace))
            else -> subject
        }
    }

    /** `bind` on the role [sent]'s `roleRef` names, or [subject] when the binding names none the API server knows. */
    private fun boundRole(subject: RequestSubject, sent: KubeObject): RequestSubject {
        val roleRef = sent.raw["roleRef"] as? JsonObject ?: return subject
        val name = (roleRef["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return subject
        val resource = when ((roleRef["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content) {
            "Role" -> "roles"
            "ClusterRole" -> "clusterroles"
            else -> return subject
        }
        return RequestSubject(BIND, RBAC_GROUP, resource, subject.namespace, name, ref = subject.ref)
    }

    /**
     * Sends the one request that changes the cluster; every write of this adapter goes through here, on the client's
     * writer with a [TicketCheck] for [expected] ([writerFor]). The ticket is asked first, without taking it again: the
     * reads before (discovery, the CronJob of a run now, the ReplicaSet of an undo, the object of a delete) can take
     * seconds, and a lock, a trip to the background or a closed window in that time stops the write here (M4-2 review M4).
     * Everything after, getting the client and every wait of kube-kmp, is covered by the check, which kube-kmp asks
     * right before each attempt leaves: no wait sits between the last check and the request (M4-2 review N2).
     *
     * A check that said no is [KubeException.NotSent], certain and never retried: [WriteResult.ServerChanged] when the
     * attempt would have gone to another server than the confirmed one, [WriteResult.Lapsed] when the ticket stopped
     * holding (a lock, a closed window, its time ran out; the same when this function finds so itself, before the client
     * or the writer), [WriteResult.LapsedAfterAttempt] for the same lapse of a later attempt after the check had allowed
     * an earlier one, a failure with nothing sent ([NOT_SENT_UNREACHABLE]) when it was the client's second attempt after a
     * failed connect, else [WriteResult.TicketRefused] (a mismatch). A failed connect the client did not try again is told
     * the same way. A write kube-kmp's
     * run-time fence refused ([KubeFenceRefusedException]) is a fault of the library, with nothing sent, and says so in
     * the action log ([LIBRARY_REFUSED_DETAIL]). A client the session closed ([KubeClientClosedException]: a lock, an
     * eviction, a removal) sent nothing if it was closed before the request reached its engine, else the write may have
     * been applied ([UnknownReason.SESSION_CLOSED]). Any other `IllegalStateException` says nothing about whether the
     * request left, so it is unknown too ([UnknownReason.SENDER_ERROR]), never "nothing was sent". A failure that leaves open whether the server applied it is
     * [WriteResult.Unknown], never a failure (review F1): the user must check the object before trying again, or a
     * delete or create may run twice.
     */
    private suspend fun write(
        ticket: WriteTicket,
        subject: RequestSubject,
        expected: ExpectedWrite,
        block: suspend (KubeWriter) -> WriteResult,
    ): WriteResult {
        if (!ticket.stillAllowed()) return WriteResult.Lapsed
        val client = when (val opened = connection.outcomeOf(subject) { connection.client() }) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return WriteResult.Failed(opened.failure)
        }
        // Asked here too, without taking the ticket again: opening the client took time after the take. kube-kmp asks the
        // ticket once more right before each attempt leaves.
        if (!ticket.stillAllowed()) return WriteResult.Lapsed
        val armed = client.writerFor(ticket, expected)
        // detekt: ensureActive() throws the caller's cancellation again, before anything else.
        @Suppress("SuspendFunSwallowedCancellation")
        return try {
            block(armed.writer)
        } catch (@Suppress("SwallowedException") notSent: KubeException.NotSent) {
            // detekt: the check says why, the exception no more.
            when (armed.check.refusal) {
                TicketCheck.Refusal.SERVER -> WriteResult.ServerChanged
                TicketCheck.Refusal.LAPSED -> WriteResult.Lapsed
                // The check had let an earlier attempt go to the library: nothing more was sent.
                TicketCheck.Refusal.LAPSED_AFTER_ATTEMPT -> WriteResult.LapsedAfterAttempt
                // The first attempt's connect failed and nothing of it left; the client's next attempt was refused.
                TicketCheck.Refusal.RETRY -> WriteResult.Failed(NOT_SENT_UNREACHABLE)
                // A mismatch, or a check that threw (kube-kmp ends the call as NotSent then, with nothing noted).
                TicketCheck.Refusal.MISMATCH, null -> WriteResult.TicketRefused
            }
        } catch (@Suppress("SwallowedException") cancellation: CancellationException) {
            // The gate sends without interruption, so a cancellation of our own rethrows here. Any other one came from
            // inside the call while the gate ran on: the request may have left. (kube-kmp's client reports its own close
            // under the call as KubeClientClosedException, below.)
            currentCoroutineContext().ensureActive()
            WriteResult.Unknown(UnknownReason.SESSION_CLOSED)
        } catch (closed: KubeClientClosedException) {
            // maybeSent is set when kube-kmp hands the attempt to its engine, before the engine connects and shakes hands:
            // a full lock while that handshake hangs is maybeSent too, though nothing left. kube-kmp cannot tell them
            // apart there and does not guess, so neither does pock8s: unknown (poctos A4's LOCK_APP case, 10 December 2026).
            if (closed.maybeSent) WriteResult.Unknown(UnknownReason.SESSION_CLOSED) else WriteResult.Failed(KubeFailure.SessionClosed)
        } catch (@Suppress("SwallowedException") fault: KubeFenceRefusedException) {
            // detekt: its text is for the library's developers, LIBRARY_REFUSED_DETAIL says what the log needs.
            WriteResult.Failed(LIBRARY_REFUSED, LIBRARY_REFUSED_DETAIL)
        } catch (@Suppress("SwallowedException") fault: IllegalStateException) {
            // Neither of kube-kmp's typed faults: nothing says whether the request left, so it may have (as poctos). detekt: what it
            // says is no outcome, and SENDER_ERROR tells the user to check.
            WriteResult.Unknown(UnknownReason.SENDER_ERROR)
        } catch (denied: Admission.Refused) {
            WriteResult.Failed(denied.failure)
        } catch (judged: Admission.Judged) {
            // No admission refusal, judged on the server's own answer: never judged again on the scrubbed text.
            unknownReason(judged.error)?.let { WriteResult.Unknown(it) }
                ?: WriteResult.Failed(connection.failure(judged.error, judged.named(subject)).ofWrite())
        } catch (error: Exception) {
            // A write that no Secret's scrub wraps (a Job of a CronJob, an undo) is refused by admission all the same.
            (error as? KubeException.Api)?.let(Admission::denial)?.let { return WriteResult.Failed(it) }
            (error as? KubeException.Unauthenticated)?.let(Admission::unauthenticated)?.let(Admission::denial)
                ?.let { return WriteResult.Failed(it) }
            neverLeft(error)?.let { return WriteResult.Failed(it) }
            unknownReason(error)?.let { WriteResult.Unknown(it) } ?: WriteResult.Failed(connection.failure(error, subject).ofWrite())
        }
    }

    /** What every attempt of a write of [type] must carry; see [TicketCheck]. */
    private fun expected(
        kind: WriteKind,
        type: ResourceType,
        namespace: String?,
        name: String?,
        subresource: String? = null,
        query: List<Pair<String, String>>,
        body: ExpectedBody,
    ) = ExpectedWrite(kind, type.group, type.gvk.version, type.plural, subresource, namespace, name, query, body)

    /** The query of a create or a patch: `dryRun=All` for a dry-run ticket, and pock8s's field manager. */
    private fun writeQuery(ticket: WriteTicket): List<Pair<String, String>> = dryRunQuery(ticket) + ("fieldManager" to FIELD_MANAGER)

    /** The query of a delete, whose options travel in the body: `dryRun=All` for a dry-run ticket, nothing else. */
    private fun dryRunQuery(ticket: WriteTicket): List<Pair<String, String>> = if (ticket.dryRun) listOf("dryRun" to "All") else emptyList()

    private fun patchBody(patch: Patch) = ExpectedBody.Exactly(patch.contentType, patch.body)

    private fun subject(verb: String, type: ResourceType, request: ActionRequest, name: String?, subresource: String? = null) =
        RequestSubject(
            verb,
            type.group,
            type.plural,
            request.namespace,
            name,
            subresource,
            ref = name?.let { ObjectRef(request.target, request.namespace, it) },
        )

    /**
     * Everything before the request: the kind from discovery and an open client. Bounded by [PREPARE_WAIT], so the
     * gate's own bound on a send only catches a true hang. Nothing has gone out when this fails.
     */
    private suspend fun prepare(kind: GroupKind): Outcome<ResourceType> = withTimeoutOrNull(PREPARE_WAIT) {
        when (val resolved = resolve(kind)) {
            is Outcome.Failure -> resolved
            is Outcome.Success -> when (val opened = connection.outcomeOf(null) { connection.client() }) {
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
            merge<DiscoveryState>(
                flow { emit(discovery.current()) },
                connection.closed.filter { it }.map { DiscoveryState.Failed(KubeFailure.SessionClosed) },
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

        /** The content type of an object or delete options kube-kmp sends as JSON. */
        const val JSON = "application/json"

        /** The content type of a server-side apply, whose body is the configuration's JSON (JSON is YAML). */
        const val APPLY_PATCH = "application/apply-patch+yaml"

        private const val CREATE = "create"
        private const val ESCALATE = "escalate"
        private const val BIND = "bind"
        private const val RBAC_GROUP = "rbac.authorization.k8s.io"
        private val ROLES = setOf("roles", "clusterroles")
        private val BINDINGS = setOf("rolebindings", "clusterrolebindings")

        /** How a 404's details name a namespace: k3s 1.37 sends the resource, `namespaces`; a server may send the kind. */
        private val NAMESPACE_KINDS = setOf("namespaces", "Namespace")

        /** The verbs that write one whole object from the request's body (M4-1). */
        val EDIT_VERBS = setOf(ActionVerb.UPDATE, ActionVerb.APPLY)

        fun resourceRef(type: ResourceType): ResourceRef =
            ResourceRef(GroupVersionResource(type.group, type.gvk.version, type.plural), type.namespaced)
        val PATCHABLE_SUBRESOURCES = setOf("scale", "status")

        /** Sessions or bulk work, not one request; a reconcile has no row in the reviewed table and never gets here. */
        val NOT_SENT_HERE = setOf(ActionVerb.DRAIN, ActionVerb.EXEC, ActionVerb.PORT_FORWARD, ActionVerb.RECONCILE)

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
                // Something answered, and not in a way that tells what became of the write (kube-kmp's table in `KubeWriter`).
                is TransportFailure.ResponseTooLarge, is TransportFailure.Protocol, TransportFailure.RedirectRefused ->
                    UnknownReason.UNREADABLE_ANSWER
                TransportFailure.Unreachable, TransportFailure.InsecureTransportRefused, is TransportFailure.CaChanged,
                is TransportFailure.Tls,
                -> null
            }
            else -> null
        }
    }
}
