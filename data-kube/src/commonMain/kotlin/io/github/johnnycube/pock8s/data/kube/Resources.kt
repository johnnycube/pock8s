package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.ListOptions
import io.github.johnnycube.kubekmp.client.informer.Informer
import io.github.johnnycube.kubekmp.client.informer.InformerOptions
import io.github.johnnycube.kubekmp.client.informer.InformerSnapshot
import io.github.johnnycube.kubekmp.client.informer.InformerSource
import io.github.johnnycube.kubekmp.client.informer.ItemIdentity
import io.github.johnnycube.kubekmp.client.informer.KubeObjectIdentity
import io.github.johnnycube.kubekmp.client.informer.ObjectSource
import io.github.johnnycube.kubekmp.client.informer.TableRowIdentity
import io.github.johnnycube.kubekmp.client.informer.TableSource
import io.github.johnnycube.kubekmp.client.listAll
import io.github.johnnycube.kubekmp.core.CollectionRef
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.core.TableRow
import io.github.johnnycube.kubekmp.yaml.KubeYaml
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.MaskingPolicy
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NotLookedUp
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.flatMap
import io.github.johnnycube.pock8s.domain.model.map
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.port.ResourcePort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * Live lists, live objects, YAML and the scale selector of one session. Lists are server-side Table watches (decision
 * 0001), so CRD printer columns appear without configuration; objects are watched with a name field selector, which is
 * the cheapest way the API offers to follow one object. A kind whose discovery verbs lack `watch` is listed at an
 * interval instead ([Polls]), and one without `list` is not asked at all.
 */
internal class KubeResourcePort(
    private val holder: ClientHolder,
    private val discovery: DiscoveryPort,
    private val clock: Clock,
    private val auth: AuthContext,
    scope: CoroutineScope,
    private val informerOptions: InformerOptions = InformerOptions(),
    /** What the ages in the rows run by; it must count the device's sleep, which this default need not (see [KubeGateway]). */
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : ResourcePort {
    private data class WatchKey(val type: ResourceType, val scope: NamespaceScope, val selectors: Selectors)

    private data class TableKey(val watch: WatchKey, val keep: Set<ObjectPath>)

    /**
     * One informer per collection and selectors, whatever its watchers keep: the palette's preview and the list of the
     * same kind, or a list whose descriptor arrived after it opened, share one LIST and one WATCH. Each keep set builds
     * its own rows over those phases, shared by the watchers that ask for the same.
     */
    private val informers = SharedFlows<WatchKey, Phase<ReadRow>>(scope)
    private val tables = SharedFlows<TableKey, ListState>(scope)
    private val objects = SharedFlows<ObjectRef, ObjectState>(scope)

    override fun watchTable(type: ResourceType, scope: NamespaceScope, selectors: Selectors, keep: Set<ObjectPath>): Flow<ListState> =
        WatchKey(type, scope, selectors).let { watch ->
            tables.get(TableKey(watch, keep), stale = Tables::isStale) {
                Tables.states(informers.get(watch, stale = Phases::isStale) { tablePhases(watch) }, type, keep)
            }
        }

    /** The user's refresh of the lists that cannot be watched ([Polls]); a watched list does not listen. */
    private val refreshes = MutableSharedFlow<WatchKey>(extraBufferCapacity = REFRESH_BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    override fun refresh(type: ResourceType, scope: NamespaceScope, selectors: Selectors) {
        refreshes.tryEmit(WatchKey(type, scope, selectors))
    }

    /** The rows the session's lists hold right now, newest state of each list; no request. For the search. */
    internal fun cachedRows(): List<ResourceRow> = tables.latest().flatMap { state ->
        when (state) {
            is ListState.Ready -> state.table.rows
            is ListState.Syncing -> state.previous?.rows.orEmpty()
            is ListState.Unreachable -> state.stale?.rows.orEmpty()
            is ListState.Forbidden, is ListState.Failed -> emptyList()
        }
    }

    private fun tablePhases(key: WatchKey): Flow<Phase<ReadRow>> = flow {
        val (type, scope, selectors) = key
        val subject = RequestSubject("list", type.group, type.plural, (scope as? NamespaceScope.Named)?.name)
        val phases: Flow<Phase<TableRow>> = try {
            val client = holder.get()
            val target = collection(type, scope)
            // A Secret's row holds none of its values (decision 0001); every other kind carries its object for health.
            val source = if (type.groupKind == GroupKind.SECRET) SecretTableSource(client, target) else TableSource(client, target)
            val options = informerOptions.selecting(labelSelector = selectors.labels, fieldSelector = selectors.fields)
            live(type, source, TableRowIdentity, options, subject, refreshes.filter { it == key }.map { })
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Phases.failed(KubeFailures.of(error, subject, auth))
        }
        emitAll(phases.stamped(clock, timeSource))
    }

    /**
     * The phases of [type]'s collection as discovery says the server serves it: watched when it offers `watch`, listed
     * at an interval when it offers only `list` ([Polls]), and not asked at all when it does not offer `list`. A watch
     * the server refuses with 405 although discovery offered it falls back to the interval, with the rows it had.
     */
    private fun <T> live(
        type: ResourceType,
        source: InformerSource<T>,
        identity: ItemIdentity<T>,
        options: InformerOptions,
        subject: RequestSubject,
        refreshes: Flow<Unit>,
    ): Flow<Phase<T>> {
        fun polled(previous: InformerSnapshot<T>?) = Polls.phases(
            list = source::list,
            options = ListOptions(labelSelector = options.labelSelector, fieldSelector = options.fieldSelector, limit = options.pageLimit),
            refreshes = refreshes,
            clock = clock,
            subject = subject,
            auth = auth,
            kind = type.kind,
            previous = previous,
        )
        return when {
            !type.canList -> Phases.failed(KubeFailure.NotAllowed(LIST, type.kind))
            !type.canWatch -> polled(null)
            else -> flow {
                // The rows the informer held when the watch was refused. Ending its flow there ends its own listing too.
                var refused: InformerSnapshot<T>? = null
                emitAll(
                    Phases.of(Informer(source, identity, options).snapshots, clock, subject, auth, options, type.kind)
                        .transformWhile { phase ->
                            refused = (phase as? Phase.Ready)?.takeIf { it.polledEvery != null }?.snapshot
                            if (refused == null) emit(phase)
                            refused == null
                        },
                )
                refused?.let { emitAll(polled(it)) }
            }
        }
    }

    override fun observe(ref: ObjectRef): Flow<ObjectState> = objects.get(ref, stale = ::isStale) { objectStates(ref) }

    /** [Phases.isStale] for an object's states. */
    private fun isStale(state: ObjectState): Boolean =
        state is ObjectState.Failed || (state is ObjectState.Unreachable && state.stale == null)

    private fun objectStates(ref: ObjectRef): Flow<ObjectState> = flow {
        // Collected by a screen, whose Retry must reach the server: not [DiscoveryPort.current], which may answer with a
        // failure of a moment ago.
        val discovered = discovery.catalog().first { it !is DiscoveryState.Loading }
        val type = when (val resolved = find(discovered, ref.kind)) {
            is Outcome.Failure -> {
                emit(ObjectState.Failed(resolved.failure))
                awaitCancellation()
            }
            is Outcome.Success -> resolved.value
        }
        val subject = RequestSubject("list", type.group, type.plural, ref.namespace, ref = ref)
        val states = try {
            val client = holder.get()
            val target = collection(type, ref.namespace?.let(NamespaceScope::Named) ?: NamespaceScope.ClusterWide)
            val options = informerOptions.selecting(fieldSelector = "metadata.name=${ref.name}")
            // A detail has no refresh of its own: a kind that cannot be watched is listed at the interval, and its Retry
            // after a failure collects the object again, which lists anew ([SharedFlows.get]).
            if (type.groupKind == GroupKind.SECRET) {
                live(type, SecretDetailSource(client, target), ObjectDetailIdentity, options, subject, emptyFlow())
                    .objectStates { items -> items.firstOrNull { it.ref.name == ref.name } }
            } else {
                live(type, ObjectSource(client, target), KubeObjectIdentity, options, subject, emptyFlow())
                    .objectStates { items -> items.firstOrNull { it.name == ref.name }?.let { Objects.detail(type.groupKind, it) } }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Phases.failed<KubeObject>(KubeFailures.of(error, subject, auth)).objectStates { null }
        }
        emitAll(states)
    }

    /** The states of one object, which [detailOf] finds among the items of its collection. */
    private fun <T> Flow<Phase<T>>.objectStates(detailOf: (List<T>) -> ObjectDetail?): Flow<ObjectState> = flow {
        var lastKnown: ObjectDetail? = null
        collect { phase ->
            emit(
                when (phase) {
                    is Phase.Syncing -> ObjectState.Loading
                    is Phase.Ready -> when (val detail = detailOf(phase.snapshot.items)) {
                        null -> ObjectState.Deleted(lastKnown)
                        else -> ObjectState.Ready(detail).also { lastKnown = detail }
                    }
                    is Phase.Unreachable -> {
                        val stale = phase.stale?.let { detailOf(it.items) } ?: lastKnown
                        ObjectState.Unreachable(stale, phase.since, phase.cause)
                    }
                    is Phase.Forbidden -> ObjectState.Forbidden(phase.failure)
                    is Phase.Failed -> ObjectState.Failed(phase.failure)
                },
            )
        }
    }

    override suspend fun yaml(ref: ObjectRef, masking: MaskingPolicy): Outcome<String> = resolve(ref.kind).flatMap { type ->
        val subject = RequestSubject("get", type.group, type.plural, ref.namespace, ref.name, ref = ref)
        outcomeOf(subject, auth) {
            val obj = holder.get().get(resourceRef(type).obj(ref.name, ref.namespace.takeIf { type.namespaced }))
            // The domain's policy plus the kind's own: a caller that forgets the Secret rules cannot leak a value.
            val kindPolicy = SecretMasking.policyFor(ref.kind)
            val policy = MaskingPolicy(
                maskedFields = masking.maskedFields + kindPolicy.maskedFields,
                maskedAnnotations = masking.maskedAnnotations + kindPolicy.maskedAnnotations,
                maskEveryAnnotation = masking.maskEveryAnnotation || kindPolicy.maskEveryAnnotation,
                dropManagedFields = true,
            )
            val masked: FieldNode.Fields = SecretMasking.mask(Objects.fields(obj.raw), policy)
            KubeYaml.encode(Objects.json(masked))
        }
    }

    override suspend fun scaleSelector(ref: ObjectRef): Outcome<String?> = resolve(ref.kind).flatMap { type ->
        if (!type.hasScale) return@flatMap Outcome.Success(null)
        val subject = RequestSubject("get", type.group, type.plural, ref.namespace, ref.name, subresource = "scale", ref = ref)
        outcomeOf(subject, auth) {
            val target = resourceRef(type).obj(ref.name, ref.namespace.takeIf { type.namespaced }).subresource("scale")
            val scale = holder.get().get(target)
            scale.string("status", "selector")?.takeIf { it.isNotEmpty() }
        }
    }

    override suspend fun rolloutHistory(deployment: ObjectRef): Outcome<List<RolloutRevision>> {
        val namespace = deployment.namespace ?: return Outcome.Failure(KubeFailure.UnknownKind(deployment.kind.toString()))
        return resolve(GroupKind.DEPLOYMENT).flatMap { deployments ->
            resolve(GroupKind.REPLICA_SET).flatMap { replicaSets ->
                val read = RequestSubject("get", deployments.group, deployments.plural, namespace, deployment.name, ref = deployment)
                outcomeOf(read, auth) { holder.get().get(resourceRef(deployments).obj(deployment.name, namespace)) }.flatMap { owner ->
                    // The Deployment's own selector narrows the list as kubectl's does; the controller uid decides.
                    val selector = owner.stringMap("spec", "selector", "matchLabels").entries.joinToString(",") { "${it.key}=${it.value}" }
                    val list = RequestSubject("list", replicaSets.group, replicaSets.plural, namespace)
                    outcomeOf(list, auth) {
                        val options = ListOptions(labelSelector = selector.ifEmpty { null })
                        holder.get().listAll(resourceRef(replicaSets).inNamespace(namespace), options).items
                    }.map { Rollouts.history(owner, it) }
                }
            }
        }
    }

    private val lookupReads = LookupReads(holder, auth, clock)

    override suspend fun lookup(targets: List<ObjectRef>): Map<ObjectRef, LookupAnswer> {
        val answers = LinkedHashMap<ObjectRef, LookupAnswer>()
        val types = HashMap<GroupKind, Outcome<ResourceType>>()
        // Each target in the scope its kind has on this cluster: a cluster-scoped kind is read without the namespace.
        val scoped = LinkedHashMap<ObjectRef, ObjectRef>()
        for (target in targets.distinct()) {
            when (val resolved = types.getOrPut(target.kind) { resolve(target.kind) }) {
                // A kind the cluster does not serve has no such object.
                is Outcome.Failure -> answers[target] =
                    if (resolved.failure is KubeFailure.UnknownKind) LookupAnswer.NotFound else LookupAnswer.Failed(resolved.failure)
                is Outcome.Success -> when {
                    !resolved.value.namespaced -> scoped[target] = target.copy(namespace = null)
                    target.namespace == null -> answers[target] = LookupAnswer.Unreadable
                    else -> scoped[target] = target
                }
            }
        }
        val lookups = Lookups.plan(scoped.values.toList())
        val read = LinkedHashMap<ObjectRef, LookupAnswer>()
        lookups.unnamed.forEach { read[it] = LookupAnswer.Unreadable }
        lookups.over.forEach { read[it] = LookupAnswer.NotLooked(NotLookedUp.READS) }
        for ((at, refs) in lookups.reads) {
            val type = (types.getValue(at.kind) as Outcome.Success).value
            read += lookupReads.read(type, at.namespace, refs)
        }
        scoped.forEach { (target, inScope) -> answers[target] = read.getValue(inScope) }
        return targets.distinct().associateWith { answers.getValue(it) }
    }

    private suspend fun resolve(kind: GroupKind): Outcome<ResourceType> = find(discovery.current(), kind)

    private fun find(discovered: DiscoveryState, kind: GroupKind): Outcome<ResourceType> = when (discovered) {
        is DiscoveryState.Ready -> discovered.catalog.find(kind)?.let { Outcome.Success(it) }
            ?: Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
        is DiscoveryState.Failed -> Outcome.Failure(discovered.failure)
        DiscoveryState.Loading -> Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
    }

    companion object {
        private const val LIST = "list"
        private const val REFRESH_BUFFER = 8

        fun resourceRef(type: ResourceType): ResourceRef =
            ResourceRef(GroupVersionResource(type.group, type.gvk.version, type.plural), type.namespaced)

        fun collection(type: ResourceType, scope: NamespaceScope): CollectionRef {
            val resource = resourceRef(type)
            return when {
                !type.namespaced -> resource.clusterWide()
                scope is NamespaceScope.Named -> resource.inNamespace(scope.name)
                else -> resource.allNamespaces()
            }
        }
    }
}
