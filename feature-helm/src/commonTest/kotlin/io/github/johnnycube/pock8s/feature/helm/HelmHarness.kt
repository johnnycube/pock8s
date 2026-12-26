package io.github.johnnycube.pock8s.feature.helm

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HelmDecoding
import io.github.johnnycube.pock8s.domain.model.HelmLimits
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeHelmDecoder
import io.github.johnnycube.pock8s.domain.testing.FakeHelmStoragePort
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecretValuePort
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.HelmFixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.helm.DiffHelmRevisions
import io.github.johnnycube.pock8s.domain.usecase.helm.ListHelmReleases
import io.github.johnnycube.pock8s.domain.usecase.helm.ReadHelmHistory
import io.github.johnnycube.pock8s.domain.usecase.helm.ReadHelmRelease
import io.github.johnnycube.pock8s.domain.usecase.helm.RevealHelmValues
import io.github.johnnycube.pock8s.domain.usecase.reveal.RequestSecretReveal
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.io.encoding.Base64

/** Records drills instead of keeping a real back stack. */
class RecordingNavigator(root: Route = Route.Home) : Navigator {
    private val mutableStack = MutableStateFlow(DrillStack(root))
    override val stack: StateFlow<DrillStack> = mutableStack
    val drilled: MutableList<Route> = mutableListOf()

    override fun navigate(route: Route) {
        mutableStack.value = DrillStack(route)
    }

    override fun drill(route: Route) {
        drilled += route
        mutableStack.value = mutableStack.value.push(route)
    }

    override fun back(): Boolean {
        val canPop = mutableStack.value.canPop
        mutableStack.value = mutableStack.value.pop()
        return canPop
    }

    override fun setLabelFilter(list: Route.ResourceList, selector: LabelSelector?) {
        mutableStack.value = mutableStack.value.withLabelFilter(list, selector)
    }

    override fun reset(root: Route) {
        mutableStack.value = DrillStack(root)
    }
}

/**
 * One cluster with Helm's storage, the decoder and the reveal wired to fakes, as the app wires the real ones: the prompt
 * passes unless [prompt] says otherwise, and the storage Secret's port takes only this authority's grants.
 */
class HelmHarness(val time: TestTime = TestTime()) {
    val cluster: ClusterId = ClusterId("lab")
    val clusters: FakeClusterRepository = FakeClusterRepository(listOf(Fixtures.cluster(id = "lab")))
    val sessions: FakeClusterSessions = FakeClusterSessions()
    val session = sessions.session(cluster)
    val storage: FakeHelmStoragePort get() = session.helm
    val decoder: FakeHelmDecoder = FakeHelmDecoder()
    val navigator: RecordingNavigator = RecordingNavigator()
    val localNetwork: FakeLocalNetworkAccess = FakeLocalNetworkAccess()
    val verifier: FakeReauthProofVerifier = FakeReauthProofVerifier(time)
    val authority: TestWriteAuthority = TestWriteAuthority(time, verifier, FakeSha256, clusters)
    val prompted: MutableList<ReauthPurpose> = mutableListOf()
    var prompt: ReauthPrompt = ReauthPrompt { purpose ->
        prompted += purpose
        Outcome.Success(verifier.issue(purpose))
    }
    val securityLog: FakeSecurityLog = FakeSecurityLog()
    val secretValues: FakeSecretValuePort = session.secretValues.apply {
        reveals = authority.secretReveals
        uid = STORAGE_UID
        values[HelmLimits.RELEASE_PATH] = Base64.Default.encode("H4sI-not-really-gzip".encodeToByteArray())
    }

    private val readHelmRelease = ReadHelmRelease(sessions, decoder, authority.sealManifest(sessions))

    val useCases: HelmUseCases = HelmUseCases(
        ListHelmReleases(sessions),
        ReadHelmHistory(sessions),
        readHelmRelease,
        DiffHelmRevisions(readHelmRelease),
        RequestSecretReveal({ purpose -> prompt.authenticate(purpose) }, authority.openSecretReveal),
        RevealHelmValues(authority.revealSecretValue(sessions, securityLog, time), decoder),
        RequestLocalNetworkAccess(localNetwork, sessions, clusters, FakeIdentityRepository()),
        ObserveClusters(clusters),
    )

    /** Revisions 1 to [count] of `web` in `team-a`, the newest deployed; each GET decodes to its revision with [manifest]. */
    fun release(count: Int = 3, manifest: (Int) -> String = { "kind: ConfigMap\ndata:\n  revision: \"$it\"\n" }) {
        storage.freshPayloads = true
        (1..count).forEach { revision ->
            val entry = HelmFixtures.entry("web", revision, status = if (revision == count) HelmStatus.DEPLOYED else HelmStatus.SUPERSEDED)
            storage.entries += entry
            storage.store(entry, byteArrayOf(revision.toByte()), uid = if (revision == count) STORAGE_UID else "uid-$revision")
        }
        decoder.decoding = { bytes ->
            val revision = bytes!!.single().toInt()
            HelmDecoding.Decoded(HelmFixtures.decoded("web", revision, manifest = manifest(revision)))
        }
    }

    fun listViewModel(scope: CoroutineScope, namespace: NamespaceScope = NamespaceScope.Named("team-a")): HelmListViewModel =
        useCases.listViewModel(HelmListArgs(cluster, namespace), navigator, time, emptyFlow(), scope)

    fun releaseViewModel(
        computation: CoroutineDispatcher,
        scope: CoroutineScope,
        ticks: Flow<Unit> = emptyFlow(),
        revision: Int? = null,
        savedState: SavedStateHandle = SavedStateHandle(),
    ): HelmReleaseViewModel = useCases.releaseViewModel(
        HelmReleaseArgs(cluster, "team-a", "web", revision),
        navigator,
        savedState,
        time,
        emptyFlow(),
        computation,
        scope,
        ticks,
    )

    companion object {
        const val STORAGE_UID: String = "uid-storage-web"
    }
}
