package io.github.johnnycube.pock8s.app

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * The ports the shell and the palette run on. The adapters (`data-db`, `data-kube`, `data-vault`) are built by other
 * tasks; until each lands, the build type decides what stands in: the debug build wires the hand-written fakes of
 * `domain-testing` with sample clusters (`src/debug`), the release build wires [NoAdapterEnvironment] (`src/release`).
 * Integration replaces both with the real adapters in [AppGraph] and deletes this seam.
 */
interface AppEnvironment {
    val clusters: ClusterRepository
    val navigation: NavigationStateStore
    val sessions: ClusterSessions
    val vault: CredentialVault
}

/**
 * What a release build runs on before the adapters exist: no clusters, choices kept in memory, no cluster sessions and
 * a vault that stores nothing. Home then shows its empty state, which is the truth for such a build.
 */
class NoAdapterEnvironment : AppEnvironment {
    override val clusters: ClusterRepository = MemoryClusterRepository()
    override val navigation: NavigationStateStore = MemoryNavigationStateStore()
    override val sessions: ClusterSessions = NoClusterSessions()
    override val vault: CredentialVault = NoVault()
}

private val notBuilt = KubeFailure.Unexpected("This build has no Kubernetes adapter yet")

private class MemoryClusterRepository : ClusterRepository {
    private val all = MutableStateFlow<Map<ClusterId, ClusterConfig>>(emptyMap())

    override fun observeAll(): Flow<List<ClusterConfig>> = all.map { it.values.sortedBy(ClusterConfig::name) }

    override suspend fun find(id: ClusterId): ClusterConfig? = all.value[id]

    override suspend fun save(config: ClusterConfig) = all.update { it + (config.id to config) }

    override suspend fun remove(id: ClusterId) = all.update { it - id }
}

private class MemoryNavigationStateStore : NavigationStateStore {
    private val selection = MutableStateFlow(ClusterSelection())
    private val states = mutableMapOf<ClusterId, MutableStateFlow<ClusterNavState>>()
    private val recents = mutableMapOf<Pair<ClusterId, HistoryType>, MutableStateFlow<List<String>>>()
    private val favourites = mutableMapOf<Pair<ClusterId, HistoryType>, MutableStateFlow<List<String>>>()
    private val prefs = mutableMapOf<Pair<ClusterId, GroupKind>, MutableStateFlow<ListPrefs>>()

    private fun state(cluster: ClusterId) = states.getOrPut(cluster) { MutableStateFlow(ClusterNavState()) }
    private fun recent(key: Pair<ClusterId, HistoryType>) = recents.getOrPut(key) { MutableStateFlow(emptyList()) }
    private fun favourite(key: Pair<ClusterId, HistoryType>) = favourites.getOrPut(key) { MutableStateFlow(emptyList()) }
    private fun prefsOf(key: Pair<ClusterId, GroupKind>) = prefs.getOrPut(key) { MutableStateFlow(ListPrefs()) }

    override fun selection(): Flow<ClusterSelection> = selection

    override suspend fun saveSelection(selection: ClusterSelection) {
        this.selection.value = selection
    }

    override fun clusterState(cluster: ClusterId): Flow<ClusterNavState> = state(cluster)

    override suspend fun saveClusterState(cluster: ClusterId, state: ClusterNavState) {
        state(cluster).value = state
    }

    override fun recents(cluster: ClusterId, type: HistoryType): Flow<List<String>> = recent(cluster to type)

    override suspend fun touchRecent(cluster: ClusterId, type: HistoryType, value: String) =
        recent(cluster to type).update { (listOf(value) + (it - value)).take(MAX_RECENTS) }

    override fun favourites(cluster: ClusterId, type: HistoryType): Flow<List<String>> = favourite(cluster to type)

    override suspend fun setFavourite(cluster: ClusterId, type: HistoryType, value: String, favourite: Boolean) =
        favourite(cluster to type).update { if (favourite) (it - value) + value else it - value }

    override fun listPrefs(cluster: ClusterId, kind: GroupKind): Flow<ListPrefs> = prefsOf(cluster to kind)

    override suspend fun saveListPrefs(cluster: ClusterId, kind: GroupKind, prefs: ListPrefs) {
        prefsOf(cluster to kind).value = prefs
    }

    private companion object {
        const val MAX_RECENTS = 20
    }
}

private class NoClusterSessions : ClusterSessions {
    override val live: StateFlow<List<ClusterSession>> = MutableStateFlow<List<ClusterSession>>(emptyList()).asStateFlow()
    override val current: StateFlow<ClusterSession?> = MutableStateFlow<ClusterSession?>(null).asStateFlow()

    override suspend fun open(id: ClusterId): Outcome<ClusterSession> = Outcome.Failure(notBuilt)

    override suspend fun dispose(id: ClusterId) = Unit

    override suspend fun disposeAll() = Unit
}

/** Unlocked and empty: with no adapter there is nothing to protect and nothing to store. */
private class NoVault : CredentialVault {
    override val state: StateFlow<VaultState> = MutableStateFlow<VaultState>(VaultState.Unlocked).asStateFlow()

    override suspend fun unlock(): Outcome<Unit> = Outcome.Success(Unit)

    override suspend fun lock() = Unit

    override suspend fun put(ref: VaultRef, secret: VaultSecret): Outcome<Unit> = Outcome.Failure(notBuilt)

    override suspend fun get(ref: VaultRef): Outcome<VaultSecret> = Outcome.Failure(notBuilt)

    override suspend fun delete(ref: VaultRef) = Unit
}
