package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.rightClick
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SelectorProblem
import io.github.johnnycube.pock8s.domain.model.ValueProblem
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.ui.failure.kubectl
import io.github.johnnycube.pock8s.ui.overlay.FocusAfterOverlay
import io.github.johnnycube.pock8s.ui.overlay.LocalFocusAfterOverlay
import io.github.johnnycube.pock8s.ui.testing.BackTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The two targets of a row (spec, "Row interaction"): body drills, the trailing 48dp zone opens the detail, long press
 * and right click open the sheet. Clicks land at real positions, so the test checks the geometry, not only callbacks.
 */
@OptIn(ExperimentalTestApi::class)
class RowInteractionTest {
    private val intents = mutableListOf<ListIntent>()

    private fun SemanticsNodeInteraction.clickBody() = performTouchInput { click(Offset(60f, centerY)) }

    private fun SemanticsNodeInteraction.clickInfoZone() = performTouchInput { click(Offset(width - 24f, centerY)) }

    @Test
    fun bodyDrillsAndInfoZoneOpensTheDetailOnPhones() = uiTest(compactLight) {
        val state = ListFixtures.ready()
        val key = state.rows.first().key
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = { intents += it }) } }

        onNodeWithTag(rowTag(key)).clickBody()
        onNodeWithTag(rowTag(key)).clickInfoZone()

        assertEquals(listOf(ListIntent.Drill(key), ListIntent.OpenDetail(key)), intents.filterNot { it is ListIntent.HoldOrder })
    }

    /** The chip of the label filter removes it like any other filter chip, and says so to a screen reader. */
    @Test
    fun theChipOfTheLabelFilterRemovesIt() = uiTest(compactLight) {
        val ready = ListFixtures.ready()
        val state = ready.copy(filter = ready.filter.copy(labelFilter = LabelSelector.of("team=shop,env in (prod,staging)")))
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = { intents += it }) } }

        onNode(hasContentDescription("Label filter team=shop,env in (prod,staging), remove"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHeightIsAtLeast(Dimensions.MinTouchTarget)
            .performClick()

        assertEquals(listOf<ListIntent>(ListIntent.RemoveLabelFilter), intents.filterNot { it is ListIntent.HoldOrder })
    }

    /** A refused selector is named under the field and announced: the reason is a polite live region. */
    @Test
    fun aRefusedSelectorIsAnnounced() = uiTest(compactLight) {
        val ready = ListFixtures.ready()
        val problem = SelectorProblem.InvalidValue("-web", ValueProblem.CHARACTERS)
        val state = ready.copy(filter = ready.filter.copy(draft = "-l app=-web", selectorProblem = problem))
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = { intents += it }) } }

        onNodeWithTag(FILTER_PROBLEM_TAG, useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertTextContains("The value “-web” must start and end with a letter or digit", substring = true)
    }

    @Test
    fun longPressAndRightClickOpenTheSheetAndNeverSelect() = uiTest(compactLight) {
        val state = ListFixtures.ready()
        val key = state.rows.first().key
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = { intents += it }) } }

        onNodeWithTag(rowTag(key)).performTouchInput { longClick(Offset(60f, centerY)) }
        onNodeWithTag(rowTag(key)).performMouseInput { rightClick(Offset(60f, 20f)) }

        assertEquals(listOf(ListIntent.ShowActions(key), ListIntent.ShowActions(key)), intents.filterNot { it is ListIntent.HoldOrder })
    }

    @Test
    fun leafRowsAreOneTargetThatOpensTheDetail() = uiTest(compactLight) {
        val state = ListFixtures.ready(drills = false)
        val key = state.rows.first().key
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = { intents += it }) } }

        onNodeWithTag(rowTag(key)).clickBody()
        onNodeWithTag(rowTag(key)).clickInfoZone()

        assertEquals(listOf(ListIntent.OpenDetail(key), ListIntent.OpenDetail(key)), intents.filterNot { it is ListIntent.HoldOrder })
    }

    @Test
    fun onTabletsTheInfoZoneSelectsAndTheDetailSitsBesideTheList() = uiTest(mediumLight) {
        val state = ListFixtures.ready()
        val row = state.rows[1]
        var selection by mutableStateOf<ObjectRef?>(null)
        setContent {
            Themed(mediumLight) {
                ResourceListScreen(
                    state,
                    onIntent = { intents += it },
                    selection = selection,
                    onSelect = { selection = it },
                    detailPane = ListFixtures.stubDetail,
                )
            }
        }

        onNodeWithTag(rowTag(row.key)).clickInfoZone()
        assertEquals(row.ref, selection)
        onNodeWithText(row.ref.label).assertIsDisplayed()
        val list = onNodeWithTag(LIST_PANE_TAG).fetchSemanticsNode().boundsInRoot
        val pane = onNodeWithTag(DETAIL_PANE_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue(pane.left >= list.right, "the detail sits beside the list, not over it")

        onNodeWithTag(rowTag(row.key)).clickBody()
        assertEquals(listOf(ListIntent.Drill(row.key)), intents.filterNot { it is ListIntent.HoldOrder }, "the body still drills")
    }

    @Test
    fun onPhonesThereIsNoPaneEvenWhenTheAppProvidesOne() = uiTest(compactLight) {
        val state = ListFixtures.ready()
        setContent {
            Themed(compactLight) { ResourceListScreen(state, onIntent = { intents += it }, detailPane = ListFixtures.stubDetail) }
        }

        onNodeWithTag(rowTag(state.rows.first().key)).clickInfoZone()

        assertEquals(ListIntent.OpenDetail(state.rows.first().key), intents.last { it !is ListIntent.HoldOrder })
        assertEquals(0, onAllNodesWithTagCount(DETAIL_PANE_TAG))
    }

    @Test
    fun screenReadersGetOneStopPerRowWithNamedActions() = uiTest(compactLight) {
        val state = ListFixtures.ready()
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = { intents += it }) } }

        val node = onNodeWithTag(rowTag(state.rows.first().key)).fetchSemanticsNode()
        val actions = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }
        assertEquals(listOf("Open details", "Show actions"), actions)
        assertEquals("show containers", node.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals(null, node.config.getOrNull(SemanticsProperties.Role))
    }

    @Test
    fun aWriteTheClusterAllowsStartsItsActionAndADeniedOneNamesThePermission() = uiTest(compactLight) {
        val key = ListFixtures.withSheet().sheet!!.row.key
        setContent { Themed(compactLight) { ResourceListScreen(ListFixtures.withSheet(), onIntent = { intents += it }) } }

        onNode(hasText("Delete") and stateContains("needs delete on deployments.apps in namespace shop"))
            .assertIsNotEnabled()
        onNodeWithText("Restart").assertIsEnabled().performTouchInput { click() }
        assertEquals(ListIntent.Act(key, StandardAction.RESTART), intents.last())
        onNodeWithText("Pods").performTouchInput { click() }
        assertEquals(ListIntent.Read(ListFixtures.withSheet().sheet!!.row.key, ReadAction.DRILL), intents.last())
        // Edit YAML is further down the sheet.
        onNodeWithText("Edit YAML").assertIsEnabled().performScrollTo().performTouchInput { click() }
        assertEquals(ListIntent.Act(key, null), intents.last())
    }

    @Test
    fun theHeadOfTheSheetIsAButtonThatSaysWhatItOpens() = uiTest(compactLight) {
        val sheet = ListFixtures.withSheet().sheet!!
        setContent { Themed(compactLight) { ResourceListScreen(ListFixtures.withSheet(), onIntent = { intents += it }) } }

        val head = onNode(hasText(sheet.row.ref.label) and hasClickAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        assertEquals("Open details", head.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        head.performClick()
        assertEquals(ListIntent.Read(sheet.row.key, ReadAction.DETAILS), intents.last())
    }

    private fun stateContains(text: String) = SemanticsMatcher("state description contains '$text'") { node ->
        node.config.getOrNull(SemanticsProperties.StateDescription)?.contains(text) == true
    }

    private fun androidx.compose.ui.test.ComposeUiTest.onAllNodesWithTagCount(tag: String): Int =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size

    /**
     * A name is the cluster's text and the copied command is pasted into a shell. The API server accepts Role names
     * such as these (seen on k3s v1.37), so a command is offered only when every word is plain.
     */
    @Test
    fun aNameThatIsNotPlainGetsNoKubectlCommandToCopy() = uiTest(compactLight) {
        val base = ListFixtures.withSheet()
        var state by mutableStateOf(base)
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = {}) } }
        onNodeWithText("Copy kubectl command").assertExists()

        val hostile = listOf(
            "x;id", "a b $(id) `id`", "q'uote", "-rf", "--server=https:evil.example", "line\nbreak", "ctrl\u0003c", "caf\u00e9", "",
        )
        for (name in hostile) {
            val sheet = base.sheet!!
            state = base.copy(sheet = sheet.copy(row = sheet.row.copy(ref = sheet.row.ref.copy(name = name))))
            waitForIdle()
            onNodeWithText("Copy name").assertExists()
            // Nothing is hidden silently: the item stays where it is, disabled, and says why.
            onNodeWithText("Copy kubectl command").assertIsNotEnabled()
            onNodeWithText(NOT_SAFE).assertExists()
        }
        val sheet = base.sheet!!
        state = base.copy(sheet = sheet.copy(row = sheet.row.copy(ref = sheet.row.ref.copy(namespace = "shop; id"))))
        waitForIdle()
        onNodeWithText("Copy kubectl command").assertIsNotEnabled()
        onNodeWithText(NOT_SAFE).assertExists()
    }

    /**
     * Copy copies all of the command, so the screen shows all of it: a user named by e-mail with several groups in a
     * long namespace makes a line of some hundred characters, and what is pasted into a shell must be readable first.
     */
    @Test
    fun aForbiddenListShowsTheWholeCommandItCopies() = uiTest(compactLight) {
        val subject = AccessSubject(
            "ada.lovelace@platform-engineering.example.com",
            (1..8).map { "oidc:platform-engineering-team-$it" } + "system:authenticated",
        )
        val query = AccessQuery("list", "postgresql.cnpg.platform-engineering.example.com", "scheduledbackups")
        val failure = KubeFailure.Forbidden(query, "payments-processing-production-eu-central-1", subject)
        val command = failure.kubectl()!!
        assertTrue(command.length > 256, "longer than what a name is cut at")
        setContent {
            Themed(compactLight) {
                ResourceListScreen(ListFixtures.forbidden().copy(phase = ListPhase.Forbidden(failure)), onIntent = {})
            }
        }
        onNodeWithText(command).assertExists()
    }

    private companion object {
        const val NOT_SAFE = "Not offered: a name in it is not safe to paste into a shell"
    }

    /** Regression, milder here: the filter lost its last letter when the list answered after the next one. */
    @Test
    fun theFilterKeepsEveryCharacterWhileTheListAnswersLate() = uiTest(compactLight) {
        var state by mutableStateOf(ListFixtures.ready())
        val typed = mutableListOf<ListIntent.FilterChanged>()
        fun answer(change: ListIntent.FilterChanged) {
            val heard = maxOf(state.filter.typed, change.edit)
            state = state.copy(filter = state.filter.copy(draft = change.text, typed = heard))
        }
        setContent {
            Themed(compactLight) { ResourceListScreen(state, onIntent = { if (it is ListIntent.FilterChanged) typed += it }) }
        }
        fun shown() = onNodeWithTag(FILTER_FIELD_TAG).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        "crasher".forEachIndexed { index, letter ->
            onNodeWithTag(FILTER_FIELD_TAG).performTextInput(letter.toString())
            waitForIdle()
            typed.getOrNull(index - 2)?.let(::answer)
            waitForIdle()
        }
        assertEquals("crasher", shown())
        typed.toList().forEach {
            answer(it)
            waitForIdle()
        }
        assertEquals("crasher", shown())
        answer(ListIntent.FilterChanged(""))
        waitForIdle()
        assertEquals("", shown(), "Clear, which is the list's own, empties the field")
    }

    /** Esc goes on from the row whose actions were open, on a phone and in the table. */
    @Test
    fun escFromTheRowsActionsLeavesTheFocusOnTheRow() = listOf(compactLight, expandedLight).forEach { variant ->
        uiTest(variant) {
            val ready = ListFixtures.ready()
            val row = ready.rows[1]
            var state by mutableStateOf(ready)
            setContent {
                val shell = remember { FocusRequester() }
                CompositionLocalProvider(LocalFocusAfterOverlay provides remember { FocusAfterOverlay { shell.requestFocus() } }) {
                    Box(Modifier.focusRequester(shell).focusable()) {
                        Themed(variant) {
                            ResourceListScreen(state, onIntent = { if (it == ListIntent.DismissActions) state = state.copy(sheet = null) })
                        }
                    }
                }
            }
            onNodeWithTag(rowTag(row.key)).requestFocus()
            waitForIdle()
            state = state.copy(sheet = ListFixtures.withSheet(state).sheet?.copy(row = row))
            waitForIdle()
            onNodeWithTag(ACTION_SHEET_TAG).assertIsDisplayed()
            onNodeWithTag(rowTag(row.key)).assertIsNotFocused()
            onRoot().performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            onNodeWithTag(ACTION_SHEET_TAG).assertDoesNotExist()
            onNodeWithTag(rowTag(row.key)).assertIsFocused()
        }
    }

    /** The table gives way to the phone's rows beside the object that opens, and comes back when it closes. The focus stays. */
    @Test
    fun aRowKeepsTheFocusWhenItsObjectOpensAndTheTableGoes() {
        val state = ListFixtures.widePodsWithUsage()
        val row = state.rows[1]
        var selection by mutableStateOf<ObjectRef?>(null)
        ScreenshotMatrix.renderWindow(1192, 900, content = {
            ResourceListScreen(state, onIntent = {}, selection = selection, detailPane = ListFixtures.stubDetail)
        }) {
            onNodeWithTag(rowTag(row.key)).requestFocus()
            for (open in listOf(row.ref, null)) {
                selection = open
                waitForIdle()
                val header = onNode(hasText("Restarts") and hasClickAction())
                if (open == null) header.assertExists() else header.assertDoesNotExist()
                onNodeWithTag(rowTag(row.key)).assertIsFocused()
            }
        }
    }

    /** Regression: with a row's actions open, Back left the list for Home. */
    @Test
    fun systemBackClosesTheRowActions() = uiTest(compactLight) {
        val back = BackTester()
        val sent = mutableListOf<ListIntent>()
        setContent { Themed(compactLight) { back.Provide { ResourceListScreen(ListFixtures.withSheet(), onIntent = { sent += it }) } } }
        assertTrue(back.press())
        assertEquals(ListIntent.DismissActions, sent.last())
    }

    @Test
    fun oneHiddenRowIsCountedInTheSingular() = uiTest(compactLight) {
        var state by mutableStateOf(ListFixtures.deployments().let { it.copy(totalRows = it.rows.size + 1) })
        setContent { Themed(compactLight) { ResourceListScreen(state, onIntent = {}) } }
        onNodeWithText("1 row hidden by filters").assertExists()
        state = state.copy(totalRows = state.totalRows + 1)
        waitForIdle()
        onNodeWithText("2 deployments hidden by filters").assertExists()
    }
}
