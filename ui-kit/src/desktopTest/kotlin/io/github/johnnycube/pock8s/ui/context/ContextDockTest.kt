package io.github.johnnycube.pock8s.ui.context

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The dock names cluster, kind and namespace at every font size: at 200 % on a narrow phone the namespace was not drawn. */
@OptIn(ExperimentalTestApi::class)
class ContextDockTest {
    private val prod = ClusterBadge(ClusterId("prod"), "PRD", "prod-eu-west", Environment.PRODUCTION, readOnly = true)
    private val deployments = KindBadge(GroupKind.DEPLOYMENT, "deploy", "deployments")
    private val state = ContextBarState(prod, NamespaceScope.Named("payments"), deployments)

    private fun dock(
        width: Int,
        fontScale: Float,
        state: ContextBarState = this.state,
        demoSaid: Boolean = false,
        check: DesktopComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = width, height = 400, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)) {
                    Box { ContextDock(state, ContextBarActions(), Modifier.testTag("dock"), demoSaid) }
                }
            }
        }
        waitForIdle()
        check()
    }

    private fun DesktopComposeUiTest.bounds(tag: String): DpRect = onNodeWithTag(tag).getUnclippedBoundsInRoot()

    @Test
    fun atTwiceTheFontSizeKindAndNamespaceAreBothReadable() = dock(ScreenshotMatrix.LARGE_FONT_WIDTH, 2f) {
        val kind = bounds(ContextTags.KIND)
        val namespace = bounds(ContextTags.NAMESPACE)
        // Six and eight characters, and the chip's padding.
        assertTrue(kind.width >= 90.dp, "kind whole, is ${kind.width}")
        assertTrue(namespace.width >= 150.dp, "namespace whole, is ${namespace.width}")
        assertTrue(namespace.right <= 320.dp && namespace.left >= kind.right, "beside the kind and inside the window")
        assertTrue(namespace.bottom <= bounds("dock").bottom, "inside the dock")
    }

    @Test
    fun aLongKindLeavesTheNamespaceItsRoom() = dock(
        ScreenshotMatrix.LARGE_FONT_WIDTH,
        2f,
        state.copy(kind = KindBadge(GroupKind("example.com", "Very"), "verylongshortnameofacustomkind", "very")),
    ) {
        val namespace = bounds(ContextTags.NAMESPACE)
        assertTrue(namespace.width >= 100.dp, "is ${namespace.width}")
        assertTrue(namespace.right <= 320.dp, "ends at ${namespace.right}")
    }

    @Test
    fun atTheNormalFontSizeTheDockKeepsItsOneLine() = dock(400, 1f) {
        assertEquals(bounds(ContextTags.CLUSTER).top, bounds(ContextTags.NAMESPACE).top)
        assertEquals(68.dp, bounds("dock").height, "the dock and its band")
    }

    /** A glyph beside a word grows with it. */
    @Test
    fun aStatusGlyphGrowsWithTheText() = runDesktopComposeUiTest(width = 320, height = 100) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)) {
                    Box { StatusGlyph(HealthState.FAILED, Modifier.testTag("glyph")) }
                }
            }
        }
        assertEquals(32.dp, bounds("glyph").height)
    }

    private val demo = prod.copy(id = ClusterId.DEMO, code = "DEMO", name = "demo", demo = true)

    private val phones = listOf(360, 384, 393, 411)

    /** What stands in the dock of a phone beside the chips. */
    private enum class Busy(
        val window: Boolean,
        val activities: Int,
    ) {
        LOCKED(false, 0),
        ACTIVITY(false, 1),
        WINDOW(true, 0),
        BOTH(true, 1),
    }

    private fun busy(cluster: ClusterBadge, busy: Busy, kind: KindBadge = deployments) = ContextBarState(
        if (busy.window) cluster.copy(readOnly = false, writeWindowLeft = 4.minutes + 59.seconds) else cluster,
        NamespaceScope.Named("shop"),
        kind,
        activityCount = busy.activities,
    )

    /**
     * On which phones the dock has one line at the normal font size. On the demo cluster the word Demo gives way, as the band above
     * the screen says it, then the kind at its end. The narrowest phone with a write window open and something running has no room
     * for all of it: the time left is never cut, and each control keeps its 48 dp.
     */
    @Test
    fun aPhonesDockKeepsItsOneLineWhateverItShows() {
        val request = KindBadge(GroupKind("cert-manager.io", "CertificateRequest"), "certificaterequest", "certificaterequests")
        val pods = KindBadge(GroupKind.POD, "po", "pods")
        for (cluster in listOf(prod, demo)) {
            for (width in phones) {
                for (busy in Busy.entries) {
                    val lines = if (width == 360 && busy == Busy.BOTH) 2 else 1
                    for (kind in listOf(pods, deployments, request)) {
                        val cell = "${cluster.code}, $width dp, $busy, ${kind.shortName}"
                        val state = busy(cluster, busy, kind)
                        // Without the word Demo a chip is as wide as that of a real cluster with this code.
                        var least = 0.dp
                        dock(900, 1f, state.copy(cluster = state.cluster?.copy(demo = false))) { least = bounds(ContextTags.CLUSTER).width }
                        dock(width, 1f, state, demoSaid = true) {
                            assertEquals(if (lines == 1) 68.dp else 122.dp, bounds("dock").height, cell)
                            assertTrue(
                                bounds(ContextTags.CLUSTER).width >= least - 2.dp,
                                "$cell: the code, the lock and the time left are whole",
                            )
                            assertTrue(bounds(ContextTags.KIND).width >= 48.dp, "$cell: the kind can be tapped")
                            assertTrue(bounds(ContextTags.NAMESPACE).left > bounds(ContextTags.KIND).right, "$cell: chips apart")
                            if (lines == 2) return@dock
                            assertTrue(bounds(ContextTags.KIND).left > bounds(ContextTags.CLUSTER).right, "$cell: chips apart")
                            assertTrue(bounds(ContextTags.NAMESPACE).right <= bounds(ContextTags.COMMAND).left, cell)
                        }
                    }
                }
            }
        }
    }

    /**
     * What gives way for a namespace as long as `kube-system`: first the word Demo, then the kind at its end, and only then the
     * namespace gets shorter than four characters and the ellipsis. At 393 dp the demo showed "ku...m" beside the word and the
     * whole kind. The cases with one character less have no more to give: the kind is as narrow as a finger needs.
     */
    @Test
    fun aLongNamespaceKeepsItsCharactersBeforeTheWordDemoAndTheKind() {
        val pods = KindBadge(GroupKind.POD, "po", "pods")
        val narrowest = setOf("PRD 360 ACTIVITY", "PRD 384 BOTH", "DEMO 384 BOTH")
        val twoLines = setOf("PRD 360 BOTH", "DEMO 360 BOTH", "DEMO 360 ACTIVITY")
        for (cluster in listOf(prod, demo)) {
            for (kind in listOf(pods, deployments)) {
                for (busy in Busy.entries) {
                    for (width in phones) {
                        val name = "${cluster.code} $width $busy"
                        val state = busy(cluster, busy, kind).copy(namespace = NamespaceScope.Named("kube-system"))
                        var whole = 0.dp
                        var short = 0.dp
                        dock(900, 1f, state) { whole = bounds(ContextTags.KIND).width }
                        val unmarked = state.copy(cluster = state.cluster?.copy(demo = false))
                        dock(900, 1f, unmarked) { short = bounds(ContextTags.CLUSTER).width }
                        dock(width, 1f, state, demoSaid = true) {
                            val cell = "$name ${kind.shortName}"
                            val lines = if (name in twoLines) 2 else 1
                            assertEquals(if (lines == 1) 68.dp else 122.dp, bounds("dock").height, cell)
                            // The chip's padding and 9.6 dp for each character.
                            val shown = ((bounds(ContextTags.NAMESPACE).width - 20.dp) / 9.6.dp).toInt()
                            assertTrue(shown >= if (name in narrowest) 4 else 5, "$cell: $shown characters")
                            if (lines == 2) return@dock
                            if (name in narrowest) assertEquals(48.dp, bounds(ContextTags.KIND).width, "$cell: the kind has given all")
                            val kindIsShort = bounds(ContextTags.KIND).width < whole
                            assertTrue(
                                !kindIsShort || bounds(ContextTags.CLUSTER).width <= short + 2.dp,
                                "$cell: the word Demo goes before the kind",
                            )
                        }
                    }
                }
            }
        }
    }

    /** The word Demo is there while it has room, and wherever nothing else on the screen says it, as on Home. */
    @Test
    fun theWordDemoGivesWayOnlyWhereTheScreenSaysIt() {
        fun width(window: Int, busy: Busy, said: Boolean, fontScale: Float = 1f): Dp {
            var width = 0.dp
            dock(window, fontScale, busy(demo, busy), demoSaid = said) {
                width = bounds(ContextTags.CLUSTER).width
                val words = onNodeWithTag(ContextTags.CLUSTER).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
                assertTrue(words.startsWith("Demo cluster DEMO"), "a screen reader hears it either way: $words")
            }
            return width
        }
        for (busy in Busy.entries) {
            val whole = width(900, busy, said = false)
            assertEquals(whole, width(900, busy, said = true), "$busy: it has room")
            for (phone in phones) {
                assertEquals(whole, width(phone, busy, said = false), "$busy, $phone: nothing else says it")
            }
        }
        assertTrue(width(360, Busy.LOCKED, said = true) < width(360, Busy.LOCKED, said = false) - 30.dp, "the word, not a part of it")
        // The width alone does not say whether the word is drawn: drawn without room, it would lie over the lock.
        fun drawn(said: Boolean): Int {
            var words = 0
            dock(360, 1f, busy(demo, Busy.LOCKED), demoSaid = said) {
                words = onAllNodesWithText("Demo", useUnmergedTree = true).fetchSemanticsNodes().count { it.layoutInfo.isPlaced }
            }
            return words
        }
        assertEquals(0, drawn(said = true), "the word is not drawn where it gave way")
        assertEquals(1, drawn(said = false), "and is drawn where it stays")
        assertEquals(width(360, Busy.BOTH, said = false), width(360, Busy.BOTH, said = true), "on two lines it has room again")
        assertEquals(width(320, Busy.WINDOW, false, fontScale = 2f), width(320, Busy.WINDOW, true, fontScale = 2f), "large text")
    }
}
