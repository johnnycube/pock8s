package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.mediumLight
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.feature.detail.yaml.EDITOR_SECTION_TAG
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Rotation keeps the text, its undo, the list and the selection: they live in the ViewModel, which a rotation keeps.
 * Process death keeps none of them: saved state never held the text, and the screen says so.
 */
@OptIn(ExperimentalTestApi::class)
class ApplyRestorationTest {
    @Test
    fun rotationKeepsTheTextTheUndoTheListAndTheSelection() = uiTest(mediumLight) {
        val restoration = RecreationTester(this)
        val live = ApplyFixtures.removed()
        live.viewModel.onIntent(ApplyIntent.ShowList(true))
        live.viewModel.onIntent(ApplyIntent.Select(0))
        val editor = live.editor
        restoration.setContent { Themed(mediumLight) { live.Screen() } }
        onAllNodesWithTag(APPLY_OBJECT_TAG).assertCountEquals(1)

        restoration.recreate()

        assertSame(editor, live.viewModel.editor)
        assertEquals(ApplyCluster.SERVER_REMOVED, live.editor.text)
        assertTrue(live.editor.canUndo)
        assertEquals(0, live.viewModel.state.value.selected)
        onAllNodesWithTag(APPLY_OBJECT_TAG).assertCountEquals(1)
        onNodeWithTag(EDITOR_SECTION_TAG).assert(hasText("replicas: 2", substring = true))
        live.editor.undo()
        assertEquals(ApplyCluster.SERVER, live.editor.text)
    }

    @Test
    fun aRestoredProcessKeepsNoTextAndSaysSo() = uiTest(compactLight) {
        val saved = SavedStateHandle()
        val first = ApplyFixtures.Live(savedState = saved)
        first.paste(ApplyCluster.TWO)
        first.viewModel.onIntent(ApplyIntent.SetNamespace("payments"))
        for (key in saved.keys()) {
            val value = saved.get<Any>(key).toString()
            assertFalse("apiVersion" in value || "web" in value || "settings" in value || "/" in value, "$key holds $value")
        }

        val restored = ApplyFixtures.Live(first.server, saved)
        setContent { Themed(compactLight) { restored.Screen() } }

        onNodeWithText("The manifest was not stored. Paste or open it again.", substring = true).assertExists()
        assertNull(restored.viewModel.editor)
        assertEquals("payments", restored.viewModel.state.value.defaultNamespace, "the user's choice is no manifest")
        restored.clipboard = ApplyCluster.TWO
        onNode(hasText("Paste") and hasClickAction()).performClick()
        assertEquals(ApplyCluster.TWO, restored.editor.text)
    }
}
