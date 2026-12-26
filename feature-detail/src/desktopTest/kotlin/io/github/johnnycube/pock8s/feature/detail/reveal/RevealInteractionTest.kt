package io.github.johnnycube.pock8s.feature.detail.reveal

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.feature.detail.OVERVIEW_TAG
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.ui.clipboard.SECRET_COPY_LIMIT
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The reveal on screen: Show asks first, each value shows by its own tap, Hide and Esc mask every value at once, Copy
 * copies the whole value only on its tap, and nothing of a value reaches a screen reader unasked.
 */
@OptIn(ExperimentalTestApi::class)
class RevealInteractionTest {
    private val password = "FAKE-test-password"

    private fun SemanticsNodeInteractionsProvider.everyNode(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            node.children.forEach(::walk)
        }
        walk(onNode(isRoot(), useUnmergedTree = true).fetchSemanticsNode())
        return out
    }

    /** Every text a screen reader or a test sees, except the shown value's own password node. */
    private fun SemanticsNode.spoken(): String = listOfNotNull(
        config.getOrNull(SemanticsProperties.Text)?.joinToString(),
        config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(),
        config.getOrNull(SemanticsProperties.StateDescription),
        config.getOrNull(SemanticsProperties.TestTag),
        config.getOrNull(SemanticsProperties.EditableText)?.text,
    ).joinToString(" ")

    @Test
    fun showAsksFirstThenShowsOnlyThatValueBehindPasswordSemantics() = uiTest(compactLight) {
        val live = RevealFixtures.live()
        val copies = mutableListOf<String>()
        setContent {
            val state by live.viewModel.state.collectAsState()
            Themed(compactLight) {
                RevealFixtures.Screen(state, ScreenshotSize.COMPACT, live.viewModel::onIntent, onCopySecret = {
                    copies +=
                        it
                    true
                })
            }
        }
        assertTrue(everyNode().none { password in it.spoken() }, "nothing shown before the verification")

        onNodeWithTag(revealShowTag(RevealFixtures.PASSWORD), useUnmergedTree = true).performClick()
        waitForIdle()

        assertEquals(1, live.harness.prompted.size, "one prompt, for this Secret")
        onNodeWithTag(revealValueTag(RevealFixtures.PASSWORD), useUnmergedTree = true).assertIsDisplayed()
        val holders = everyNode().filter { password in it.spoken() }
        assertTrue(holders.isNotEmpty(), "the value is drawn")
        holders.forEach { node ->
            val guarded = generateSequence(node) { it.parent }.any { SemanticsProperties.Password in it.config }
            assertTrue(guarded, "a screen reader reads the value only under password semantics")
            // Android 14 and later hand a node marked so only to accessibility tools such as TalkBack.
            val sensitive = generateSequence(node) { it.parent }.any { it.config.getOrNull(SemanticsProperties.IsSensitiveData) == true }
            assertTrue(sensitive, "the value is marked as sensitive data")
        }
        assertTrue(everyNode().none { password in (it.config.getOrNull(SemanticsProperties.TestTag) ?: "") })
        assertTrue(everyNode().none { password in (it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: "") })
        val status = onNodeWithTag(REVEAL_STATUS_TAG, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(SemanticsProperties.LiveRegion in status.config, "the status is announced")
        assertEquals(
            "1 value shown",
            status.config[SemanticsProperties.Text].joinToString(),
            "announced: that a value is shown, never which",
        )
        assertTrue(copies.isEmpty(), "nothing on the clipboard without its own tap")
        assertTrue(everyNode().none { "FAKE-test-user" in it.spoken() }, "the other values stay hidden")

        onNodeWithTag(revealCopyTag(RevealFixtures.PASSWORD), useUnmergedTree = true).performClick()
        assertEquals(listOf(password), copies, "the whole value, as a sensitive copy")
    }

    /** An annotation of a Secret shows as a value does; the bar stands once, in the section of the last Show. */
    @Test
    fun anAnnotationShowsUnderTheSameRevealWithTheBarAboveIt() = uiTest(compactLight) {
        val live = RevealFixtures.live(RevealFixtures.annotated)
        setContent {
            val state by live.viewModel.state.collectAsState()
            Themed(compactLight) { RevealFixtures.Screen(state, ScreenshotSize.COMPACT, live.viewModel::onIntent, atSummary = true) }
        }
        val list = onNodeWithTag(OVERVIEW_TAG)
        list.performScrollToNode(hasText("Annotations (3)"))
        onNodeWithText("Annotations (3)").performClick()
        waitForIdle()
        list.performScrollToNode(hasAnyDescendant(hasTestTag(revealShowTag(RevealFixtures.OWNER))))
        assertTrue(everyNode().none { "FAKE-" in it.spoken() }, "every annotation starts hidden")

        onNodeWithTag(revealShowTag(RevealFixtures.OWNER), useUnmergedTree = true).performClick()
        waitForIdle()
        assertEquals(1, live.harness.prompted.size)
        onNodeWithTag(revealValueTag(RevealFixtures.OWNER), useUnmergedTree = true).assertExists()
        assertTrue(everyNode().any { "FAKE-test-owner" in it.spoken() })
        assertTrue(everyNode().none { "FAKE-kapp-copy" in it.spoken() || "FAKE-kubectl-copy" in it.spoken() })
        val bars = everyNode().filter { it.config.getOrNull(SemanticsProperties.TestTag) == REVEAL_BAR_TAG }
        val value = onNodeWithTag(revealValueTag(RevealFixtures.OWNER), useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(bars.single().positionInRoot.y < value.positionInRoot.y, "one bar, above the annotations")

        onNodeWithTag(REVEAL_HIDE_TAG, useUnmergedTree = true).performClick()
        waitForIdle()
        assertTrue(everyNode().none { "FAKE-" in it.spoken() }, "Hide all hides it")
    }

    @Test
    fun hideMasksEveryValueAtOnceAndSaysSo() = uiTest(compactLight) {
        val live = RevealFixtures.live()
        setContent {
            val state by live.viewModel.state.collectAsState()
            Themed(compactLight) { RevealFixtures.Screen(state, ScreenshotSize.COMPACT, live.viewModel::onIntent) }
        }
        onNodeWithTag(revealShowTag(RevealFixtures.PASSWORD), useUnmergedTree = true).performClick()
        waitForIdle()
        onNodeWithTag(revealShowTag(RevealFixtures.CONFIG), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertTrue(everyNode().any { password in it.spoken() })
        assertTrue(everyNode().any { "test-only" in it.spoken() })

        onNodeWithTag(REVEAL_HIDE_TAG, useUnmergedTree = true).performClick()
        waitForIdle()

        assertTrue(everyNode().none { password in it.spoken() || "test-only" in it.spoken() }, "every value masked")
        val status = onNodeWithTag(REVEAL_STATUS_TAG, useUnmergedTree = true).fetchSemanticsNode()
        assertEquals("Values hidden.", status.config[SemanticsProperties.Text].joinToString())
    }

    @Test
    fun escHidesAndNoKeyShowsAValueWithoutThePrompt() = uiTest(compactLight) {
        val live = RevealFixtures.live()
        live.harness.prompt =
            ReauthPrompt { purpose ->
                live.harness.prompted += purpose
                Outcome.Failure(KubeFailure.AuthenticationCancelled)
            }
        setContent {
            val state by live.viewModel.state.collectAsState()
            Themed(compactLight) { RevealFixtures.Screen(state, ScreenshotSize.COMPACT, live.viewModel::onIntent) }
        }
        // The keyboard reaches Show as it reaches any button, and every activation asks the system's prompt first: no key
        // and no shortcut shows a value past it.
        val show = onNodeWithTag(revealShowTag(RevealFixtures.PASSWORD), useUnmergedTree = true)
        show.requestFocus()
        listOf(Key.Enter, Key.Spacebar, Key.S, Key.R, Key.V, Key.C).forEach { key -> show.performKeyInput { pressKey(key) } }
        waitForIdle()
        assertTrue(everyNode().none { password in it.spoken() })
        assertTrue(live.harness.secretValues.reads.isEmpty(), "no read without a passed prompt")
        assertTrue(live.harness.prompted.size <= 2, "only the activations of Show asked")

        live.harness.prompt = ReauthPrompt { purpose -> Outcome.Success(live.harness.verifier.issue(purpose)) }
        show.performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertTrue(everyNode().any { password in it.spoken() })

        val hide = onNodeWithTag(REVEAL_HIDE_TAG, useUnmergedTree = true)
        hide.requestFocus()
        hide.performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue(everyNode().none { password in it.spoken() }, "Esc hid it")
        assertTrue(live.viewModel.state.value.reveal.shown.isEmpty())
    }

    /**
     * A rotation keeps the ViewModel and so the one reveal: the value is drawn again from the same grant, nothing asks
     * or reads again, and the two minutes run on. The grant's end still hides it.
     */
    @Test
    fun aRotationKeepsTheRevealWithoutExtendingIt() = uiTest(compactLight) {
        val live = RevealFixtures.live()
        val restoration = RecreationTester(this)
        restoration.setContent {
            val state by live.viewModel.state.collectAsState()
            Themed(compactLight) { RevealFixtures.Screen(state, ScreenshotSize.COMPACT, live.viewModel::onIntent) }
        }
        onNodeWithTag(revealShowTag(RevealFixtures.PASSWORD), useUnmergedTree = true).performClick()
        waitForIdle()
        val grant = live.viewModel.state.value.reveal.shown.getValue(RevealFixtures.PASSWORD).value
        val reads = live.harness.secretValues.reads.size

        restoration.recreate()
        waitForIdle()

        assertTrue(everyNode().any { password in it.spoken() }, "still shown after the rotation")
        assertEquals(1, live.harness.prompted.size, "no second prompt")
        assertEquals(reads, live.harness.secretValues.reads.size, "no second read")
        assertTrue(
            grant === live.viewModel.state.value.reveal.shown.getValue(RevealFixtures.PASSWORD).value,
            "the same value under the same grant",
        )

        live.harness.writeWindow.closeAll()
        waitForIdle()
        assertTrue(everyNode().none { password in it.spoken() }, "the lock still hides it")
    }

    /**
     * A credential is copied exactly. Control characters, CR LF and a bidi override stay, and the block says so before the
     * tap (the override too: the screen draws it as a marker, the copy keeps it).
     */
    @Test
    fun hostileValuesAreCopiedByteForByteAndControlCharactersAreSaidFirst() = uiTest(compactLight) {
        val live = RevealFixtures.live(RevealFixtures.hostile)
        val copies = mutableListOf<String>()
        setContent {
            val state by live.viewModel.state.collectAsState()
            Themed(compactLight) {
                RevealFixtures.Screen(state, ScreenshotSize.COMPACT, live.viewModel::onIntent, onCopySecret = {
                    copies +=
                        it
                    true
                })
            }
        }
        val expected = mapOf(
            RevealFixtures.key("data", "pass\u202Eword") to ("FAKE-\u202Etest-reversed" to true),
            RevealFixtures.key("data", "\u200Bzero-width") to ("FAKE-\u001B[31mred\u001B[0m-test" to true),
            RevealFixtures.key("data", "crlf") to ("FAKE-test-line-one\r\nFAKE-test-line-two" to true),
            RevealFixtures.key("stringData", "nul") to ("FAKE-test\u0000after-nul" to true),
        )
        for ((path, value) in expected) {
            val (text, controls) = value
            onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(revealShowTag(path)))
            onNodeWithTag(revealShowTag(path), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
            waitForIdle()
            onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(revealCopyTag(path)))
            assertEquals(
                controls,
                onAllNodesWithTag(revealControlsTag(path), useUnmergedTree = true).fetchSemanticsNodes().size == 1,
                "said: $path",
            )
            onNodeWithTag(revealCopyTag(path), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
            assertContentEquals(text.encodeToByteArray(), copies.last().encodeToByteArray(), "byte for byte: $path")
        }
        assertEquals(expected.size, copies.size, "one copy per tap, none without")
    }

    /**
     * Zero-width and bidi characters, which the screen draws as markers and the copy keeps, are said before the tap as
     * control characters are, and so is every variation selector; a tab, which every copy keeps, and plain text are not.
     */
    @Test
    fun invisibleCharactersAreSaidFirstAndATabIsNot() = uiTest(compactLight) {
        val values = mapOf(
            RevealFixtures.key("data", "zero") to ("FAKE-te\u200Bst" to true),
            RevealFixtures.key("data", "joiner") to ("FAKE-te\u2060st" to true),
            RevealFixtures.key("data", "isolate") to ("FAKE-\u2067test\u2069" to true),
            RevealFixtures.key("data", "bom") to ("\uFEFFFAKE-test" to true),
            // Every variation selector counts, an emoji's own too: the copy keeps its bytes.
            RevealFixtures.key("data", "digit") to ("FAKE-4711\uFE0E" to true),
            RevealFixtures.key("data", "emoji") to ("FAKE-\u2764\uFE0F" to true),
            RevealFixtures.key("data", "tab") to ("FAKE-test\tcolumn" to false),
            RevealFixtures.key("data", "plain") to ("FAKE-test-plain" to false),
        )
        val live = RevealFixtures.live(values.mapValues { (_, value) -> RevealFixtures.b64(value.first) })
        setContent {
            val state by live.viewModel.state.collectAsState()
            Themed(compactLight) { RevealFixtures.Screen(state, ScreenshotSize.COMPACT, live.viewModel::onIntent, onCopySecret = { true }) }
        }
        for ((path, value) in values) {
            onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(revealShowTag(path)))
            onNodeWithTag(revealShowTag(path), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
            waitForIdle()
            onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(revealCopyTag(path)))
            val said = onAllNodesWithTag(revealControlsTag(path), useUnmergedTree = true).fetchSemanticsNodes().size == 1
            assertEquals(value.second, said, "said: $path")
        }
    }

    /** A value longer than the clipboard can take says so, and offers no Copy. */
    @Test
    fun aValueTooLargeToCopySaysSoAndOffersNoCopy() = uiTest(compactLight) {
        val huge = RevealFixtures.key("data", "huge")
        val live = RevealFixtures.live(mapOf(huge to RevealFixtures.b64("F".repeat(SECRET_COPY_LIMIT + 1))))
        setContent {
            val state by live.viewModel.state.collectAsState()
            Themed(compactLight) {
                RevealFixtures.Screen(state, ScreenshotSize.COMPACT, live.viewModel::onIntent, onCopySecret = { error("no copy") })
            }
        }
        onNodeWithTag(revealShowTag(huge), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        onNodeWithTag(revealTooLargeTag(huge), useUnmergedTree = true).assertExists()
        assertTrue(onAllNodesWithTag(revealCopyTag(huge), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    /**
     * The value is not selectable, so the one way to the clipboard is Copy. A double click and Ctrl+C, which copy
     * selected text, put nothing on the clipboard Compose copies a selection to.
     */
    @Test
    fun theValueIsNotSelectable() = uiTest(compactLight) {
        val live = RevealFixtures.live()
        var clipboard: RecordingClipboard? = null
        setContent {
            val state by live.viewModel.state.collectAsState()
            val recording = RecordingClipboard(LocalClipboard.current).also { clipboard = it }
            CompositionLocalProvider(LocalClipboard provides recording) {
                Themed(compactLight) { RevealFixtures.Screen(state, ScreenshotSize.COMPACT, live.viewModel::onIntent) }
            }
        }
        onNodeWithTag(revealShowTag(RevealFixtures.PASSWORD), useUnmergedTree = true).performClick()
        waitForIdle()
        val value = onNode(hasText(password, substring = true), useUnmergedTree = true)
        value.performMouseInput { doubleClick(center) }
        waitForIdle()
        value.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
        waitForIdle()
        assertTrue(clipboard!!.set.isEmpty(), "nothing selected, nothing copied")
    }

    /** What Compose copies a selection to, recorded and kept from the system. */
    private class RecordingClipboard(private val platform: Clipboard) : Clipboard {
        val set = mutableListOf<ClipEntry?>()

        override suspend fun getClipEntry(): ClipEntry? = null

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            set += clipEntry
        }

        override val nativeClipboard: NativeClipboard get() = platform.nativeClipboard
    }

    @Test
    fun aCancelledPromptShowsNothingAndSaysSo() = uiTest(compactLight) {
        val live = RevealFixtures.live()
        live.harness.prompt = ReauthPrompt { Outcome.Failure(KubeFailure.AuthenticationCancelled) }
        setContent {
            val state by live.viewModel.state.collectAsState()
            Themed(compactLight) { RevealFixtures.Screen(state, ScreenshotSize.COMPACT, live.viewModel::onIntent) }
        }
        onNodeWithTag(revealShowTag(RevealFixtures.PASSWORD), useUnmergedTree = true).performClick()
        waitForIdle()
        assertFalse(everyNode().any { password in it.spoken() })
        val status = onNodeWithTag(REVEAL_STATUS_TAG, useUnmergedTree = true).fetchSemanticsNode()
        assertEquals("Verification cancelled. No value is shown.", status.config[SemanticsProperties.Text].joinToString())
        assertTrue(live.harness.secretValues.reads.isEmpty())
    }

    @Test
    fun aLargeValueIsDrawnInPartAndCopiedWhole() = uiTest(compactLight) {
        val live = RevealFixtures.live(RevealFixtures.large)
        val copies = mutableListOf<String>()
        val path = RevealFixtures.large.keys.single()
        setContent {
            val state by live.viewModel.state.collectAsState()
            Themed(compactLight) {
                RevealFixtures.Screen(state, ScreenshotSize.COMPACT, live.viewModel::onIntent, onCopySecret = {
                    copies +=
                        it
                    true
                })
            }
        }
        onNodeWithTag(revealShowTag(path), useUnmergedTree = true).performClick()
        waitForIdle()
        val drawn = everyNode().mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString() }.filter {
            "FAKE-test-bundle-line" in
                it
        }
        assertTrue(drawn.isNotEmpty() && drawn.all { it.length <= RevealedText.ON_SCREEN + 64 }, "at most 16 KiB drawn")
        onNodeWithTag(revealCopyTag(path), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("FAKE-test-bundle-line\n".repeat(1200), copies.single(), "Copy takes the whole value")
    }
}
