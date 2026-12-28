package io.github.johnnycube.pock8s.feature.clusters

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.DetectionStatus
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FoundBy
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.InsecureOptIn
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.LoginStage
import io.github.johnnycube.pock8s.domain.model.NoAnswerReason
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ProbeResult
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpointField
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.ProxyProblem
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TlsPreview
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeOidcLogin
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterIntent
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterState
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterViewModel
import io.github.johnnycube.pock8s.feature.clusters.add.MAX_SECRET
import io.github.johnnycube.pock8s.feature.clusters.add.ManualField
import io.github.johnnycube.pock8s.feature.clusters.add.ManualTls
import io.github.johnnycube.pock8s.feature.clusters.add.SecretField
import io.github.johnnycube.pock8s.feature.clusters.add.SourceKind
import io.github.johnnycube.pock8s.feature.clusters.credential.ClusterCredentialIntent
import io.github.johnnycube.pock8s.feature.clusters.credential.ClusterCredentialState
import io.github.johnnycube.pock8s.feature.clusters.credential.ConfirmIdentityState
import io.github.johnnycube.pock8s.feature.clusters.list.ClusterListIntent
import io.github.johnnycube.pock8s.feature.clusters.list.ClusterListState
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginIntent
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginState
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginViewModel
import io.github.johnnycube.pock8s.feature.clusters.settings.ChartsState
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsIntent
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsState
import io.github.johnnycube.pock8s.feature.clusters.settings.ConfirmationState
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustState
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * States of every cluster screen, produced by the real ViewModels over the domain-testing fakes, so a golden shows what
 * the flow really reaches. Typed secrets appear in the states only as masked field values.
 */
object ClustersSamples {
    val first = CaFingerprint("3f9a0c41d27be86554e1a9c3077b2f18c6de0f5a9b14736e2c58d90a1fb4e627")
    val other = CaFingerprint("b71e5c02a9f4d83316c07e2b95da4f60e1c3b8a27d59f04c6a21e8b37d0f95ac")
    val identity = OidcIdentity(IdentityId("i1"), "https://login.example.com/realms/ops", "kubernetes", listOf("openid", "email"))
    val oidcCluster = Fixtures.cluster(
        id = "dev",
        name = "dev-frankfurt",
        code = "DEV",
        environment = Environment.DEVELOPMENT,
        endpoint = Fixtures.endpoint("https://dev.example.com:6443", TlsMode.Verified(TrustRoots.System, pin = first)),
        auth = AuthRef.Oidc(identity.id),
    )

    /** Runs [drive] against a live ViewModel and returns the state it ends in. */
    fun <T> drive(viewModel: (CoroutineScope) -> Pair<StateFlow<T>, () -> Unit>): T {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val (state, drive) = viewModel(scope)
            scope.launch { state.collect {} }
            drive()
            return state.value
        } finally {
            scope.cancel()
        }
    }

    /** As a new user finds it: the demo cluster is not there. */
    fun addChoose(): AddClusterState = add {}

    fun addPaste(): AddClusterState = add {
        onIntent(AddClusterIntent.Choose(SourceKind.PASTE))
        onIntent(AddClusterIntent.Paste("apiVersion: v1\nkind: Config\nclusters:\n- name: lab\n  cluster:\n    server: https://lab:6443\n"))
    }

    fun addPasteLarge(): AddClusterState = add {
        onIntent(AddClusterIntent.Choose(SourceKind.PASTE))
        onIntent(AddClusterIntent.Paste("# a context more\n".repeat(22_000)))
    }

    fun addManualTooLarge(): AddClusterState = add {
        onIntent(AddClusterIntent.Choose(SourceKind.MANUAL))
        onIntent(AddClusterIntent.EditManual(ManualField.CA_PEM, "A".repeat(MAX_SECRET + 1)))
        onIntent(AddClusterIntent.EditSecret(SecretField.TOKEN, "t".repeat(MAX_SECRET + 1)))
    }

    /** Half filled, after a first attempt: the token is still missing. */
    fun addManual(): AddClusterState = add {
        onIntent(AddClusterIntent.Choose(SourceKind.MANUAL))
        onIntent(AddClusterIntent.EditManual(ManualField.NAME, "north-berlin"))
        onIntent(AddClusterIntent.EditManual(ManualField.SERVER, "https://north.example.com:6443"))
        onIntent(AddClusterIntent.SubmitManual)
    }

    fun addManualHomelab(): AddClusterState = add {
        onIntent(AddClusterIntent.Choose(SourceKind.MANUAL))
        onIntent(AddClusterIntent.EditManual(ManualField.NAME, "pi-rack"))
        onIntent(AddClusterIntent.EditManual(ManualField.SERVER, "https://192.168.1.10:6443"))
        onIntent(AddClusterIntent.EditSecret(SecretField.TOKEN, "sample-token"))
        onIntent(AddClusterIntent.ManualTlsChoice(ManualTls.SKIP_VERIFY))
    }

    fun addReview(): AddClusterState = add { harness ->
        harness.file(
            *ClustersHarness.fiveContexts.toTypedArray(),
            Fixtures.tokenContext("laptop", issues = listOf(ImportIssue.FileReference("token-file"))),
        )
        onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Picked(ClustersHarness.FILE_TEXT)))
        onIntent(AddClusterIntent.SetEnvironment("homelab", Environment.DEVELOPMENT))
        onIntent(AddClusterIntent.SetOptIn("homelab", InsecureOptIn.INSECURE_SKIP_VERIFY, true))
        onIntent(AddClusterIntent.Rename("prod-eu", "prod-frankfurt"))
    }

    fun addReviewBlocked(): AddClusterState = add { harness ->
        harness.file(ClustersHarness.fiveContexts.single { it.contextName == "homelab" })
        onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Picked(ClustersHarness.FILE_TEXT)))
    }

    /** After the second refusal Android no longer asks: the notice offers the settings. */
    fun addChooseCameraSettings(): AddClusterState = add { harness ->
        harness.pickers.qr = PickResult.Failed(PickFailure.CAMERA_SETTINGS)
        onIntent(AddClusterIntent.Choose(SourceKind.QR))
    }

    /** A code of a series, as `qrencode -S` writes them. */
    fun addChooseScanTooLarge(): AddClusterState = add { harness ->
        harness.pickers.qr = PickResult.Failed(PickFailure.SCAN_TOO_LARGE)
        onIntent(AddClusterIntent.Choose(SourceKind.QR))
    }

    /** A long host, which the review shows whole: for a scanned kubeconfig it is the only check of the server. */
    const val LONG_SERVER = "https://kubernetes-api.platform-team.eu-central-1.internal.cluster-17.example.com:6443"

    /** One context, scanned: the review begins with the reminder to close the code, and shows its long server whole. */
    fun addReviewScanned(): AddClusterState = add { harness ->
        harness.file(Fixtures.tokenContext("lab-reader", server = LONG_SERVER))
        harness.pickers.qr = PickResult.Picked(ClustersHarness.FILE_TEXT)
        onIntent(AddClusterIntent.Choose(SourceKind.QR))
    }

    fun addDone(): AddClusterState = add { harness ->
        harness.file(*ClustersHarness.fiveContexts.toTypedArray())
        onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Picked(ClustersHarness.FILE_TEXT)))
        onIntent(AddClusterIntent.SetEnvironment("homelab", Environment.DEVELOPMENT))
        onIntent(AddClusterIntent.SetOptIn("homelab", InsecureOptIn.INSECURE_SKIP_VERIFY, true))
        onIntent(AddClusterIntent.Import)
    }

    /** The review of these contexts alone. */
    fun addReviewOf(vararg contexts: ContextPreview): AddClusterState = add { harness ->
        harness.file(*contexts)
        onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Picked(ClustersHarness.FILE_TEXT)))
    }

    fun trustFirstUse(): ServerTrustState = trust(pin = null, presented = first)

    fun trustChanged(): ServerTrustState = trust(pin = first, presented = other)

    /** A homelab cluster just added, on Android 17 without local network access: [permission] says how far the user got. */
    fun trustLocalNetwork(permission: LocalNetworkPermission): ServerTrustState {
        val harness = ClustersHarness(root = Route.Clusters)
        val cluster = Fixtures.cluster(
            id = "lab",
            name = "homelab",
            code = "LAB",
            environment = Environment.LAB,
            endpoint = Fixtures.endpoint("https://192.168.10.100:6443"),
        )
        harness.seed(cluster)
        harness.localNetwork.permission = permission
        return drive { scope -> harness.trust(scope, cluster.id).state to {} }
    }

    fun loginConsent(): ClusterLoginState = login(allowed = false)

    fun loginActive(): ClusterLoginState = login(allowed = true, session = IdentitySession.Active(null, account = "ada@example.com"))

    fun loginInterrupted(): ClusterLoginState = login(allowed = true, loginResult = Outcome.Failure(KubeFailure.VaultLocked))

    fun loginLost(): ClusterLoginState =
        login(allowed = true, saved = SavedStateHandle(mapOf(ClusterLoginViewModel.LOGIN_IN_PROGRESS to true)))

    fun loginLostUnderSession(): ClusterLoginState = login(
        allowed = true,
        session = IdentitySession.Active(null, account = "ada@example.com"),
        saved = SavedStateHandle(mapOf(ClusterLoginViewModel.LOGIN_IN_PROGRESS to true)),
    )

    fun loginReloginFailed(): ClusterLoginState = login(
        allowed = true,
        session = IdentitySession.Active(null, account = "ada@example.com"),
        loginResult = Outcome.Failure(KubeFailure.LoginFailed(LoginStage.EXCHANGE_REFUSED, "invalid_grant")),
    )

    /** Keycloak on the LAN, on Android 17 without the permission. */
    fun loginLocalNetwork(permission: LocalNetworkPermission): ClusterLoginState = login(
        allowed = true,
        loginResult = Outcome.Success(Unit),
        network = FakeLocalNetworkAccess(permission, localNames = mutableSetOf("login.example.com")),
    )

    /** A context whose settings are those of a login two stored clusters use. */
    fun addReviewSameLogin(): AddClusterState = add { harness ->
        harness.seed(identity.copy(scopes = listOf("openid", "email")))
        harness.seed(oidcCluster)
        harness.seed(Fixtures.cluster(id = "stg", name = "staging", code = "STG", auth = AuthRef.Oidc(identity.id)))
        val skip = Fixtures.oidcContext("homelab", "https://192.168.1.10:6443")
            .copy(tls = TlsPreview(TlsPreviewMode.INSECURE_SKIP_VERIFY), issues = listOf(ImportIssue.InsecureSkipVerify))
        harness.file(Fixtures.oidcContext("prod-eu", "https://prod-eu.example.com:6443"), skip)
        onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Picked(ClustersHarness.FILE_TEXT)))
    }

    /** The stored login's issuer has a slash at the end, as Authentik writes it, and the file's has none. */
    fun addReviewIssuerDiffers(): AddClusterState = add { harness ->
        harness.seed(identity.copy(issuer = "https://auth.example.com/application/o/k8s/", scopes = listOf("openid", "email")))
        harness.seed(oidcCluster)
        harness.file(
            Fixtures.oidcContext("prod-eu", "https://prod-eu.example.com:6443", issuer = "https://auth.example.com/application/o/k8s"),
        )
        onIntent(AddClusterIntent.Picked(SourceKind.FILE, PickResult.Picked(ClustersHarness.FILE_TEXT)))
    }

    fun loginFailed(failure: KubeFailure = KubeFailure.LoginFailed(LoginStage.NOT_RETURNED)): ClusterLoginState =
        login(allowed = true, loginResult = Outcome.Failure(failure))

    /** The app link login of a cluster that opted in, while the browser is open. */
    fun loginWaitingAppLink(): ClusterLoginState =
        login(allowed = true, session = IdentitySession.Active(null, account = "ada@example.com"), redirect = RedirectStyle.APP_LINK)

    /** The pock8s link never opened the app: the provider does not allow it, or Android did not verify it. */
    fun loginFailedAppLink(): ClusterLoginState = login(
        allowed = true,
        loginResult = Outcome.Failure(KubeFailure.LoginFailed(LoginStage.NO_APP_LINK)),
        redirect = RedirectStyle.APP_LINK,
    )

    private val prometheus = PrometheusEndpoint("monitoring", "prometheus", "web")

    val chartsFound = ChartsState(
        detection = DetectionStatus.Done(
            PrometheusDetection.Found(
                PrometheusEndpoint("monitoring", "kube-prometheus-stack-prometheus", "http-web"),
                FoundBy.KUBE_PROMETHEUS_STACK,
            ),
        ),
    )
    val chartsCustom = ChartsState(
        setting = PrometheusSetting(PrometheusMode.CUSTOM, prometheus.copy(port = "9091")),
        detection = DetectionStatus.Done(
            PrometheusDetection.NoAnswer(prometheus.copy(port = "9091"), FoundBy.CUSTOM, NoAnswerReason.Proxy(ProxyProblem.PORT_NOT_FOUND)),
        ),
        endpointDraft = prometheus.copy(port = "90900"),
        endpointErrors = setOf(PrometheusEndpointField.PORT),
    )
    val chartsNoService = ChartsState(PrometheusSetting(PrometheusMode.CUSTOM))

    val chartsSeveral = ChartsState(
        detection = DetectionStatus.Done(
            PrometheusDetection.Ambiguous(
                listOf(
                    PrometheusDetection.Found(prometheus, FoundBy.PROMETHEUS_NAME),
                    PrometheusDetection.Found(prometheus.copy(namespace = "team-a"), FoundBy.PROMETHEUS_NAME),
                ),
            ),
        ),
    )

    fun settings(
        confirmRemove: Boolean = false,
        redirect: RedirectStyle = RedirectStyle.LOOPBACK,
        charts: ChartsState? = null,
        confirmation: ConfirmationState? = null,
        damaged: Boolean = false,
    ): ClusterSettingsState {
        val oidc = FakeOidcLogin()
        oidc.sessionOf(identity.id).value = IdentitySession.Active(null, account = "ada@example.com")
        val harness = ClustersHarness(oidc, root = Route.Clusters)
        harness.seed(oidcCluster.copy(loginRedirect = redirect))
        harness.seed(identity)
        if (damaged) harness.clusterSettings.damage(oidcCluster.id)
        return drive { scope ->
            val viewModel = harness.settings(scope, oidcCluster.id)
            viewModel.state to { if (confirmRemove) viewModel.onIntent(ClusterSettingsIntent.AskRemove) }
        }.let { state -> state.copy(charts = charts ?: state.charts, confirmation = confirmation ?: state.confirmation) }
    }

    private val certificateCluster = Fixtures.cluster(
        id = "prod",
        name = "prod-frankfurt",
        code = "PRD",
        environment = Environment.PRODUCTION,
        auth = AuthRef.ClientCertificate(VaultRef.forCluster(ClusterId("prod"), VaultRef.Purpose.CLIENT_CERTIFICATE)),
    )

    /** The prompt was dismissed, or did not pass: the screen under it. */
    fun confirmIdentity(failure: KubeFailure = KubeFailure.AuthenticationCancelled): ConfirmIdentityState {
        val harness = ClustersHarness(root = Route.Clusters)
        harness.seed(certificateCluster)
        harness.prompt.failure = failure
        return drive { scope -> harness.confirm(scope, certificateCluster.id).state to {} }
    }

    fun credentialToken(): ClusterCredentialState {
        val harness = ClustersHarness(root = Route.Clusters)
        val cluster = Fixtures.cluster()
        harness.seed(cluster)
        return drive { scope -> harness.credential(scope, cluster.id).state to {} }
    }

    /** A certificate cluster and a kubeconfig with two users of its server. */
    fun credentialSeveral(): ClusterCredentialState {
        val harness = ClustersHarness(root = Route.Clusters)
        harness.seed(certificateCluster)
        fun context(name: String) = ClustersHarness.context(
            name,
            certificateCluster.endpoint.server.url,
            AuthPreview.ClientCertificate,
            ImportedCredential.ClientCertificate("-----BEGIN CERTIFICATE----- $name", SecretValue("key-of-$name")),
        )
        harness.file(context("prod-admin"), context("prod-reader"))
        return drive { scope ->
            val viewModel = harness.credential(scope, certificateCluster.id)
            viewModel.state to {
                viewModel.onIntent(ClusterCredentialIntent.Paste(ClustersHarness.FILE_TEXT.reveal()))
                viewModel.onIntent(ClusterCredentialIntent.SubmitPaste)
            }
        }
    }

    /** A kubeconfig with one context of the server, which is not the one the cluster came from. */
    fun credentialOne(): ClusterCredentialState {
        val harness = ClustersHarness(root = Route.Clusters)
        val cluster = Fixtures.cluster()
        harness.seed(cluster)
        harness.file(Fixtures.tokenContext("lab-admin"))
        return drive { scope ->
            val viewModel = harness.credential(scope, cluster.id)
            viewModel.state to {
                viewModel.onIntent(ClusterCredentialIntent.Paste(ClustersHarness.FILE_TEXT.reveal()))
                viewModel.onIntent(ClusterCredentialIntent.SubmitPaste)
            }
        }
    }

    /** A kubeconfig of another server. */
    fun credentialNoMatch(): ClusterCredentialState {
        val harness = ClustersHarness(root = Route.Clusters)
        harness.seed(certificateCluster)
        harness.file(Fixtures.tokenContext("other"))
        return drive { scope ->
            val viewModel = harness.credential(scope, certificateCluster.id)
            viewModel.state to {
                viewModel.onIntent(ClusterCredentialIntent.Paste(ClustersHarness.FILE_TEXT.reveal()))
                viewModel.onIntent(ClusterCredentialIntent.SubmitPaste)
            }
        }
    }

    /** The settings of the demo cluster, alone in the app. */
    fun demoSettings(confirmRemove: Boolean = false): ClusterSettingsState {
        val harness = ClustersHarness(root = Route.Clusters)
        harness.seed(ClustersHarness.DEMO)
        return drive { scope ->
            val viewModel = harness.settings(scope, ClusterId.DEMO)
            viewModel.state to { if (confirmRemove) viewModel.onIntent(ClusterSettingsIntent.AskRemove) }
        }
    }

    /** No cluster yet; [demoFailed] after a tap on the demo that could not be stored. */
    fun emptyList(demoFailed: Boolean = false): ClusterListState {
        val harness = ClustersHarness(root = Route.Clusters)
        harness.beforeSave = { error("disk full") }
        return drive { scope ->
            val viewModel = harness.list(scope)
            viewModel.state to { if (demoFailed) viewModel.onIntent(ClusterListIntent.TryDemo) }
        }
    }

    fun listWithDemo(): ClusterListState {
        val harness = ClustersHarness(root = Route.Clusters)
        harness.seed(ClustersHarness.DEMO)
        harness.seed(oidcCluster)
        return drive { scope -> harness.list(scope).state to {} }
    }

    fun list(): ClusterListState {
        val harness = ClustersHarness(root = Route.Clusters)
        harness.seed(oidcCluster)
        harness.seed(Fixtures.cluster(id = "prod", name = "prod-frankfurt", code = "PRD", environment = Environment.PRODUCTION))
        val insecure = Fixtures.endpoint("https://192.168.1.10:6443", TlsMode.InsecureSkipVerify(Fixtures.Now))
        harness.seed(Fixtures.cluster(id = "pi", name = "pi-rack", code = "PI", endpoint = insecure))
        return drive { scope -> harness.list(scope).state to {} }
    }

    private fun add(block: AddClusterViewModel.(ClustersHarness) -> Unit): AddClusterState {
        val harness = ClustersHarness()
        return drive { scope ->
            val viewModel = harness.add(scope)
            viewModel.state to { viewModel.block(harness) }
        }
    }

    private fun trust(pin: CaFingerprint?, presented: CaFingerprint): ServerTrustState =
        trustOf(TlsMode.Verified(TrustRoots.System, pin = pin), presented)

    /** The trust screen of a production cluster connected to with [tls]. */
    fun trustOf(tls: TlsMode, presented: CaFingerprint = first): ServerTrustState {
        val harness = ClustersHarness(root = Route.Clusters)
        val cluster = Fixtures.cluster(
            id = "prod",
            name = "prod-frankfurt",
            code = "PRD",
            environment = Environment.PRODUCTION,
            endpoint = Fixtures.endpoint("https://prod.example.com:6443", tls),
        )
        harness.seed(cluster)
        harness.probe.default = Outcome.Success(ProbeResult(presented, "v1.33.2+k3s1"))
        return drive { scope -> harness.trust(scope, cluster.id).state to {} }
    }

    private fun login(
        allowed: Boolean,
        session: IdentitySession = IdentitySession.LoggedOut,
        loginResult: Outcome<Unit>? = null,
        saved: SavedStateHandle = SavedStateHandle(),
        redirect: RedirectStyle = RedirectStyle.LOOPBACK,
        network: FakeLocalNetworkAccess = FakeLocalNetworkAccess(),
    ): ClusterLoginState {
        val oidc = FakeOidcLogin()
        oidc.sessionOf(identity.id).value = session
        loginResult?.let { oidc.loginResult = it }
        val harness = ClustersHarness(oidc, root = Route.Clusters, localNetwork = network)
        harness.seed(oidcCluster.copy(loginRedirect = redirect))
        harness.seed(Fixtures.cluster(id = "stg", name = "staging", code = "STG", auth = AuthRef.Oidc(identity.id)))
        harness.seed(identity)
        return drive { scope ->
            val viewModel = harness.login(scope, oidcCluster.id, saved)
            viewModel.state to {
                if (allowed) viewModel.onIntent(ClusterLoginIntent.AllowServer)
                if (loginResult != null) viewModel.onIntent(ClusterLoginIntent.Login)
            }
        }
    }
}
