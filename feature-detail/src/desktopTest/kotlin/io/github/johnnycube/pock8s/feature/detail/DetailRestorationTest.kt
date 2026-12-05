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
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_LIST_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_SEARCH_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlSamples
import io.github.johnnycube.pock8s.feature.detail.yaml.yamlLineTag
import kotlin.test.Test
import kotlin.test.assertEquals

/** Rotation and process death keep folds, open sections, search and scroll (CONTRIBUTING.md, testing rules). */
@OptIn(ExperimentalTestApi::class)
class DetailRestorationTest {
    @Test
    fun overviewFoldsSectionsAndScrollSurviveRecreation() = runDesktopComposeUiTest(WindowSize.COMPACT.width, WindowSize.COMPACT.height) {
        val restoration = SaveRestoreTester(this)
        val state = DetailFixtures.deploymentOverview()
        restoration.setContent { TestTheme(dark = false) { DetailFixtures.Screen(state, WindowSize.COMPACT) } }
        val selector = treeLineTag("spec.selector.matchLabels")
        val label = treeLineTag("spec.selector.matchLabels.app")

        onNodeWithText("Annotations (1)", substring = true).performClick()
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(selector))
        onNodeWithTag(selector).performClick()
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(label))

        restoration.emulateSaveAndRestore()

        onNodeWithTag(label).assertIsDisplayed()
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasText("deployment.kubernetes.io/revision", substring = true))
    }

    @Test
    fun yamlFoldsSearchAndScrollSurviveRecreation() = runDesktopComposeUiTest(WindowSize.MEDIUM.width, WindowSize.MEDIUM.height) {
        val restoration = SaveRestoreTester(this)
        val state = DetailFixtures.deploymentYaml(YamlSamples.large(2_000))
        restoration.setContent { TestTheme(dark = false) { DetailFixtures.Screen(state, WindowSize.MEDIUM) } }

        onNodeWithTag(yamlLineTag(2)).performClick()
        onNodeWithTag(YAML_SEARCH_TAG).performTextInput("entry-150:")
        onNodeWithTag(YAML_LIST_TAG).performScrollToIndex(900)

        restoration.emulateSaveAndRestore()

        assertEquals(0, onAllNodesWithTag(yamlLineTag(3)).fetchSemanticsNodes().size, "metadata stays folded")
        onNodeWithTag(YAML_SEARCH_TAG).assert(hasText("entry-150:", substring = true))
        assertEquals(0, onAllNodesWithTag(yamlLineTag(0)).fetchSemanticsNodes().size, "still scrolled down")
    }
}
