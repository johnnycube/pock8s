package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.ExecOpening
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.HealthSample
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelectors
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.MaskingPolicy
import io.github.johnnycube.pock8s.domain.model.NamePage
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import io.github.johnnycube.pock8s.domain.model.SchemaUnavailable
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.port.EventPort
import io.github.johnnycube.pock8s.domain.port.ExecPort
import io.github.johnnycube.pock8s.domain.port.LogPort
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.port.NameIndexPort
import io.github.johnnycube.pock8s.domain.port.PortForwardPort
import io.github.johnnycube.pock8s.domain.port.ResourcePort
import io.github.johnnycube.pock8s.domain.port.SchemaPort
import io.github.johnnycube.pock8s.domain.port.SummaryPort
import io.github.johnnycube.pock8s.domain.port.WritePort
import io.github.johnnycube.pock8s.domain.rbac.AccessCache
import io.github.johnnycube.pock8s.domain.rbac.AccessReviewPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * A session of the demo cluster: every read is answered at once from [world], and nothing leaves the app. A closed session answers
 * [KubeFailure.SessionClosed] like a real one.
 *
 * Edits, manifests, Secret values, Helm, metrics and Prometheus keep the interface's own "not available" answers.
 */
internal class DemoSession(
    override val clusterId: ClusterId,
    private val world: DemoWorld,
    clock: Clock,
    timeSource: TimeSource.WithComparableMarks,
) : ManagedClusterSession {
    private val closed = MutableStateFlow(false)
    private val tables = DemoTables(clock, timeSource)

    override val access: AccessReviewPort = DemoAccess { closed.value }
    override val accessCache: AccessCache = AccessCache(access, timeSource)
    override val logs: LogPort = DemoLogs(world, clock, closed)
    override val writes: WritePort = NoWrites
    override val exec: ExecPort = NoWrites
    override val portForward: PortForwardPort = NoWrites

    override fun close() {
        closed.value = true
    }

    private fun <T> answer(of: DemoState.() -> Outcome<T>): Outcome<T> =
        if (closed.value) Outcome.Failure(KubeFailure.SessionClosed) else world.state.value.of()

    /** What [of] says of the world, again after every change; [ended] once the session is closed. */
    private fun <T> watch(ended: T, of: (DemoState) -> T): Flow<T> =
        combine(world.state, closed) { state, isClosed -> state.takeUnless { isClosed } }
            .distinctUntilChanged()
            .map { state -> if (state == null) ended else of(state) }

    override val discovery: DiscoveryPort = object : DiscoveryPort {
        override fun catalog(): Flow<DiscoveryState> =
            closed.map { if (it) DiscoveryState.Failed(KubeFailure.SessionClosed) else DiscoveryState.Ready(DemoCatalog.kinds) }

        override suspend fun refresh() = Unit
    }

    override val resources: ResourcePort = object : ResourcePort {
        override fun watchTable(type: ResourceType, scope: NamespaceScope, selectors: Selectors, keep: Set<ObjectPath>): Flow<ListState> {
            val served = DemoCatalog.kinds.find(type.groupKind)
            val selection = DemoSelection.of(selectors)
            return watch<ListState>(ListState.Failed(KubeFailure.SessionClosed)) { state ->
                when {
                    served == null -> ListState.Failed(KubeFailure.UnknownKind(type.groupKind.toString()))
                    selection == null -> ListState.Failed(KubeFailure.Unexpected("The demo cluster does not know this filter"))
                    else -> {
                        val namespace = (NamespaceScope.effective(served, scope) as? NamespaceScope.Named)?.name
                        val items = state.list(served.groupKind, namespace).filter { selection.matches(state, it) }
                        ListState.Ready(tables.table(served, items, state, keep))
                    }
                }
            }
        }

        override fun observe(ref: ObjectRef): Flow<ObjectState> = flow {
            var last: ObjectDetail? = null
            val states = watch<ObjectState>(ObjectState.Failed(KubeFailure.SessionClosed)) { state ->
                val item = state.find(ref)
                when {
                    DemoCatalog.kinds.find(ref.kind) == null -> ObjectState.Failed(KubeFailure.UnknownKind(ref.kind.toString()))
                    item == null -> ObjectState.Deleted(last)
                    else -> ObjectState.Ready(DemoContent(state, item).detail().also { last = it })
                }
            }
            emitAll(states.distinctUntilChanged())
        }

        override suspend fun yaml(ref: ObjectRef, masking: MaskingPolicy): Outcome<String> = answer {
            found(ref) { DemoYaml.write(SecretMasking.mask(it.whole(), masking)) }
        }

        override suspend fun scaleSelector(ref: ObjectRef): Outcome<String?> = answer {
            val scales = DemoCatalog.kinds.find(ref.kind)?.hasScale == true
            if (scales) found(ref) { LabelSelectors.fromLabelSelector(it.whole().at("spec", "selector")) } else Outcome.Success(null)
        }

        override suspend fun rolloutHistory(deployment: ObjectRef): Outcome<List<RolloutRevision>> = answer {
            found(deployment) {
                val current = currentReplicaSet(deployment)
                replicaSetsOf(deployment).sortedByDescending { it.revision }.map { set ->
                    RolloutRevision(set.revision, set.meta.name, set.meta.createdAt, set.containers.map { it.image }, null, set == current)
                }
            }
        }

        override suspend fun lookup(targets: List<ObjectRef>): Map<ObjectRef, LookupAnswer> = targets.associateWith { target ->
            val type = DemoCatalog.kinds.find(target.kind)
            val ref = if (type?.namespaced == false) target.copy(namespace = null) else target
            when {
                closed.value -> LookupAnswer.Failed(KubeFailure.SessionClosed)
                type?.namespaced == true && target.namespace == null -> LookupAnswer.Unreadable
                world.state.value.find(ref) != null -> LookupAnswer.Found
                else -> LookupAnswer.NotFound
            }
        }
    }

    private fun <T> DemoState.found(ref: ObjectRef, read: DemoState.(DemoContent) -> T): Outcome<T> {
        val item = find(ref) ?: return Outcome.Failure(KubeFailure.NotFound(ref))
        return Outcome.Success(read(DemoContent(this, item)))
    }

    override val events: EventPort = object : EventPort {
        override fun watch(scope: NamespaceScope, involved: ObjectRef?): Flow<EventsState> =
            watch<EventsState>(EventsState.Failed(KubeFailure.SessionClosed)) { state ->
                EventsState.Ready(DemoEvents.list(state, (scope as? NamespaceScope.Named)?.name, involved))
            }
    }

    override val schema: SchemaPort = object : SchemaPort {
        override suspend fun field(kind: GroupKind, path: FieldPath): Outcome<FieldLookup> = answer {
            val gvk = DemoCatalog.kinds.find(kind)?.gvk ?: GroupVersionKind(kind, "v1")
            Outcome.Success(FieldLookup.Unavailable(SchemaUnavailable.NotPublished(gvk)))
        }
    }

    override val summary: SummaryPort = object : SummaryPort {
        override suspend fun serverVersion(): Outcome<String> = answer { Outcome.Success(DemoWorld.VERSION) }

        override suspend fun sample(
            kind: GroupKind,
            namespace: String?,
            limit: Int,
            notRunningOnly: Boolean,
        ): Outcome<HealthSample> = answer {
            when (kind) {
                GroupKind.NODE, GroupKind.POD, GroupKind.DEPLOYMENT -> {
                    val all = list(kind, namespace.takeIf { kind != GroupKind.NODE })
                        .filter { !notRunningOnly || (it as? DemoPod)?.run is DemoRun.Starting }
                    val left = (all.size - limit).coerceAtLeast(0)
                    val page = all.take(limit).map { DemoContent(this, it).observed() }
                    Outcome.Success(HealthSample(page, remaining = left.toLong(), more = left > 0))
                }
                // The demo has none, which is an answer: Home would report a kind it could not read as a gap.
                GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET -> Outcome.Success(HealthSample(emptyList(), remaining = 0))
                else -> Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
            }
        }
    }

    override val names: NameIndexPort = object : NameIndexPort {
        override fun cached(kinds: Set<GroupKind>): List<ObjectRef> =
            if (closed.value) emptyList() else kinds.flatMap { kind -> world.state.value.list(kind, null).map { it.ref } }

        override suspend fun names(kind: GroupKind, namespace: String?, limit: Int): Outcome<NamePage> = answer {
            val type = DemoCatalog.kinds.find(kind) ?: return@answer Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
            val all = list(kind, namespace.takeIf { type.namespaced }).map { it.ref }
            val left = (all.size - limit).coerceAtLeast(0)
            Outcome.Success(NamePage(all.take(limit), more = left > 0, remaining = left.toLong()))
        }
    }
}

/** The demo changes nothing, whatever it is asked: no ticket is used up, and no shell or forward opens. */
private object NoWrites : WritePort, ExecPort, PortForwardPort {
    override suspend fun send(ticket: WriteTicket): WriteResult = WriteResult.Unsupported(ticket.verb)

    override suspend fun open(ticket: WriteTicket, size: TerminalSize, scope: CoroutineScope): ExecOpening =
        ExecOpening.Failed(ExecFailure.Kube(KubeFailure.NotAllowed("create", "pods/exec")))

    override suspend fun open(ticket: WriteTicket, scope: CoroutineScope): PortForwardOpening =
        PortForwardOpening.Failed(PortForwardFailure.Kube(KubeFailure.NotAllowed("create", "pods/portforward")))
}
