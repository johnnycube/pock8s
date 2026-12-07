package io.github.johnnycube.pock8s.feature.shell.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import io.github.johnnycube.pock8s.feature.shell.ClusterRow
import io.github.johnnycube.pock8s.feature.shell.ShellScreen
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test

/** Home across clusters (backlog M7-1) in the matrix: compact, medium and expanded, dark and light. */
class HomeScreenshotTest {
    private fun home(name: String, state: HomeState, rows: List<ClusterRow>? = null) {
        val shell = HomeSamples.shell(rows)
        ScreenshotMatrix.capture("home-$name") {
            ShellScreen(shell, onIntent = {}, routeContent = { route ->
                if (route == Route.Home) HomeScreen(shell.clusters, shell.ready, onIntent = {}, home = state)
            })
        }
    }

    @Test fun `all healthy`() = home("healthy", HomeSamples.healthy)

    @Test fun `mixed with an unreachable cluster showing its last known data`() = home("mixed", HomeSamples.mixed)

    @Test fun `a cluster that needs a login and one with a changed certificate`() = home("login", HomeSamples.needsLogin)

    @Test fun `a partial summary under RBAC and a sampled large cluster`() = home("partial", HomeSamples.partial)

    @Test fun loading() = home("loading", HomeSamples.loading)

    @Test fun `no cluster answers`() = home("unreachable", HomeSamples.allUnreachable)

    /** The system font at twice its size, as a user with low vision sets it: rows grow, nothing is cut off. */
    @Test
    fun `text at twice its size`() {
        val shell = HomeSamples.shell()
        ScreenshotMatrix.capture("home-large-text", sizes = listOf(ScreenshotSize.COMPACT)) {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                ShellScreen(shell, onIntent = {}, routeContent = { route ->
                    if (route == Route.Home) HomeScreen(shell.clusters, shell.ready, onIntent = {}, home = HomeSamples.needsLogin)
                })
            }
        }
    }

    @Test fun `long hostile names`() = home("hostile", HomeSamples.hostile, HomeSamples.hostileRows)
}
