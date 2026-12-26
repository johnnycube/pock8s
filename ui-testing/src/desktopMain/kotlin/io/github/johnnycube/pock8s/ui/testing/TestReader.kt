package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import io.github.johnnycube.pock8s.ui.keys.LocalPaneTitles
import io.github.johnnycube.pock8s.ui.keys.LocalReaderPlace
import io.github.johnnycube.pock8s.ui.keys.LocalScreenReader
import io.github.johnnycube.pock8s.ui.keys.PaneTitles
import io.github.johnnycube.pock8s.ui.keys.ReaderPlace
import io.github.johnnycube.pock8s.ui.speech.ANNOUNCEMENT_TAG
import kotlin.test.assertEquals

/**
 * A screen reader for a test: it is on one control at a time and goes where the app brings it. As TalkBack it does not follow
 * the keyboard's focus by itself. The app moves it in the middle of a frame, when the tree cannot be read; so what it was
 * brought to is looked up when the test asks.
 */
@OptIn(ExperimentalTestApi::class)
class TestReader {
    val place = ReaderPlace()

    /** Test tags of controls that are gone, where the app cannot bring it any more. */
    val gone = mutableSetOf<String>()

    private var at: Any? = null
    private val marks = mutableListOf<Any>()
    private var test: DesktopComposeUiTest? = null

    /** The test tag or the words of what it is on; null where it is nowhere. */
    val on: String? get() = at?.let(::named)

    /** Everything it was brought to since the last [goTo], in order. */
    val brought: List<String?> get() = marks.map(::named)

    init {
        place.mark = { at as? String }
        place.bring = { mark ->
            (mark !in gone).also {
                if (it) {
                    marks += mark
                    move(mark)
                }
            }
        }
    }

    @Composable
    fun Provide(content: @Composable () -> Unit) =
        CompositionLocalProvider(LocalScreenReader provides true, LocalReaderPlace provides place, content = content)

    /** [content] is the one screen of a pane, as the shell shows it. */
    @Composable
    fun ProvideScreen(content: @Composable () -> Unit) = Provide {
        CompositionLocalProvider(LocalPaneTitles provides remember { PaneTitles() }, content = content)
    }

    /** Before anything is asked of it: the tree it looks in is the test's. */
    fun attach(test: DesktopComposeUiTest) {
        this.test = test
    }

    /** The user moved it, or its control went. */
    fun goTo(what: String?) {
        marks.clear()
        move(what)
    }

    private fun move(to: Any?) {
        at = to
        place.at(to as? String)
    }

    /** The words of the one node that carries a mark, whatever the property is called; a tag is its own name. */
    private fun named(mark: Any): String? {
        if (mark is String) return mark
        val carries = SemanticsMatcher("carries the mark") { node -> node.config.any { it.value === mark } }
        val found = test?.onAllNodes(carries)?.fetchSemanticsNodes(atLeastOneRootRequired = false).orEmpty().singleOrNull()?.config
        return found?.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            ?: found?.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
    }
}

/** Longer than the app waits until a screen reader knows new controls, and shorter than an announcement lasts. */
@OptIn(ExperimentalTestApi::class)
fun DesktopComposeUiTest.readerSettles() {
    waitForIdle()
    mainClock.advanceTimeBy(1_000)
    waitForIdle()
}

/** What the app says to a screen reader right now, beside what is drawn. */
@OptIn(ExperimentalTestApi::class)
fun DesktopComposeUiTest.announcements(): List<String> = onAllNodes(
    hasTestTag(ANNOUNCEMENT_TAG),
).fetchSemanticsNodes(atLeastOneRootRequired = false)
    .flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

/**
 * The loss of a cluster and its return are each said once, whatever a screen draws of the time since: [screen] shows it live
 * or lost. A break of a moment is none to talk about.
 */
@OptIn(ExperimentalTestApi::class)
fun assertSaysLossAndReturn(cluster: String, screen: @Composable (lost: Boolean) -> Unit) {
    var lost by mutableStateOf(false)
    ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = { screen(lost) }) {
        readerSettles()
        assertEquals(emptyList(), announcements(), "an answering cluster is nothing to tell")
        lost = true
        readerSettles()
        lost = false
        readerSettles()
        readerSettles()
        assertEquals(emptyList(), announcements(), "a break of a second")
        for (round in 1..2) {
            lost = true
            repeat(3) { readerSettles() }
            assertEquals(listOf("Connection to $cluster lost. Showing the last known data."), announcements(), "round $round")
            repeat(10) { readerSettles() }
            assertEquals(emptyList(), announcements(), "said once")
            lost = false
            readerSettles()
            assertEquals(listOf("Connected to $cluster again."), announcements(), "round $round")
            repeat(10) { readerSettles() }
        }
    }
}
