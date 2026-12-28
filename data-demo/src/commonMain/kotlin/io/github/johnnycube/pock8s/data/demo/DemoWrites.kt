package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.StandardActions
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.ExecOpening
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ExecPort
import io.github.johnnycube.pock8s.domain.port.PortForwardPort
import io.github.johnnycube.pock8s.domain.port.WritePort
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive

/**
 * What changes the demo cluster: the write, exec and port-forward ports of its sessions. A ticket is checked as the real write
 * channel checks it, in the same order: a ticket another guard issued does nothing and is not spent, the request is taken from the
 * ticket once, so a used, expired or outdated one (the app locked, the window closed) does nothing, and one for another cluster
 * is spent and does nothing either. Right before the change the ticket is asked once more.
 *
 * The change is made in [world], from the ticket's typed change and never from a request's text; the one patch the demo takes
 * ([DemoRenewal]) is known by its text and changes what it stands for. A dry run goes the same way up to the change itself.
 * Nothing is sent anywhere: a shell is a script, and a port-forward listens on this device for the one confirmed ticket and answers
 * its connections itself ([LoopbackListeners], [DemoForward]). What the demo's account may not do ([DemoAccess]) is refused as a
 * server would.
 */
internal class DemoWrites(
    private val cluster: ClusterId,
    private val world: DemoWorld,
    private val guard: ActionGuard,
    private val closed: StateFlow<Boolean>,
    listeners: LoopbackListeners,
) {
    /** The request of [ticket], which is spent with it; null when it is refused. */
    private fun taken(ticket: WriteTicket): ActionRequest? {
        if (!ticket.issuedBy(guard)) return null
        val request = ticket.takeSend()
        // Taken first, so a ticket that reached the wrong session is spent and cannot be tried on the right one later.
        return request.takeIf { ticket.cluster == cluster }
    }

    val writes: WritePort = object : WritePort {
        override suspend fun send(ticket: WriteTicket): WriteResult {
            val request = taken(ticket) ?: return WriteResult.TicketRefused
            if (!isSupported(request)) return WriteResult.Unsupported(request.verb)
            if (closed.value) return WriteResult.Failed(KubeFailure.SessionClosed)
            val type = DemoCatalog.kinds.find(request.target)?.takeIf { it.namespaced == (request.namespace != null) }
                ?: return WriteResult.Failed(KubeFailure.UnknownKind(request.target.toString()))
            var result: WriteResult = WriteResult.Accepted()
            world.change { changes ->
                val made = made(changes, type, request)
                result = when {
                    made is Outcome.Failure -> WriteResult.Failed(made.failure)
                    !ticket.stillAllowed() -> WriteResult.Lapsed
                    else -> WriteResult.Accepted()
                }
                (made as? Outcome.Success)?.value?.takeIf { result is WriteResult.Accepted && !ticket.dryRun }
            }
            return result
        }
    }

    /** One object, and a scale, a delete, a standard action or Renew. Nothing in the demo makes an object or carries out a text. */
    private fun isSupported(request: ActionRequest): Boolean = request.names.size == 1 && when (request.verb) {
        ActionVerb.DELETE -> true
        ActionVerb.SCALE -> request.replicas != null && request.subresource == "scale"
        ActionVerb.PATCH -> DemoRenewal.isAskedBy(request)
        else -> StandardActions.isReviewed(request.verb) && request.change != null && request.body == null
    }

    private fun made(changes: DemoChanges, type: ResourceType, request: ActionRequest): Outcome<DemoState> {
        val ref = ObjectRef(request.target, request.namespace, request.names.single())
        val needed = ActionPermissions.of(request.verb, type, ref.name, request.subresource)
        val denied = Outcome.Failure(forbidden(needed, ref))
        if (DemoAccess.RULES.check(needed, ref.namespace) != AccessAnswer.Allowed) return denied
        val item = changes.state.find(ref) ?: return Outcome.Failure(KubeFailure.NotFound(ref))
        if (request.expectedUid != null && request.expectedUid != item.meta.uid) return Outcome.Failure(KubeFailure.Changed(ref))
        return when (item) {
            is DemoPod -> deleted(changes, item, request.change as? StandardChange.Delete)
            is DemoDeployment -> request.replicas?.let { Outcome.Success(changes.scale(item, it)) }
                ?: request.change?.let { changed(changes, item, it) }
                ?: denied
            // A second Issuing condition is refused by a server, too.
            is DemoCertificate -> when {
                !DemoRenewal.isAskedBy(request) -> denied
                item.renewing == null -> Outcome.Success(changes.renew(item))
                else -> Outcome.Failure(KubeFailure.Changed(ref))
            }
            else -> denied
        }
    }

    /** Nothing goes when the pod is not the one that was confirmed, by its uid and by what brings it back. */
    private fun deleted(changes: DemoChanges, pod: DemoPod, read: StandardChange.Delete?): Outcome<DemoState> {
        val asRead = read == null || (read.uid == pod.meta.uid && read.controller == pod.meta.owner?.kind)
        return if (asRead) Outcome.Success(changes.delete(pod)) else Outcome.Failure(KubeFailure.Changed(pod.ref))
    }

    private fun changed(changes: DemoChanges, item: DemoDeployment, change: StandardChange): Outcome<DemoState> {
        val next = when (change) {
            is StandardChange.Restart -> if (item.paused) null else changes.restart(item, change.restartedAt)
            is StandardChange.Paused -> changes.pause(item, change.paused)
            is StandardChange.UndoTo -> return undone(changes, item, change)
            is StandardChange.Metadata -> when (change.field) {
                MetadataField.LABELS -> changes.labels(item, change.set, change.remove)
                MetadataField.ANNOTATIONS -> changes.annotations(item, change.set, change.remove)
            }
            // The guard refuses these for a Deployment.
            is StandardChange.Unschedulable, is StandardChange.Suspended, is StandardChange.RunJob, is StandardChange.Delete -> null
        }
        return next?.let { Outcome.Success(it) } ?: Outcome.Failure(KubeFailure.Changed(item.ref))
    }

    /** Back to the ReplicaSet that was confirmed, while it still belongs to this Deployment and carries that revision. */
    private fun undone(changes: DemoChanges, item: DemoDeployment, change: StandardChange.UndoTo): Outcome<DemoState> {
        if (item.meta.uid != change.deploymentUid || item.paused) return Outcome.Failure(KubeFailure.Changed(item.ref))
        val source = ObjectRef(GroupKind.REPLICA_SET, item.meta.namespace, change.replicaSet)
        val replicaSet = changes.state.find(source) as? DemoReplicaSet ?: return Outcome.Failure(KubeFailure.NotFound(source))
        val asRead = replicaSet.meta.owner == item.ref && replicaSet.revision == change.revision
        return if (asRead) Outcome.Success(changes.undo(item, replicaSet)) else Outcome.Failure(KubeFailure.Changed(source))
    }

    val exec: ExecPort = object : ExecPort {
        override suspend fun open(ticket: WriteTicket, size: TerminalSize, scope: CoroutineScope): ExecOpening {
            val request = taken(ticket) ?: return ExecOpening.TicketRefused
            val target = ExecRequests.target(request) ?: return ExecOpening.Failed(ExecFailure.Unsupported)
            // A screen that left before this point gets nothing started.
            if (closed.value || !scope.isActive) return ExecOpening.Failed(ExecFailure.Kube(KubeFailure.SessionClosed))
            val pod = world.now().find(target.pod) as? DemoPod
            val container = pod?.containers?.firstOrNull { it.name == target.container }
            return when {
                // Asked last, right before the shell opens.
                !ticket.stillAllowed() -> ExecOpening.Lapsed
                pod == null -> ExecOpening.Failed(ExecFailure.Kube(KubeFailure.NotFound(target.pod)))
                container == null -> ExecOpening.Failed(ExecFailure.UnknownContainer)
                !pod.runs(container) -> ExecOpening.Failed(ExecFailure.ContainerNotRunning)
                else -> ExecOpening.Opened(DemoShellConnection(target.pod.name, size, world::time, scope, ending(target)))
            }
        }
    }

    /** What ends a shell in [target] from outside: the session, or the container that is there no more. */
    private fun ending(target: ExecTarget): Flow<DemoShellConnection.Ending?> = combine(closed, world.states()) { isClosed, state ->
        val pod = state.find(target.pod) as? DemoPod
        when {
            isClosed -> DemoShellConnection.Ending.SESSION_CLOSED
            pod == null || pod.containers.none { it.name == target.container && pod.runs(it) } -> DemoShellConnection.Ending.KILLED
            else -> null
        }
    }

    val portForward: PortForwardPort = object : PortForwardPort {
        override suspend fun open(ticket: WriteTicket, scope: CoroutineScope): PortForwardOpening {
            val request = taken(ticket) ?: return PortForwardOpening.TicketRefused
            val target = PortForwardRequests.target(request) ?: return failed(PortForwardFailure.Unsupported)
            // A forward whose scope ended before this point gets nothing started.
            if (closed.value || !scope.isActive) return failed(PortForwardFailure.Kube(KubeFailure.SessionClosed))
            val pod = world.now().find(target.pod) as? DemoPod
            return when {
                pod == null -> failed(PortForwardFailure.Kube(KubeFailure.NotFound(target.pod)))
                pod.run is DemoRun.Starting -> failed(PortForwardFailure.PodNotRunning)
                // Asked last, right before the port listens.
                !ticket.stillAllowed() -> PortForwardOpening.Lapsed
                else -> when (val answer = listeners.listen(target.localPort)) {
                    is LoopbackListeners.Listening.Started -> forwarding(answer.listener, ticket, target, scope)
                    LoopbackListeners.Listening.PortInUse -> failed(PortForwardFailure.LocalPortInUse(target.localPort))
                    LoopbackListeners.Listening.Unavailable -> failed(PortForwardFailure.LocalPortUnavailable(target.localPort))
                }
            }
        }

        private fun failed(failure: PortForwardFailure) = PortForwardOpening.Failed(failure)
    }

    /** Every connection asks the ticket again: whether the app has locked since, not whether the window is still open. */
    private suspend fun forwarding(
        listener: LoopbackListener,
        ticket: WriteTicket,
        target: PortForwardTarget,
        scope: CoroutineScope,
    ): PortForwardOpening {
        val forward = DemoForward(listener, target, world, closed, holds = { ticket.sessionHolds() }, scope)
        // The caller gave up meanwhile: nothing may keep listening.
        if (!currentCoroutineContext().isActive) forward.close()
        currentCoroutineContext().ensureActive()
        return PortForwardOpening.Opened(forward)
    }

    private fun forbidden(needed: AccessQuery, ref: ObjectRef) = KubeFailure.Forbidden(needed, ref.namespace, DemoAccess.SUBJECT)
}
