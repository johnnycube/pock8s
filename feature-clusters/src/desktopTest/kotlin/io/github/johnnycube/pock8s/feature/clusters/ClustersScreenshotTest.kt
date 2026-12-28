package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.HoldAnswer
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TlsPreview
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterScreen
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterState
import io.github.johnnycube.pock8s.feature.clusters.credential.ClusterCredentialScreen
import io.github.johnnycube.pock8s.feature.clusters.credential.ConfirmIdentityScreen
import io.github.johnnycube.pock8s.feature.clusters.list.ClusterListScreen
import io.github.johnnycube.pock8s.feature.clusters.list.ListTags
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginScreen
import io.github.johnnycube.pock8s.feature.clusters.login.LoginPhase
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsScreen
import io.github.johnnycube.pock8s.feature.clusters.settings.ConfirmationState
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustScreen
import io.github.johnnycube.pock8s.feature.clusters.trust.TrustPhase
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.standsOnOneLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The screenshot matrix of every cluster screen: compact, medium and expanded, dark and light. */
class ClustersScreenshotTest {
    private fun add(name: String, state: AddClusterState) = ScreenshotMatrix.capture(name) { AddClusterScreen(state, onIntent = {}) }

    @Test
    fun addChoose() = add("add-choose", ClustersSamples.addChoose())

    @Test
    fun addChooseLargeFont() = ScreenshotMatrix.captureLargeFont("add-choose", height = 2400) {
        AddClusterScreen(ClustersSamples.addChoose(), onIntent = {})
    }

    @Test
    fun addChooseCameraSettings() = add("add-choose-camera-settings", ClustersSamples.addChooseCameraSettings())

    @Test
    fun addChooseCameraSettingsLargeFont() = ScreenshotMatrix.captureLargeFont("add-choose-camera-settings", height = 3000) {
        AddClusterScreen(ClustersSamples.addChooseCameraSettings(), onIntent = {})
    }

    @Test
    fun addChooseScanTooLarge() = add("add-choose-scan-too-large", ClustersSamples.addChooseScanTooLarge())

    @Test
    fun addChooseScanTooLargeLargeFont() = ScreenshotMatrix.captureLargeFont("add-choose-scan-too-large", height = 3200) {
        AddClusterScreen(ClustersSamples.addChooseScanTooLarge(), onIntent = {})
    }

    @Test
    fun addPaste() = add("add-paste", ClustersSamples.addPaste())

    /** Too long to lay out as dots: the field says how much it holds. */
    @Test
    fun addPasteLarge() = ScreenshotMatrix.capture("add-paste-large", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.MEDIUM)) {
        AddClusterScreen(ClustersSamples.addPasteLarge(), onIntent = {})
    }

    @Test
    fun addPasteLargeLargeFont() = ScreenshotMatrix.captureLargeFont("add-paste-large") {
        AddClusterScreen(ClustersSamples.addPasteLarge(), onIntent = {})
    }

    @Test
    fun addPasteLargeSideways() = ScreenshotMatrix.captureSideways("add-paste-large") {
        AddClusterScreen(ClustersSamples.addPasteLarge(), onIntent = {})
    }

    /** A certificate and a token over the limit: both fields are empty and say why. */
    @Test
    fun addManualTooLarge() = ScreenshotMatrix.capture(
        "add-manual-too-large",
        sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.MEDIUM),
        height = 1500,
    ) {
        AddClusterScreen(ClustersSamples.addManualTooLarge(), onIntent = {})
    }

    @Test
    fun addManualTooLargeLargeFont() = ScreenshotMatrix.captureLargeFont("add-manual-too-large", height = 3600) {
        AddClusterScreen(ClustersSamples.addManualTooLarge(), onIntent = {})
    }

    @Test
    fun addManual() = add("add-manual", ClustersSamples.addManual())

    @Test
    fun addManualHomelab() = add("add-manual-homelab", ClustersSamples.addManualHomelab())

    /** Spec, "Loading and waiting": the button that started the request shows it runs, at its own size. */
    @Test
    fun addManualBusy() = ScreenshotMatrix.capture("add-manual-busy", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        AddClusterScreen(ClustersSamples.addManual().copy(busy = true), onIntent = {})
    }

    @Test
    fun addReview() = add("add-review", ClustersSamples.addReview())

    /** A homelab context whose name says nothing is suggested as production: its insecure choice says how to get it. */
    @Test
    fun addReviewBlocked() = add("add-review-blocked", ClustersSamples.addReviewBlocked())

    @Test
    fun addReviewBlockedLargeFont() = ScreenshotMatrix.captureLargeFont("add-review-blocked", height = 2400) {
        AddClusterScreen(ClustersSamples.addReviewBlocked(), onIntent = {})
    }

    @Test
    fun addReviewScanned() = add("add-review-scanned", ClustersSamples.addReviewScanned())

    @Test
    fun addReviewScannedLargeFont() = ScreenshotMatrix.captureLargeFont("add-review-scanned", height = 2000) {
        AddClusterScreen(ClustersSamples.addReviewScanned(), onIntent = {})
    }

    @Test
    fun addDone() = add("add-done", ClustersSamples.addDone())

    @Test
    fun trustFirstUse() {
        val state = ClustersSamples.trustFirstUse()
        ScreenshotMatrix.capture("trust-first-use") { ServerTrustScreen(state, onIntent = {}) }
    }

    @Test
    fun trustChanged() {
        val state = ClustersSamples.trustChanged()
        ScreenshotMatrix.capture("trust-ca-changed") { ServerTrustScreen(state, onIntent = {}) }
    }

    /** Fingerprints wrap between their groups, so every group is whole at 200 % too. */
    @Test
    fun trustFirstUseLargeFont() = ScreenshotMatrix.captureLargeFont("trust-first-use", height = 2200) {
        ServerTrustScreen(ClustersSamples.trustFirstUse(), onIntent = {})
    }

    @Test
    fun trustChangedLargeFont() = ScreenshotMatrix.captureLargeFont("trust-ca-changed", height = 3000) {
        ServerTrustScreen(ClustersSamples.trustChanged(), onIntent = {})
    }

    /** `tls-server-name` says whose certificate is accepted, before the CA is pinned. */
    @Test
    fun trustOtherName() = ScreenshotMatrix.capture("trust-server-name", sizes = listOf(ScreenshotSize.COMPACT)) {
        ServerTrustScreen(ClustersSamples.trustOf(TlsMode.Verified(TrustRoots.System, OTHER_NAME)), onIntent = {})
    }

    @Test
    fun reviewOtherName() = ScreenshotMatrix.capture("add-review-server-name", sizes = listOf(ScreenshotSize.COMPACT)) {
        val context = Fixtures.tokenContext("lab-reader").copy(tls = TlsPreview(TlsPreviewMode.CUSTOM_CA, serverName = OTHER_NAME))
        AddClusterScreen(ClustersSamples.addReviewOf(context), onIntent = {})
    }

    /** The CA of a kubeconfig is not replaced here, and the screen says what to do when it was renewed. */
    @Test
    fun trustKubeconfigCaRenewed() = ScreenshotMatrix.capture("trust-ca-renewed") {
        val state = ClustersSamples.trustOf(TlsMode.Verified(TrustRoots.CustomCa("-----BEGIN CERTIFICATE-----")))
        ServerTrustScreen(state.copy(phase = TrustPhase.Failed(KubeFailure.TlsUntrusted())), onIntent = {})
    }

    /** Android 17, before the first connection to a LAN cluster: the explanation, then the system dialog on the tap. */
    @Test
    fun trustLocalNetwork() {
        val state = ClustersSamples.trustLocalNetwork(LocalNetworkPermission.NOT_ASKED)
        ScreenshotMatrix.capture("trust-local-network") { ServerTrustScreen(state, onIntent = {}) }
    }

    @Test
    fun trustLocalNetworkDenied() {
        val state = ClustersSamples.trustLocalNetwork(LocalNetworkPermission.DENIED)
        ScreenshotMatrix.capture("trust-local-network-denied") { ServerTrustScreen(state, onIntent = {}) }
    }

    /** "Don't ask again": only the app's settings are left. */
    @Test
    fun trustLocalNetworkBlocked() {
        val state = ClustersSamples.trustLocalNetwork(LocalNetworkPermission.DENIED_PERMANENTLY)
        ScreenshotMatrix.capture("trust-local-network-blocked") { ServerTrustScreen(state, onIntent = {}) }
    }

    @Test
    fun loginConsent() {
        val state = ClustersSamples.loginConsent()
        ScreenshotMatrix.capture("login-consent") { ClusterLoginScreen(state, onIntent = {}) }
    }

    @Test
    fun loginConsentBusy() {
        val state = ClustersSamples.loginConsent().copy(consentBusy = true)
        ScreenshotMatrix.capture("login-consent-busy") { ClusterLoginScreen(state, onIntent = {}) }
    }

    @Test
    fun loginWaitingForTheBrowser() {
        val state = ClustersSamples.loginActive().copy(phase = LoginPhase.Waiting)
        ScreenshotMatrix.capture("login-waiting") { ClusterLoginScreen(state, onIntent = {}) }
    }

    @Test
    fun trustChecking() {
        val state = ClustersSamples.trustFirstUse().copy(phase = TrustPhase.Checking, busy = true)
        ScreenshotMatrix.capture("trust-checking", sizes = listOf(ScreenshotSize.COMPACT)) { ServerTrustScreen(state, onIntent = {}) }
    }

    /** Through the pock8s link the app opens again by itself, so the wait says that instead of "return here". */
    @Test
    fun loginWaitingForTheAppLink() {
        val state = ClustersSamples.loginWaitingAppLink().copy(phase = LoginPhase.Waiting)
        ScreenshotMatrix.capture("login-waiting-app-link") { ClusterLoginScreen(state, onIntent = {}) }
    }

    /** The pock8s link never opened the app: the stage names the address and both ways out. */
    @Test
    fun loginFailedAppLink() {
        val state = ClustersSamples.loginFailedAppLink()
        ScreenshotMatrix.capture("login-failed-app-link") { ClusterLoginScreen(state, onIntent = {}) }
    }

    @Test
    fun loginActive() {
        val state = ClustersSamples.loginActive()
        ScreenshotMatrix.capture("login-active") { ClusterLoginScreen(state, onIntent = {}) }
    }

    /** A lock (screen off) cut the login short: after the unlock the screen says so and offers it again. */
    @Test
    fun loginInterrupted() {
        val state = ClustersSamples.loginInterrupted()
        ScreenshotMatrix.capture("login-interrupted") { ClusterLoginScreen(state, onIntent = {}) }
    }

    /** A login that stopped names the stage and what to do: here the user came back to the app too late. */
    @Test
    fun loginFailed() {
        val state = ClustersSamples.loginFailed()
        ScreenshotMatrix.capture("login-failed") { ClusterLoginScreen(state, onIntent = {}) }
    }

    /** The identity provider is on the LAN, on Android 17: why the app asks, then the system dialog on the tap. */
    @Test
    fun loginLocalNetwork() {
        val state = ClustersSamples.loginLocalNetwork(LocalNetworkPermission.NOT_ASKED)
        ScreenshotMatrix.capture("login-local-network") { ClusterLoginScreen(state, onIntent = {}) }
    }

    /** "Don't ask again": only the app's settings are left. */
    @Test
    fun loginLocalNetworkBlocked() {
        val state = ClustersSamples.loginLocalNetwork(LocalNetworkPermission.DENIED_PERMANENTLY)
        ScreenshotMatrix.capture("login-local-network-blocked") { ClusterLoginScreen(state, onIntent = {}) }
    }

    /** Same issuer, client and scopes as a stored login: said, with the clusters that use it. And one that skips verification. */
    @Test
    fun addReviewSameLogin() = add("add-review-same-login", ClustersSamples.addReviewSameLogin())

    @Test
    fun addReviewIssuerDiffers() = add("add-review-issuer-differs", ClustersSamples.addReviewIssuerDiffers())

    /** Android ended the app while the browser was open: the next screen says the login was lost, once. */
    @Test
    fun loginLost() {
        val state = ClustersSamples.loginLost()
        ScreenshotMatrix.capture("login-lost") { ClusterLoginScreen(state, onIntent = {}) }
    }

    /** A login lost with the process next to an active session: the session stays the status, the loss is said under it. */
    @Test
    fun loginLostUnderSession() {
        val state = ClustersSamples.loginLostUnderSession()
        ScreenshotMatrix.capture("login-lost-under-session") { ClusterLoginScreen(state, onIntent = {}) }
    }

    /** A new login failed while the old session still works: both are on screen, the failure with its stage. */
    @Test
    fun loginReloginFailed() {
        val state = ClustersSamples.loginReloginFailed()
        ScreenshotMatrix.capture("login-relogin-failed") { ClusterLoginScreen(state, onIntent = {}) }
    }

    @Test
    fun settings() {
        val state = ClustersSamples.settings()
        // Tall enough for the whole page, the login section and the redirect URI of the pock8s link included.
        ScreenshotMatrix.capture("cluster-settings", height = 2700) { ClusterSettingsScreen(state, onIntent = {}) }
    }

    /**
     * The cluster opted into the pock8s link: the checkbox is on, the explanation names the address. Tall, so the login
     * section below the server shows on a phone too.
     */
    @Test
    fun settingsAppLink() {
        val state = ClustersSamples.settings(redirect = RedirectStyle.APP_LINK)
        ScreenshotMatrix.capture("cluster-settings-app-link", height = 2700) { ClusterSettingsScreen(state, onIntent = {}) }
    }

    /** At twice the font size the setting, its explanation and the address wrap and nothing is cut. */
    @Test
    fun settingsAppLinkLargeFont() {
        val state = ClustersSamples.settings(redirect = RedirectStyle.APP_LINK)
        ScreenshotMatrix.captureLargeFont("cluster-settings-app-link", height = 4600) { ClusterSettingsScreen(state, onIntent = {}) }
    }

    /** The typed answer chosen instead of the hold. */
    @Test
    fun settingsConfirm() {
        val state = ClustersSamples.settings(confirmation = ConfirmationState(HoldAnswer.TYPE))
        ScreenshotMatrix.capture("cluster-settings-confirm", height = 2700) { ClusterSettingsScreen(state, onIntent = {}) }
    }

    @Test
    fun settingsConfirmLargeFont() {
        val state = ClustersSamples.settings(confirmation = ConfirmationState(HoldAnswer.TYPE))
        ScreenshotMatrix.captureLargeFont("cluster-settings-confirm", height = 6000) { ClusterSettingsScreen(state, onIntent = {}) }
    }

    /** Settings that cannot be read: the name is typed, and no choice can be made, nor one about the charts. */
    @Test
    fun settingsConfirmDamaged() {
        val state = ClustersSamples.settings(damaged = true)
        ScreenshotMatrix.capture("cluster-settings-confirm-damaged", sizes = listOf(ScreenshotSize.COMPACT), height = 2700) {
            ClusterSettingsScreen(state, onIntent = {})
        }
    }

    /** The charts' section with a Prometheus found by itself, and the three choices. */
    @Test
    fun settingsPrometheus() {
        val state = ClustersSamples.settings(charts = ClustersSamples.chartsFound)
        ScreenshotMatrix.capture("cluster-settings-prometheus", height = 2700) { ClusterSettingsScreen(state, onIntent = {}) }
    }

    /** At twice the font size the choices, the status and the hint wrap and nothing is cut. */
    @Test
    fun settingsPrometheusLargeFont() {
        val state = ClustersSamples.settings(charts = ClustersSamples.chartsFound)
        ScreenshotMatrix.captureLargeFont("cluster-settings-prometheus", height = 6700) { ClusterSettingsScreen(state, onIntent = {}) }
    }

    /** The user's own endpoint, which does not answer, and a port that is none. */
    @Test
    fun settingsPrometheusCustom() {
        val state = ClustersSamples.settings(charts = ClustersSamples.chartsCustom)
        ScreenshotMatrix.capture("cluster-settings-prometheus-custom", height = 3300) { ClusterSettingsScreen(state, onIntent = {}) }
    }

    /** Custom was just chosen: the section says what is missing, and there is nothing to check yet. */
    @Test
    fun settingsPrometheusNoService() = ScreenshotMatrix.capture(
        "cluster-settings-prometheus-no-service",
        sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.MEDIUM),
        height = 3100,
    ) {
        ClusterSettingsScreen(ClustersSamples.settings(charts = ClustersSamples.chartsNoService), onIntent = {})
    }

    @Test
    fun settingsPrometheusNoServiceLargeFont() =
        ScreenshotMatrix.captureLargeFont("cluster-settings-prometheus-no-service", height = 8100) {
            ClusterSettingsScreen(ClustersSamples.settings(charts = ClustersSamples.chartsNoService), onIntent = {})
        }

    /** Several Services found: each with its own button, and none read. */
    @Test
    fun settingsPrometheusSeveral() {
        val state = ClustersSamples.settings(charts = ClustersSamples.chartsSeveral)
        ScreenshotMatrix.capture("cluster-settings-prometheus-several", height = 3100) { ClusterSettingsScreen(state, onIntent = {}) }
    }

    @Test
    fun settingsRemove() {
        val state = ClustersSamples.settings(confirmRemove = true)
        ScreenshotMatrix.capture("cluster-settings-remove") { ClusterSettingsScreen(state, onIntent = {}) }
    }

    /** The demo cluster: no name to change, no server, no login, no charts; and what its removal does. */
    @Test
    fun settingsDemo() {
        val state = ClustersSamples.demoSettings()
        ScreenshotMatrix.capture("cluster-settings-demo", height = 1700) { ClusterSettingsScreen(state, onIntent = {}) }
    }

    @Test
    fun settingsDemoLargeFont() {
        val state = ClustersSamples.demoSettings()
        ScreenshotMatrix.captureLargeFont("cluster-settings-demo", height = 3600) { ClusterSettingsScreen(state, onIntent = {}) }
    }

    @Test
    fun settingsDemoRemove() {
        val state = ClustersSamples.demoSettings(confirmRemove = true)
        ScreenshotMatrix.capture("cluster-settings-demo-remove") { ClusterSettingsScreen(state, onIntent = {}) }
        ScreenshotMatrix.captureLargeFont("cluster-settings-demo-remove", height = 1200) { ClusterSettingsScreen(state, onIntent = {}) }
    }

    @Test
    fun listEmpty() {
        val state = ClustersSamples.emptyList()
        ScreenshotMatrix.capture("cluster-list-empty") { ClusterListScreen(state, onIntent = {}, onBack = {}) }
    }

    @Test
    fun listEmptyLargeFont() {
        val state = ClustersSamples.emptyList(demoFailed = true)
        ScreenshotMatrix.captureLargeFont("cluster-list-empty", height = 900) { ClusterListScreen(state, onIntent = {}, onBack = {}) }
    }

    @Test
    fun listWithDemo() {
        val state = ClustersSamples.listWithDemo()
        ScreenshotMatrix.capture("cluster-list-demo") { ClusterListScreen(state, onIntent = {}, onBack = {}) }
        ScreenshotMatrix.captureLargeFont("cluster-list-demo", height = 1100) { ClusterListScreen(state, onIntent = {}, onBack = {}) }
    }

    @Test
    fun list() {
        val state = ClustersSamples.list()
        ScreenshotMatrix.capture("cluster-list") { ClusterListScreen(state, onIntent = {}, onBack = {}) }
    }

    /** A cluster's code stays one word, and its name is whole. */
    @Test
    fun listLargeFont() {
        val state = ClustersSamples.list()
        ScreenshotMatrix.captureLargeFont("cluster-list", height = 1300) { ClusterListScreen(state, onIntent = {}, onBack = {}) }
    }

    @Test
    fun aCodeInTheListStaysOnOneLineInLargeText() {
        val state = ClustersSamples.list()
        ScreenshotMatrix.renderWindow(320, 1300, fontScale = 2f, content = { ClusterListScreen(state, onIntent = {}, onBack = {}) }) {
            state.clusters.forEach { cluster ->
                val node = onAllNodes(hasText(cluster.code), useUnmergedTree = true).onFirst().fetchSemanticsNode()
                assertTrue(node.standsOnOneLine(), cluster.code)
            }
        }
    }

    /** Beside the square's pattern, at every width: before, only a wide window wrote the word. */
    @Test
    fun aClusterInTheListHasItsEnvironmentInWordsOnce() {
        val state = ClustersSamples.list()
        val cells = ScreenshotSize.entries.map { Triple(it.width, 1300, 1f) } + Triple(320, 1300, 2f)
        for ((width, height, fontScale) in cells) {
            ScreenshotMatrix.renderWindow(width, height, fontScale = fontScale, content = {
                ClusterListScreen(state, onIntent = {}, onBack = {})
            }) {
                state.clusters.forEach { cluster ->
                    val word = cluster.environment.name.lowercase().replaceFirstChar { it.uppercase() }
                    val row = hasTestTag(ListTags.row(cluster.code))
                    val drawn = onNode(hasText(word) and hasAnyAncestor(row), useUnmergedTree = true).fetchSemanticsNode()
                    assertTrue(drawn.standsOnOneLine(), "$word at $width, $fontScale")
                    // The word beside the row on a wide window is a stop of its own.
                    val heard = onAllNodes(row or hasAnyAncestor(row)).fetchSemanticsNodes().map { it.config }.flatMap { said ->
                        said.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                            said.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                    }
                    assertEquals(1, heard.count { it == word }, "$width: $heard")
                }
            }
        }
    }

    /** How the server is checked is an icon alone on a phone, so it grows as the words around it do. */
    @Test
    fun theMarksInTheListGrowWithTheText() {
        val state = ClustersSamples.list()
        for ((fontScale, size) in listOf(1f to 16.dp, 2f to 32.dp)) {
            ScreenshotMatrix.renderWindow(320, 1300, fontScale = fontScale, content = {
                ClusterListScreen(state, onIntent = {}, onBack = {})
            }) {
                for (mark in listOf("CA pinned", "CA not confirmed", "Insecure")) {
                    val drawn = onNode(hasContentDescription(mark), useUnmergedTree = true).getUnclippedBoundsInRoot()
                    assertEquals(size, drawn.right - drawn.left, "$mark at $fontScale")
                }
            }
        }
    }

    /** Beside the code and the icons an address broke after every eight characters. */
    @Test
    fun aServerInTheListHasTheRowsWidthInLargeText() {
        val state = ClustersSamples.list()
        ScreenshotMatrix.renderWindow(320, 1300, fontScale = 2f, content = { ClusterListScreen(state, onIntent = {}, onBack = {}) }) {
            state.clusters.forEach { cluster ->
                val row = onNodeWithTag(ListTags.row(cluster.code)).getUnclippedBoundsInRoot()
                val server = onNodeWithText(cluster.server, useUnmergedTree = true).getUnclippedBoundsInRoot()
                val code = onNodeWithText(cluster.code, useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertEquals(row.left, server.left, cluster.code)
                assertTrue(server.top >= code.bottom, cluster.code)
            }
        }
    }

    @Test
    fun confirmIdentity() = ScreenshotMatrix.capture("confirm-identity") {
        ConfirmIdentityScreen(ClustersSamples.confirmIdentity(), onIntent = {})
    }

    @Test
    fun confirmIdentityFailedLargeFont() = ScreenshotMatrix.captureLargeFont("confirm-identity-failed", height = 2300) {
        ConfirmIdentityScreen(ClustersSamples.confirmIdentity(KubeFailure.TooManyTries), onIntent = {})
    }

    @Test
    fun credentialToken() = ScreenshotMatrix.capture("credential-token") {
        ClusterCredentialScreen(ClustersSamples.credentialToken(), onIntent = {})
    }

    @Test
    fun credentialTokenLargeFont() = ScreenshotMatrix.captureLargeFont("credential-token", height = 2600) {
        ClusterCredentialScreen(ClustersSamples.credentialToken(), onIntent = {})
    }

    @Test
    fun credentialSeveral() = ScreenshotMatrix.capture("credential-several") {
        ClusterCredentialScreen(ClustersSamples.credentialSeveral(), onIntent = {})
    }

    @Test
    fun credentialOne() = ScreenshotMatrix.capture("credential-one") {
        ClusterCredentialScreen(ClustersSamples.credentialOne(), onIntent = {})
    }

    @Test
    fun credentialNoMatch() = ScreenshotMatrix.capture("credential-no-match") {
        ClusterCredentialScreen(ClustersSamples.credentialNoMatch(), onIntent = {})
    }

    private companion object {
        const val OTHER_NAME = "kubernetes-api.platform-team.eu-central-1.internal.cluster-17.example.com"
    }
}
