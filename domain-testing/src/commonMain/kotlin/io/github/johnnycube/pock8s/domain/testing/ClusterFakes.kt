package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.FieldSchema
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.MaskingPolicy
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.SessionRevisions
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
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
    val observeRequests: MutableList<ObjectRef> = mutableListOf()
    val yamls: MutableMap<ObjectRef, Outcome<String>> = mutableMapOf()
    val yamlMasking: MutableList<MaskingPolicy> = mutableListOf()
    val scaleSelectors: MutableMap<ObjectRef, Outcome<String?>> = mutableMapOf()

    fun table(kind: GroupKind, scope: NamespaceScope, selectors: Selectors = Selectors.None): MutableStateFlow<ListState> =
        tables.getOrPut(TableKey(kind, scope, selectors)) { MutableStateFlow(ListState.Syncing()) }

    fun obj(ref: ObjectRef): MutableStateFlow<ObjectState> = objects.getOrPut(ref) { MutableStateFlow(ObjectState.Loading) }

    override fun watchTable(type: ResourceType, scope: NamespaceScope, selectors: Selectors): Flow<ListState> = flow {
        watchRequests += TableKey(type.groupKind, scope, selectors)
        emitAll(table(type.groupKind, scope, selectors))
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

class FakeSchemaPort : SchemaPort {
    val schemas: MutableMap<GroupVersionKind, Outcome<FieldSchema?>> = mutableMapOf()

    override suspend fun schema(gvk: GroupVersionKind): Outcome<FieldSchema?> = schemas[gvk] ?: Outcome.Success(null)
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
    val disposed: MutableList<ClusterId> = mutableListOf()
    val renewed: MutableList<ClusterId> = mutableListOf()
    var disposeAllCount: Int = 0
        private set
    var resumeCount: Int = 0
        private set

    /** Between [disposeAll] and [resume]. */
    var suspended: Boolean = false
        private set

    fun session(id: ClusterId): FakeClusterSession = sessions.getOrPut(id) { FakeClusterSession(id, timeSource) }

    override suspend fun open(id: ClusterId): Outcome<ClusterSession> = mutex.withLock {
        opened += id
        if (suspended) return@withLock Outcome.Failure(KubeFailure.VaultLocked)
        failures[id]?.let { return@withLock Outcome.Failure(it) }
        val session = session(id)
        mutableLive.value = listOf(session) + mutableLive.value.filter { it.clusterId != id }
        mutableCurrent.value = session
        Outcome.Success(session)
    }

    override suspend fun dispose(id: ClusterId) = mutex.withLock {
        disposed += id
        close(listOf(id))
    }

    override suspend fun renew(ids: Collection<ClusterId>) = mutex.withLock {
        renewed += ids
        mutableRevisions.value = mutableRevisions.value.renewed(ids)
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
