package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlSamples
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test

/** The detail's tabs and states at compact, medium and expanded width in light and dark (CONTRIBUTING.md, testing rules). */
class DetailScreenshotTest {
    @Test
    fun deploymentOverview() = ScreenshotMatrix.capture("detail-deployment") {
        DetailFixtures.Screen(DetailFixtures.deploymentOverview(), it.size)
    }

    @Test
    fun unknownCrdOverview() = ScreenshotMatrix.capture("detail-crd") { DetailFixtures.Screen(DetailFixtures.widgetOverview(), it.size) }

    @Test
    fun podOverviewWithOwnerChain() = ScreenshotMatrix.capture("detail-pod") {
        DetailFixtures.Screen(DetailFixtures.podOverview(), it.size)
    }

    @Test
    fun podContainers() = ScreenshotMatrix.capture("detail-containers") {
        DetailFixtures.Screen(DetailFixtures.podOverview(DetailTab.CONTAINERS), it.size)
    }

    @Test
    fun logsDenied() = ScreenshotMatrix.capture("detail-logs-denied", sizes = listOf(ScreenshotSize.COMPACT)) {
        DetailFixtures.Screen(DetailFixtures.logsDenied(), it.size)
    }

    /**
     * Backlog M4-3, "three test roles render as specified": a deployment for cluster-admin, a namespace viewer and the
     * narrow role, which scales but may not restart, edit, delete or read the log.
     */
    @Test
    fun deploymentOfTheThreeRoles() = mapOf(
        "cluster-admin" to AccessRoles.clusterAdmin,
        "namespace-viewer" to AccessRoles.namespaceViewer,
        "narrow-role" to AccessRoles.narrow,
    ).forEach { (name, role) ->
        ScreenshotMatrix.capture("detail-deployment-$name") { DetailFixtures.Screen(DetailFixtures.deploymentAs(role), it.size) }
    }

    @Test
    fun events() = ScreenshotMatrix.capture("detail-events") { DetailFixtures.Screen(DetailFixtures.deploymentEvents(), it.size) }

    @Test
    fun yaml() = ScreenshotMatrix.capture("detail-yaml") { DetailFixtures.Screen(DetailFixtures.deploymentYaml(), it.size) }

    @Test
    fun largeYaml() = ScreenshotMatrix.capture("detail-yaml-large", sizes = listOf(ScreenshotSize.EXPANDED)) {
        DetailFixtures.Screen(DetailFixtures.deploymentYaml(YamlSamples.large(5_000)), it.size)
    }

    @Test
    fun secretMasked() = ScreenshotMatrix.capture("detail-secret", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        DetailFixtures.Screen(DetailFixtures.secretOverview(), it.size)
    }

    @Test
    fun unreachableWithLastKnownState() = ScreenshotMatrix.capture("detail-unreachable") {
        DetailFixtures.Screen(DetailFixtures.unreachable(), it.size)
    }

    /** Spec, "Loading and waiting": placeholders in the overview's geometry under the activity bar. */
    @Test
    fun loading() = ScreenshotMatrix.capture("detail-loading") { DetailFixtures.Screen(DetailFixtures.loading(), it.size) }

    @Test
    fun eventsLoading() = ScreenshotMatrix.capture("detail-events-loading", sizes = listOf(ScreenshotSize.COMPACT)) {
        DetailFixtures.Screen(DetailFixtures.eventsLoading(), it.size)
    }

    @Test
    fun yamlLoading() = ScreenshotMatrix.capture("detail-yaml-loading", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        DetailFixtures.Screen(DetailFixtures.yamlLoading(), it.size)
    }

    /** A changed CA is resolved on the server trust screen, not by a retry. */
    @Test
    fun caChanged() = ScreenshotMatrix.capture("detail-ca-changed", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        DetailFixtures.Screen(DetailFixtures.caChanged(), it.size)
    }

    @Test
    fun forbidden() = ScreenshotMatrix.capture("detail-forbidden") { DetailFixtures.Screen(DetailFixtures.forbidden(), it.size) }

    @Test
    fun deleted() = ScreenshotMatrix.capture("detail-deleted", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        DetailFixtures.Screen(DetailFixtures.deleted(), it.size)
    }
}
