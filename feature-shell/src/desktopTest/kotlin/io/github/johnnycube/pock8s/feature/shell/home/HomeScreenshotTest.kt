package io.github.johnnycube.pock8s.feature.shell.home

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

    @Test fun `a cluster never pinned is not trusted yet`() = home("not-trusted-yet", HomeSamples.notTrustedYet)

    @Test fun `a partial summary under RBAC and a sampled large cluster`() = home("partial", HomeSamples.partial)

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

    /** Emulator walk F4: a phone held sideways keeps the phone's Home, over the dock. */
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
     * code stands above the name, and no name or version is cut or broken inside a word (followups 65).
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

    @Test fun `long hostile names`() = home("hostile", HomeSamples.hostile, HomeSamples.hostileRows)

    /** At twice the font on a 320 dp phone: the gear and Manage on one line, Add whole below. */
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
