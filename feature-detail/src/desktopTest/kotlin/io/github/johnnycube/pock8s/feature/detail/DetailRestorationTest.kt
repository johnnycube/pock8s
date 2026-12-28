package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_LIST_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_SEARCH_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDocument
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlSamples
import io.github.johnnycube.pock8s.feature.detail.yaml.yamlLineTag
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Rotation and process death keep folds, open sections, search and scroll (CONTRIBUTING.md, "Tests"). */
@OptIn(ExperimentalTestApi::class)
class DetailRestorationTest {
    @Test
    fun overviewFoldsSectionsAndScrollSurviveRecreation() = uiTest(compactLight) {
        val restoration = RecreationTester(this)
        val state = DetailFixtures.deploymentOverview()
        restoration.setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }
        val selector = treeLineTag("spec.selector.matchLabels")
        val label = treeLineTag("spec.selector.matchLabels.app")

        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasText("Annotations (1)", substring = true))
        onNodeWithText("Annotations (1)", substring = true).performClick()
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(selector))
        onNodeWithTag(selector).performClick()
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(label))

        restoration.recreate()

        onNodeWithTag(label).assertIsDisplayed()
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasText("deployment.kubernetes.io/revision", substring = true))
    }

    @Test
    fun yamlFoldsSearchAndScrollSurviveRecreation() = uiTest(mediumLight) {
        val restoration = RecreationTester(this)
        val state = DetailFixtures.deploymentYaml(YamlSamples.large(2_000))
        restoration.setContent { Themed(mediumLight) { DetailFixtures.Screen(state, ScreenshotSize.MEDIUM) } }

        onNodeWithTag(yamlLineTag(2)).performClick()
        onNodeWithTag(YAML_SEARCH_TAG).performTextInput("entry-150:")
        onNodeWithTag(YAML_LIST_TAG).performScrollToIndex(900)

        restoration.recreate()

        assertEquals(0, onAllNodesWithTag(yamlLineTag(3)).fetchSemanticsNodes().size, "metadata stays folded")
        onNodeWithTag(YAML_SEARCH_TAG).assert(hasText("entry-150:", substring = true))
        assertEquals(0, onAllNodesWithTag(yamlLineTag(0)).fetchSemanticsNodes().size, "still scrolled down")
    }

    /**
     * Regression: after Edit YAML and Back the search was kept, but the view jumped to the current match (line 25)
     * instead of the line the user had scrolled to (line 36). Coming back to the tab, from the editor as after a
     * rotation, restores the place; only a search step jumps.
     */
    @Test
    fun aReturnToTheYamlTabKeepsTheScrolledLineNotTheMatch() = uiTest(mediumLight) {
        val restoration = RecreationTester(this)
        val state = DetailFixtures.deploymentYaml(YamlSamples.large(2_000))
        restoration.setContent { Themed(mediumLight) { DetailFixtures.Screen(state, ScreenshotSize.MEDIUM) } }

        onNodeWithTag(YAML_SEARCH_TAG).performTextInput("entry-10:")
        waitForIdle()
        val match = firstShownLine()
        onNodeWithTag(YAML_LIST_TAG).performScrollToIndex(match + 600)
        waitForIdle()
        val scrolled = firstShownLine()

        restoration.recreate()
        waitForIdle()

        assertEquals(scrolled, firstShownLine(), "the line scrolled to, not the match at line $match")
        onNodeWithTag(YAML_SEARCH_TAG).assert(hasText("entry-10:", substring = true))
    }

    /** After the return a search step still jumps: the next match, then back to the first. */
    @Test
    fun aSearchStepAfterTheReturnStillJumps() = uiTest(mediumLight) {
        val restoration = RecreationTester(this)
        val state = DetailFixtures.deploymentYaml(YamlSamples.large(2_000))
        restoration.setContent { Themed(mediumLight) { DetailFixtures.Screen(state, ScreenshotSize.MEDIUM) } }
        onNodeWithTag(YAML_SEARCH_TAG).performTextInput("port: 8443")
        waitForIdle()
        val first = firstShownLine()
        onNodeWithTag(YAML_LIST_TAG).performScrollToIndex(first + 600)

        restoration.recreate()
        waitForIdle()
        onNodeWithContentDescription("Next match").performClick()
        waitForIdle()

        val second = firstShownLine()
        assertTrue(second in (first + 1)..(first + 40), "jumped to the second match after $first, not $second")
    }

    /** The same query typed again after clearing it is a new search: the view jumps to its first match again. */
    @Test
    fun theSameQueryTypedAgainJumpsAgain() = uiTest(mediumLight) {
        val state = DetailFixtures.deploymentYaml(YamlSamples.large(2_000))
        setContent { Themed(mediumLight) { DetailFixtures.Screen(state, ScreenshotSize.MEDIUM) } }
        onNodeWithTag(YAML_SEARCH_TAG).performTextInput("entry-10:")
        waitForIdle()
        val match = firstShownLine()
        onNodeWithTag(YAML_LIST_TAG).performScrollToIndex(match + 600)

        onNodeWithTag(YAML_SEARCH_TAG).performTextClearance()
        onNodeWithTag(YAML_SEARCH_TAG).performTextInput("entry-10:")
        waitForIdle()

        assertEquals(match, firstShownLine())
    }

    /** The object changed while its YAML is read: the place, the search and the closed folds stay, and the view does not jump. */
    @Test
    fun aNewerTextKeepsThePlaceTheSearchAndTheFolds() = uiTest(mediumLight) {
        val text = YamlSamples.large(2_000)
        var state by mutableStateOf(DetailFixtures.deploymentYaml(text))
        setContent { Themed(mediumLight) { DetailFixtures.Screen(state, ScreenshotSize.MEDIUM) } }
        onNodeWithTag(yamlLineTag(2)).performClick()
        onNodeWithTag(YAML_SEARCH_TAG).performTextInput("name: host-")
        onNodeWithContentDescription("Previous match").performClick()
        waitForIdle()
        onNodeWithTag(YAML_LIST_TAG).performScrollToIndex(900)
        waitForIdle()
        val scrolled = firstShownLine()

        // One line more in the closed fold, and the last match gone.
        val newer = text.replace("  name: huge", "  name: huge\n  resourceVersion: \"2\"")
        val last = newer.lastIndexOf("- name: host-")
        state = DetailFixtures.deploymentYaml(newer.replaceRange(last, last + 6, "- nom"))
        waitForIdle()

        assertEquals(scrolled, firstShownLine())
        val matches = YamlDocument.parse(newer).search("name: host-").size - 1
        onNodeWithText("$matches of $matches").assertExists()
        onNodeWithTag(YAML_LIST_TAG).performScrollToIndex(0)
        assertEquals(0, onAllNodesWithTag(yamlLineTag(3)).fetchSemanticsNodes().size, "metadata stays folded")
        assertEquals(0, onAllNodesWithTag(yamlLineTag(4)).fetchSemanticsNodes().size, "with its new line")
    }

    /** The first YAML line on screen, by its tag. */
    private fun DesktopComposeUiTest.firstShownLine(): Int {
        val line = SemanticsMatcher("a YAML line") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("yaml-line:") == true
        }
        return onAllNodes(line).fetchSemanticsNodes()
            .filter { it.boundsInRoot.bottom > onNodeWithTag(YAML_LIST_TAG).fetchSemanticsNode().boundsInRoot.top }
            .minOf { it.config[SemanticsProperties.TestTag].removePrefix("yaml-line:").toInt() }
    }
}
