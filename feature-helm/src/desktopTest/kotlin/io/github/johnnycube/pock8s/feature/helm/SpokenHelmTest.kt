package io.github.johnnycube.pock8s.feature.helm

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test

/** What a screen reader hears of the Helm releases: ages in words, the title of a refusal as a heading. */
@OptIn(ExperimentalTestApi::class)
class SpokenHelmTest {
    @Test
    fun aReleaseSaysItsAgeInWords() = uiTest(compactLight) {
        setContent { Themed(compactLight) { HelmListScreen(HelmScreens.list(), onIntent = {}) } }
        onNodeWithTag(helmRowTag("ingress", "ingress-nginx"))
            .assert(hasContentDescription("updated 30 minutes ago", substring = true))
    }

    @Test
    fun theTitleOfARefusalIsAHeading() = uiTest(compactLight) {
        setContent { Themed(compactLight) { HelmListScreen(HelmScreens.forbiddenList(), onIntent = {}) } }
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        onNode(hasText("No permission to list Helm releases") and heading).assertExists()
    }
}
