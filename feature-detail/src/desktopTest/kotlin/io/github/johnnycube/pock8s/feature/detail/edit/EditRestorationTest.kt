package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.edit.MergeSide
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.mediumLight
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SEARCH_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SECTION_TAG
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Rotation keeps the draft, the diff and the conflict choices: they live in the ViewModel, which a rotation keeps; the
 * screen is composed again around them. Process death keeps none of them: the screen says the draft is gone.
 */
@OptIn(ExperimentalTestApi::class)
class EditRestorationTest {
    @Test
    fun rotationKeepsTheDraftAndTheSearch() = uiTest(compactLight) {
        val restoration = RecreationTester(this)
        val live = EditFixtures.Live()
        live.type("replicas: 2", "replicas: 3")
        restoration.setContent { Themed(compactLight) { live.Screen() } }
        onNodeWithTag(EDITOR_SEARCH_TAG).performTextInput("image")

        restoration.recreate()

        onNodeWithTag(EDITOR_SECTION_TAG).assert(androidx.compose.ui.test.hasText("replicas: 3", substring = true))
        onNodeWithTag(EDITOR_SEARCH_TAG).assert(androidx.compose.ui.test.hasText("image", substring = true))
        onNodeWithText("1 of 1").assertExists()
    }

    @Test
    fun rotationKeepsTheDiffAndItsView() = uiTest(mediumLight) {
        val restoration = RecreationTester(this)
        val live = EditFixtures.diff(DiffView.SIDE_BY_SIDE)
        val before = live.viewModel.state.value.step
        restoration.setContent { Themed(mediumLight) { live.Screen() } }
        onNodeWithTag(DIFF_SIDE_TAG).assertExists()

        restoration.recreate()

        onNodeWithTag(DIFF_SIDE_TAG).assertExists()
        assertEquals(before, live.viewModel.state.value.step, "the same dry run: the receipt still confirms it")
        assertEquals(1, live.server.writes.dryRuns.size, "no new dry run")
    }

    @Test
    fun rotationKeepsTheConflictChoices() = uiTest(compactLight) {
        val restoration = RecreationTester(this)
        val live = EditFixtures.conflict()
        restoration.setContent { Themed(compactLight) { live.Screen() } }
        onNodeWithTag(EDIT_CONFLICT_TAG).performScrollToNode(hasText("Keep mine"))
        onNode(hasText("Keep mine") and hasClickAction()).performClick()

        restoration.recreate()

        val conflict = assertIs<EditStep.Conflict>(live.viewModel.state.value.step)
        assertEquals(listOf(MergeSide.MINE), conflict.choices.values.toList())
        onNodeWithTag(EDIT_CONFLICT_TAG).performScrollToNode(hasText("Keep mine"))
        onNode(hasText("Keep mine") and hasClickAction()).assert(androidx.compose.ui.test.isSelected())
    }

    /** After the process died, nothing of the draft is in saved state: the screen says so and opens the object again. */
    @Test
    fun aRestoredProcessHasNoDraft() = uiTest(compactLight) {
        val saved = SavedStateHandle()
        val first = EditFixtures.Live(savedState = saved)
        first.type("replicas: 2", "replicas: 3")
        assertTrue(saved.keys().none { saved.get<Any>(it).toString().contains("replicas") })

        val restored = EditFixtures.Live(first.server, saved)
        setContent { Themed(compactLight) { restored.Screen() } }
        onNodeWithText("The draft is gone").assertExists()
        onNode(hasText("Open the current version") and hasClickAction()).performClick()
        onNodeWithTag(EDITOR_SECTION_TAG).assert(androidx.compose.ui.test.hasText("replicas: 2", substring = true))
    }
}
