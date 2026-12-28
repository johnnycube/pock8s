package io.github.johnnycube.pock8s.feature.helm

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test

/** The Helm screens at compact, medium and expanded width in light and dark, and with large text (CONTRIBUTING.md, "Tests"). */
class HelmScreenshotTest {
    @Test
    fun list() = ScreenshotMatrix.capture("helm-list") { HelmListScreen(HelmScreens.list(), onIntent = {}) }

    @Test
    fun listLargeFont() = ScreenshotMatrix.captureLargeFont("helm-list", height = 1800) {
        HelmListScreen(HelmScreens.list(), onIntent = {})
    }

    @Test
    fun listLabelsOnly() =
        ScreenshotMatrix.capture("helm-list-labels-only", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
            HelmListScreen(HelmScreens.labelsOnlyList(), onIntent = {})
        }

    @Test
    fun listEmpty() = ScreenshotMatrix.capture("helm-list-empty", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        HelmListScreen(HelmScreens.emptyList(), onIntent = {})
    }

    @Test
    fun listFailed() = ScreenshotMatrix.capture("helm-list-failed", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        HelmListScreen(
            HelmListState("homelab", NamespaceScope.Named("team-a"), HelmListPhase.Failed(KubeFailure.Unreachable("connection refused"))),
            onIntent = {},
        )
    }

    @Test
    fun listForbidden() =
        ScreenshotMatrix.capture("helm-list-forbidden", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
            HelmListScreen(HelmScreens.forbiddenList(), onIntent = {})
        }

    @Test
    fun overview() = ScreenshotMatrix.capture("helm-release") { HelmReleaseScreen(HelmScreens.state(HelmTab.OVERVIEW), onIntent = {}) }

    /** An earlier revision, with the command that rolls back to it. */
    @Test
    fun overviewOfAnEarlierRevision() = ScreenshotMatrix.capture("helm-release-earlier", sizes = listOf(ScreenshotSize.COMPACT)) {
        HelmReleaseScreen(HelmScreens.earlier(), onIntent = {})
    }

    @Test
    fun overviewLargeFont() = ScreenshotMatrix.captureLargeFont("helm-release", height = 3000) {
        HelmReleaseScreen(HelmScreens.state(HelmTab.OVERVIEW), onIntent = {})
    }

    @Test
    fun history() = ScreenshotMatrix.capture("helm-history") { HelmReleaseScreen(HelmScreens.state(HelmTab.HISTORY), onIntent = {}) }

    /** Open and Diff under every row's text at 320 dp with large text, whole words, nothing cut. */
    @Test
    fun historyLargeFont() = ScreenshotMatrix.captureLargeFont("helm-history", height = 2000) {
        HelmReleaseScreen(HelmScreens.state(HelmTab.HISTORY), onIntent = {})
    }

    @Test
    fun manifest() = ScreenshotMatrix.capture("helm-manifest") { HelmReleaseScreen(HelmScreens.state(HelmTab.MANIFEST), onIntent = {}) }

    @Test
    fun withheld() = ScreenshotMatrix.capture("helm-manifest-withheld") { HelmReleaseScreen(HelmScreens.withheld(), onIntent = {}) }

    @Test
    fun withheldLargeFont() = ScreenshotMatrix.captureLargeFont("helm-manifest-withheld", height = 1600) {
        HelmReleaseScreen(HelmScreens.withheld(), onIntent = {})
    }

    @Test
    fun diff() = ScreenshotMatrix.capture("helm-diff") { HelmReleaseScreen(HelmScreens.diff(), onIntent = {}) }

    @Test
    fun diffSideBySide() = ScreenshotMatrix.capture("helm-diff-side", sizes = listOf(ScreenshotSize.EXPANDED)) {
        HelmReleaseScreen(HelmScreens.diff().copy(diffView = HelmDiffView.SIDE_BY_SIDE), onIntent = {})
    }

    @Test
    fun diffWithheld() = ScreenshotMatrix.capture("helm-diff-withheld", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        HelmReleaseScreen(HelmScreens.diffWithheld(), onIntent = {})
    }

    @Test
    fun valuesClosed() = ScreenshotMatrix.capture("helm-values-closed") { HelmReleaseScreen(HelmScreens.valuesClosed(), onIntent = {}) }

    @Test
    fun revealed() = ScreenshotMatrix.capture("helm-values-revealed") { HelmReleaseScreen(HelmScreens.revealed(), onIntent = {}) }

    @Test
    fun revealedLargeFont() = ScreenshotMatrix.captureLargeFont("helm-values-revealed", height = 2400) {
        HelmReleaseScreen(HelmScreens.revealed(), onIntent = {})
    }
}
