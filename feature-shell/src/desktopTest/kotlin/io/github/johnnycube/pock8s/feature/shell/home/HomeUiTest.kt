package io.github.johnnycube.pock8s.feature.shell.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.AttentionItem
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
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
import io.github.johnnycube.pock8s.ui.activity.ACTIVITY_BAR_TAG
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.speech.ANNOUNCEMENT_TAG
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.TestReader
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.standsOnOneLine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What a tap on Home does, and what Home keeps when the window is recreated or a detail is opened over it. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeUiTest {
    private val shell = HomeSamples.shell()

    /** The name says what the button is; a click label repeating it reads "double-tap to Settings". */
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
            onNodeWithTag(HomeTags.attention(HomeSamples.mixed.feed).first()).assertIsDisplayed().performClick()
            val first = HomeSamples.mixed.feed.first().item
            assertEquals(listOf<ShellIntent>(ShellIntent.OpenObject(first.cluster, first.ref)), shell, "$size")
        }
    }

    /** Back from an object gives the focus to the control with the tag it was opened by. */
    @Test
    fun `a row of the feed keeps its tag when another object comes before it`() {
        val feed = HomeSamples.mixed.feed
        val moved = feed[1].item.ref.label
        fun tag(state: HomeState): String {
            var tag = ""
            home(state) { _, _ ->
                tag = onAllNodes(hasText(moved) and hasClickAction()).onFirst().fetchSemanticsNode().config[SemanticsProperties.TestTag]
            }
            return tag
        }
        assertEquals(tag(HomeSamples.mixed), tag(HomeSamples.mixed.copy(feed = listOf(feed[1], feed[0]))))
    }

    /** A faulty or hostile server, or a gateway before it, may give one object twice: Home is the first screen and must open. */
    @Test
    fun `an object that a cluster reports twice does not crash Home`() {
        val first = HomeSamples.mixed.feed.first()
        home(HomeSamples.mixed.copy(feed = listOf(first, first))) { shell, _ ->
            val (one, other) = HomeTags.attention(listOf(first, first))
            onNodeWithTag(one).assertIsDisplayed()
            onNodeWithTag(other).assertIsDisplayed().performClick()
            assertEquals(listOf<ShellIntent>(ShellIntent.OpenObject(first.item.cluster, first.item.ref)), shell)
        }
    }

    /** The words of a row, as a screen reader hears them: the health once, and every number with what it counts. */
    @Test
    fun `a cluster's row says its health once and what its numbers are`() = ScreenshotSize.entries.forEach { size ->
        home(HomeSamples.mixed, size) { _, _ ->
            val row = onNodeWithTag(HomeTags.cluster("PRD")).fetchSemanticsNode().config
            assertNull(row.getOrNull(SemanticsProperties.StateDescription), "$size: the health is one of the row's texts")
            val spoken = row.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(", ")
            assertTrue(Regex("[0-9]+ of [0-9]+ nodes ready").containsMatchIn(spoken), "$size: $spoken")
            assertTrue(Regex("[0-9]+ milliseconds?").containsMatchIn(spoken), "$size: $spoken")
            assertTrue(Regex("checked [0-9]+ (second|minute|hour|day)s? ago").containsMatchIn(spoken), "$size: $spoken")
            // On a tablet the name stands in a column of its own, so the square beside the code stays quiet.
            val named = row.getOrNull(SemanticsProperties.ContentDescription).orEmpty().count { it == "Production" }
            assertEquals(if (size == ScreenshotSize.EXPANDED) 0 else 1, named, "$size: $spoken")
        }
    }

    /** The lab's certificate is not checked. */
    private val withInsecure = shell.clusters.map { if (it.badge.code == "LAB") it.copy(badge = it.badge.copy(insecure = true)) else it }

    private fun largeHome(fontScale: Float, block: DesktopComposeUiTest.() -> Unit) =
        ScreenshotMatrix.renderWindow(360, 1600, fontScale = fontScale, content = {
            HomeScreen(withInsecure, true, onIntent = {}, home = HomeSamples.healthy, onHomeIntent = {})
        }, block = block)

    private fun DesktopComposeUiTest.words(code: String): Pair<List<String>, List<String>> {
        val row = onNodeWithTag(HomeTags.cluster(code)).fetchSemanticsNode().config
        return row.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } to
            row.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }

    @Test
    fun `a phone with large text writes read-only and unverified TLS in words`() = largeHome(2f) {
        val (drawn, spoken) = words("PRD")
        assertEquals(1, drawn.count { it == "Read-only" }, "$drawn")
        assertTrue("Read-only" !in spoken, "said once: $spoken")
        val (its, said) = words("LAB")
        assertEquals(1, its.count { it == "TLS not verified" }, "$its")
        assertTrue("TLS not verified" !in said, "said once: $said")
        // Writable is what a cluster without a mark is.
        withInsecure.filter { !it.badge.readOnly }.forEach { row ->
            assertTrue(words(row.badge.code).first.none { it == "Read-only" || it == "Writable" }, row.badge.code)
        }
    }

    /** The width of Home beside the rail of a tablet of 1280 dp. At twice the font "Active" stood there as A/ct/iv/e. */
    @Test
    fun `a tablet shows the table only while every heading and word in it is whole`() {
        val scales = mapOf(1f to true, 1.15f to true, 1.3f to false, 1.5f to false, 2f to false)
        for ((fontScale, table) in scales) {
            ScreenshotMatrix.renderWindow(1192, 1600, fontScale = fontScale, content = {
                HomeScreen(shell.clusters, true, onIntent = {}, home = HomeSamples.mixed)
            }) {
                assertEquals(LayoutClass.EXPANDED, LayoutClass.fromSize(1192.dp, 1600.dp))
                val headings = listOf("Environment", "Version", "Nodes", "Latency", "Checked", "Access")
                for (heading in headings) {
                    val nodes = onAllNodesWithText(heading, useUnmergedTree = true).fetchSemanticsNodes()
                    assertEquals(if (table) 1 else 0, nodes.size, "$fontScale: $heading")
                    assertTrue(nodes.all { it.standsOnOneLine() }, "$fontScale: $heading is whole")
                }
                for (word in listOf("Active", "Production", "Writable")) {
                    val nodes = onAllNodesWithText(word, useUnmergedTree = true).fetchSemanticsNodes()
                    if (table || word != "Production") assertTrue(nodes.isNotEmpty(), "$fontScale: $word is there")
                    assertTrue(nodes.all { it.standsOnOneLine() }, "$fontScale: $word is whole")
                }
            }
        }
    }

    @Test
    fun `a phone with normal text keeps the marks as named icons`() = largeHome(1f) {
        val (drawn, spoken) = words("PRD")
        assertTrue("Read-only" !in drawn && "Read-only" in spoken, "$drawn, $spoken")
        val (its, said) = words("LAB")
        assertTrue("TLS not verified" !in its && "TLS not verified" in said, "$its, $said")
    }

    @Test
    fun `an object that needs attention says since when and its state only beside a reason`() = home(HomeSamples.mixed) { _, _ ->
        val item = HomeSamples.mixed.feed.first().item
        val row = onNodeWithTag(HomeTags.attention(HomeSamples.mixed.feed).first()).fetchSemanticsNode().config
        val spoken = row.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(", ")
        assertTrue(Regex("for [0-9]+ (second|minute|hour|day)s?").containsMatchIn(spoken), spoken)
        val word = row.getOrNull(SemanticsProperties.StateDescription)
        val texts = row.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertTrue(word == null || word !in texts, "${item.ref.name}: $word in $texts")
    }

    @Test
    fun `show all expands the feed and nothing on screen asks a cluster by itself`() = home(HomeSamples.mixed) { _, home ->
        assertEquals(emptyList(), home, "rendering Home asks nobody")
        onNodeWithTag(HomeTags.attention(HomeSamples.mixed.feed)[FEED_COLLAPSED_ROWS]).assertDoesNotExist()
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
     * Without clusters the settings are one tap away too, so a new user can choose the theme and the lock time before
     * adding a cluster. The button sits above the content, never over Import, the screen's primary action.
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
     * The gear keeps its place, just before Manage on the same line, at the normal font on a phone and at twice the
     * font on a 320 dp phone, where the actions wrap as whole buttons. Nothing overlaps and nothing leaves the window.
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
    fun `a server's message is drawn escaped and cut on Home`() {
        val failure = KubeFailure.Server(500, "no\u202Eway\u0007" + "x".repeat(1_000_000))
        val state = HomeSamples.healthy.copy(clusters = HomeSamples.healthy.clusters + (PROD to ClusterStatus(failure = failure)))
        ScreenshotSize.entries.forEach { size ->
            home(state, size) { _, _ ->
                val said = onNode(hasText("no‹U+202E›way‹U+0007›", substring = true), useUnmergedTree = true)
                assertTrue(said.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString().length < 5_000, "$size")
                val config = onNodeWithTag(HomeTags.cluster("PRD")).fetchSemanticsNode().config
                val row = config[SemanticsProperties.Text].joinToString() +
                    config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
                assertTrue('\u202E' !in row && row.length < 10_000, "$size: a screen reader hears it escaped and cut as well")
            }
        }
    }

    /** The name comes first: the star and Active go under it when they do not fit beside it. */
    @Test
    fun `a cluster's name is never cut for the star and Active`() = listOf(1f, 1.3f, 2f).forEach { fontScale ->
        val rows = shell.clusters.map { if (it.active) it.copy(badge = it.badge.copy(name = "production-europe")) else it }
        runDesktopComposeUiTest(width = 320, height = 1600, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)) {
                        HomeScreen(rows, true, {}, home = HomeSamples.healthy, onHomeIntent = {})
                    }
                }
            }
            val name = onNodeWithText("production-europe", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val active = onNodeWithText("Active", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val beside = active.top < name.bottom && name.top < active.bottom
            assertTrue(!beside, "font scale $fontScale: name $name, Active $active")
        }
    }

    /** What is told of a stale row on a phone: since when it is known, whole, not behind an ellipsis. */
    @Test
    fun `a stale row says as of when on a line of its own`() = home(HomeSamples.allUnreachable) { _, _ ->
        val lines = onAllNodes(hasText("as of 25m ago"), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(4, lines.size)
    }

    @Test
    fun `the result of a check the user asked for is announced once`() {
        var state by mutableStateOf(HomeSamples.healthy)
        val announced = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and
            hasContentDescription("homelab: ", substring = true)
        ScreenshotMatrix.render(
            ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
            content = { HomeScreen(shell.clusters, true, {}, home = state, onHomeIntent = {}) },
        ) {
            fun lab(status: ClusterStatus) {
                state = state.copy(clusters = state.clusters + (LAB to status))
                waitForIdle()
            }
            onNode(announced).assertDoesNotExist()
            onNodeWithTag(HomeTags.check("LAB")).performClick()
            lab(state.clusters.getValue(LAB).copy(checking = true))
            onNode(announced).assert(hasContentDescription("homelab: Checking"))
            mainClock.autoAdvance = false
            state = state.copy(clusters = state.clusters + (LAB to ClusterStatus(failure = KubeFailure.Unreachable())))
            mainClock.advanceTimeBy(500)
            onNode(announced).assert(hasContentDescription("homelab: Unreachable"))
            mainClock.advanceTimeBy(10_000)
            onNode(announced).assertDoesNotExist()
            // A check nobody asked for with that button says nothing.
            state = state.copy(clusters = state.clusters + (LAB to ClusterStatus(checking = true)))
            mainClock.advanceTimeBy(500)
            onNode(announced).assertDoesNotExist()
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

    /** Regression: the word was only a screen reader's; on a phone the row showed the server and nothing else. */
    @Test
    fun `a cluster not asked yet says so at every width`() = ScreenshotSize.entries.forEach { size ->
        home(HomeState(), size) { _, _ ->
            val inTheRow = hasAnyAncestor(hasTestTag(HomeTags.health("PRD")))
            onNode(hasText("Not checked") and inTheRow, useUnmergedTree = true).assertExists("$size")
        }
    }

    /** A screen reader that goes past the first row scrolls without a finger: no pull, and no indicator over the first rows. */
    @Test
    fun `a scroll at the top without a finger pulls nothing`() = home(HomeSamples.healthy) { _, home ->
        onNodeWithTag(HomeTags.LIST).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -300f) }
        waitForIdle()
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
        assertEquals(emptyList(), home)
    }

    /** What is announced while [step] runs and five seconds after it. */
    private fun DesktopComposeUiTest.announced(step: () -> Unit): List<String> {
        val said = mutableListOf<String>()
        var last = emptySet<Int>()
        step()
        repeat(50) {
            mainClock.advanceTimeBy(100)
            val nodes = onAllNodesWithTag(ANNOUNCEMENT_TAG).fetchSemanticsNodes()
            nodes.filter { it.id !in last }.forEach { said += it.config[SemanticsProperties.ContentDescription].single() }
            last = nodes.map { it.id }.toSet()
        }
        return said
    }

    /** Home's own check when it opens is nothing the user waits for. */
    @Test
    fun `a refresh the user asked for says its start and its end once and Home's own check nothing`() =
        listOf(true, false).forEach { asked ->
            var state by mutableStateOf(HomeSamples.mixed)
            ScreenshotMatrix.render(
                ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
                content = { HomeScreen(shell.clusters, true, {}, home = state, onHomeIntent = {}) },
            ) {
                mainClock.autoAdvance = false
                assertEquals(emptyList(), announced {})
                val checking = state.clusters.mapValues { it.value.copy(checking = true) }
                val start = announced { state = state.copy(asked = asked, clusters = checking) }
                assertEquals(if (asked) listOf("Checking the clusters") else emptyList(), start)
                val end = announced { state = HomeSamples.mixed.copy(asked = asked) }
                val feed = HomeSamples.mixed.feed.size
                assertEquals(if (asked) listOf("Checked. 2 of 3 clusters answered, $feed objects need attention") else emptyList(), end)
                assertNull(
                    onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().firstOrNull()?.config
                        ?.getOrNull(SemanticsProperties.LiveRegion),
                )
            }
        }

    /** The reader is on the row; its age goes on for the eye, and is not read out each time it changes. */
    @Test
    fun `the row a screen reader is on keeps its spoken age`() {
        var state by mutableStateOf(HomeSamples.mixed)
        val reader = TestReader()
        val tag = HomeTags.cluster("PRD")
        ScreenshotMatrix.render(
            ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK),
            content = { reader.Provide { HomeScreen(shell.clusters, true, {}, home = state, onHomeIntent = {}) } },
        ) {
            fun spoken() = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()
            onNodeWithTag(HomeTags.LIST).performScrollToNode(hasTestTag(tag))
            runOnIdle { reader.goTo(tag) }
            waitForIdle()
            val before = spoken()
            state = state.copy(now = state.now + 10.minutes)
            waitForIdle()
            assertEquals(before, spoken())
            runOnIdle { reader.goTo(null) }
            waitForIdle()
            assertNotEquals(before, spoken())
        }
    }

    @Test
    fun `only the active cluster says that it is selected`() = home(HomeSamples.mixed) { _, _ ->
        for (row in shell.clusters) {
            onNodeWithTag(HomeTags.LIST).performScrollToNode(hasTestTag(HomeTags.cluster(row.badge.code)))
            val selected = onNodeWithTag(
                HomeTags.cluster(row.badge.code),
            ).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected)
            assertEquals(if (row.active) true else null, selected, row.badge.code)
        }
    }

    /** The word of the environment was a stop beside the row's. */
    @Test
    fun `a cluster's row of the table is one stop with its button`() = home(HomeSamples.mixed, ScreenshotSize.EXPANDED) { _, _ ->
        val inside = onNodeWithTag(HomeTags.cluster("PRD"), useUnmergedTree = true).fetchSemanticsNode()
        fun stops(node: SemanticsNode): List<SemanticsNode> =
            node.children.filter { it.config.isMergingSemanticsOfDescendants } + node.children.flatMap(::stops)
        val named = stops(inside).map { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() }
        assertEquals(1, named.size, "$named")
    }

    /** The button's words alone say neither all of what, nor whether that is open. */
    @Test
    fun `show all says what it belongs to and whether it is open`() = listOf(false, true).forEach { open ->
        home(HomeSamples.mixed.copy(feedExpanded = open)) { _, home ->
            onNodeWithTag(HomeTags.LIST).performScrollToNode(hasTestTag(HomeTags.SHOW_ALL))
            val name = if (open) "Show fewer of Needs attention" else "Show all ${HomeSamples.mixed.feed.size} of Needs attention"
            onNodeWithTag(HomeTags.SHOW_ALL)
                .assertContentDescriptionEquals(name)
                .performSemanticsAction(if (open) SemanticsActions.Collapse else SemanticsActions.Expand)
            assertEquals(listOf<HomeIntent>(HomeIntent.ShowAll(!open)), home)
        }
    }
}
