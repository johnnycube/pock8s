package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.FieldDescription
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldStep
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.MaskingPolicy
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import io.github.johnnycube.pock8s.domain.model.SchemaUnavailable
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.SessionRevisions
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ConnectionPool
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.port.EventPort
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.port.ResourcePort
import io.github.johnnycube.pock8s.domain.port.SchemaPort
import io.github.johnnycube.pock8s.domain.rbac.AccessCache
import io.github.johnnycube.pock8s.domain.rbac.AccessIdentity
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessReviewPort
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.TimeSource

class FakeDiscoveryPort(initial: DiscoveryState = DiscoveryState.Loading) : DiscoveryPort {
    val state: MutableStateFlow<DiscoveryState> = MutableStateFlow(initial)
    var refreshCount: Int = 0
        private set

    fun ready(catalog: KindCatalog) {
        state.value = DiscoveryState.Ready(catalog)
    }

    override fun catalog(): Flow<DiscoveryState> = state

    override suspend fun refresh() {
        refreshCount++
    }
}

/**
 * Scriptable resource port: every distinct (kind, scope, selectors) watch and every observed ref is a
 * [MutableStateFlow] the test sets. Requests are recorded when a flow is collected.
 */
class FakeResourcePort : ResourcePort {
    data class TableKey(val kind: GroupKind, val scope: NamespaceScope, val selectors: Selectors)

    private val tables = mutableMapOf<TableKey, MutableStateFlow<ListState>>()
    private val objects = mutableMapOf<ObjectRef, MutableStateFlow<ObjectState>>()
    val watchRequests: MutableList<TableKey> = mutableListOf()

    /** What each watch asked to keep, in the order of [watchRequests]. */
    val watchKeeps: MutableList<Set<ObjectPath>> = mutableListOf()
    val observeRequests: MutableList<ObjectRef> = mutableListOf()
    val yamls: MutableMap<ObjectRef, Outcome<String>> = mutableMapOf()
    val yamlMasking: MutableList<MaskingPolicy> = mutableListOf()
    val scaleSelectors: MutableMap<ObjectRef, Outcome<String?>> = mutableMapOf()

    fun table(kind: GroupKind, scope: NamespaceScope, selectors: Selectors = Selectors.None): MutableStateFlow<ListState> =
        tables.getOrPut(TableKey(kind, scope, selectors)) { MutableStateFlow(ListState.Syncing()) }

    fun obj(ref: ObjectRef): MutableStateFlow<ObjectState> = objects.getOrPut(ref) { MutableStateFlow(ObjectState.Loading) }

    override fun watchTable(
        type: ResourceType,
        scope: NamespaceScope,
        selectors: Selectors,
        keep: Set<ObjectPath>,
    ): Flow<ListState> = flow {
        watchRequests += TableKey(type.groupKind, scope, selectors)
        watchKeeps += keep
        emitAll(table(type.groupKind, scope, selectors))
    }

    /** Every [refresh], in order. */
    val refreshRequests: MutableList<TableKey> = mutableListOf()

    /** How many watches had been collected when each [refresh] came, in the order of [refreshRequests]. */
    val refreshAfterWatches: MutableList<Int> = mutableListOf()

    override fun refresh(type: ResourceType, scope: NamespaceScope, selectors: Selectors) {
        refreshRequests += TableKey(type.groupKind, scope, selectors)
        refreshAfterWatches += watchRequests.size
    }

    override fun observe(ref: ObjectRef): Flow<ObjectState> = flow {
        observeRequests += ref
        emitAll(obj(ref))
    }

    override suspend fun yaml(ref: ObjectRef, masking: MaskingPolicy): Outcome<String> {
        yamlMasking += masking
        return yamls[ref] ?: Outcome.Failure(KubeFailure.NotFound(ref))
    }

    override suspend fun scaleSelector(ref: ObjectRef): Outcome<String?> = scaleSelectors[ref] ?: Outcome.Success(null)

    /** The history each Deployment answers with; a Deployment without an entry has none. */
    val histories: MutableMap<ObjectRef, Outcome<List<RolloutRevision>>> = mutableMapOf()

    override suspend fun rolloutHistory(deployment: ObjectRef): Outcome<List<RolloutRevision>> =
        histories[deployment] ?: Outcome.Success(emptyList())

    /** What each target answers; any other is [LookupAnswer.NotFound]. */
    val lookupAnswers: MutableMap<ObjectRef, LookupAnswer> = mutableMapOf()

    /** The targets of every lookup, in order. */
    val lookups: MutableList<List<ObjectRef>> = mutableListOf()

    /** Held until completed when set, so a test sees the targets resolving. */
    var lookupGate: CompletableDeferred<Unit>? = null

    override suspend fun lookup(targets: List<ObjectRef>): Map<ObjectRef, LookupAnswer> {
        lookups += targets
        lookupGate?.await()
        return targets.associateWith { lookupAnswers[it] ?: LookupAnswer.NotFound }
    }
}

class FakeEventPort : EventPort {
    private val streams = mutableMapOf<Pair<NamespaceScope, ObjectRef?>, MutableStateFlow<EventsState>>()

    fun stream(scope: NamespaceScope, involved: ObjectRef? = null): MutableStateFlow<EventsState> =
        streams.getOrPut(scope to involved) { MutableStateFlow(EventsState.Syncing) }

    override fun watch(scope: NamespaceScope, involved: ObjectRef?): Flow<EventsState> = stream(scope, involved)
}

class FakeAccessReviewPort : AccessReviewPort {
    /** Missing namespace means the review fails, which callers must treat as unknown. */
    val rules: MutableMap<String, AccessRules> = mutableMapOf()
    val answers: MutableMap<AccessQuery, Boolean> = mutableMapOf()
    var identity: AccessIdentity = AccessIdentity("fake-identity")
    var subject: AccessSubject? = null

    /** Answers the precise reviews that [answers] does not script; null lets them fail. */
    var decide: ((namespace: String?, query: AccessQuery) -> Boolean)? = null

    /** Thrown by the next rules reviews, for example a `KubeFailureException`. */
    var failure: Exception? = null

    /** While set, rules reviews wait for it: a slow server, to see what a screen shows meanwhile. */
    var gate: CompletableDeferred<Unit>? = null
    var rulesCalls: Int = 0
        private set
    val preciseCalls: MutableList<Pair<String?, AccessQuery>> = mutableListOf()

    override suspend fun identity(): AccessIdentity = identity

    override suspend fun subject(): AccessSubject? = subject

    override suspend fun rules(namespace: String): AccessRules {
        rulesCalls++
        gate?.await()
        failure?.let { throw it }
        return rules[namespace] ?: throw IllegalStateException("rules review failed for $namespace")
    }

    override suspend fun canI(namespace: String?, query: AccessQuery): Boolean {
        preciseCalls += namespace to query
        return answers[query] ?: decide?.invoke(namespace, query) ?: throw IllegalStateException("access review failed for $query")
    }
}

/**
 * Answers from descriptions put into [fields], keyed by kind and path as text (`spec.containers[].image`); a path that
 * ends in `*` describes every entry of a map (`metadata.labels.*`). A kind with any description has a schema: a path
 * without one is "not in the schema", below the nearest parent that leads to a described field. A kind with none is
 * not published. [unavailable] and [failure] answer every question, as a cluster without schemas or without a
 * connection does.
 */
class FakeSchemaPort : SchemaPort {
    val fields: MutableMap<Pair<GroupKind, String>, FieldDescription> = mutableMapOf()
    var unavailable: SchemaUnavailable? = null
    var failure: KubeFailure? = null

    /** While set, questions wait for it: a slow download, to see what a screen shows meanwhile. */
    var gate: CompletableDeferred<Unit>? = null
    val asked: MutableList<Pair<GroupKind, FieldPath>> = mutableListOf()

    /** Adds [descriptions], each under its own kind and path. */
    fun describe(vararg descriptions: FieldDescription) {
        descriptions.forEach { fields[it.gvk.groupKind to it.path.text] = it }
    }

    override suspend fun field(kind: GroupKind, path: FieldPath): Outcome<FieldLookup> {
        asked += kind to path
        gate?.await()
        failure?.let { return Outcome.Failure(it) }
        unavailable?.let { return Outcome.Success(FieldLookup.Unavailable(it)) }
        described(kind, path)?.let { return Outcome.Success(FieldLookup.Described(it.copy(path = path))) }
        val gvk = fields.entries.firstOrNull { it.key.first == kind }?.value?.gvk
            ?: return Outcome.Success(FieldLookup.Unavailable(SchemaUnavailable.NotPublished(GroupVersionKind(kind, "v1"))))
        val known = fields.keys.filter { it.first == kind }.map { it.second }

        // A parent of a described field is in the schema too, described or not.
        fun leads(parent: FieldPath) = parent.isEmpty || described(kind, parent) != null ||
            known.any { it.startsWith(parent.text + ".") || it.startsWith(parent.text + "[") }
        val nearest = path.steps.indices.reversed().map { path.take(it) }.firstOrNull(::leads) ?: FieldPath()
        return Outcome.Success(FieldLookup.NotInSchema(gvk, nearest, described(kind, nearest)?.preservesUnknownFields ?: false))
    }

    private fun described(kind: GroupKind, path: FieldPath): FieldDescription? {
        fields[kind to path.text]?.let { return it }
        if (path.steps.lastOrNull() !is FieldStep.Key) return null
        return fields[kind to (path.take(path.steps.size - 1) + FieldStep.Key("*")).text]
    }
}

class FakeClusterSession(
    override val clusterId: ClusterId,
    /** Pass the test's clock to see the cache expire. */
    timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : ManagedClusterSession {
    override val discovery: FakeDiscoveryPort = FakeDiscoveryPort()
    override val resources: FakeResourcePort = FakeResourcePort()
    override val events: FakeEventPort = FakeEventPort()
    override val access: FakeAccessReviewPort = FakeAccessReviewPort()
    override val accessCache: AccessCache = AccessCache(access, timeSource)
    override val schema: FakeSchemaPort = FakeSchemaPort()
    override val logs: FakeLogPort = FakeLogPort()
    override val summary: FakeSummaryPort = FakeSummaryPort()
    override val names: FakeNameIndexPort = FakeNameIndexPort()
    override val edits: FakeEditPort = FakeEditPort()
    override val manifests: FakeManifestPort = FakeManifestPort()
    override val secretValues: FakeSecretValuePort = FakeSecretValuePort(clusterId)
    override val helm: FakeHelmStoragePort = FakeHelmStoragePort()
    override val metrics: FakeMetricsPort = FakeMetricsPort()
    override val prometheus: FakePrometheusPort = FakePrometheusPort()
    override val writes: FakeWritePort = FakeWritePort()
    override val exec: FakeExecPort = FakeExecPort()
    override val portForward: FakePortForwardPort = FakePortForwardPort()

    var closed: Boolean = false
        private set

    override fun close() {
        closed = true
    }
}

/** Creates a [FakeClusterSession] per session; [onCreate] scripts each new one, as a reopened session starts empty. */
class FakeClusterSessionFactory(private val onCreate: (FakeClusterSession) -> Unit = {}) : ClusterSessionFactory {
    val created: MutableList<FakeClusterSession> = mutableListOf()
    val configs: MutableList<ClusterConfig> = mutableListOf()

    override suspend fun create(config: ClusterConfig): ManagedClusterSession {
        configs += config
        return FakeClusterSession(config.id).also(onCreate).also { created += it }
    }
}

/** Counts [closeAll]; [onCloseAll] lets a test see what had happened before, such as the order of a lock's steps. */
class FakeConnectionPool(private val onCloseAll: () -> Unit = {}) : ConnectionPool {
    var closeAllCount = 0
        private set

    override suspend fun closeAll() {
        onCloseAll()
        closeAllCount++
    }
}

/**
 * Sessions for use case tests. [session] gives the fake session of a cluster to script before or after it is opened;
 * [failures] makes [open] fail for a cluster. Opening touches recency, and renewals, lock ([disposeAll]) and unlock
 * ([resume]) move [revisions] and refuse opening in between like the real implementation, under one mutex like it, so
 * an observer that opens again on a revision waits until the renewal closed the old session. A closed session is
 * forgotten: script the new one with [session] after it was closed.
 */
class FakeClusterSessions(
    /** Pass the test's clock to see the permission caches of the sessions expire. */
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : ClusterSessions {
    private val mutex = Mutex()
    private val sessions = mutableMapOf<ClusterId, FakeClusterSession>()
    private val mutableLive = MutableStateFlow<List<ClusterSession>>(emptyList())
    private val mutableCurrent = MutableStateFlow<ClusterSession?>(null)
    private val mutableRevisions = MutableStateFlow(SessionRevisions())
    override val live: StateFlow<List<ClusterSession>> = mutableLive.asStateFlow()
    override val current: StateFlow<ClusterSession?> = mutableCurrent.asStateFlow()
    override val revisions: StateFlow<SessionRevisions> = mutableRevisions.asStateFlow()

    val failures: MutableMap<ClusterId, KubeFailure> = mutableMapOf()
    val opened: MutableList<ClusterId> = mutableListOf()
    val glanced: MutableList<ClusterId> = mutableListOf()

    val disposed: MutableList<ClusterId> = mutableListOf()
    val renewed: MutableList<ClusterId> = mutableListOf()
    var disposeAllCount: Int = 0
        private set
    var resumeCount: Int = 0
        private set

    /** Between [disposeAll] and [resume]. */
    var suspended: Boolean = false
        private set

    /**
     * Scripts each new session as it is made, the one a renewal opens included: a screen that opens it again at the
     * renewal finds it answering before the test could script it.
     */
    var scriptNew: (FakeClusterSession) -> Unit = {}

    fun session(id: ClusterId): FakeClusterSession = sessions.getOrPut(id) { FakeClusterSession(id, timeSource).also(scriptNew) }

    override suspend fun open(id: ClusterId): Outcome<ClusterSession> = mutex.withLock {
        opened += id
        if (suspended) return@withLock Outcome.Failure(KubeFailure.VaultLocked)
        failures[id]?.let { return@withLock Outcome.Failure(it) }
        val session = session(id)
        mutableLive.value = listOf(session) + mutableLive.value.filter { it.clusterId != id }
        mutableCurrent.value = session
        Outcome.Success(session)
    }

    /**
     * The scripted session of [id], whether it is live or not, and without making it live: [glanced] records the
     * read, [opened] and [live] stay as they are. Fails like [open].
     */
    override suspend fun <T> glance(id: ClusterId, block: suspend (ClusterSession) -> T): Outcome<T> {
        glanced += id
        if (suspended) return Outcome.Failure(KubeFailure.VaultLocked)
        failures[id]?.let { return Outcome.Failure(it) }
        return Outcome.Success(block(session(id)))
    }

    override suspend fun dispose(id: ClusterId) = mutex.withLock {
        disposed += id
        close(listOf(id))
    }

    override suspend fun renew(ids: Collection<ClusterId>, resolved: Boolean) = mutex.withLock {
        renewed += ids
        mutableRevisions.value = mutableRevisions.value.renewed(ids, resolved)
        close(ids)
    }

    override suspend fun disposeAll() = mutex.withLock {
        disposeAllCount++
        suspended = true
        mutableRevisions.value = mutableRevisions.value.renewedAll()
        close(sessions.keys.toList())
    }

    override suspend fun resume() = mutex.withLock {
        resumeCount++
        suspended = false
        mutableRevisions.value = mutableRevisions.value.renewedAll()
    }

    private fun close(ids: Collection<ClusterId>) {
        ids.forEach { sessions.remove(it)?.close() }
        mutableLive.value = mutableLive.value.filter { it.clusterId !in ids }
        if (mutableCurrent.value?.clusterId in ids) mutableCurrent.value = mutableLive.value.firstOrNull()
    }
}
