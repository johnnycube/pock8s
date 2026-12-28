package io.github.johnnycube.pock8s.feature.shell.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import io.github.johnnycube.pock8s.feature.shell.ClusterRow
import io.github.johnnycube.pock8s.feature.shell.ShellSamples
import io.github.johnnycube.pock8s.feature.shell.ShellScreen
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.takahirom.roborazzi.captureRoboImage
import kotlin.test.Test

/** Home across clusters in the matrix: compact, medium and expanded, dark and light. */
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

    @Test fun `a cluster never pinned is not trusted yet`() = home("not-trusted-yet", HomeSamples.notTrustedYet)

    @Test fun `a partial summary under RBAC and a sampled large cluster`() = home("partial", HomeSamples.partial)

    private fun demoHome(): @Composable () -> Unit = {
        val shell = ShellSamples.demoHome
        ShellScreen(shell, onIntent = {}, routeContent = { route ->
            if (route == Route.Home) HomeScreen(shell.clusters, shell.ready, onIntent = {}, home = HomeSamples.withDemo)
        })
    }

    @Test fun `the demo cluster among the others`() = demoHome().let { home -> ScreenshotMatrix.capture("home-demo") { home() } }

    @Test
    fun `the demo cluster among the others at twice the font`() =
        demoHome().let { home -> ScreenshotMatrix.captureLargeFont("home-demo", height = 2000) { home() } }

    /** On a tablet of 1280 dp: the clusters are stacked rows, as the table's words would break. */
    @Test
    fun `the clusters of a tablet at large text`() = demoHome().let { home ->
        for (scale in listOf(1.3f, 2f)) {
            ScreenshotMatrix.captureWindow("home-tablet-large-text", "font-$scale", width = 1280, height = 800, fontScale = scale) {
                home()
            }
        }
    }

    @Test
    fun `no clusters and a demo that could not be added`() =
        ScreenshotMatrix.capture("home-empty-demo-failed", sizes = listOf(ScreenshotSize.COMPACT)) {
            HomeScreen(emptyList(), true, onIntent = {}, home = HomeState(demoFailed = true))
        }

    @Test
    fun `no clusters and a demo that could not be added at twice the font`() =
        ScreenshotMatrix.captureLargeFont("home-empty-demo-failed", height = 1100) {
            HomeScreen(emptyList(), true, onIntent = {}, home = HomeState(demoFailed = true))
        }

    /** The guide's picture: a delete whose screen the user left counts down on Home, with its Cancel. */
    @Test
    fun `a delete of a screen that was left`() {
        val shell = HomeSamples.shell()
        ScreenshotMatrix.capture("home-left-delete") {
            ShellScreen(shell, onIntent = {}, writes = ShellSamples.leftWrites.take(1), routeContent = { route ->
                if (route == Route.Home) HomeScreen(shell.clusters, shell.ready, onIntent = {}, home = HomeSamples.healthy)
            })
        }
    }

    /** A phone held sideways keeps the phone's Home, over the dock. */
    @Test
    fun `home on a phone held sideways`() {
        val shell = HomeSamples.shell()
        ScreenshotMatrix.captureSideways("home-mixed") {
            ShellScreen(shell, onIntent = {}, routeContent = { route ->
                if (route == Route.Home) HomeScreen(shell.clusters, shell.ready, onIntent = {}, home = HomeSamples.mixed)
            })
        }
    }

    @Test fun loading() = home("loading", HomeSamples.loading)

    @Test fun `no cluster answers`() = home("unreachable", HomeSamples.allUnreachable)

    /**
     * The system font at twice its size on the narrowest phone, 320 dp, as a user with low vision sets it: rows grow, the
     * code stands above the name, and no name or version is cut or broken inside a word.
     */
    @Test
    fun `text at twice its size`() {
        val shell = HomeSamples.shell()
        ScreenshotMatrix.captureLargeFont("home-large-text", height = 2400) {
            ShellScreen(shell, onIntent = {}, routeContent = { route ->
                if (route == Route.Home) HomeScreen(shell.clusters, shell.ready, onIntent = {}, home = HomeSamples.needsLogin)
            })
        }
    }

    /** The rows of the feed at twice the font on a 320 dp phone: names, states and ages wrap, and none is cut. */
    @Test
    fun `what needs attention at twice the font on a narrow phone`() {
        val shell = HomeSamples.shell()
        ScreenshotMatrix.captureLargeFont("home-attention", height = 2000) {
            HomeScreen(shell.clusters, shell.ready, onIntent = {}, home = HomeSamples.mixed)
        }
    }

    @Test fun `long hostile names`() = home("hostile", HomeSamples.hostile, HomeSamples.hostileRows)

    /** The title actions at twice the font on a 320 dp phone: the gear and Manage on one line, Add whole below. */
    @Test
    fun `the title actions at twice the font on a narrow phone`() {
        val shell = HomeSamples.shell()
        ScreenshotMatrix.captureLargeFont("home-title", height = 900) {
            HomeScreen(shell.clusters, shell.ready, onIntent = {}, home = HomeSamples.healthy)
        }
    }

    /** Without clusters, at twice the font on a 320 dp phone: the settings button above, Import below, both whole. */
    @Test
    fun `no clusters at twice the font on a narrow phone`() =
        ScreenshotMatrix.captureLargeFont("home-empty", height = 860) { HomeScreen(emptyList(), true, onIntent = {}) }

    /** The gear's focus ring, as a keyboard or switch user finds it. */
    @Test
    fun `the settings gear with focus`() = ScreenshotMatrix.render(
        ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
        height = 420,
        content = { HomeScreen(HomeSamples.shell().clusters, true, onIntent = {}, home = HomeSamples.healthy) },
    ) {
        onNodeWithTag(HomeTags.SETTINGS).performSemanticsAction(SemanticsActions.RequestFocus)
        waitForIdle()
        onNodeWithTag(HomeTags.SETTINGS).assertIsFocused()
        onRoot().captureRoboImage("screenshots/home-gear-focused/compact-dark.png", roborazziOptions = ScreenshotMatrix.options)
    }
}
