package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TlsPreview
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterScreen
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustScreen
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustState
import io.github.johnnycube.pock8s.feature.clusters.trust.TrustPhase
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test

/** What decides whose certificate is accepted is on the import review and on the trust screen, before anything is pinned. */
@OptIn(ExperimentalTestApi::class)
class TrustFactsTest {
    private val variant = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)

    private fun shows(vararg texts: String, not: List<String> = emptyList(), content: @Composable () -> Unit) =
        runDesktopComposeUiTest(width = 400, height = 2000, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            setContent { Themed(variant) { content() } }
            waitForIdle()
            texts.forEach { onNode(hasText(it, substring = true), useUnmergedTree = true).assertExists("'$it' is missing") }
            not.forEach { onNode(hasText(it, substring = true), useUnmergedTree = true).assertDoesNotExist() }
        }

    /** Regression: `tls-server-name` replaces the host the certificate is checked for, and neither screen said so. */
    @Test
    fun theReviewShowsTheNameTheCertificateIsCheckedFor() {
        val state = ClustersSamples.addReviewOf(
            Fixtures.tokenContext("lab").copy(tls = TlsPreview(TlsPreviewMode.SYSTEM_ROOTS, serverName = "evil.example.net")),
        )
        shows("evil.example.net", "tls-server-name") { AddClusterScreen(state, onIntent = {}) }
    }

    @Test
    fun aContextThatDoesNotVerifyTlsClaimsNoCheckedName() {
        val state = ClustersSamples.addReviewOf(
            Fixtures.tokenContext("lab").copy(tls = TlsPreview(TlsPreviewMode.INSECURE_SKIP_VERIFY, serverName = "evil.example.net")),
        )
        shows(not = listOf("evil.example.net")) { AddClusterScreen(state, onIntent = {}) }
    }

    @Test
    fun theTrustScreenShowsTheNameTheCertificateIsCheckedFor() = shows("evil.example.net", "tls-server-name") {
        ServerTrustScreen(trust(TrustRoots.System, "evil.example.net"), onIntent = {})
    }

    /**
     * A given CA cannot be replaced in the app, and the screen offered only a Retry that fails again. The CA came with
     * a kubeconfig or was pasted into the add form; the app does not keep which, so the text holds for both.
     */
    @Test
    fun aRenewedCaSaysWhatToDoWhereverItCameFrom() = shows(
        "was given when the cluster was added",
        "remove the cluster",
        "add it again with the new CA or kubeconfig",
        not = listOf("came with the kubeconfig"),
    ) {
        ServerTrustScreen(untrusted(TrustRoots.CustomCa(PEM)), onIntent = {})
    }

    @Test
    fun aClusterOnTheSystemCasIsNotToldToAddItAgain() = shows(not = listOf("add it again")) {
        ServerTrustScreen(untrusted(TrustRoots.System), onIntent = {})
    }

    /** The mode is a setting, not the result of a check that has not run or has just failed. */
    @Test
    fun theTlsModeDoesNotClaimAResult() = shows(not = listOf("TLS verified")) {
        ServerTrustScreen(ClustersSamples.trustChanged(), onIntent = {})
    }

    /** Which cluster is being trusted: at twice the font size its name had no width between the code and the environment. */
    @Test
    fun theNameOfTheClusterIsReadableInLargeText() = runDesktopComposeUiTest(
        width = ScreenshotMatrix.LARGE_FONT_WIDTH,
        height = 2000,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, ScreenshotMatrix.LARGE_FONT_SCALE)) {
                Themed(variant) { ServerTrustScreen(ClustersSamples.trustFirstUse(), onIntent = {}) }
            }
        }
        waitForIdle()
        onNode(hasText("prod-frankfurt"), useUnmergedTree = true).assertWidthIsAtLeast(150.dp)
    }

    private fun trust(roots: TrustRoots, serverName: String? = null): ServerTrustState =
        ClustersSamples.trustOf(TlsMode.Verified(roots, serverName, ClustersSamples.first))

    private fun untrusted(roots: TrustRoots): ServerTrustState = trust(roots).copy(phase = TrustPhase.Failed(KubeFailure.TlsUntrusted()))

    private companion object {
        const val PEM = "-----BEGIN CERTIFICATE-----\nMA==\n-----END CERTIFICATE-----\n"
    }
}
