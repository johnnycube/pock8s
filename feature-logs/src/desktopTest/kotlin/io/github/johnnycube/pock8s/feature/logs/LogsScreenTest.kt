package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.activity.ACTIVITY_BAR_TAG
import io.github.johnnycube.pock8s.ui.testing.BackTester
import io.github.johnnycube.pock8s.ui.testing.MarkingKeyboardPrivacy
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.ThemedInRealTime
import io.github.johnnycube.pock8s.ui.testing.assertLoadingIsSaidOnce
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class LogsScreenTest {
    @Test
    fun chipsTogglesAndRowsSendIntents() = uiTest(compactLight) {
        val intents = mutableListOf<LogsIntent>()
        val state = LogsFixtures.lines(following = false)
        setContent { Themed(compactLight) { LogsScreen(state, onIntent = { intents += it }) } }

        onNodeWithTag(sourceTag(LogsFixtures.a)).performClick()
        onNodeWithText("Wrap").performClick()
        onNodeWithText("Time").performClick()
        onNodeWithText("Previous").performClick()
        onNodeWithTag(SOURCES_BUTTON_TAG).performClick()
        onNodeWithTag(logRowTag(state.rows.first().key)).performClick()

        assertEquals(
            listOf(
                LogsIntent.ToggleSource(LogsFixtures.a),
                LogsIntent.ToggleWrap(wrapping = true),
                LogsIntent.ToggleTimestamps,
                LogsIntent.TogglePrevious,
                LogsIntent.OpenSources,
                LogsIntent.OpenLine(state.rows.first() as LogRow.Line),
            ),
            intents,
        )
    }

    /** The shared activity bar runs under the header while the log opens and while a stream reconnects, never while waiting. */
    @Test
    fun theActivityBarAndPlaceholderLinesShowWhatTheScreenWaitsFor() {
        uiTest(compactLight) {
            setContent { Themed(compactLight) { LogsScreen(LogsFixtures.loading(), onIntent = {}) } }
            onNodeWithTag(LOGS_SKELETON_TAG).assertIsDisplayed()
            onNodeWithTag(ACTIVITY_BAR_TAG).assertExists()
        }
        uiTest(compactLight) {
            setContent { Themed(compactLight) { LogsScreen(LogsFixtures.reconnecting(), onIntent = {}) } }
            onNodeWithTag(ACTIVITY_BAR_TAG).assertExists()
            onNodeWithTag(LOGS_SKELETON_TAG).assertDoesNotExist()
        }
        uiTest(compactLight) {
            setContent { Themed(compactLight) { LogsScreen(LogsFixtures.waiting(), onIntent = {}) } }
            onNodeWithTag(ACTIVITY_BAR_TAG).assertDoesNotExist()
            onNodeWithText("Waiting for the container to start").assertIsDisplayed()
        }
    }

    /** A container that never restarted is no failure, and asking again finds the same: a note, and nothing to tap. */
    @Test
    fun aContainerWithoutAPreviousLogIsANoteWithoutRetry() = uiTest(compactLight) {
        setContent { Themed(compactLight) { LogsScreen(LogsFixtures.noPreviousBesideLines(), onIntent = {}) } }
        val label = LogsFixtures.noPreviousBesideLines().withoutPrevious.single().label
        onNodeWithText("No previous log of $label: it has not restarted, or its node no longer has the old container.").assertIsDisplayed()
        onNodeWithText("Retry").assertDoesNotExist()
        onNode(hasText("stopped", substring = true)).assertDoesNotExist()
        val chip = hasTestTag(sourceTag(LogsFixtures.b))
        onNode(hasScrollToIndexAction() and hasAnyDescendant(hasTestTag(SOURCES_BUTTON_TAG))).performScrollToIndex(3)
        onNode(chip).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "No previous log"))
    }

    /** The bar stays for its minimum time over the answer, and must not say then what the placeholders said before. */
    @Test
    fun openingALogIsAnnouncedOnce() = uiTest(compactLight) {
        mainClock.autoAdvance = false
        var state by mutableStateOf(LogsFixtures.loading())
        setContent { ThemedInRealTime(compactLight) { LogsScreen(state, onIntent = {}) } }
        assertLoadingIsSaidOnce("Opening the log of deployment/orders", from = LOGS_SKELETON_TAG) { state = LogsFixtures.lines() }
    }

    /**
     * A source that reconnects says so in a word on its chip, and the log below does not move for it: the chip gets
     * wider, never higher, also at twice the font size. A screen reader hears the word once, as the chip's state.
     */
    @Test
    fun aReconnectingSourceSaysSoWithoutMovingTheLog() = listOf(1f, 2f).forEach { fontScale ->
        uiTest(compactLight) {
            var state by mutableStateOf(LogsFixtures.lines())
            setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    Themed(compactLight) { LogsScreen(state, onIntent = {}) }
                }
            }
            val chip = sourceTag(LogsFixtures.a)
            val before = onNodeWithTag(chip).getUnclippedBoundsInRoot()
            state = LogsFixtures.reconnecting()
            waitForIdle()
            val after = onNodeWithTag(chip).getUnclippedBoundsInRoot()
            onNodeWithTag(chip)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Reconnecting"))
                .assert(hasText("Reconnecting", substring = true).not())
            assertEquals(before.top, after.top, "top at $fontScale")
            assertEquals(before.bottom, after.bottom, "bottom at $fontScale")
            assertTrue(after.width > before.width + 40.dp, "room for the word at $fontScale: $before, $after")
        }
    }

    /**
     * Right after a crash: words instead of the activity bar, Retry and the current log. The headline and the line that
     * says whether pock8s still asks are one polite live region, so a screen reader hears the stop, not only "Unknown".
     */
    @Test
    fun aPreviousLogNotAvailableYetExplainsItselfAndOffersRetry() = uiTest(compactLight) {
        val intents = mutableListOf<LogsIntent>()
        var state by mutableStateOf(LogsFixtures.previousNotYet())
        setContent { Themed(compactLight) { LogsScreen(state, onIntent = { intents += it }) } }

        val live = onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        live.assertIsDisplayed()
            .assert(hasText("Previous log not available yet"))
            .assert(hasText("Pock8s tries again every few seconds for 2 minutes."))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Progressing"))
        onNode(hasText("The container crashed moments ago", substring = true)).assertIsDisplayed()
        onNode(
            hasText("the current log is the one that crashed: Show the current log to read it now.", substring = true),
        ).assertIsDisplayed()
        onNodeWithTag(ACTIVITY_BAR_TAG).assertDoesNotExist()

        onNodeWithText("Retry").performClick()
        onNodeWithText("Show the current log").performClick()
        assertEquals(listOf(LogsIntent.Retry, LogsIntent.TogglePrevious), intents)

        // After the bound: the same live region now speaks the stop.
        state = LogsFixtures.previousNotYet(retrying = false)
        waitForIdle()
        live.assert(hasText("Pock8s stopped trying by itself. Retry to ask again."))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Unknown"))
        onNodeWithText("Retry").assertIsDisplayed()
    }

    @Test
    fun aCurrentLogTheNodeCannotHandOutSaysWhyAndOffersRetry() = uiTest(compactLight) {
        val intents = mutableListOf<LogsIntent>()
        setContent { Themed(compactLight) { LogsScreen(LogsFixtures.notRetrievable(), onIntent = { intents += it }) } }

        onNodeWithText("The log cannot be read").assertIsDisplayed()
        onNode(hasText("its container runtime removed the container or does not answer", substring = true)).assertIsDisplayed()
        onNodeWithText("Retry").performClick()
        assertEquals(listOf<LogsIntent>(LogsIntent.Retry), intents)
    }

    @Test
    fun anExpiredLoginOffersTheLoginInsteadOfARetry() = uiTest(compactLight) {
        val intents = mutableListOf<LogsIntent>()
        setContent { Themed(compactLight) { LogsScreen(LogsFixtures.loginRequired(), onIntent = { intents += it }) } }

        onNodeWithText("Log in").performClick()
        onNodeWithText("Retry").assertDoesNotExist()
        assertEquals(listOf<LogsIntent>(LogsIntent.Resolve), intents)
    }

    /** Scrolling towards older lines by hand pauses follow; the pill counts new lines and follows again. */
    @Test
    fun scrollingUpPausesAndThePillFollowsAgain() = uiTest(compactLight) {
        val intents = mutableListOf<LogsIntent>()
        var state by mutableStateOf(LogsFixtures.lines(rows = LogsFixtures.rows(200)))
        setContent { Themed(compactLight) { LogsScreen(state, onIntent = { intents += it }, listState = rememberLazyListState()) } }
        val newest = state.rows.last().key
        onNodeWithTag(logRowTag(newest)).assertIsDisplayed()

        onNodeWithTag(LOG_LIST_TAG).performTouchInput { swipeDown() }
        assertTrue(LogsIntent.Pause in intents)

        state = state.copy(following = false, newLines = 3)
        onNodeWithText("3 new lines").assertIsDisplayed().performClick()
        assertEquals(LogsIntent.Follow, intents.last())
        waitForIdle()
        onNodeWithTag(logRowTag(newest)).assertIsDisplayed()
    }

    @Test
    fun followingKeepsTheNewestLineInView() = uiTest(mediumLight) {
        var state by mutableStateOf(LogsFixtures.lines(rows = LogsFixtures.rows(100)))
        setContent { Themed(mediumLight) { LogsScreen(state, onIntent = {}) } }

        val more = LogsFixtures.rows(130).drop(state.rows.size)
        state = state.copy(rows = state.rows + more)
        waitForIdle()

        onNodeWithTag(logRowTag(more.last().key)).assertIsDisplayed()
    }

    @Test
    fun expandedShowsTheSourceListBesideTheLog() = uiTest(expandedLight) {
        val intents = mutableListOf<LogsIntent>()
        setContent { Themed(expandedLight) { LogsScreen(LogsFixtures.overCap(), onIntent = { intents += it }) } }

        assertEquals(0, onAllNodesWithTag(SOURCES_BUTTON_TAG).fetchSemanticsNodes().size, "no chips beside the pane")
        onNode(hasText("Following 12 of 15, at most 12 at once")).assertIsDisplayed()
        val overCap = LogsFixtures.overCap().sources.last()
        onNodeWithTag(SOURCE_LIST_TAG).performScrollToNode(hasTestTag(sourceTag(overCap.source)))
        onNodeWithTag(sourceTag(overCap.source)).performClick()
        assertEquals(listOf<LogsIntent>(LogsIntent.ToggleSource(overCap.source)), intents)
    }

    @Test
    fun copyTakesTheShownLinesAndTheSheetOffersTheJson() = uiTest(compactLight) {
        val copied = mutableListOf<String>()
        val plain = mutableListOf<String>()
        val state = LogsFixtures.lineSheet()
        setContent {
            Themed(compactLight) { LogsScreen(state, onIntent = {}, onCopy = { plain += it }, onCopySensitive = { copied += it }) }
        }

        onNode(hasText("\"order\": \"A-1042\"", substring = true)).assertIsDisplayed()
        onNodeWithText("Copy JSON").performClick()
        assertTrue(copied.single().startsWith("{\n  \"level\": \"info\""))
        onNodeWithText("Copy line").performClick()
        assertEquals(2, copied.size)
        assertEquals(emptyList(), plain, "a log line may hold a secret: never a plain copy")
    }

    @Test
    fun copyVisibleCopiesTheShownLinesWithTheirSources() = uiTest(compactLight) {
        val copied = mutableListOf<String>()
        val plain = mutableListOf<String>()
        val state = LogsFixtures.lines()
        setContent {
            Themed(compactLight) { LogsScreen(state, onIntent = {}, onCopy = { plain += it }, onCopySensitive = { copied += it }) }
        }

        onNodeWithText("Copy").performClick()
        assertEquals(emptyList(), plain)

        val lines = copied.single().lines()
        assertEquals(state.lineRows, lines.size)
        assertEquals("orders-7d9c8-x2k4q/orders INFO  [http] GET /api/orders?page=2 200 12ms", lines.first())
    }

    /** Rotation keeps the scroll position of a paused log and the typed filter (CONTRIBUTING.md, "Tests"). */
    @Test
    fun recreationKeepsScrollAndFilter() = uiTest(mediumLight) {
        val restoration = RecreationTester(this)
        val rows = (0 until 300).map { index ->
            LogRow.Line(index.toLong(), LogLine(LogsFixtures.a, Fixtures.Now, "line $index"), null)
        }
        val state = LogsFixtures.lines(rows = rows, following = false)
        restoration.setContent { Themed(mediumLight) { LogsScreen(state, onIntent = {}, listState = rememberLazyListState()) } }
        onNodeWithTag(LOG_LIST_TAG).performScrollToIndex(150)
        onNodeWithTag(LOG_FILTER_TAG).performTextInput("timeout")

        restoration.recreate()

        onNodeWithTag(logRowTag(150)).assertIsDisplayed()
        assertEquals(0, onAllNodesWithTag(logRowTag(0)).fetchSemanticsNodes().size)
        onNodeWithTag(LOG_FILTER_TAG).assertTextContains("timeout")
    }

    /** The same rule as on every 403: the admin's command when the subject is known and plain, else the permission alone. */
    @Test
    fun forbiddenLogsOfferTheAdminsCommandOnlyWhenTheSubjectIsKnown() = uiTest(compactLight) {
        val copied = mutableListOf<String>()
        val known = LogsFixtures.forbidden()
        var state by mutableStateOf(known)
        setContent { Themed(compactLight) { LogsScreen(state, onIntent = {}, onCopy = { copied += it }) } }

        val command = "kubectl auth can-i get pods --subresource=log -n shop --as=ada@example.com --as-group=platform"
        onNodeWithText(command).assertIsDisplayed()
        onNodeWithText("Copy check for admin").performClick()
        assertEquals(listOf(command), copied)

        state = LogsFixtures.forbidden(subject = null)
        waitForIdle()
        onNode(hasText("get on pods/log in namespace shop", substring = true)).assertIsDisplayed()
        onNodeWithText("Copy check for admin").assertDoesNotExist()
        onNodeWithText("Retry").assertIsDisplayed()
    }

    /**
     * The filter is technical text that may name a host, a token or a Secret's key: the keyboard is asked for no
     * suggestions and no learning (`PrivateKeyboard`, as the editor's search), in the narrow and the wide toolbar
     * alike. Decided for both apps, pock8s and poctos.
     */
    @Test
    fun theFilterSitsInsideTheKeyboardPrivacy() {
        listOf(compactLight, expandedLight).forEach { variant ->
            uiTest(variant) {
                val privacy = MarkingKeyboardPrivacy()
                setContent { Themed(variant) { privacy.Provide { LogsScreen(LogsFixtures.lines(following = false), onIntent = {}) } } }
                onNode(hasTestTag(LOG_FILTER_TAG) and hasAnyAncestor(hasTestTag(MarkingKeyboardPrivacy.PRIVATE_KEYBOARD_TAG)))
                    .assertExists()
                assertTrue(privacy.wrapped >= 1, variant.toString())
            }
        }
    }

    /** Regression: with a line open, Back left the log. */
    @Test
    fun systemBackClosesTheLineAndTheSources() {
        listOf(LogsFixtures.lineSheet() to LogsIntent.CloseLine, LogsFixtures.sourcesSheet() to null).forEach { (state, closes) ->
            uiTest(compactLight) {
                val back = BackTester()
                val sent = mutableListOf<LogsIntent>()
                setContent { Themed(compactLight) { back.Provide { LogsScreen(state, onIntent = { sent += it }) } } }
                assertTrue(back.press(), "a sheet is open")
                assertEquals(1, sent.size)
                closes?.let { assertEquals(it, sent.single()) }
            }
        }
    }
}
