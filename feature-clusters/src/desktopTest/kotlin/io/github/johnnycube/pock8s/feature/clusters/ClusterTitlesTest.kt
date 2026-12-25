package io.github.johnnycube.pock8s.feature.clusters

import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginScreen
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsScreen
import io.github.johnnycube.pock8s.ui.testing.assertShowsItsOwnTitle
import kotlin.test.Test

/** The focus goes to the title the screen shows, and the shell adds none of its own. */
class ClusterTitlesTest {
    @Test
    fun aPageOfAClusterShowsItsOwnTitle() = assertShowsItsOwnTitle("Cluster settings") {
        ClusterSettingsScreen(ClustersSamples.settings(), onIntent = {})
    }

    @Test
    fun aLoginShowsItsOwnTitle() = assertShowsItsOwnTitle("Login") { ClusterLoginScreen(ClustersSamples.loginActive(), onIntent = {}) }
}
