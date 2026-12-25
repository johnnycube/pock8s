package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.HoldAnswer
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsIntent
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsScreen
import io.github.johnnycube.pock8s.feature.clusters.settings.ConfirmationState
import io.github.johnnycube.pock8s.feature.clusters.settings.SettingsTags
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The section on confirming a write in a cluster's settings: its two choices, what they say, and settings nobody can read. */
class ClusterConfirmationSettingsUiTest {
    private val rows = listOf(SettingsTags.CONFIRM_HOLD, SettingsTags.CONFIRM_TYPE)
    private val meanings = mapOf(
        SettingsTags.CONFIRM_HOLD to "Keep the button pressed for one second, then let go.",
        SettingsTags.CONFIRM_TYPE to "Type the object’s name, or the number of objects when there are several.",
    )

    private fun shows(
        confirmation: ConfirmationState,
        fontScale: Float = 1f,
        intents: MutableList<ClusterSettingsIntent> = mutableListOf(),
        block: DesktopComposeUiTest.() -> Unit,
    ) {
        val state = ClustersSamples.settings(confirmation = confirmation)
        val content = @Composable { ClusterSettingsScreen(state, onIntent = { intents += it }) }
        ScreenshotMatrix.renderWindow(400, 6000, fontScale = fontScale, content = content, block = block)
    }

    @Test
    fun `each choice is a radio button that says what it means`() {
        val intents = mutableListOf<ClusterSettingsIntent>()
        shows(ConfirmationState(), intents = intents) {
            for (row in rows) {
                val node = onNodeWithTag(row)
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                    .assertHeightIsAtLeast(48.dp)
                    .fetchSemanticsNode()
                val heard = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                assertTrue(heard.any { meanings.getValue(row).trimEnd('.') in it }, "$heard")
            }
            onNodeWithTag(SettingsTags.CONFIRM_HOLD).assertIsSelected()
            onNodeWithTag(SettingsTags.CONFIRM_TYPE).assertIsNotSelected().performClick()
        }
        assertEquals<List<ClusterSettingsIntent>>(listOf(ClusterSettingsIntent.SetHoldAnswer(HoldAnswer.TYPE)), intents)
    }

    @Test
    fun `settings that cannot be read are said and only a readable document takes a choice`() {
        shows(ConfirmationState(HoldAnswer.UNREADABLE)) {
            onNodeWithText("This choice was saved by a newer version of pock8s.", substring = true).assertExists()
            rows.forEach { onNodeWithTag(it).assertIsNotSelected().assertIsEnabled() }
        }
        shows(ConfirmationState(HoldAnswer.UNREADABLE, damaged = true)) {
            onNodeWithText("The saved settings of this cluster cannot be read. Until they can, the name is typed.").assertExists()
            onNodeWithTag(SettingsTags.CONFIRM_HOLD).assertIsNotSelected().assertIsNotEnabled()
            onNodeWithTag(SettingsTags.CONFIRM_TYPE).assertIsSelected().assertIsNotEnabled()
        }
    }

    @Test
    fun `at twice the font a choice keeps its label and its meaning inside its row`() = shows(ConfirmationState(), fontScale = 2f) {
        for ((row, meaning) in meanings) {
            val bounds = onNodeWithTag(row).fetchSemanticsNode().boundsInRoot
            val label = if (row == SettingsTags.CONFIRM_HOLD) "Hold the button" else "Type the name"
            for (text in listOf(label, meaning)) {
                val drawn = onNode(hasText(text) and hasAnyAncestor(hasTestTag(row)), useUnmergedTree = true).fetchSemanticsNode()
                assertTrue(drawn.boundsInRoot.top >= bounds.top && drawn.boundsInRoot.bottom <= bounds.bottom, "$text in $bounds")
                assertTrue(drawn.boundsInRoot.size.height > 0f, text)
            }
        }
    }
}
