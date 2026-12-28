package io.github.johnnycube.pock8s.feature.clusters

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.guard.AuthorizeSecuritySettings
import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeconfigPreview
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TlsPreview
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import io.github.johnnycube.pock8s.domain.session.PendingLogins
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionProbe
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeKubeconfigReader
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.FakePrometheusDecoder
import io.github.johnnycube.pock8s.domain.testing.FakeReauthPrompt
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityAuditLog
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.FakeTimeToAct
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.idlePortForwards
import io.github.johnnycube.pock8s.domain.usecase.cluster.AcceptCaChange
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.ChangeClusterSafety
import io.github.johnnycube.pock8s.domain.usecase.cluster.ChangeLoginRedirect
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import io.github.johnnycube.pock8s.domain.usecase.cluster.ClusterStore
import io.github.johnnycube.pock8s.domain.usecase.cluster.ConfirmIdentity
import io.github.johnnycube.pock8s.domain.usecase.cluster.GrantServerConsent
import io.github.johnnycube.pock8s.domain.usecase.cluster.ImportKubeconfig
import io.github.johnnycube.pock8s.domain.usecase.cluster.LoginIdentity
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusterIdentity
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveVaultState
import io.github.johnnycube.pock8s.domain.usecase.cluster.OpenDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.PinServerCa
import io.github.johnnycube.pock8s.domain.usecase.cluster.PreviewKubeconfig
import io.github.johnnycube.pock8s.domain.usecase.cluster.ProbeServer
import io.github.johnnycube.pock8s.domain.usecase.cluster.Reauthenticate
import io.github.johnnycube.pock8s.domain.usecase.cluster.RemoveCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.RenameCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.cluster.RestoreCredential
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ChangePrometheusMode
import io.github.johnnycube.pock8s.domain.usecase.prometheus.DetectPrometheus
import io.github.johnnycube.pock8s.domain.usecase.prometheus.DismissPrometheusWarning
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ObserveClusterSettings
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ObservePrometheusDetection
import io.github.johnnycube.pock8s.domain.usecase.prometheus.PrometheusDetections
import io.github.johnnycube.pock8s.domain.usecase.prometheus.SavePrometheusEndpoint
import io.github.johnnycube.pock8s.domain.usecase.write.ChangeHoldAnswer
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterViewModel
import io.github.johnnycube.pock8s.feature.clusters.credential.ClusterCredentialViewModel
import io.github.johnnycube.pock8s.feature.clusters.credential.ConfirmIdentityViewModel
import io.github.johnnycube.pock8s.feature.clusters.list.ClusterListViewModel
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginViewModel
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsViewModel
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustViewModel
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** The cluster screens over the domain-testing fakes and the real use cases. */
class ClustersHarness(
    val oidc: OidcLogin = FakeOidcLogin(),
    root: Route = Route.ImportCluster,
    val localNetwork: FakeLocalNetworkAccess = FakeLocalNetworkAccess(),
) {
    val time = TestTime()
    val clusters = FakeClusterRepository()
    val identities = FakeIdentityRepository()
    val consent = FakeIdentityConsentStore()
    val vault = FakeCredentialVault()
    val reader = FakeKubeconfigReader()
    val probe = FakeConnectionProbe()
    val log = FakeSecurityLog()
    val sessions = FakeClusterSessions()
    val navigation = FakeNavigationStateStore()
    val verifier = FakeReauthProofVerifier()
    val prompt = FakeReauthPrompt(verifier)
    val audit = FakeSecurityAuditLog()
    val navigator = TestNavigator(root)
    val authority = TestWriteAuthority(verifier = verifier, clusters = clusters)

    /** While true, every new read of the clusters fails, as of a database that does not open. */
    var clustersUnreadable = false

    /** Runs before a cluster is stored: a phone whose storage takes its time. */
    var beforeSave: suspend () -> Unit = {}
    private val storedClusters = object : ClusterRepository by clusters {
        override suspend fun save(config: ClusterConfig) {
            beforeSave()
            clusters.save(config)
        }
    }
    private val readClusters = object : ClusterRepository by clusters {
        override fun observeAll(): Flow<List<ClusterConfig>> =
            flow { if (clustersUnreadable) error("cannot open") else emitAll(clusters.observeAll()) }
    }

    private val store = ClusterStore(storedClusters, identities, consent, vault)
    private val import = ImportKubeconfig(readClusters, identities, vault, store, SequentialIds("c"), time, log)
    private val authorize = AuthorizeSecuritySettings(verifier, audit)

    /** The settings beside the connection: every default until a test or the screen changes one. */
    val clusterSettings = FakeClusterSettingsStore()

    val detections = PrometheusDetections(
        sessions,
        clusterSettings,
        clusters,
        FakePrometheusDecoder(),
        time,
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    )

    val useCases = ClustersUseCases(
        observeClusters = ObserveClusters(readClusters),
        previewKubeconfig = PreviewKubeconfig(reader, clusters, identities),
        importKubeconfig = import,
        addCluster = AddCluster(import),
        probeServer = ProbeServer(clusters, probe, CheckLocalNetwork(localNetwork)),
        pinServerCa = PinServerCa(clusters, consent, time, log, sessions),
        acceptCaChange = AcceptCaChange(clusters, authorize, FakeSha256, consent, sessions),
        observeClusterIdentity = ObserveClusterIdentity(clusters, identities, consent, oidc),
        grantServerConsent = GrantServerConsent(clusters, consent, time, log, sessions),
        loginIdentity = LoginIdentity(
            identities,
            clusters,
            vault,
            oidc,
            sessions,
            PendingLogins(FakeTimeToAct()),
            CheckLocalNetwork(localNetwork),
        ),
        renameCluster = RenameCluster(storedClusters),
        changeClusterSafety = ChangeClusterSafety(clusters, authorize, FakeSha256, sessions),
        reauthenticate = Reauthenticate(prompt),
        removeCluster = RemoveCluster(clusters, store, sessions, navigation, oidc, time, log, idlePortForwards(), authority.window),
        observeVaultState = ObserveVaultState(vault),
        requestLocalNetworkAccess = RequestLocalNetworkAccess(localNetwork, sessions, clusters, identities),
        changeLoginRedirect = ChangeLoginRedirect(clusters, log, time),
        confirmIdentity = ConfirmIdentity(prompt, sessions),
        restoreCredential = RestoreCredential(clusters, reader, store, sessions, time, log),
        addDemoCluster = AddDemoCluster(storedClusters, { DEMO.copy(addedAt = it) }, time),
        openDemoCluster = OpenDemoCluster(storedClusters, navigation),
        prometheus = PrometheusSettingUseCases(
            ObserveClusterSettings(clusterSettings),
            ObservePrometheusDetection(detections),
            ChangePrometheusMode(clusterSettings, detections),
            SavePrometheusEndpoint(clusterSettings, detections),
            DismissPrometheusWarning(clusterSettings, detections),
            DetectPrometheus(sessions, clusterSettings, detections),
        ),
        confirmation = ConfirmationSettingUseCases(ObserveClusterSettings(clusterSettings), ChangeHoldAnswer(clusterSettings)),
    )

    val pickers = FakePickers()

    fun add(
        scope: CoroutineScope,
        saved: SavedStateHandle = SavedStateHandle(),
    ) = AddClusterViewModel(saved, useCases, navigator, pickers, scope)

    fun trust(scope: CoroutineScope, cluster: ClusterId) = ServerTrustViewModel(cluster, useCases, navigator, scope)

    fun login(scope: CoroutineScope, cluster: ClusterId, saved: SavedStateHandle = SavedStateHandle()) =
        ClusterLoginViewModel(cluster, saved, useCases, navigator, scope)

    fun confirm(scope: CoroutineScope, cluster: ClusterId, saved: SavedStateHandle = SavedStateHandle()) =
        ConfirmIdentityViewModel(cluster, saved, useCases, navigator, scope)

    fun credential(scope: CoroutineScope, cluster: ClusterId) = ClusterCredentialViewModel(cluster, useCases, navigator, pickers, scope)

    fun settings(scope: CoroutineScope, cluster: ClusterId, saved: SavedStateHandle = SavedStateHandle()) =
        ClusterSettingsViewModel(cluster, saved, useCases, navigator, scope)

    fun list(scope: CoroutineScope) = ClusterListViewModel(useCases, navigator, scope)

    /** Stores [config] without a coroutine, for UI tests that set up before composing. */
    fun seed(config: ClusterConfig) {
        clusters.clusters.value += config.id to config
    }

    fun seed(identity: OidcIdentity) {
        identities.identities.value += identity.id to identity
    }

    /** The reader answers with these contexts, whatever text it gets. */
    fun file(vararg contexts: ContextPreview) {
        reader.result = Outcome.Success(KubeconfigPreview(contexts.toList()))
    }

    companion object {
        /** Text handed to the reader. The fake ignores it; the size and character checks do not. */
        val FILE_TEXT: SecretValue = SecretValue("apiVersion: v1\nkind: Config\n")

        /** The demo cluster's row as the app adds it. */
        val DEMO: ClusterConfig = Fixtures.cluster(
            id = ClusterId.DEMO.value,
            name = "demo",
            code = "DEMO",
            environment = Environment.PRODUCTION,
            writePolicy = WritePolicy.WRITE_WINDOW,
            endpoint = Fixtures.endpoint(
                "https://demo.pock8s.invalid:6443",
                TlsMode.Verified(TrustRoots.System, pin = CaFingerprint("de".repeat(32))),
            ),
            auth = AuthRef.Anonymous,
            defaultNamespace = "shop",
        )

        /** One context of every kind the import knows: token, client certificate, OIDC, skip-verify and anonymous http. */
        val fiveContexts: List<ContextPreview> = listOf(
            Fixtures.tokenContext("prod-eu", server = "https://prod-eu.example.com:6443"),
            context(
                "staging",
                "https://staging.example.com:6443",
                AuthPreview.ClientCertificate,
                ImportedCredential.ClientCertificate("-----BEGIN CERTIFICATE-----", SecretValue("key-of-staging")),
            ),
            Fixtures.oidcContext("dev", "https://dev.example.com:6443"),
            context(
                "homelab",
                "https://192.168.1.10:6443",
                AuthPreview.Token,
                ImportedCredential.Token(SecretValue("token-of-homelab")),
                TlsPreview(TlsPreviewMode.INSECURE_SKIP_VERIFY),
                listOf(ImportIssue.InsecureSkipVerify),
            ),
            context(
                "proxy",
                "http://10.0.0.5:8001",
                AuthPreview.Anonymous,
                null,
                TlsPreview(TlsPreviewMode.PLAIN_HTTP),
                listOf(ImportIssue.PlainHttp),
            ),
        )

        fun context(
            name: String,
            server: String,
            auth: AuthPreview,
            credential: ImportedCredential?,
            tls: TlsPreview = TlsPreview(TlsPreviewMode.SYSTEM_ROOTS),
            issues: List<ImportIssue> = emptyList(),
        ): ContextPreview = ContextPreview(
            contextName = name,
            clusterName = name,
            userName = "$name-user",
            server = server,
            serverAddress = (ServerAddress.parse(server) as? ServerAddress.Parsed.Valid)?.address,
            tls = tls,
            auth = auth,
            credential = credential,
            issues = issues,
        )
    }
}

/**
 * The platform sources, scripted. With [hold] set, a pick or scan waits for it, as the system picker and the scanner
 * stay open until the user answers.
 */
class FakePickers(var file: PickResult = PickResult.Cancelled, var qr: PickResult = PickResult.Cancelled) : KubeconfigPickers {
    var fileOpened: Int = 0
    var qrOpened: Int = 0
    var hold: CompletableDeferred<Unit>? = null
    var settingsOpened: Int = 0

    /** What the user did in the app's settings: allowed the camera or not. */
    var cameraAllowedInSettings: Boolean = false

    /** Held after the picker answered, while the provider delivers: [reading] has been called. */
    var holdRead: CompletableDeferred<Unit>? = null

    override suspend fun pickFile(reading: () -> Unit): PickResult {
        fileOpened++
        hold?.await()
        holdRead?.let { read ->
            reading()
            read.await()
        }
        return file
    }

    override suspend fun scanQr(): PickResult {
        qrOpened++
        hold?.await()
        return qr
    }

    override suspend fun openCameraSettings(): Boolean {
        settingsOpened++
        return cameraAllowedInSettings
    }
}

/** A navigator that keeps its stack, as the shell's does, without the shell. */
class TestNavigator(root: Route = Route.Home) : Navigator {
    private val mutableStack = MutableStateFlow(DrillStack(root))
    override val stack: StateFlow<DrillStack> = mutableStack.asStateFlow()

    override fun navigate(route: Route) {
        mutableStack.value = DrillStack(route)
    }

    override fun drill(route: Route) {
        mutableStack.value = mutableStack.value.push(route)
    }

    override fun back(): Boolean = mutableStack.value.canPop.also { if (it) mutableStack.value = mutableStack.value.pop() }

    override fun setLabelFilter(list: Route.ResourceList, selector: LabelSelector?) {
        mutableStack.value = mutableStack.value.withLabelFilter(list, selector)
    }

    override fun reset(root: Route) {
        mutableStack.value = DrillStack(root)
    }
}
