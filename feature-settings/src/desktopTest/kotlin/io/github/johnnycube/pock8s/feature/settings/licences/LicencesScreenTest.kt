package io.github.johnnycube.pock8s.feature.settings.licences

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals

class LicencesScreenTest {
    private val compact = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)
    private val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    @Test
    fun everyRowIsAButtonOfAtLeast48DpThatSaysWhatItIsAndItsLicence() {
        ScreenshotMatrix.render(compact, content = { LicencesScreen(sampleList(), onIntent = {}) }) {
            for (entry in SampleEntries) {
                onNodeWithTag(LicencesTags.item(entry.id)).performScrollTo().assert(isButton)
                    .assert(hasText(entry.name, substring = true)).assert(hasText(entry.note.removeSuffix("."), substring = true))
                    .assert(hasText(entry.licence, substring = true))
                    .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            }
            onNodeWithTag(LicencesTags.BACK).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
    }

    /** The part first, then what it is, then its licence: a screen reader names the part before the licence. */
    @Test
    fun aRowReadsNameThenNoteThenLicenceInThatOrder() {
        ScreenshotMatrix.render(compact, content = { LicencesScreen(sampleList(), onIntent = {}) }) {
            val entry = SampleEntries.first { it.id == "okhttp" }
            val texts = onNodeWithTag(LicencesTags.item(entry.id)).performScrollTo().fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            assertEquals(listOf("${entry.name}, ${entry.note.removeSuffix(".")}, ${entry.licence}"), texts)
        }
    }

    @Test
    fun theListIsHeadedByTheTitleAndTheGroupsThatHaveEntries() {
        ScreenshotMatrix.render(compact, content = { LicencesScreen(sampleList(), onIntent = {}) }) {
            for (heading in listOf("Licences", "This app", "Fonts", "Libraries")) onNode(hasText(heading) and isHeading).assertExists()
            // No glyph sets and no protocol definitions in this app: an empty group is not drawn.
            onNode(hasText("Glyph sets in the monospace font")).assertDoesNotExist()
            onNode(hasText("Protocol definitions")).assertDoesNotExist()
        }
    }

    @Test
    fun theIntroNamesTheLicenceAndSaysThatNothingComesFromTheNetwork() {
        ScreenshotMatrix.render(compact, content = { LicencesScreen(sampleList(), onIntent = {}) }) {
            onNode(hasText("pock8s is licensed under the Apache License 2.0.", substring = true)).assertIsDisplayed()
            onNode(hasText("nothing is loaded from the network", substring = true)).assertIsDisplayed()
        }
    }

    @Test
    fun aTapOpensTheEntryAndTheArrowGoesBack() {
        val intents = mutableListOf<LicencesIntent>()
        ScreenshotMatrix.render(compact, content = { LicencesScreen(sampleList(), onIntent = { intents += it }) }) {
            onNodeWithTag(LicencesTags.item("okhttp")).performScrollTo().performClick()
            onNodeWithTag(LicencesTags.BACK).performClick()
        }
        assertEquals(listOf(LicencesIntent.Open("okhttp"), LicencesIntent.Back), intents)
    }

    @Test
    fun theSelectedRowIsMarkedBesideTheText() {
        val expanded = ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.LIGHT)
        ScreenshotMatrix.render(expanded, content = { LicencesScreen(sampleList("atkinson-next"), onIntent = {}) }) {
            onNodeWithTag(LicencesTags.item("atkinson-next")).assertIsSelected()
            // A row that is not says nothing: "Not selected" came after every name.
            onNodeWithTag(LicencesTags.item("pock8s")).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
        }
    }

    @Test
    fun aPackageWithoutAnIndexOffersRetry() {
        val intents = mutableListOf<LicencesIntent>()
        ScreenshotMatrix.render(compact, content = {
            LicencesScreen(LicencesState(LicenceList.Unavailable), onIntent = { intents += it })
        }) {
            onNodeWithTag(LicencesTags.UNAVAILABLE).assertIsDisplayed()
            onNode(hasText("Reinstalling pock8s restores it.", substring = true)).assertIsDisplayed()
            onNodeWithTag(LicencesTags.RETRY).assertHeightIsAtLeast(48.dp).performClick()
        }
        assertEquals(listOf<LicencesIntent>(LicencesIntent.Retry), intents)
    }
}
