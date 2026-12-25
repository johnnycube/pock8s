package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test

/** The log with a screen reader: a named filter, a refusal whose title is a heading. */
@OptIn(ExperimentalTestApi::class)
class LogsAccessibilityTest {
    /** The placeholder goes with the first letter; the name does not. */
    @Test
    fun theFilterKeepsItsNameWhileItHoldsText() = uiTest(compactLight) {
        setContent { Themed(compactLight) { LogsScreen(LogsFixtures.filtered(), onIntent = {}) } }
        onNodeWithTag(LOG_FILTER_TAG).assert(hasContentDescription("Filter lines"))
    }

    @Test
    fun theTitleOfARefusalIsAHeading() = uiTest(compactLight) {
        setContent { Themed(compactLight) { LogsScreen(LogsFixtures.forbidden(), onIntent = {}) } }
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        onNode(hasText("No permission", substring = true) and heading).assertExists()
    }
}
