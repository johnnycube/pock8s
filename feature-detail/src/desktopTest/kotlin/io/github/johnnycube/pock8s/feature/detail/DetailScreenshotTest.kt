package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlSamples
import kotlin.test.Test

/** The detail's tabs and states at compact, medium and expanded width in light and dark (CONTRIBUTING.md, testing rules). */
class DetailScreenshotTest {
    @Test
    fun deploymentOverview() = screenshotMatrix("detail_deployment") { DetailFixtures.Screen(DetailFixtures.deploymentOverview(), it) }

    @Test
    fun unknownCrdOverview() = screenshotMatrix("detail_crd") { DetailFixtures.Screen(DetailFixtures.widgetOverview(), it) }

    @Test
    fun podOverviewWithOwnerChain() = screenshotMatrix("detail_pod") { DetailFixtures.Screen(DetailFixtures.podOverview(), it) }

    @Test
    fun podContainers() = screenshotMatrix("detail_containers") {
        DetailFixtures.Screen(DetailFixtures.podOverview(DetailTab.CONTAINERS), it)
    }

    @Test
    fun events() = screenshotMatrix("detail_events") { DetailFixtures.Screen(DetailFixtures.deploymentEvents(), it) }

    @Test
    fun yaml() = screenshotMatrix("detail_yaml") { DetailFixtures.Screen(DetailFixtures.deploymentYaml(), it) }

    @Test
    fun largeYaml() = screenshotMatrix("detail_yaml_large", sizes = listOf(WindowSize.EXPANDED)) {
        DetailFixtures.Screen(DetailFixtures.deploymentYaml(YamlSamples.large(5_000)), it)
    }

    @Test
    fun secretMasked() = screenshotMatrix("detail_secret", sizes = listOf(WindowSize.COMPACT, WindowSize.EXPANDED)) {
        DetailFixtures.Screen(DetailFixtures.secretOverview(), it)
    }

    @Test
    fun unreachableWithLastKnownState() = screenshotMatrix("detail_unreachable") { DetailFixtures.Screen(DetailFixtures.unreachable(), it) }

    @Test
    fun forbidden() = screenshotMatrix("detail_forbidden") { DetailFixtures.Screen(DetailFixtures.forbidden(), it) }

    @Test
    fun deleted() = screenshotMatrix("detail_deleted", sizes = listOf(WindowSize.COMPACT, WindowSize.EXPANDED)) {
        DetailFixtures.Screen(DetailFixtures.deleted(), it)
    }
}
