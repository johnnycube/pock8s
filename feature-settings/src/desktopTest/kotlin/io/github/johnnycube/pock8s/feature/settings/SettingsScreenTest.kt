package io.github.johnnycube.pock8s.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.RowSize
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.domain.model.WebLink
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import io.github.johnnycube.pock8s.ui.theme.themeVariantOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingsScreenTest {
    private val compactDark = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)

    private val spoken = mapOf(
        LockTimeout.IMMEDIATELY to ("Immediately" to "Locks as soon as you leave pock8s"),
        LockTimeout.SECONDS_30 to ("30 seconds" to "Locks 30 seconds after you leave pock8s"),
        LockTimeout.SECONDS_60 to ("60 seconds" to "Locks 60 seconds after you leave pock8s. The default"),
        LockTimeout.MINUTES_5 to ("5 minutes" to "Locks 5 minutes after you leave pock8s"),
    )

    private val themeSpoken = mapOf(
        ThemeChoice.SYSTEM to ("System" to "Dark or light, as Android is set"),
        ThemeChoice.DARK to ("Dark" to "Dark grey background"),
        ThemeChoice.LIGHT to ("Light" to "Light background, for daylight"),
        ThemeChoice.TRUE_BLACK to ("True black" to "Black background, for OLED screens"),
    )

    private val isRadio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    private val isGroup = SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)

    @Test
    fun everyChoiceIsARadioButtonOfAtLeast48DpThatSaysWhatItMeans() {
        val state = SettingsState(theme = ThemeChoice.TRUE_BLACK, lockTimeout = LockTimeout.SECONDS_30)
        ScreenshotMatrix.render(compactDark, content = { SettingsScreen(state, onIntent = {}) }) {
            onNodeWithTag(SettingsTags.THEME_GROUP).assert(isGroup)
            onNodeWithTag(SettingsTags.LOCK_GROUP).assert(isGroup)
            for ((choice, words) in themeSpoken) {
                val row = onNodeWithTag(SettingsTags.theme(choice)).performScrollTo()
                row.assert(isRadio).assert(hasText(words.first, substring = true)).assert(hasText(words.second, substring = true))
                row.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                if (choice == state.theme) row.assertIsSelected() else row.assertIsNotSelected()
            }
            for ((timeout, words) in spoken) {
                val row = onNodeWithTag(SettingsTags.lockTimeout(timeout)).performScrollTo()
                row.assert(isRadio).assert(hasText(words.first, substring = true)).assert(hasText(words.second, substring = true))
                row.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).assertIsEnabled()
                if (timeout == state.lockTimeout) row.assertIsSelected() else row.assertIsNotSelected()
            }
            onNodeWithTag(SettingsTags.BACK).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
    }

    /** Of a row partly scrolled out Android leaves out the texts in it, and then only its button or its state was said. */
    @Test
    fun everyRowSaysItsWordsItselfAndOnce() =
        ScreenshotMatrix.render(compactDark, content = { SettingsScreen(SettingsState(), onIntent = {}) }) {
            val rows = themeSpoken.map { SettingsTags.theme(it.key) to it.value } +
                spoken.map { SettingsTags.lockTimeout(it.key) to it.value } +
                listOf(
                    SettingsTags.LICENCES to ("Licences" to null),
                    SettingsTags.DESCRIPTORS to ("Your descriptors" to null),
                    SettingsTags.PRIVACY to ("Privacy policy" to "Opens pock8s.johanneskueber.com/privacy/ in the browser"),
                )
            for ((tag, words) in rows) {
                val own = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
                assertTrue(own.startsWith(words.first), "$tag: $own")
                words.second?.let { assertEquals("${words.first}, $it", own) }
                val merged = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text]
                assertEquals(listOf(own), merged.map { it.text }, "the texts in the row are silent, or it is said twice")
            }
        }

    @Test
    fun theSizeOfRowsAndKeysIsARadioGroupThatSaysWhatEachChoiceMeans() {
        val intents = mutableListOf<SettingsIntent>()
        ScreenshotMatrix.render(compactDark, content = { SettingsScreen(SettingsState(), onIntent = { intents += it }) }) {
            onNode(hasText("Rows and keys") and isHeading).assertExists()
            onNodeWithTag(
                SettingsTags.ROW_SIZE_GROUP,
            ).assert(isGroup).onChildren().assertCountEquals(RowSize.entries.size).assertAll(isRadio)
            val compact = onNodeWithTag(SettingsTags.rowSize(RowSize.COMPACT)).performScrollTo().assertIsSelected()
            compact.assert(
                hasText("Compact", substring = true),
            ).assert(hasText("More lines on the screen. The default", substring = true)).assertHeightIsAtLeast(48.dp)
            val large = onNodeWithTag(SettingsTags.rowSize(RowSize.LARGE)).performScrollTo().assertIsNotSelected()
            large.assert(
                hasText("Large", substring = true),
            ).assert(hasText("Every row and key you can tap is at least 48 dp high", substring = true)).assertHeightIsAtLeast(48.dp)
            large.performClick()
        }
        assertEquals(listOf<SettingsIntent>(SettingsIntent.SetRowSize(RowSize.LARGE)), intents)
    }

    /**
     * Each group's label is a heading a screen reader stops on, right before a radio group that holds exactly the
     * group's radio buttons. The group itself carries no second name, so the label is read once.
     */
    @Test
    fun eachGroupIsAHeadingThenARadioGroup() {
        ScreenshotMatrix.render(compactDark, content = { SettingsScreen(SettingsState(), onIntent = {}) }) {
            for ((label, groupTag, count) in listOf(
                Triple("Theme", SettingsTags.THEME_GROUP, ThemeChoice.entries.size),
                Triple("Lock pock8s when it has been in the background for", SettingsTags.LOCK_GROUP, LockTimeout.entries.size),
            )) {
                val heading = onNode(hasText(label) and isHeading).assertExists().getUnclippedBoundsInRoot()
                val group = onNodeWithTag(groupTag).assert(isGroup).assert(hasContentDescription(label).not())
                group.onChildren().assertCountEquals(count).assertAll(isRadio)
                assertTrue(heading.bottom <= group.getUnclippedBoundsInRoot().top, "$label: the heading comes first")
            }
        }
    }

    @Test
    fun aTapOnARowChoosesIt() {
        val intents = mutableListOf<SettingsIntent>()
        ScreenshotMatrix.render(compactDark, content = { SettingsScreen(SettingsState(), onIntent = { intents += it }) }) {
            onNodeWithTag(SettingsTags.theme(ThemeChoice.LIGHT)).performScrollTo().performClick()
            onNodeWithTag(SettingsTags.lockTimeout(LockTimeout.MINUTES_5)).performScrollTo().performClick()
            onNodeWithTag(SettingsTags.BACK).performClick()
        }
        assertEquals(
            listOf(SettingsIntent.SetTheme(ThemeChoice.LIGHT), SettingsIntent.SetLockTimeout(LockTimeout.MINUTES_5), SettingsIntent.Back),
            intents,
        )
    }

    /** One target with the address on it, beside the licences; what it says of the browser is in its words, see above. */
    @Test
    fun thePrivacyPolicyIsARowBelowTheLicencesThatOpensItsAddress() {
        val intents = mutableListOf<SettingsIntent>()
        ScreenshotMatrix.render(compactDark, content = { SettingsScreen(SettingsState(), onIntent = { intents += it }) }) {
            val row = onNodeWithTag(SettingsTags.PRIVACY).performScrollTo()
            row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            row.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val licences = onNodeWithTag(SettingsTags.LICENCES).getUnclippedBoundsInRoot()
            assertTrue(licences.bottom <= row.getUnclippedBoundsInRoot().top)
            row.performClick()
            onNodeWithTag(SettingsTags.NOTICE).assertDoesNotExist()
        }
        assertEquals(listOf<SettingsIntent>(SettingsIntent.OpenLink(WebLink.PRIVACY)), intents)
    }

    /** The row is the last of a long page: what is said under it comes into view by itself. */
    @Test
    fun anAddressThatDidNotOpenSaysSoPolitelyAndInView() {
        val intents = mutableListOf<SettingsIntent>()
        val state = SettingsState(linkNotOpened = WebLink.PRIVACY)
        ScreenshotMatrix.render(compactDark, content = { SettingsScreen(state, onIntent = { intents += it }) }) {
            waitForIdle()
            onNodeWithTag(SettingsTags.NOTICE).assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            onNode(hasText("The address could not be opened.")).assertIsDisplayed()
            onNode(hasText("Dismiss")).performClick()
        }
        assertEquals(listOf<SettingsIntent>(SettingsIntent.DismissNotice), intents)
    }

    /** "Every confirmed write is recorded" is not true of the demo cluster, whose actions change nothing outside the app. */
    @Test
    fun theActionLogSaysThatTheDemoIsNotInItWhileTheDemoIsThere() {
        val sentence = "Actions on the demo cluster are not recorded."
        for (demo in listOf(false, true)) {
            ScreenshotMatrix.render(compactDark, content = { SettingsScreen(SettingsState(demo = demo), onIntent = {}) }) {
                onAllNodesWithText(sentence).assertCountEquals(if (demo) 1 else 0)
            }
        }
    }

    @Test
    fun exportTakesATapOnlyWhenTheLogHasActionsAndNoExportRuns() {
        val intents = mutableListOf<SettingsIntent>()
        for (state in listOf(SettingsState(), SettingsState(actionLogSize = 3, exporting = true), SettingsState(actionLogSize = 3))) {
            ScreenshotMatrix.render(compactDark, content = { SettingsScreen(state, onIntent = { intents += it }) }) {
                onNodeWithTag(SettingsTags.EXPORT_ACTION_LOG).performScrollTo().performClick()
            }
        }
        assertEquals(listOf<SettingsIntent>(SettingsIntent.ExportActionLog), intents)
    }

    @Test
    fun whileThePromptIsOpenTheLockChoicesTakeNoTaps() {
        ScreenshotMatrix.render(compactDark, content = { SettingsScreen(SettingsState(busy = true), onIntent = {}) }) {
            for (timeout in LockTimeout.entries) onNodeWithTag(SettingsTags.lockTimeout(timeout)).performScrollTo().assertIsNotEnabled()
            onNodeWithTag(SettingsTags.theme(ThemeChoice.DARK)).performScrollTo().assertIsEnabled()
        }
    }

    /** No restart: the theme around the screen follows the stored choice the moment it changes. */
    @Test
    fun aChosenThemeAppliesAtOnce() {
        val chosen = MutableStateFlow(ThemeChoice.DARK)
        var canvas = Pock8sColors.Dark.canvas
        ScreenshotMatrix.render(compactDark, content = {
            val theme by chosen.collectAsState()
            Pock8sTheme(themeVariantOf(theme, systemDark = true)) {
                canvas = Pock8sTheme.colors.canvas
                SettingsScreen(SettingsState(theme = theme), onIntent = { if (it is SettingsIntent.SetTheme) chosen.value = it.theme })
            }
        }) {
            onNodeWithTag(SettingsTags.theme(ThemeChoice.LIGHT)).performScrollTo().performClick()
            waitForIdle()
            assertEquals(Pock8sColors.of(ThemeVariant.LIGHT).canvas, canvas)
            onNodeWithTag(SettingsTags.theme(ThemeChoice.TRUE_BLACK)).performScrollTo().performClick()
            waitForIdle()
            assertEquals(Pock8sColors.of(ThemeVariant.TRUE_BLACK).canvas, canvas)
            onNodeWithTag(SettingsTags.theme(ThemeChoice.TRUE_BLACK)).assertIsSelected()
        }
    }
}

/** The screen as the shell shows it, with the sample state of the goldens. */
@Composable
internal fun SampleSettings(state: SettingsState = SettingsState()) = SettingsScreen(state, onIntent = {})
