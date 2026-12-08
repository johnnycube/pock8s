package io.github.johnnycube.pock8s.feature.settings.licences

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals

class LicenceTextScreenTest {
    private val compact = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)
    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    @Test
    fun eachTextOfAnEntryIsUnderItsFileNameAsAHeading() {
        ScreenshotMatrix.render(compact, content = { LicenceTextScreen(sampleText("okhttp"), onIntent = {}) }) {
            onNode(hasText("OkHttp and Okio") and isHeading).assertExists()
            onNode(hasText("Apache-2.0.txt") and isHeading).performScrollTo().assertIsDisplayed()
            onNode(hasText("MPL-2.0.txt") and isHeading).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun theWholeTextIsThereToTheLastLine() {
        ScreenshotMatrix.render(compact, content = { LicenceTextScreen(sampleText("atkinson-next"), onIntent = {}) }) {
            onNode(hasText("SIL OPEN FONT LICENSE Version 1.1", substring = true)).performScrollTo().assertIsDisplayed()
            onNode(hasText("OTHER DEALINGS IN THE FONT SOFTWARE.", substring = true)).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun aMissingTextSaysSoWithRetryAndTheArrowGoesBack() {
        val intents = mutableListOf<LicenceTextIntent>()
        val state = LicenceTextState.Ready(SampleEntries[1], listOf(LicenceBody("AtkinsonHyperlegibleNext-OFL.txt", null)))
        ScreenshotMatrix.render(compact, content = { LicenceTextScreen(state, onIntent = { intents += it }) }) {
            onNodeWithTag(LicencesTags.TEXT_MISSING).assertIsDisplayed()
            onNodeWithTag(LicencesTags.RETRY).performClick()
            onNodeWithTag(LicencesTags.BACK).performClick()
        }
        assertEquals(listOf(LicenceTextIntent.Retry, LicenceTextIntent.Back), intents)
    }

    @Test
    fun anUnknownEntryAndAnUnavailableIndexAreCalm() {
        ScreenshotMatrix.render(compact, content = { LicenceTextScreen(LicenceTextState.Unknown, onIntent = {}) }) {
            onNode(hasText("not in the list of licences", substring = true)).assertIsDisplayed()
        }
        ScreenshotMatrix.render(compact, content = { LicenceTextScreen(LicenceTextState.Unavailable, onIntent = {}) }) {
            onNodeWithTag(LicencesTags.UNAVAILABLE).assertIsDisplayed()
        }
    }
}
