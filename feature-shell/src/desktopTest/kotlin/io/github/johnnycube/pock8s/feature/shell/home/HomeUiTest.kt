package io.github.johnnycube.pock8s.feature.shell.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.AttentionItem
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.feature.shell.ShellIntent
import io.github.johnnycube.pock8s.feature.shell.ShellScreen
import io.github.johnnycube.pock8s.feature.shell.home.HomeHarness.Companion.LAB
import io.github.johnnycube.pock8s.feature.shell.home.HomeHarness.Companion.PROD
import io.github.johnnycube.pock8s.feature.shell.home.HomeHarness.Companion.STAGING
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What a tap on Home does (backlog M7-1), and what Home keeps when the window is recreated or a detail is opened over it. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeUiTest {
    private val shell = HomeSamples.shell()

    /** Confirm review L3: the name says what the button is; a click label repeating it reads "double-tap to Settings". */
    private val noClickLabel =
        SemanticsMatcher("no click label") { node ->
            node.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label ==
                null
        }

    private fun home(
        state: HomeState,
        size: ScreenshotSize = ScreenshotSize.COMPACT,
        block: DesktopComposeUiTest.(shell: MutableList<ShellIntent>, home: MutableList<HomeIntent>) -> Unit,
    ) {
        val shellIntents = mutableListOf<ShellIntent>()
        val homeIntents = mutableListOf<HomeIntent>()
        ScreenshotMatrix.render(
            ScreenshotVariant(size, ScreenshotTheme.DARK),
            content = { HomeScreen(shell.clusters, true, { shellIntents += it }, home = state, onHomeIntent = { homeIntents += it }) },
        ) { block(shellIntents, homeIntents) }
    }

    @Test
    fun `a row of the feed opens its object in its cluster at every width`() = ScreenshotSize.entries.forEach { size ->
        home(HomeSamples.mixed, size) { shell, _ ->
            onNodeWithTag(HomeTags.attention(0)).assertIsDisplayed().performClick()
            val first = HomeSamples.mixed.feed.first().item
            assertEquals(listOf<ShellIntent>(ShellIntent.OpenObject(first.cluster, first.ref)), shell, "$size")
        }
    }

    @Test
    fun `show all expands the feed and nothing on screen asks a cluster by itself`() = home(HomeSamples.mixed) { _, home ->
        assertEquals(emptyList(), home, "rendering Home asks nobody")
        onNodeWithTag(HomeTags.attention(FEED_COLLAPSED_ROWS)).assertDoesNotExist()
        onNodeWithTag(HomeTags.SHOW_ALL).performClick()
        assertEquals(listOf<HomeIntent>(HomeIntent.ShowAll(true)), home)
    }

    @Test
    fun `refresh asks every cluster, a row's button asks its cluster, and a busy one takes no tap`() =
        home(HomeSamples.loading) { _, home ->
            onNodeWithTag(HomeTags.REFRESH).performClick()
            onNodeWithTag(HomeTags.check("LAB")).performClick()
            onNodeWithTag(HomeTags.check("PRD")).performClick()
            assertEquals(listOf(HomeIntent.Refresh, HomeIntent.Check(LAB)), home)
        }

    @Test
    fun `a pull from the top refreshes`() = home(HomeSamples.healthy) { _, home ->
        onNodeWithTag(HomeTags.LIST).performTouchInput { swipeDown(startY = top + 10f, endY = bottom * 0.6f) }
        waitForIdle()
        assertEquals(listOf<HomeIntent>(HomeIntent.Refresh), home)
    }

    @Test
    fun `a login or a changed certificate opens its screen on a tap only`() = ScreenshotSize.entries.forEach { size ->
        home(HomeSamples.needsLogin, size) { shell, _ ->
            assertEquals(emptyList(), shell, "$size: no screen opens by itself")
            onNodeWithTag(HomeTags.check("PRD")).assertDoesNotExist()
            onNodeWithTag(HomeTags.resolve("PRD")).performClick()
            onNodeWithTag(HomeTags.resolve("STG")).performClick()
            assertEquals(
                listOf<ShellIntent>(ShellIntent.Navigate(Route.ClusterLogin(PROD)), ShellIntent.Navigate(Route.ServerTrust(STAGING))),
                shell,
                "$size",
            )
        }
    }

    /** A cluster never pinned says "Not trusted yet" and opens its server trust on a tap, never by itself. */
    @Test
    fun `a cluster not trusted yet opens its server trust on a tap only`() = ScreenshotSize.entries.forEach { size ->
        home(HomeSamples.notTrustedYet, size) { shell, _ ->
            assertEquals(emptyList(), shell, "$size: no screen opens by itself")
            onNodeWithText("Not trusted yet", substring = true).assertExists()
            onNodeWithTag(HomeTags.resolve("LAB")).performClick()
            assertEquals(listOf<ShellIntent>(ShellIntent.Navigate(Route.ServerTrust(LAB))), shell, "$size")
        }
    }

    /** A gear in Home's title row, beside Manage, opens the app's settings at every width. */
    @Test
    fun `the gear beside Manage opens the settings at every width`() = ScreenshotSize.entries.forEach { size ->
        home(HomeSamples.healthy, size) { shell, _ ->
            onNodeWithTag(HomeTags.SETTINGS)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .assert(hasContentDescription("Settings"))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assert(noClickLabel)
                .performClick()
            assertEquals(listOf<ShellIntent>(ShellIntent.Navigate(Route.Settings)), shell, "$size")
        }
    }

    /**
     * Without clusters the settings are one tap away too, so a new user can choose the theme and the lock time
     * before adding a cluster. The button sits above the content, never over Import, the screen's primary action.
     */
    @Test
    fun `without clusters the settings button opens the settings at every width and stays clear of Import`() {
        val cases = ScreenshotSize.entries.map { it.width to 1f } +
            (ScreenshotMatrix.LARGE_FONT_WIDTH to ScreenshotMatrix.LARGE_FONT_SCALE)
        for ((width, fontScale) in cases) {
            val shell = mutableListOf<ShellIntent>()
            runDesktopComposeUiTest(width, 860, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
                setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                        Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)) {
                            HomeScreen(emptyList(), true, { shell += it })
                        }
                    }
                }
                val case = "$width dp at font scale $fontScale"
                val gear = onNodeWithTag(HomeTags.SETTINGS)
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                    .assert(hasContentDescription("Settings"))
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                    .assert(noClickLabel)
                    .getUnclippedBoundsInRoot()
                val import = onNodeWithTag(HomeTags.IMPORT).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(gear.bottom <= import.top, "$case: the button is above Import, not beside or over it")
                assertTrue(gear.right <= width.dp, "$case: inside the window")
                onNodeWithTag(HomeTags.SETTINGS).performClick()
                assertEquals(listOf<ShellIntent>(ShellIntent.Navigate(Route.Settings)), shell, case)
            }
        }
    }

    /**
     * The gear keeps its place, just before Manage on the same line, at the normal font on a phone and at twice
     * the font on a 320 dp phone, where the actions wrap as whole buttons. Nothing overlaps and nothing leaves the
     * window.
     */
    @Test
    fun `the title actions keep their order and never overlap, also at twice the font on a narrow phone`() {
        for ((width, fontScale) in listOf(400 to 1f, ScreenshotMatrix.LARGE_FONT_WIDTH to ScreenshotMatrix.LARGE_FONT_SCALE)) {
            runDesktopComposeUiTest(width, 1400, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
                setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                        Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)) {
                            HomeScreen(shell.clusters, true, {}, home = HomeSamples.healthy)
                        }
                    }
                }
                val case = "$width dp at font scale $fontScale"
                val gear = onNodeWithTag(HomeTags.SETTINGS).getUnclippedBoundsInRoot()
                val manage = onNodeWithTag(HomeTags.MANAGE).getUnclippedBoundsInRoot()
                val add = onNodeWithTag(HomeTags.ADD).getUnclippedBoundsInRoot()
                // Centred on one line: Manage grows with the font, the gear does not.
                assertEquals((gear.top + gear.bottom) / 2, (manage.top + manage.bottom) / 2, "$case: the gear is on Manage's line")
                assertTrue(gear.right <= manage.left, "$case: the gear comes just before Manage")
                for ((name, box) in listOf("gear" to gear, "manage" to manage, "add" to add)) {
                    assertTrue(box.left >= 0.dp && box.right <= width.dp, "$case: $name inside the window")
                    assertTrue(box.bottom - box.top >= 48.dp, "$case: $name at least 48 dp high")
                }
                assertTrue(add.top >= manage.bottom || add.left >= manage.right, "$case: Add does not overlap Manage")
            }
        }
    }

    @Test
    fun `the scroll position survives recreation`() =
        runDesktopComposeUiTest(400, 860, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            val recreation = RecreationTester(this)
            recreation.setContent {
                Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)) {
                    HomeScreen(shell.clusters, true, {}, home = long)
                }
            }
            onNodeWithTag(HomeTags.LIST).performScrollToNode(hasTestTag(HomeTags.cluster("LAB")))
            onNodeWithTag(HomeTags.REFRESH).assertDoesNotExist()
            recreation.recreate()
            onNodeWithTag(HomeTags.cluster("LAB")).assertIsDisplayed()
            onNodeWithTag(HomeTags.REFRESH).assertDoesNotExist()
        }

    @Test
    fun `back from an object returns to Home where it was left`() =
        runDesktopComposeUiTest(400, 860, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            val first = long.feed.first().item
            var stack by mutableStateOf(DrillStack(Route.Home))
            setContent {
                Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)) {
                    ShellScreen(shell.copy(stack = stack), onIntent = {}, routeContent = { route ->
                        if (route == Route.Home) HomeScreen(shell.clusters, true, {}, home = long)
                    })
                }
            }
            onNodeWithTag(HomeTags.LIST).performScrollToNode(hasTestTag(HomeTags.cluster("LAB")))
            stack = DrillStack(Route.Home, listOf(Route.Detail(first.cluster, first.ref)))
            waitForIdle()
            onNodeWithTag(HomeTags.LIST).assertDoesNotExist()
            stack = DrillStack(Route.Home)
            waitForIdle()
            onNodeWithTag(HomeTags.cluster("LAB")).assertIsDisplayed()
            onNodeWithTag(HomeTags.REFRESH).assertDoesNotExist()
        }

    @Test
    fun `leaving Home stops the checks it started`() {
        val harness = HomeHarness()
        harness.port(HomeHarness.PROD).delays[GroupKind.POD] = 30.seconds
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.viewModel(scope)
        // collectAsStateWithLifecycle collects on Main, which the desktop test has no platform dispatcher for.
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            var shown by mutableStateOf(true)
            ScreenshotMatrix.render(
                ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
                content = { if (shown) HomeRoute(viewModel, shell.clusters, ready = true, onIntent = {}) },
            ) {
                waitUntil(timeoutMillis = TIMEOUT_MILLIS) { viewModel.state.value.clusters[PROD]?.checking == true }
                shown = false
                waitUntil(timeoutMillis = TIMEOUT_MILLIS) { viewModel.state.value.clusters[PROD]?.checking == false }
                assertEquals(null, viewModel.state.value.clusters[PROD]?.summary, "nothing half read is shown")
                assertTrue(harness.store.summaries.value[PROD] == null, "nothing half read is kept")
            }
        } finally {
            scope.cancel()
            Dispatchers.resetMain()
        }
    }

    /** CONTRIBUTING.md: rotation keeps what is running. A refresh of every cluster goes on through a recreation of Home. */
    @Test
    fun `a refresh of every cluster survives a rotation`() {
        val harness = HomeHarness()
        harness.port(HomeHarness.LAB).delays[GroupKind.POD] = 300.milliseconds
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.viewModel(scope)
        // collectAsStateWithLifecycle collects on Main, which the desktop test has no platform dispatcher for.
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            runDesktopComposeUiTest(400, 860, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
                val recreation = RecreationTester(this)
                recreation.setContent {
                    Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)) {
                        HomeRoute(viewModel, shell.clusters, ready = true, onIntent = {})
                    }
                }
                viewModel.onIntent(HomeIntent.Refresh)
                waitUntil(timeoutMillis = TIMEOUT_MILLIS) { viewModel.state.value.clusters[LAB]?.checking == true }

                recreation.recreate()

                waitUntil(timeoutMillis = TIMEOUT_MILLIS) { viewModel.state.value.clusters[LAB]?.summary != null }
                assertTrue(harness.store.summaries.value[LAB] != null, "the lab, neither pinned nor live, was read to the end")
            }
        } finally {
            scope.cancel()
            Dispatchers.resetMain()
        }
    }

    /** More than a phone shows at once: the expanded feed of a bad day. */
    private companion object {
        const val TIMEOUT_MILLIS = 5_000L
    }

    private val long: HomeState = HomeSamples.mixed.let { state ->
        val extra = (1..12).map { index ->
            FeedRow(
                AttentionItem(
                    PROD,
                    ObjectRef(GroupKind.POD, "shop", "web-$index"),
                    HealthVerdict(HealthState.FAILED, "CrashLoopBackOff"),
                    HomeSamples.now - index.minutes,
                ),
                stale = false,
                checkedAt = HomeSamples.now,
            )
        }
        state.copy(feed = state.feed + extra, feedExpanded = true)
    }
}
