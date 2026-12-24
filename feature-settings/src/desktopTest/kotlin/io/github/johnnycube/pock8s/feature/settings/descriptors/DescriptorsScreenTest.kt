package io.github.johnnycube.pock8s.feature.settings.descriptors

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.descriptor.DescribedKind
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorIssue
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptorState
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptors
import io.github.johnnycube.pock8s.ui.input.FilePickFailure
import io.github.johnnycube.pock8s.ui.input.TextRefusal
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DescriptorsScreenTest {
    private val compactLight = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)

    /** The prompt's two buttons are the only ways to decide; an inert action is text, never a button. */
    @Test
    fun thePromptDecidesOnlyByItsButtonsAndItsActionsAreText() = runDesktopComposeUiTest(
        width = compactLight.size.width,
        height = compactLight.size.height,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val intents = mutableListOf<DescriptorsIntent>()
        setContent {
            Themed(compactLight) {
                DescriptorsScreen(DescriptorsState(prompt = DescriptorPrompt.Trust(DescriptorsSamples.review)), onIntent = {
                    intents += it
                }, onImport = {})
            }
        }
        val call = DescriptorsSamples.review.descriptors.single().preview.inertActions.first().call
        onNodeWithTag(DescriptorsTags.PROMPT).assertIsDisplayed()
        assertEquals(0, onAllNodesWithText(call, substring = true).fetchSemanticsNodes().count { hasClickAction().matches(it) })
        onNodeWithTag(DescriptorsTags.USE).performScrollTo().performClick()
        onNodeWithTag(DescriptorsTags.CANCEL).performScrollTo().performClick()
        assertEquals(listOf(DescriptorsIntent.Trust, DescriptorsIntent.Discard), intents)
    }

    @Test
    fun aPendingFileOffersReviewAndATrustedOneDoesNot() = runDesktopComposeUiTest(
        width = compactLight.size.width,
        height = compactLight.size.height,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val intents = mutableListOf<DescriptorsIntent>()
        setContent {
            Themed(compactLight) {
                DescriptorsScreen(DescriptorsState(UserDescriptors.Listed(DescriptorsSamples.files)), onIntent = {
                    intents += it
                }, onImport = {})
            }
        }
        onNodeWithTag(DescriptorsTags.review(1)).assertDoesNotExist()
        onNodeWithTag(DescriptorsTags.review(2)).performScrollTo().performClick()
        onNodeWithTag(DescriptorsTags.remove(1)).performScrollTo().performClick()
        assertEquals(listOf(DescriptorsIntent.Review(2), DescriptorsIntent.AskRemove(1)), intents)
        assertEquals(1, onAllNodesWithText("Not trusted: changes nothing").fetchSemanticsNodes().size)
        onNodeWithTag(DescriptorsTags.file(2)).assert(hasAnyDescendant(hasText("all-green", substring = true)))
    }

    /** Rotation or split screen keeps where the user had scrolled to, in the list and in the prompt. */
    @Test
    fun theScrollPositionSurvivesRecreation() = runDesktopComposeUiTest(
        width = compactLight.size.width,
        height = 420,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        var state by mutableStateOf(DescriptorsState(prompt = DescriptorPrompt.Trust(DescriptorsSamples.review)))
        val restoration = RecreationTester(this)
        restoration.setContent { Themed(compactLight) { DescriptorsScreen(state, onIntent = {}, onImport = {}) } }
        onNodeWithTag(DescriptorsTags.USE).performScrollTo().assertIsDisplayed()

        restoration.recreate()

        onNodeWithTag(DescriptorsTags.USE).assertIsDisplayed()
        // Closing the sheet shows the list from where it was, its top here.
        state = DescriptorsState(UserDescriptors.Listed(DescriptorsSamples.files))
        onNodeWithTag(DescriptorsTags.IMPORT).assertIsDisplayed()
    }

    /** Every notice has its words, and every state of a descriptor its line. */
    @Test
    fun everyNoticeAndStateIsSaid() = runDesktopComposeUiTest(
        width = compactLight.size.width,
        height = compactLight.size.height,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val notices = listOf(
            DescriptorsNotice.FileRefused(TextRefusal.TOO_LARGE),
            DescriptorsNotice.FileRefused(TextRefusal.NOT_UTF8),
            DescriptorsNotice.FileRefused(TextRefusal.CONTROL_CHARACTER),
        ) + FilePickFailure.entries.map { DescriptorsNotice.FileFailed(it) } + listOf(
            DescriptorsNotice.AlreadyInUse("sha256:3fa2c1d04b7e8a91"),
            DescriptorsNotice.TooMany(32),
            DescriptorsNotice.Trusted("sha256:3fa2c1d04b7e8a91"),
            DescriptorsNotice.Removed("sha256:3fa2c1d04b7e8a91"),
            DescriptorsNotice.Gone,
            DescriptorsNotice.Failed,
        )
        val kind = DescribedKind("w", GroupKind("", "ConfigMap"))
        val file = DescriptorsSamples.files.first().copy(
            descriptors = listOf(
                UserDescriptorState(kind, UserDescriptorState.State.Loading),
                UserDescriptorState(kind, UserDescriptorState.State.NotLoaded),
                UserDescriptorState(kind, UserDescriptorState.State.InUse(null)),
                UserDescriptorState(
                    kind,
                    UserDescriptorState.State.Broken(
                        DescriptorProblem(DescriptorProblem.Code.UNKNOWN_FIELD, "spec.x", 2, listOf("columns")),
                    ),
                ),
            ),
        )
        var state by mutableStateOf(DescriptorsState(UserDescriptors.Listed(listOf(file)), readingFile = true))
        val intents = mutableListOf<DescriptorsIntent>()
        setContent { Themed(compactLight) { DescriptorsScreen(state, onIntent = { intents += it }, onImport = {}) } }
        assertEquals(4, onAllNodesWithText("for ConfigMap").fetchSemanticsNodes().size)
        val said = mutableSetOf<String>()
        for (notice in notices) {
            state = state.copy(notice = notice, readingFile = false, busy = true)
            waitForIdle()
            said += onAllNodes(hasAnyAncestor(hasTestTag(DescriptorsTags.NOTICE)), useUnmergedTree = true).fetchSemanticsNodes()
                .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                .joinToString { it.text }
        }
        assertEquals(notices.size, said.size)
        // The limit of a descriptor file, not the picker's own of 512 KiB, which a larger file meets first.
        assertTrue(said.first().startsWith("A descriptor file may have at most 256 KiB."), said.first())
    }

    @Test
    fun aFileThatNoLongerPassesOffersRemovalAndClose() = runDesktopComposeUiTest(
        width = compactLight.size.width,
        height = compactLight.size.height,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val intents = mutableListOf<DescriptorsIntent>()
        val issue =
            DescriptorIssue(
                DescriptorProblem(DescriptorProblem.Code.UNKNOWN_FIELD, "spec.colums", 9, listOf("columns")),
                0,
                "my-widget",
                GroupKind("", "Pod"),
            )
        setContent {
            Themed(compactLight) {
                DescriptorsScreen(
                    DescriptorsState(prompt = DescriptorPrompt.NoLongerValid(DescriptorsSamples.files.last(), listOf(issue))),
                    onIntent = { intents += it },
                    onImport = {},
                )
            }
        }
        onNodeWithTag(DescriptorsTags.CANCEL).performScrollTo().performClick()
        onNodeWithTag(DescriptorsTags.CLOSE).performScrollTo().performClick()
        assertEquals(listOf(DescriptorsIntent.Discard, DescriptorsIntent.ClosePrompt), intents)
    }

    /** Review item 4: a prompt that changed takes the focus to what changed, and "Use descriptor" waits while it settles. */
    @Test
    fun aChangedPromptFocusesTheChangeAndHoldsUse() = runDesktopComposeUiTest(
        width = compactLight.size.width,
        height = compactLight.size.height,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        var state by mutableStateOf(
            DescriptorsState(prompt = DescriptorPrompt.Trust(DescriptorsSamples.review, changed = true, settling = true)),
        )
        setContent { Themed(compactLight) { DescriptorsScreen(state, onIntent = {}, onImport = {}) } }
        onNodeWithTag(DescriptorsTags.CHANGED).assertIsFocused()
        onNodeWithTag(DescriptorsTags.USE).performScrollTo().assertIsNotEnabled()
        state = DescriptorsState(prompt = DescriptorPrompt.Trust(DescriptorsSamples.review, changed = true))
        onNodeWithTag(DescriptorsTags.USE).assertIsEnabled()
    }

    /** Review item 1: a file whose short name another file has says so in its prompt. */
    @Test
    fun aSharedShortNameIsSaid() = runDesktopComposeUiTest(
        width = compactLight.size.width,
        height = compactLight.size.height,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        setContent {
            Themed(compactLight) {
                DescriptorsScreen(DescriptorsState(prompt = DescriptorPrompt.Trust(DescriptorsSamples.review)), onIntent = {
                }, onImport = {})
            }
        }
        assertEquals(1, onAllNodesWithText("Another of your files is also called", substring = true).fetchSemanticsNodes().size)
    }
}
