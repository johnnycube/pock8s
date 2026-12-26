package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_SEARCH_TAG
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.assertSaysLossAndReturn
import kotlin.test.Test

/** What a screen reader hears of a detail: ages and counts in words, titles as headings, the matches as they change. */
@OptIn(ExperimentalTestApi::class)
class SpokenDetailTest {
    private fun DesktopComposeUiTest.show(state: DetailState) =
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }

    private fun DesktopComposeUiTest.assertSpoken(words: String) =
        onAllNodes(hasContentDescription(words, substring = true)).onFirst().assertExists(words)

    @Test
    fun theTimeWithoutAnAnswerIsSpokenInWords() {
        uiTest(compactLight) {
            show(DetailFixtures.unreachable())
            assertSpoken("Unreachable for 3 minutes.")
        }
        uiTest(compactLight) {
            show(DetailFixtures.unreachableWithoutData())
            assertSpoken("Unreachable for 3 minutes. Nothing was loaded yet.")
        }
    }

    @Test
    fun anEventSaysItsAgeAndItsCountInWords() = uiTest(compactLight) {
        show(DetailFixtures.deploymentEvents())
        assertSpoken("4 times")
        assertSpoken("2 minutes ago")
    }

    @Test
    fun theTitleOfARefusalIsAHeading() = uiTest(compactLight) {
        show(DetailFixtures.forbidden())
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        onNode(hasText("No permission", substring = true) and heading).assertExists()
    }

    /** The focus stays in the field while the user types, so the count of the matches is announced and the field keeps its name. */
    @Test
    fun theSearchOfTheYamlIsNamedAndItsMatchesAreAnnounced() = uiTest(compactLight) {
        show(DetailFixtures.deploymentYaml())
        onNodeWithTag(YAML_SEARCH_TAG).performTextInput("api")
        waitForIdle()
        onNodeWithTag(YAML_SEARCH_TAG).assert(hasContentDescription("Search"))
        onNode(hasText("1 of ", substring = true))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun theLossOfTheClusterAndItsReturnAreSaid() {
        val live = DetailFixtures.deploymentOverview()
        val lost = DetailFixtures.unreachable().copy(cluster = live.cluster)
        assertSaysLossAndReturn(checkNotNull(live.cluster)) { DetailFixtures.Screen(if (it) lost else live, ScreenshotSize.COMPACT) }
    }
}
