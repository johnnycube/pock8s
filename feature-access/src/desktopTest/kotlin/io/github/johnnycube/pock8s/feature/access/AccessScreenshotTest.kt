package io.github.johnnycube.pock8s.feature.access

import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test

/**
 * My Access for the three roles of the acceptance tests (backlog M4-3) and its other states, at compact, medium and
 * expanded width in light and dark (CONTRIBUTING.md, testing rules).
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
