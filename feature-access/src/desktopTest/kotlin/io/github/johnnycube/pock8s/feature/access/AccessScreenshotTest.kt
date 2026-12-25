package io.github.johnnycube.pock8s.feature.access

import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * My Access for the three test roles and its other states, at compact, medium and expanded width in light and dark
 * (CONTRIBUTING.md, "Tests").
 */
class AccessScreenshotTest {
    private val compactAndExpanded = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)

    @Test
    fun clusterAdmin() = ScreenshotMatrix.capture("access-cluster-admin") {
        AccessScreen(AccessFixtures.of(AccessRoles.clusterAdmin), onIntent = {})
    }

    @Test
    fun namespaceViewer() = ScreenshotMatrix.capture("access-namespace-viewer") {
        AccessScreen(AccessFixtures.of(AccessRoles.namespaceViewer), onIntent = {})
    }

    @Test
    fun namespaceViewerLargeFont() = ScreenshotMatrix.captureLargeFont("access-namespace-viewer", height = 3600) {
        AccessScreen(AccessFixtures.of(AccessRoles.namespaceViewer), onIntent = {})
    }

    /** Beside the title and the count it had room for one letter. */
    @Test
    fun theNamespaceHasItsOwnLineInLargeText() {
        val state = AccessFixtures.of(AccessRoles.namespaceViewer)
        ScreenshotMatrix.renderWindow(320, 1700, fontScale = 2f, content = { AccessScreen(state, onIntent = {}) }) {
            val title = onNodeWithText("My access").getUnclippedBoundsInRoot()
            val place = onNodeWithText("${state.namespace} · ${state.cluster}").getUnclippedBoundsInRoot()
            assertEquals(title.left, place.left)
            assertTrue(place.top >= title.bottom)
        }
    }

    @Test
    fun narrowRole() = ScreenshotMatrix.capture("access-narrow-role") {
        AccessScreen(AccessFixtures.of(AccessRoles.narrow), onIntent = {})
    }

    /** Long names wrap where they have parts, and a permission for named objects shows its names (`resourceNames`). */
    @Test
    fun longNames() = ScreenshotMatrix.capture("access-long-names") { AccessScreen(AccessFixtures.longNames(), onIntent = {}) }

    /** Spec, "RBAC-aware UI": an incomplete rules review shows as unknown. */
    @Test
    fun incomplete() = ScreenshotMatrix.capture("access-incomplete") { AccessScreen(AccessFixtures.incomplete(), onIntent = {}) }

    /** Spec, "Loading and waiting": placeholders in the rows' geometry under the activity bar. */
    @Test
    fun loading() = ScreenshotMatrix.capture("access-loading") { AccessScreen(AccessFixtures.loading(), onIntent = {}) }

    @Test
    fun refreshing() = ScreenshotMatrix.capture("access-refreshing", sizes = compactAndExpanded) {
        AccessScreen(AccessFixtures.refreshing(), onIntent = {})
    }

    @Test
    fun empty() = ScreenshotMatrix.capture("access-empty", sizes = compactAndExpanded) {
        AccessScreen(AccessFixtures.empty(), onIntent = {})
    }

    @Test
    fun failed() = ScreenshotMatrix.capture("access-failed", sizes = compactAndExpanded) {
        AccessScreen(AccessFixtures.failed(), onIntent = {})
    }

    @Test
    fun loginRequired() = ScreenshotMatrix.capture("access-login-required", sizes = compactAndExpanded) {
        AccessScreen(AccessFixtures.loginRequired(), onIntent = {})
    }
}
