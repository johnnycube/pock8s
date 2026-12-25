package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigPreview
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ProbeResult
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ConnectionProbe
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.IdGenerator
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.port.KubeconfigReader
import io.github.johnnycube.pock8s.domain.port.LoginBrowser
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import io.github.johnnycube.pock8s.domain.port.TokenRefreshes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration

class FakeClusterRepository(initial: List<ClusterConfig> = emptyList()) : ClusterRepository {
    val clusters: MutableStateFlow<Map<ClusterId, ClusterConfig>> = MutableStateFlow(initial.associateBy { it.id })
    val removed: MutableList<ClusterId> = mutableListOf()
    var failSave: KubeFailure? = null

    override fun observeAll(): Flow<List<ClusterConfig>> =
        clusters.map { all -> all.values.sortedWith(compareByDescending<ClusterConfig> { it.pinned }.thenBy { it.name }) }

    override suspend fun find(id: ClusterId): ClusterConfig? = clusters.value[id]

    override suspend fun save(config: ClusterConfig) {
        failSave?.let { throw IllegalStateException("save failed: $it") }
        clusters.update { it + (config.id to config) }
    }

    override suspend fun remove(id: ClusterId) {
        removed += id
        damaged -= id
        clusters.update { it - id }
    }

    /**
     * Identities that rows name in their column although they read as another login, as a damaged row does: counted by
     * [namedIdentities] and [clustersNaming], gone with the row.
     */
    val damaged: MutableMap<ClusterId, IdentityId> = mutableMapOf()

    override suspend fun namedIdentities(): Set<IdentityId> =
        clusters.value.values.mapNotNull { (it.auth as? AuthRef.Oidc)?.identity }.toSet() + damaged.values

    override suspend fun clustersNaming(identity: IdentityId): Set<ClusterId> =
        clusters.value.values.filter { (it.auth as? AuthRef.Oidc)?.identity == identity }.map { it.id }.toSet() +
            damaged.filterValues { it == identity }.keys

    operator fun get(id: ClusterId): ClusterConfig? = clusters.value[id]
}

class FakeIdentityRepository(initial: List<OidcIdentity> = emptyList()) : IdentityRepository {
    val identities: MutableStateFlow<Map<IdentityId, OidcIdentity>> = MutableStateFlow(initial.associateBy { it.id })

    override fun observeAll(): Flow<List<OidcIdentity>> = identities.map { it.values.toList() }

    override suspend fun find(id: IdentityId): OidcIdentity? = identities.value[id]

    override suspend fun save(identity: OidcIdentity) = identities.update { it + (identity.id to identity) }

    override suspend fun remove(id: IdentityId) = identities.update { it - id }

    operator fun get(id: IdentityId): OidcIdentity? = identities.value[id]
}

class FakeIdentityConsentStore : IdentityConsentStore {
    val bindings: MutableMap<IdentityId, MutableSet<ServerBinding>> = mutableMapOf()

    override suspend fun allowed(identity: IdentityId): Set<ServerBinding> = bindings[identity].orEmpty().toSet()

    override suspend fun allow(identity: IdentityId, binding: ServerBinding) {
        val set = bindings.getOrPut(identity) { mutableSetOf() }
        set.removeAll { it.origin == binding.origin }
        set += binding
    }

    override suspend fun revoke(identity: IdentityId, origin: ServerOrigin) {
        bindings[identity]?.removeAll { it.origin == origin }
    }

    override suspend fun removeAll(identity: IdentityId) {
        bindings.remove(identity)
    }

    fun origins(identity: IdentityId): Set<ServerOrigin> = bindings[identity].orEmpty().map { it.origin }.toSet()
}

class FakeNavigationStateStore : NavigationStateStore {
    val selection: MutableStateFlow<ClusterSelection> = MutableStateFlow(ClusterSelection())
    private val states = mutableMapOf<ClusterId, MutableStateFlow<ClusterNavState>>()
    private val recentLists = mutableMapOf<Pair<ClusterId, HistoryType>, MutableStateFlow<List<String>>>()
    private val favouriteLists = mutableMapOf<Pair<ClusterId, HistoryType>, MutableStateFlow<List<String>>>()
    private val prefs = mutableMapOf<Pair<ClusterId, GroupKind>, MutableStateFlow<ListPrefs>>()

    override fun selection(): Flow<ClusterSelection> = selection

    override suspend fun saveSelection(selection: ClusterSelection) {
        this.selection.value = selection
    }

    fun state(cluster: ClusterId): MutableStateFlow<ClusterNavState> = states.getOrPut(cluster) { MutableStateFlow(ClusterNavState()) }

    override fun clusterState(cluster: ClusterId): Flow<ClusterNavState> = state(cluster)

    override suspend fun saveClusterState(cluster: ClusterId, state: ClusterNavState) {
        state(cluster).value = state
    }

    fun recentList(cluster: ClusterId, type: HistoryType): MutableStateFlow<List<String>> =
        recentLists.getOrPut(cluster to type) { MutableStateFlow(emptyList()) }

    override fun recents(cluster: ClusterId, type: HistoryType): Flow<List<String>> = recentList(cluster, type)

    override suspend fun touchRecent(cluster: ClusterId, type: HistoryType, value: String) {
        recentList(cluster, type).update { listOf(value) + (it - value) }
    }

    fun favouriteList(cluster: ClusterId, type: HistoryType): MutableStateFlow<List<String>> =
        favouriteLists.getOrPut(cluster to type) { MutableStateFlow(emptyList()) }

    override fun favourites(cluster: ClusterId, type: HistoryType): Flow<List<String>> = favouriteList(cluster, type)

    override suspend fun setFavourite(cluster: ClusterId, type: HistoryType, value: String, favourite: Boolean) {
        favouriteList(cluster, type).update { if (favourite) (it - value) + value else it - value }
    }

    fun prefsOf(cluster: ClusterId, kind: GroupKind): MutableStateFlow<ListPrefs> =
        prefs.getOrPut(cluster to kind) { MutableStateFlow(ListPrefs()) }

    override fun listPrefs(cluster: ClusterId, kind: GroupKind): Flow<ListPrefs> = prefsOf(cluster, kind)

    override suspend fun saveListPrefs(cluster: ClusterId, kind: GroupKind, prefs: ListPrefs) {
        prefsOf(cluster, kind).value = prefs
    }
}

class FakeCredentialVault(unlocked: Boolean = true) : CredentialVault {
    private val mutableState = MutableStateFlow<VaultState>(if (unlocked) VaultState.Unlocked else VaultState.Locked)
    override val state: StateFlow<VaultState> = mutableState.asStateFlow()

    val entries: MutableMap<VaultRef, VaultSecret> = mutableMapOf()
    val deleted: MutableList<VaultRef> = mutableListOf()
    var unlockResult: Outcome<Unit> = Outcome.Success(Unit)
    var lockCount: Int = 0
        private set

    /** Refs whose put fails, to test cleanup after a partial import. */
    val failingPuts: MutableSet<VaultRef> = mutableSetOf()

    override suspend fun unlock(): Outcome<Unit> {
        if (unlockResult is Outcome.Success) mutableState.value = VaultState.Unlocked
        return unlockResult
    }

    override suspend fun lock() {
        lockCount++
        mutableState.value = VaultState.Locked
    }

    override suspend fun put(ref: VaultRef, secret: VaultSecret): Outcome<Unit> {
        if (mutableState.value == VaultState.Locked) return Outcome.Failure(KubeFailure.VaultLocked)
        if (ref in failingPuts) return Outcome.Failure(KubeFailure.Unexpected("put failed"))
        entries[ref] = secret
        return Outcome.Success(Unit)
    }

    override suspend fun get(ref: VaultRef): Outcome<VaultSecret> {
        if (mutableState.value == VaultState.Locked) return Outcome.Failure(KubeFailure.VaultLocked)
        return entries[ref]?.let { Outcome.Success(it) } ?: Outcome.Failure(KubeFailure.NotFound(null))
    }

    override suspend fun holds(ref: VaultRef): Outcome<Boolean> =
        if (mutableState.value == VaultState.Locked) Outcome.Failure(KubeFailure.VaultLocked) else Outcome.Success(ref in entries)

    override suspend fun delete(ref: VaultRef) {
        deleted += ref
        entries.remove(ref)
    }

    override suspend fun refs(): Set<VaultRef> = entries.keys.toSet()

    var resetCount: Int = 0
        private set

    /** Makes [reset] throw, as a Keystore that refuses to delete would. */
    var failingReset: Boolean = false

    override suspend fun reset() {
        if (failingReset) throw IllegalStateException("the keystore refused")
        resetCount++
        entries.clear()
        mutableState.value = VaultState.Locked
    }
}

class FakeKubeconfigReader(var result: Outcome<KubeconfigPreview> = Outcome.Failure(KubeFailure.InvalidKubeconfig("not scripted"))) :
    KubeconfigReader {
    val reads: MutableList<KubeconfigSource> = mutableListOf()

    /** Runs while the read is under way, before its answer: a test locks the vault here. */
    var whileReading: suspend () -> Unit = {}

    override suspend fun read(source: KubeconfigSource): Outcome<KubeconfigPreview> {
        reads += source
        whileReading()
        return result
    }
}

class FakeConnectionProbe(var default: Outcome<ProbeResult> = Outcome.Failure(KubeFailure.Unreachable("not scripted"))) : ConnectionProbe {
    val results: MutableMap<ServerOrigin, Outcome<ProbeResult>> = mutableMapOf()
    val probes: MutableList<Endpoint> = mutableListOf()

    override suspend fun probe(endpoint: Endpoint): Outcome<ProbeResult> {
        probes += endpoint
        return results[endpoint.origin] ?: default
    }
}

class FakeOidcLogin : OidcLogin {
    private val sessions = mutableMapOf<IdentityId, MutableStateFlow<IdentitySession>>()
    var loginResult: Outcome<Unit> = Outcome.Success(Unit)
    val logins: MutableList<IdentityId> = mutableListOf()

    /** The redirect of each login in [logins], in the same order. */
    val redirects: MutableList<RedirectStyle> = mutableListOf()

    /** The time each login in [logins] was given. */
    val limits: MutableList<Duration> = mutableListOf()
    val logouts: MutableList<IdentityId> = mutableListOf()

    fun sessionOf(identity: IdentityId): MutableStateFlow<IdentitySession> =
        sessions.getOrPut(identity) { MutableStateFlow(IdentitySession.LoggedOut) }

    override fun session(identity: IdentityId): Flow<IdentitySession> = sessionOf(identity)

    override suspend fun login(identity: OidcIdentity, redirect: RedirectStyle, limit: Duration): Outcome<Unit> {
        logins += identity.id
        redirects += redirect
        limits += limit
        if (loginResult is Outcome.Success) sessionOf(identity.id).value = IdentitySession.Active(expiresAt = null)
        return loginResult
    }

    override suspend fun logout(identity: IdentityId): Outcome<Unit> {
        logouts += identity
        sessionOf(identity).value = IdentitySession.LoggedOut
        return Outcome.Success(Unit)
    }
}

/**
 * OIDC refreshes the test sends and lands by hand: [send] is a refresh that went to the provider, [land] its tokens
 * stored. While stopped nothing is sent, as in the gateway.
 */
class FakeTokenRefreshes : TokenRefreshes {
    private val inFlight = MutableStateFlow(0)
    var stopped: Boolean = false
        private set
    var stopCount: Int = 0
        private set
    var resumeCount: Int = 0
        private set

    /** Refreshes a cancelled [awaitInFlight] or [abandon] gave up on. */
    var abandoned: Int = 0
        private set

    /** Runs as the lock stops the refreshes, to see what it did before. */
    var onStop: () -> Unit = {}

    val inFlightCount: Int get() = inFlight.value

    /** A refresh goes to the provider. False while stopped, and then nothing went. */
    fun send(): Boolean {
        if (stopped) return false
        inFlight.update { it + 1 }
        return true
    }

    fun land() = inFlight.update { it - 1 }

    override fun stop() {
        onStop()
        stopped = true
        stopCount++
    }

    override suspend fun awaitInFlight() {
        try {
            inFlight.first { it == 0 }
        } catch (cancellation: CancellationException) {
            abandon()
            throw cancellation
        }
    }

    override fun abandon() {
        abandoned += inFlight.value
        inFlight.value = 0
    }

    override fun resume() {
        stopped = false
        resumeCount++
    }
}

/**
 * The browser of a login. It records the URLs it was asked to open; [result] decides whether the browser "opened". With [leavesApp] it behaves like Custom Tabs on a phone: opening the page takes the user out
 * of the app ([inApp] false) until the test calls [comeBack]; otherwise the user never leaves.
 */
class FakeLoginBrowser(var result: Outcome<Unit> = Outcome.Success(Unit), private val leavesApp: Boolean = false) : LoginBrowser {
    val opened: MutableList<String> = mutableListOf()
    private val mutableInApp = MutableStateFlow(true)
    val inApp: StateFlow<Boolean> = mutableInApp.asStateFlow()

    override suspend fun open(authorizationUrl: String): Outcome<Unit> {
        opened += authorizationUrl
        if (leavesApp && result is Outcome.Success) mutableInApp.value = false
        return result
    }

    override suspend fun awaitReturn() {
        inApp.first { it }
    }

    fun comeBack() {
        mutableInApp.value = true
    }
}

/** Records events; with [failure] set, every record throws it, as a database that cannot write would. */
class FakeSecurityLog : SecurityLog {
    val events: MutableList<SecurityEvent> = mutableListOf()
    var failure: Throwable? = null

    /** Runs while a line is written, after it is kept: a test locks the app there. */
    var duringRecord: (suspend () -> Unit)? = null

    override suspend fun record(event: SecurityEvent) {
        failure?.let { throw it }
        events += event
        duringRecord?.invoke()
    }
}

/** `prefix-1`, `prefix-2`, ... */
class SequentialIds(private val prefix: String = "id") : IdGenerator {
    private var next = 1

    override fun newId(): String = "$prefix-${next++}"
}
