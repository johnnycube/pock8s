package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_SEARCH_TAG
import io.github.johnnycube.pock8s.ui.testing.MarkingKeyboardPrivacy
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The YAML tab's search takes the object's own words, a Secret's keys among them: it sits inside the keyboard privacy
 * the app provides, as the editor's search does (`EditAccessibilityTest`).
 */
@OptIn(ExperimentalTestApi::class)
class YamlSearchPrivacyTest {
    @Test
    fun theYamlTabsSearchSitsInsideTheKeyboardPrivacy() = uiTest(compactLight) {
        val privacy = MarkingKeyboardPrivacy()
        val state = DetailFixtures.deploymentYaml()
        setContent { Themed(compactLight) { privacy.Provide { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } } }
        onNode(hasTestTag(YAML_SEARCH_TAG) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.PRIVATE_KEYBOARD_TAG))).assertExists()
        assertTrue(privacy.wrapped >= 1)
    }
}
