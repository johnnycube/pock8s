package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * M6-2, step A3, on the screen: each relation state is a word in place (never colour alone), a found target opens its
 * detail, and a broken descriptor's banner stands over the generic overview. Goldens let a changed word pass, so the words
 * are asserted here as nodes.
 */
@OptIn(ExperimentalTestApi::class)
class DescriptorDetailUiTest {
    private fun stateIs(text: String) = SemanticsMatcher("stateDescription is '$text'") {
        it.config.getOrNull(SemanticsProperties.StateDescription) == text
    }

    @Test
    fun everyRelationStateIsAWordInPlace() = uiTest(compactLight) {
        val intents = mutableListOf<DetailIntent>()
        setContent {
            Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.describedWidget(), ScreenshotSize.COMPACT) { intents += it } }
        }
        val words = mapOf(
            relationTargetTag("Source", 0) to "Found",
            relationTargetTag("Parts", 0) to "Not found",
            relationTargetTag("Parts", 1) to "Forbidden: needs list on secrets in namespace vault",
            relationTargetTag("Parts", 2) to "Not allowed by the descriptor",
            relationTargetTag("Parts", 3) to "Not a reference the descriptor can read",
            relationTargetTag("Inventory", 8) to "Not looked up: a detail reads at most 8 kinds and namespaces",
        )
        for ((tag, word) in words) {
            onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(tag))
            onNodeWithTag(tag).assert(stateIs(word))
        }
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasText("9 of 212 shown"))
        onNodeWithText("9 of 212 shown").assertExists()
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(relationTargetTag("Parts", 0)))
        onNodeWithTag(relationTargetTag("Parts", 0)).performClick()
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(relationTargetTag("Source", 0)))
        onNodeWithTag(relationTargetTag("Source", 0)).performClick()
        assertEquals(listOf<DetailIntent>(DetailIntent.OpenRelation(DescriptorDetails.settings)), intents)
    }

    /** Review of A3, item 7: the descriptor's words stand in its own frame, and a section spelled as the app's says whose it is. */
    @Test
    fun theDescriptorsSectionsStandInItsFrame() = uiTest(compactLight) {
        setContent { Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.describedWidget(), ScreenshotSize.COMPACT) } }
        val inFrame = hasAnyAncestor(hasTestTag(DESCRIPTOR_GROUP_TAG))
        onNode(hasTestTag(DESCRIPTOR_BADGE_TAG) and inFrame).assertExists()
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasText("(descriptor)", substring = true))
        onNode(hasText("Status", substring = true) and hasText("(descriptor)", substring = true) and inFrame).assertExists()
        onNode(hasText("Storage", substring = true) and inFrame).assertExists()
    }

    @Test
    fun aBrokenDescriptorsBannerStandsOverTheGenericOverview() = uiTest(compactLight) {
        setContent { Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.brokenDescriptorWidget(), ScreenshotSize.COMPACT) } }
        onNodeWithTag(DESCRIPTOR_BADGE_TAG).assert(stateIs("Descriptor not used, broken:"))
        onNodeWithTag(DESCRIPTOR_GROUP_TAG).assertDoesNotExist()
        onNodeWithText("The generic view is shown.").assertExists()
        onNodeWithTag(RELATIONS_TAG).assertDoesNotExist()
    }
}
