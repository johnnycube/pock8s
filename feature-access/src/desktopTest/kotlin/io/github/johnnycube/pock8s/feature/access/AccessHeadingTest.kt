package io.github.johnnycube.pock8s.feature.access

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class AccessHeadingTest {
    /** A screen reader moves from heading to heading: what went wrong is one of them. */
    @Test
    fun theTitleOfAnIncompleteAnswerIsAHeading() = uiTest(compactLight) {
        setContent { Themed(compactLight) { AccessScreen(AccessFixtures.incomplete(), onIntent = {}) } }
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        onNode(hasText("This list is incomplete") and heading).assertExists()
    }
}
