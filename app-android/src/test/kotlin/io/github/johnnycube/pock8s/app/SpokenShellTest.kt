package io.github.johnnycube.pock8s.app

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Application
import android.os.Build
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.core.view.children
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.navigation.rememberRouteViewModels
import io.github.johnnycube.pock8s.app.platform.ProvideScreenReader
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.domain.model.LogPhase
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.palette.PaletteEdit
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.feature.logs.LogRow
import io.github.johnnycube.pock8s.feature.logs.LogsIntent
import io.github.johnnycube.pock8s.feature.logs.LogsScreen
import io.github.johnnycube.pock8s.feature.logs.LogsScreenState
import io.github.johnnycube.pock8s.feature.logs.SourceCondition
import io.github.johnnycube.pock8s.feature.logs.SourceItem
import io.github.johnnycube.pock8s.feature.logs.SourceStyle
import io.github.johnnycube.pock8s.feature.palette.PaletteRow
import io.github.johnnycube.pock8s.feature.palette.PaletteScreen
import io.github.johnnycube.pock8s.feature.palette.PaletteState
import io.github.johnnycube.pock8s.feature.palette.PaletteTags
import io.github.johnnycube.pock8s.feature.shell.ClusterRow
import io.github.johnnycube.pock8s.feature.shell.OpenClusterTags
import io.github.johnnycube.pock8s.feature.shell.PaletteRequest
import io.github.johnnycube.pock8s.feature.shell.ShellNotice
import io.github.johnnycube.pock8s.feature.shell.ShellRouteContent
import io.github.johnnycube.pock8s.feature.shell.ShellState
import io.github.johnnycube.pock8s.feature.shell.ShellTags
import io.github.johnnycube.pock8s.feature.shell.picker.PickerContent
import io.github.johnnycube.pock8s.feature.shell.picker.PickerRow
import io.github.johnnycube.pock8s.feature.shell.picker.PickerSection
import io.github.johnnycube.pock8s.feature.shell.picker.PickerTags
import io.github.johnnycube.pock8s.feature.shell.picker.PickerValue
import io.github.johnnycube.pock8s.feature.shell.picker.SectionKind
import io.github.johnnycube.pock8s.feature.terminal.TerminalEngine
import io.github.johnnycube.pock8s.feature.terminal.TerminalIdentity
import io.github.johnnycube.pock8s.feature.terminal.TerminalPhase
import io.github.johnnycube.pock8s.feature.terminal.TerminalScreen
import io.github.johnnycube.pock8s.feature.terminal.TerminalScreenState
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.ActionFlowState
import io.github.johnnycube.pock8s.ui.action.ActionStep
import io.github.johnnycube.pock8s.ui.action.LEFT_WRITES_TAG
import io.github.johnnycube.pock8s.ui.action.LeftWrites
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.context.ContextBarState
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import io.github.johnnycube.pock8s.ui.context.ContextTags
import io.github.johnnycube.pock8s.ui.context.Crumb
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.layout.AdaptiveLayout
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.overlay.SheetRegion
import io.github.johnnycube.pock8s.ui.speech.ANNOUNCEMENT_TAG
import io.github.johnnycube.pock8s.ui.speech.Announcer
import io.github.johnnycube.pock8s.ui.speech.AnnouncerHost
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The app's shell as Android hands it to a screen reader: which controls it can reach, what they are called, where the
 * focus goes and in which order they are read, while TalkBack's exploration by touch is on. What TalkBack makes of it only a
 * device shows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], qualifiers = PHONE)
// With real regions: Compose subtracts what lies in front from what is behind, and Robolectric's stand-in subtracts nothing.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpokenShellTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    init {
        shadowOf(app).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        shadowOf(app.getSystemService(AccessibilityManager::class.java)).run {
            // Compose sends its events only to a service that is there.
            setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
            setEnabled(true)
            setTouchExplorationEnabled(true)
        }
    }

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val lab = ClusterId("lab")
    private val list = Route.ResourceList(lab, GroupKind.POD, NamespaceScope.Named("shop"))
    private val detail = Route.Detail(lab, ObjectRef(GroupKind.POD, "shop", "api-1"))
    private val both = ShellState(ready = true, stack = DrillStack(Route.Home, listOf(list, detail)))

    private var state by mutableStateOf(both)
    private var sheetOf by mutableStateOf<Route?>(null)
    private var writes by mutableStateOf(emptyList<LeftWrites>())
    private val announcer = Announcer()
    private var logs by mutableStateOf(logOf(1L..40L))

    private val shell = TerminalScreenState(TerminalIdentity("LAB", Environment.LAB, "shop", "api-1", "api"), TerminalPhase.Running)
    private val engine = TerminalEngine(40, 10, Dispatchers.Unconfined)
    private var printed by mutableStateOf(engine.frame.value)

    private fun print(text: String) {
        runBlocking { engine.feed(text.encodeToByteArray()) }
        printed = engine.frame.value
        settle()
    }

    private fun onLogs(intent: LogsIntent) {
        logs = when (intent) {
            is LogsIntent.OpenLine -> logs.copy(selected = intent.row)
            LogsIntent.CloseLine -> logs.copy(selected = null)
            LogsIntent.Pause -> logs.copy(following = false)
            else -> logs
        }
    }

    @Composable
    private fun Host() = Pock8sTheme {
        ProvideScreenReader {
            AdaptiveLayout(modifier = Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                ShellHost(
                    state = state,
                    onIntent = {},
                    routes = rememberRouteViewModels(),
                    writes = writes,
                    palette = { PaletteScreen(PaletteState(rows = choices, kindsKnown = true), onIntent = {}) },
                    routeContent = { route -> Screen(route) },
                )
            }
        }
    }

    /** Built as the app's screens are: what a sheet covers in a region, the sheet beside it. */
    @Composable
    private fun Screen(route: Route) = Box {
        if (route == Route.Home && state.clusters.isNotEmpty()) return@Box ShellRouteContent(route, state, onIntent = {})
        if (route is Route.Logs) return@Box LogsScreen(logs, ::onLogs)
        if (route is Route.Terminal) return@Box TerminalScreen(shell, printed, onIntent = {})
        SheetRegion {
            Column {
                AnnouncerHost(announcer)
                TextAction(onClick = {}, Modifier.testTag(button(route))) { Text("Button") }
            }
        }
        if (sheetOf == route) {
            Overlay("Delete", OverlayPlacement.BOTTOM_SHEET, onDismiss = { sheetOf = null }) {
                TextAction(onClick = {}, Modifier.testTag("confirm")) { Text("Delete it") }
            }
        }
    }

    private fun button(route: Route) = "button-${route::class.simpleName}"

    private fun show(first: ShellState = both) {
        state = first
        compose.setContent { Host() }
        settle()
    }

    private fun settle() {
        compose.waitForIdle()
        // Longer than the wait until the reader knows the new controls.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private val composeView: View
        get() = views(compose.activity.window.decorView).first { it.accessibilityNodeProvider != null }

    private fun views(view: View): Sequence<View> =
        sequenceOf(view) + ((view as? ViewGroup)?.children?.flatMap(::views) ?: emptySequence())

    private fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }

    private val nodes: List<SemanticsNode> get() = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode().all()

    /** Null for what a screen reader cannot reach. */
    private fun infoOf(node: SemanticsNode): AccessibilityNodeInfo? =
        composeView.accessibilityNodeProvider.createAccessibilityNodeInfo(node.id)

    /** The tags of what a screen reader can reach: the nodes Android gets, without those something in front covers whole. */
    private fun reached(): Set<String> =
        nodes.filter { infoOf(it) != null }.mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.toSet()

    /** The controls of the screens and of the shell around them that can be reached. */
    private fun behind(): Set<String> = reached() intersect
        CHROME + setOf(button(list), button(detail))

    /** As TalkBack goes to a control. */
    private fun readAt(tag: String) {
        val id = compose.onNodeWithTag(tag).fetchSemanticsNode().id
        compose.runOnUiThread {
            composeView.accessibilityNodeProvider.performAction(id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
        settle()
    }

    private val readerIsOn: String?
        get() = composeView.accessibilityNodeProvider.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.viewIdResourceName

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    /** Whatever can be pressed has a name, its own or that of what is in it, and says it once. */
    private fun assertNamed() {
        fun named(node: SemanticsNode): Boolean =
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.isNotBlank() } == true ||
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.isNotBlank() } == true ||
                SemanticsProperties.EditableText in node.config || node.children.any(::named)
        val unnamed = nodes.filter { infoOf(it)?.isClickable == true && !named(it) }
        assertEquals(emptyList(), unnamed.map { "${it.config}" })
        val twice = nodes.filter { infoOf(it)?.isClickable == true }.map(::said)
            .filter { said -> said.drop(1).any { said.first().contains(it) } }
        assertEquals(emptyList(), twice, "said twice")
    }

    /**
     * What TalkBack has to say at the stop [node]: its own words, then those of the parts that are no stop of their own. Read from
     * Android's tree, as Compose hands the description of a control with texts in it on as a child that its own tree does not show.
     */
    private fun said(node: SemanticsNode): List<String> {
        fun inside(id: Int): List<AccessibilityNodeInfo> {
            val info = composeView.accessibilityNodeProvider.createAccessibilityNodeInfo(id) ?: return emptyList()
            if (id != node.id && (info.isClickable || info.isScreenReaderFocusable)) return emptyList()
            return listOf(info) + (0 until info.childCount).flatMap { inside(childId(info, it)) }
        }
        return inside(node.id).mapNotNull { (it.contentDescription ?: it.text)?.toString() }.filter { it.isNotBlank() }
    }

    /** Compose's id of a child, which Android keeps in the upper half of its own. */
    private fun childId(info: AccessibilityNodeInfo, index: Int): Int {
        val at = ReflectionHelpers.ClassParameter.from(Int::class.java, index)
        return (ReflectionHelpers.callInstanceMethod<Long>(info, "getChildId", at) shr Int.SIZE_BITS).toInt()
    }

    private fun focusedTitle(): String {
        val title = compose.onNode(
            SemanticsMatcher("a heading with the focus") {
                SemanticsProperties.Heading in it.config && it.config.getOrNull(SemanticsProperties.Focused) == true
            },
        ).fetchSemanticsNode()
        assertNotNull(infoOf(title), "a screen reader can reach the title")
        return title.config.getOrNull(SemanticsProperties.ContentDescription)?.single()
            ?: title.config[SemanticsProperties.Text].single().text
    }

    /** The screens of the features are checked for the same with every screenshot (`assertSaidOnce`); this is what Android makes of it. */
    private fun everythingIsSaidOnce() {
        val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
        val badge = ClusterBadge(lab, "LAB", "homelab", Environment.LAB, readOnly = false)
        val chrome = ShellState(
            ready = true,
            bar = ContextBarState(cluster = badge, crumbs = listOf(Crumb("api-1"))),
            clusters = listOf(ClusterRow(badge, "https://lab.example", active = true)),
            notice = ShellNotice.SWITCH_FAILED,
            openedByRequest = badge,
        )
        show(chrome)
        for (route in listOf(null, list, detail, Route.Logs(lab, LogTarget.Pod(pod)), Route.Terminal(lab, pod, "api"))) {
            state = chrome.copy(stack = DrillStack(Route.Home, listOfNotNull(route)))
            settle()
            assertNamed()
        }
        for (sheet in listOf(chrome.copy(picker = picker), chrome.copy(palette = PaletteRequest(1)))) {
            state = sheet
            settle()
            assertNamed()
        }
    }

    @Test
    fun `everything that can be pressed has a name and says it once`() = everythingIsSaidOnce()

    @Test
    @Config(qualifiers = TABLET)
    fun `everything that can be pressed has a name and says it once on a tablet`() = everythingIsSaidOnce()

    private fun closedOffUnderAPicker() {
        show()
        val before = behind()
        assertTrue(setOf(button(detail), ContextTags.CLUSTER, ContextTags.COMMAND).all { it in before }, "$before")
        state = both.copy(picker = picker)
        settle()
        assertEquals(emptySet(), behind())
        assertTrue(PickerTags.SEARCH in reached())
        assertNamed()
        state = both
        settle()
        assertEquals(before, behind())
    }

    @Test
    fun `what lies under a picker is out of reach`() = closedOffUnderAPicker()

    @Test
    @Config(qualifiers = TABLET)
    fun `what lies under a picker is out of reach on a tablet`() = closedOffUnderAPicker()

    private fun closedOffUnderASheet(route: Route, meanwhile: () -> Unit = {}) {
        val before = behind()
        assertTrue(button(route) in before, "$before")
        sheetOf = route
        settle()
        assertEquals(emptySet(), behind())
        assertTrue("confirm" in reached())
        assertNamed()
        meanwhile()
        back()
        assertNull(sheetOf)
        assertEquals(before, behind())
    }

    @Test
    fun `what lies under a sheet of a screen is out of reach`() {
        show()
        closedOffUnderASheet(detail)
    }

    @Test
    @Config(qualifiers = TABLET)
    fun `what lies under and beside a sheet of a screen is out of reach on a tablet`() {
        show()
        closedOffUnderASheet(detail)
        closedOffUnderASheet(list)
    }

    /** The Cancel of the write that counts down, in the bar below the panes. */
    private fun canCancel(): Boolean {
        val cancel = nodes.single { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Cancel" } == true &&
                generateSequence(node) { it.parent }.any { it.config.getOrNull(SemanticsProperties.TestTag) == LEFT_WRITES_TAG }
        }
        return generateSequence(cancel) { it.parent }.takeWhile { it.config.getOrNull(SemanticsProperties.TestTag) != LEFT_WRITES_TAG }
            .any { infoOf(it)?.run { isClickable && isEnabled } == true }
    }

    /** Beside a screen's sheet; one of the shell lies over the whole window, and has to be closed first. */
    private fun aWaitingWriteUnderSheets() {
        writes = listOf(waiting)
        show()
        assertTrue(canCancel())
        closedOffUnderASheet(detail, meanwhile = { assertTrue(canCancel(), "beside a sheet of the screen") })
        for (sheet in listOf(both.copy(picker = picker), both.copy(palette = PaletteRequest(1)))) {
            state = sheet
            settle()
            assertFalse(canCancel(), "under a sheet of the shell")
            state = both
            settle()
            assertTrue(canCancel())
        }
    }

    @Test
    fun `a waiting write can be cancelled beside a sheet of a screen but not under a picker`() = aWaitingWriteUnderSheets()

    @Test
    @Config(qualifiers = TABLET)
    fun `a waiting write can be cancelled beside a sheet of a screen but not under a picker on a tablet`() = aWaitingWriteUnderSheets()

    /** The last write went, and with it the bar that has room of its own: what lies beside it must not cover the sentence. */
    private fun aStopBelowAnotherScreen() {
        writes = listOf(waiting)
        show()
        compose.onNodeWithText("Cancel").performClick()
        writes = emptyList()
        settle()
        assertEquals(listOf("Delete of api-2 stopped. Nothing was deleted."), told())
    }

    @Test
    fun `a stop below another screen is told`() = aStopBelowAnotherScreen()

    @Test
    @Config(qualifiers = MEDIUM)
    fun `a stop below another screen is told on a small tablet`() = aStopBelowAnotherScreen()

    @Test
    @Config(qualifiers = TABLET)
    fun `a stop below another screen is told on a tablet`() = aStopBelowAnotherScreen()

    @Test
    fun `a screen that opens has the focus on its title`() {
        show(both.copy(stack = DrillStack(Route.Home)))
        for ((route, title) in listOf(list to "pods in shop", detail to "pod/api-1", Route.Settings to "Settings")) {
            state = both.copy(stack = DrillStack(Route.Home, listOf(route)))
            settle()
            assertEquals(title, focusedTitle())
        }
    }

    @Test
    fun `a sheet is read from its title and gives the reader back`() {
        show()
        readAt(button(detail))
        sheetOf = detail
        settle()
        assertEquals("Delete", focusedTitle())
        readAt("confirm")
        back()
        assertEquals(button(detail), readerIsOn)
    }

    /** The line's sheet follows from the log's own rules: the line stays, also one the buffer let go of meanwhile. */
    @Test
    fun `the sheet of a log line gives the reader back to the line`() {
        show(both.copy(stack = DrillStack(Route.Home, listOf(Route.Logs(lab, LogTarget.Pod(ObjectRef(GroupKind.POD, "shop", "api-1")))))))
        readAt("log:38")
        assertFalse(logs.following, "the line that is read pauses the log")
        logs = logs.copy(selected = logs.rows.filterIsInstance<LogRow.Line>().first { it.key == 38L })
        settle()
        assertFalse("log:38" in reached())
        logs = logs.copy(rows = logOf(41L..80L).rows)
        settle()
        back()
        assertNull(logs.selected)
        assertEquals("log:38", readerIsOn)
    }

    /** What a screen reader is told now, as Android has it; nothing for a sentence that something in front covers. */
    private fun told(): List<String> =
        nodes.filter { it.config.getOrNull(SemanticsProperties.TestTag) == ANNOUNCEMENT_TAG }
            .mapNotNull { infoOf(it)?.contentDescription?.toString() }

    /** Beside the log's own sheet, in front of its scrim; a picker lies over the whole window and closes this off too. */
    @Test
    fun `what stops a log is said beside the sheet of a line but not under a picker`() {
        val stack = DrillStack(Route.Home, listOf(Route.Logs(lab, LogTarget.Pod(ObjectRef(GroupKind.POD, "shop", "api-1")))))
        val failed = LogPhase.Failed(LogFailure.Other(KubeFailure.Server(500, "etcdserver: timed out")))
        show(both.copy(stack = stack))
        logs = logs.copy(selected = logs.rows.filterIsInstance<LogRow.Line>().first { it.key == 38L })
        settle()
        logs = logs.copy(phase = failed)
        compose.waitForIdle()
        assertEquals(listOf("The log stopped."), told())
        logs = logs.copy(phase = LogPhase.Following, selected = null)
        state = both.copy(stack = stack, picker = picker)
        repeat(4) { settle() }
        logs = logs.copy(phase = failed)
        compose.waitForIdle()
        assertEquals(emptyList(), told())
    }

    /** One sentence for all that came under the picker and then under the palette, once the reader is back at the terminal. */
    @Test
    fun `output under a picker and the palette is noticed when the reader is back`() {
        val stack = DrillStack(Route.Home, listOf(Route.Terminal(lab, ObjectRef(GroupKind.POD, "shop", "api-1"), "api")))
        show(both.copy(stack = stack))
        print("$ ")
        readAt("terminal-surface")
        state = both.copy(stack = stack, picker = picker)
        settle()
        print("\r\nhello\r\n$ ")
        assertEquals(emptyList(), told())
        state = both.copy(stack = stack, palette = PaletteRequest(1))
        settle()
        print("\r\nand more\r\n$ ")
        assertEquals(emptyList(), told())
        state = both.copy(stack = stack)
        compose.waitForIdle()
        assertEquals(emptyList(), told())
        assertEquals("terminal-surface", readerIsOn)
        settle()
        assertEquals(listOf("New output in the terminal."), told())
        repeat(3) { settle() }
        assertEquals(emptyList(), told())
    }

    /** The title of a screen that shows none lies over the pane's edge, where the announcer is too. */
    @Test
    fun `an announcement reaches a screen reader beside the title`() {
        show()
        val said = "The list is up to date."
        compose.runOnUiThread { announcer.say(said) }
        compose.waitForIdle()
        val node = compose.onAllNodesWithTag(ANNOUNCEMENT_TAG).fetchSemanticsNodes().first()
        val info = assertNotNull(infoOf(node))
        assertEquals(said, info.contentDescription?.toString())
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, info.liveRegion)
    }

    /** The order a screen reader goes in, as Compose tells Android of it. */
    private fun order(): List<SemanticsNode> {
        val provider = composeView.accessibilityNodeProvider
        val known = nodes.associateBy { it.id }
        val next = known.keys.mapNotNull { id ->
            val info = provider.createAccessibilityNodeInfo(id) ?: return@mapNotNull null
            provider.addExtraDataToAccessibilityNodeInfo(id, info, BEFORE, null)
            info.extras.getInt(BEFORE, -1).takeIf { it >= 0 }?.let { id to it }
        }.toMap()
        val first = (next.keys - next.values.toSet()).single()
        return generateSequence(first) { next[it] }.mapNotNull { known[it] }.toList()
    }

    /** The rows tagged [prefix] and the field, in the order they are read. */
    private fun read(field: String, prefix: String): List<String> =
        order().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.filter { it == field || it.startsWith(prefix) }

    private fun tags(): List<String> = order().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }

    private fun screensBeforeTheChrome(vararg screens: Route) {
        show()
        val read = tags()
        assertEquals(screens.map(::button), read.filter { it.startsWith("button-") })
        val lastOfThePanes = read.indexOf(button(screens.last()))
        val chrome = read.withIndex().filter { it.value in CHROME }
        assertTrue(chrome.map { it.value }.containsAll(listOf(ContextTags.CLUSTER, ContextTags.COMMAND)), "$read")
        assertTrue(chrome.all { it.index > lastOfThePanes }, "$read")
    }

    @Test
    fun `the screen is read before the dock`() = screensBeforeTheChrome(detail)

    @Test
    @Config(qualifiers = TABLET)
    fun `the list, the detail and then the rail are read on a tablet`() = screensBeforeTheChrome(list, detail)

    /** What the shell says of itself is read where it stands: here [notices] and the marks of what is around them, in order. */
    private fun noticesAreRead(vararg inOrder: String) {
        writes = listOf(waiting)
        val badge = ClusterBadge(lab, "LAB", "homelab", Environment.LAB, readOnly = false)
        show(both.copy(notice = ShellNotice.SWITCH_FAILED, openedByRequest = badge))
        val order = order()
        val read = order.map { node ->
            node.config.getOrNull(SemanticsProperties.TestTag) ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
        }
        assertEquals(inOrder.toList(), read.filter { it in inOrder }, "$read")
        // The whole sentence, then Dismiss: which cluster it is comes before the button that ends the notice.
        val sentence = order.dropWhile { infoOf(it)?.text?.toString() != OPENED }.takeWhile { infoOf(it)?.isClickable != true }
        assertEquals(listOf(OPENED, "LAB", "homelab"), sentence.mapNotNull { infoOf(it)?.text?.toString() })
        for (tag in listOf(ShellTags.NOTICE, OpenClusterTags.OPENED)) {
            val info = assertNotNull(infoOf(compose.onNodeWithTag(tag).fetchSemanticsNode()))
            assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, info.liveRegion)
        }
    }

    @Test
    fun `the notices are read after the screen on a phone where they stand below it`() =
        noticesAreRead(button(detail), SWITCH_FAILED, OPENED, ContextTags.CLUSTER)

    @Test
    @Config(qualifiers = MEDIUM)
    fun `the notices are read after both screens in a medium window`() =
        noticesAreRead(button(list), button(detail), SWITCH_FAILED, OPENED, ContextTags.CLUSTER)

    @Test
    @Config(qualifiers = TABLET)
    fun `the notices are read before the screens on a tablet where they stand above them`() =
        noticesAreRead(SWITCH_FAILED, OPENED, button(list), button(detail), ContextTags.CLUSTER)

    /** On a phone the rows grow upward from the field, best one lowest: a step back from the field is the best one. */
    @Test
    fun `the first result is next to the field for a screen reader`() {
        show(both.copy(picker = picker))
        assertEquals(listOf(PICKED.last(), PICKED.first(), PickerTags.SEARCH), read(PickerTags.SEARCH, "picker-row-"))
        state = both.copy(palette = PaletteRequest(1))
        settle()
        val rows = choices.map(PaletteTags::row)
        assertEquals(rows.reversed() + PaletteTags.INPUT, read(PaletteTags.INPUT, "palette-row-"))
    }

    @Test
    @Config(qualifiers = TABLET)
    fun `the first result is next to the field for a screen reader on a tablet`() {
        show(both.copy(picker = picker))
        assertEquals(listOf(PickerTags.SEARCH) + PICKED, read(PickerTags.SEARCH, "picker-row-"))
        state = both.copy(palette = PaletteRequest(1))
        settle()
        assertEquals(listOf(PaletteTags.INPUT) + choices.map(PaletteTags::row), read(PaletteTags.INPUT, "palette-row-"))
    }

    private companion object {
        val CHROME = setOf(ContextTags.CLUSTER, ContextTags.NAMESPACE, ContextTags.KIND, ContextTags.COMMAND)
        const val SWITCH_FAILED = "That value cannot be set. Check the name and try again."
        const val OPENED = "Opened because another app asked:"
        const val BEFORE = "android.view.accessibility.extra.EXTRA_DATA_TEST_TRAVERSALBEFORE_VAL"

        fun logOf(keys: LongRange): LogsScreenState {
            val source = LogSource("shop", "api-1", "api")
            val style = SourceStyle("AP", 0)
            return LogsScreenState(
                cluster = "LAB",
                target = LogTarget.Pod(source.podRef),
                phase = LogPhase.Following,
                sources = listOf(SourceItem(source, style, "api", SourceCondition.STREAMING)),
                rows = keys.map { LogRow.Line(it, LogLine(source, null, "line $it"), style) },
                shownLines = keys.count(),
            )
        }

        val waiting = run {
            val api = ObjectRef(GroupKind.POD, "shop", "api-2")
            val target = WriteTarget("LAB", "homelab", Environment.LAB, "shop", "Pod", listOf(api.name))
            val facts = ActionFacts(StandardAction.DELETE)
            LeftWrites.Standard(
                1,
                ClusterId("lab"),
                ActionFlowState(ActionStep.Counting(api, StandardAction.DELETE, target, facts, 3.seconds, 5.seconds)),
            )
        }

        val names = listOf("payments", "shop")
        val picker = PickerContent(
            ContextSlot.NAMESPACE,
            listOf(PickerSection(SectionKind.RECENTS, names.map { PickerRow(PickerValue.Namespace(NamespaceScope.Named(it)), it) })),
        )
        val PICKED = names.map { PickerTags.row(SectionKind.RECENTS, PickerValue.Namespace(NamespaceScope.Named(it))) }
        val choices = listOf("deployments.apps", "deployments.example.com").map { PaletteRow.Choice(it, PaletteEdit(it, it.length)) }
    }
}

private const val PHONE = "w411dp-h891dp"
private const val MEDIUM = "w700dp-h900dp"
private const val TABLET = "w1280dp-h800dp"
