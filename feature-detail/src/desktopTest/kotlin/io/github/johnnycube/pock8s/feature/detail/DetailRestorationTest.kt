package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_LIST_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_SEARCH_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlSamples
import io.github.johnnycube.pock8s.feature.detail.yaml.yamlLineTag
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals

/** Rotation and process death keep folds, open sections, search and scroll (CONTRIBUTING.md, testing rules). */
@OptIn(ExperimentalTestApi::class)
class DetailRestorationTest {
    @Test
    fun overviewFoldsSectionsAndScrollSurviveRecreation() = uiTest(compactLight) {
        val restoration = RecreationTester(this)
        val state = DetailFixtures.deploymentOverview()
        restoration.setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }
        val selector = treeLineTag("spec.selector.matchLabels")
        val label = treeLineTag("spec.selector.matchLabels.app")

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
}
