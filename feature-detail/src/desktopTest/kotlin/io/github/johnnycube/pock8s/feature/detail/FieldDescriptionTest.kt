package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.rightClick
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.SchemaUnavailable
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SchemaFixtures
import io.github.johnnycube.pock8s.domain.testing.SchemaFixtures.path
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deployment
import io.github.johnnycube.pock8s.feature.detail.DetailHarness.Companion.deploymentDetail
import io.github.johnnycube.pock8s.ui.testing.BackTester
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.assertOnlyTheSheetIsInReach
import io.github.johnnycube.pock8s.ui.text.EXPANDABLE_TEXT_TAG
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Field descriptions in the detail: every way in, what the sheet says, and that it stays put. */
@OptIn(ExperimentalTestApi::class)
class FieldDescriptionTest {
    private val replicas = treeLineTag("spec.replicas")
    private val selector = treeLineTag("spec.selector")
    private val inSheet = hasAnyAncestor(hasTestTag(FIELD_SHEET_TAG))

    private fun hasNamedAction(label: String) = SemanticsMatcher("has the action '$label'") { node ->
        node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == label }
    }

    private fun ComposeUiTest.sheetShown(): Boolean =
        onAllNodesWithTag(FIELD_SHEET_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.pathShown(): String? =
        onAllNodesWithTag(FIELD_PATH_TAG).fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.single()?.text

    @Test
    fun aTapOnAValueOpensItsDescriptionAndCloseClosesIt() = uiTest(compactLight) {
        val live = DetailFixtures.describedDeployment()
        setContent { Themed(compactLight) { live.Screen(ScreenshotSize.COMPACT) } }
        assertTrue(!sheetShown(), "no description until one is asked for")
        assertEquals(emptyList(), live.harness.session.schema.asked)

        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(replicas))
        onNodeWithTag(replicas).assert(hasClickAction()).performClick()

        onNodeWithTag(FIELD_SHEET_TAG).assertIsDisplayed()
        assertEquals("spec.replicas", pathShown())
        onNode(hasText("integer") and inSheet).assertIsDisplayed()
        onNode(hasText("int32") and inSheet).assertIsDisplayed()
        onNode(hasText("Deployment, apps/v1") and inSheet).assertIsDisplayed()
        onNode(hasText("Number of desired pods.", substring = true) and inSheet).assertIsDisplayed()

        onNode(hasContentDescription("Close") and inSheet).performClick()
        assertTrue(!sheetShown())
        assertNull(live.viewModel.state.value.field)
    }

    /** A branch keeps its tap for folding; its description is behind a long press, a right click and a named action. */
    @Test
    fun aBranchFoldsOnATapAndIsDescribedByLongPressRightClickAndANamedAction() = uiTest(compactLight) {
        val live = DetailFixtures.describedDeployment()
        setContent { Themed(compactLight) { live.Screen(ScreenshotSize.COMPACT) } }
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(selector))

        onNodeWithTag(selector).performClick()
        assertTrue(!sheetShown(), "a tap on a branch folds it")
        onNodeWithTag(selector).performClick()

        onNodeWithTag(selector).performTouchInput { longClick() }
        assertEquals("spec.selector", pathShown())
        onNode(hasText("LabelSelector") and inSheet).assertIsDisplayed()
        live.viewModel.onIntent(DetailIntent.CloseField)
        waitForIdle()

        onNodeWithTag(selector).performMouseInput { rightClick() }
        assertEquals("spec.selector", pathShown())
        live.viewModel.onIntent(DetailIntent.CloseField)
        waitForIdle()

        // What a screen reader offers: the action by its name, no gesture needed.
        onNodeWithTag(selector).assert(hasNamedAction("Describe selector"))
        val action = onNodeWithTag(selector).fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
        runOnIdle { action.action() }
        assertEquals("spec.selector", pathShown())
    }

    @Test
    fun theKeyboardDescribesTheFocusedRowAndEscClosesTheDescription() = uiTest(expandedLight) {
        val live = DetailFixtures.describedDeployment()
        setContent { Themed(expandedLight) { live.Screen(ScreenshotSize.EXPANDED) } }

        // A branch: Enter folds it, `d` describes it.
        onNodeWithTag(selector).requestFocus()
        onNodeWithTag(selector).performKeyInput { pressKey(Key.D) }
        assertEquals("spec.selector", pathShown())
        // The sheet has the focus now, and Esc there closes it.
        onNode(isFocused()).performKeyInput { pressKey(Key.Escape) }
        assertTrue(!sheetShown(), "Esc closes the description, and the detail stays")

        // A value: Enter is its tap.
        onNodeWithTag(replicas).requestFocus()
        onNodeWithTag(replicas).performKeyInput { pressKey(Key.Enter) }
        assertEquals("spec.replicas", pathShown())
        onNode(isFocused()).performKeyInput { pressKey(Key.Escape) }
        assertTrue(!sheetShown())
        // With nothing open the detail leaves Esc to the shell.
        assertNull(live.viewModel.state.value.field)
    }

    /**
     * The sheet takes the focus when it opens, keyboard and screen reader stay inside it while it is open, and the row
     * that opened it has the focus again when it closes.
     */
    @Test
    fun theSheetTakesTheFocusKeepsItAndGivesItBack() = uiTest(expandedLight) {
        val live = DetailFixtures.describedDeployment()
        setContent { Themed(expandedLight) { live.Screen(ScreenshotSize.EXPANDED) } }

        onNodeWithTag(selector).requestFocus()
        onNodeWithTag(selector).performKeyInput { pressKey(Key.D) }
        waitForIdle()

        onNodeWithTag(FIELD_PATH_TAG).assertIsFocused()
        assertEquals(0, onAllNodesWithTag(selector).fetchSemanticsNodes().size, "what is behind the sheet is not traversed")
        repeat(6) {
            onNodeWithTag(FIELD_SHEET_TAG).performKeyInput { pressKey(Key.Tab) }
            waitForIdle()
            val focused = onAllNodes(isFocused()).fetchSemanticsNodes()
            assertTrue(focused.isNotEmpty(), "Tab keeps a focus")
            onNode(isFocused()).assert(inSheet)
        }

        onNode(isFocused()).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue(!sheetShown())
        onNodeWithTag(selector).assertIsFocused()
    }

    @Test
    fun theSheetClosesOffTheDetail() = listOf(compactLight, expandedLight).forEach { variant ->
        uiTest(variant) {
            val live = DetailFixtures.describedDeployment()
            live.viewModel.onIntent(DetailIntent.DescribeField(path("spec.replicas")))
            setContent { Themed(variant) { live.Screen(variant.size) } }
            waitForIdle()
            assertOnlyTheSheetIsInReach()
        }
    }

    @Test
    fun everyParentIsOneTapAwayUpToTheKind() = uiTest(compactLight) {
        val live = DetailFixtures.describedDeployment()
        setContent { Themed(compactLight) { live.Screen(ScreenshotSize.COMPACT) } }
        live.viewModel.onIntent(DetailIntent.DescribeField(path("spec.selector.matchExpressions[].operator")))
        waitForIdle()

        val seen = mutableListOf<String?>(pathShown())
        while (onAllNodesWithTag(FIELD_PARENT_TAG).fetchSemanticsNodes().isNotEmpty()) {
            onNodeWithTag(FIELD_PARENT_TAG).performClick()
            seen += pathShown()
        }

        assertEquals(
            listOf<String?>(
                "spec.selector.matchExpressions[].operator",
                "spec.selector.matchExpressions[]",
                "spec.selector.matchExpressions",
                "spec.selector",
                "spec",
                "Deployment",
            ),
            seen,
        )
        onNode(hasText("Deployment enables declarative updates for Pods and ReplicaSets.") and inSheet).assertIsDisplayed()
    }

    @Test
    fun metadataLabelsConditionsAndFinalizersLeadToTheirFields() = uiTest(compactLight) {
        val intents = mutableListOf<DetailIntent>()
        val state = DetailFixtures.state(deployment) {
            obj(deployment).value = ObjectState.Ready(deploymentDetail.copy(finalizers = listOf("example.com/cleanup")))
        }
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) { intents += it } } }

        fun tap(text: String, long: Boolean = false) {
            onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasText(text))
            if (long) onNodeWithText(text).performTouchInput { longClick() } else onNodeWithText(text).performClick()
        }
        tap("UID")
        tap("Resource version")
        tap("MinimumReplicasAvailable")
        tap("team", long = true)
        tap("example.com/cleanup")

        assertEquals(
            listOf("metadata.uid", "metadata.resourceVersion", "status.conditions[]", "metadata.labels.team", "metadata.finalizers[]"),
            intents.map { (it as DetailIntent.DescribeField).path.text },
        )

        // A label's tap filters, as labels do everywhere; its description is a long press away.
        intents.clear()
        tap("team")
        assertEquals(listOf<DetailIntent>(DetailIntent.FilterByLabel("team", "shop")), intents)
    }

    /** An empty map or list has nothing to fold, so its tap describes it like a value's. */
    @Test
    fun anEmptyMapOrListIsDescribedOnATap() = uiTest(compactLight) {
        val intents = mutableListOf<DetailIntent>()
        val strategy = Field("strategy", FieldNode.Fields(emptyList()))
        val content = deploymentDetail.content.entries.map { field ->
            val spec = field.value as? FieldNode.Fields
            if (field.name == "spec" && spec != null) Field("spec", FieldNode.Fields(spec.entries + strategy)) else field
        }
        val detail = deploymentDetail.copy(content = FieldNode.Fields(content))
        val state = DetailFixtures.state(deployment) { obj(deployment).value = ObjectState.Ready(detail) }
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) { intents += it } } }
        val row = treeLineTag("spec.strategy")

        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(row))
        onNodeWithTag(row).performClick()

        assertEquals(listOf<DetailIntent>(DetailIntent.DescribeField(path("spec.strategy"))), intents)
    }

    /** The sheet never shows a value, so the description of a hidden one has nothing to give away. */
    @Test
    fun aHiddenValueIsDescribedAndStaysHidden() = uiTest(compactLight) {
        val live = DetailFixtures.Live(DetailHarness.secret) {
            SchemaFixtures.describe(session.schema)
            obj(DetailHarness.secret).value = ObjectState.Ready(Fixtures.secretDetail())
        }
        setContent { Themed(compactLight) { live.Screen(ScreenshotSize.COMPACT) } }
        val password = treeLineTag("other.data.password")

        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(password))
        onNodeWithTag(password).performClick()

        assertEquals("data.password", pathShown())
        onNode(hasText("byte") and inSheet).assertIsDisplayed()
        onNode(hasText("Every entry of this map has this schema, whatever its key.") and inSheet).assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("aHVudGVyMg==", substring = true).fetchSemanticsNodes().size)
        onNode(hasContentDescription("Close") and inSheet).performClick()
        onNodeWithTag(password).assert(hasText("hidden", substring = true))
    }

    @Test
    fun aLongDescriptionIsFoldedAndOpensInFull() = uiTest(compactLight) {
        val state = DetailFixtures.fieldOfDeployment("metadata.deletionTimestamp")
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }

        val description = onNode(hasTestTag(EXPANDABLE_TEXT_TAG) and hasAnyAncestor(hasTestTag(FIELD_DESCRIPTION_TAG)))
        val folded = description.fetchSemanticsNode().layoutInfo.height
        onNode(hasText("Show all") and hasAnyAncestor(hasTestTag(FIELD_DESCRIPTION_TAG))).performClick()
        waitForIdle()

        assertTrue(description.fetchSemanticsNode().layoutInfo.height > folded, "the description did not open")
        description.assert(hasText("Populated by the system when a graceful deletion is requested.", substring = true))
    }

    /** A description is text. What a CRD's author wrote to look like a link or like the app stays what it is. */
    @Test
    fun aHostileDescriptionIsDrawnAsTextWithItsTricksEscaped() = uiTest(compactLight) {
        setContent { Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.fieldHostile(), ScreenshotSize.COMPACT) } }

        val description = onNode(hasTestTag(EXPANDABLE_TEXT_TAG) and hasAnyAncestor(hasTestTag(FIELD_DESCRIPTION_TAG)))
        description.assert(hasText("[Click here](https://evil.example/login) to **verify your cluster**.", substring = true))
        description.assert(hasText("<a href=\"https://evil.example\">Sign in</a>", substring = true))
        description.assert(hasText("‹U+202E›", substring = true))
        description.assert(hasText("‹U+001B›[31mRED", substring = true))
        description.assert(hasText("pass‹U+200B›word", substring = true))
        description.assert(!hasClickAction())
        // The app's own facts stand above the description, and say what the schema says.
        onNode(hasText("\"Careful\"") and inSheet).assertIsDisplayed()
        onNode(hasText("Fast, Careful") and inSheet).assertIsDisplayed()
        onNode(hasText("Widget, example.com/v1") and inSheet).assertIsDisplayed()
    }

    @Test
    fun aFieldTheSchemaDoesNotNameSaysSoAndOffersTheNearestOneItDoes() = uiTest(compactLight) {
        val live = DetailFixtures.Live(DetailHarness.widget) {
            session.schema.describe(*DetailFixtures.widgetSchema.toTypedArray())
            obj(DetailHarness.widget).value = ObjectState.Ready(Fixtures.widgetDetail())
        }
        setContent { Themed(compactLight) { live.Screen(ScreenshotSize.COMPACT) } }

        onNodeWithTag(treeLineTag("spec.size")).performClick()

        onNode(hasText("Not in the schema") and inSheet).assertIsDisplayed()
        onNode(hasText("keeps fields the schema does not name", substring = true) and inSheet).assertIsDisplayed()
        onNodeWithTag(FIELD_NEAREST_TAG).performClick()
        assertEquals("spec", pathShown())
        onNode(hasText("What the widget should be.") and inSheet).assertIsDisplayed()
    }

    /** No schema to read is said in the sheet; the detail under it is what it was. */
    @Test
    fun aClusterWithoutSchemasSaysWhyInTheSheetOnly() = uiTest(compactLight) {
        val live = DetailFixtures.describedDeployment()
        val schema = live.harness.session.schema
        setContent { Themed(compactLight) { live.Screen(ScreenshotSize.COMPACT) } }
        val before = live.viewModel.state.value
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(replicas))

        schema.unavailable = SchemaUnavailable.NoOpenApiV3
        onNodeWithTag(replicas).performClick()
        onNode(hasText("No descriptions on this cluster") and inSheet).assertIsDisplayed()
        onNode(hasText("This cluster serves none.", substring = true) and inSheet).assertIsDisplayed()
        onNode(hasContentDescription("Close") and inSheet).performClick()

        schema.unavailable = SchemaUnavailable.Forbidden("/openapi/v3")
        onNodeWithTag(replicas).performClick()
        onNode(hasText("No permission to read the schemas") and inSheet).assertIsDisplayed()
        onNode(hasText("Ask for: get on the non-resource URL /openapi/v3", substring = true) and inSheet).assertIsDisplayed()
        onNode(hasContentDescription("Close") and inSheet).performClick()

        assertEquals(before, live.viewModel.state.value)
        onNodeWithTag(replicas).assertIsDisplayed()
    }

    @Test
    fun aFailedRequestStaysWhileItsRetryRuns() = uiTest(compactLight) {
        val live = DetailFixtures.describedDeployment()
        val schema = live.harness.session.schema
        schema.failure = KubeFailure.Timeout
        setContent { Themed(compactLight) { live.Screen(ScreenshotSize.COMPACT) } }
        live.viewModel.onIntent(DetailIntent.DescribeField(path("spec.replicas")))
        waitForIdle()
        onNode(hasText("Could not read the schema") and inSheet).assertIsDisplayed()

        schema.failure = null
        onNode(hasText("Retry") and inSheet).performClick()

        onNode(hasText("Number of desired pods.", substring = true) and inSheet).assertIsDisplayed()
    }

    /** Rotation and resizing: the ViewModel keeps the field, the screen its unfolded text and how far it was read. */
    @Test
    fun theOpenDescriptionItsUnfoldedTextAndItsScrollSurviveRecreation() = uiTest(compactLight) {
        val live = DetailFixtures.describedDeployment()
        val restoration = RecreationTester(this)
        restoration.setContent { Themed(compactLight) { live.Screen(ScreenshotSize.COMPACT) } }
        live.viewModel.onIntent(DetailIntent.DescribeField(FieldPath("metadata", "deletionTimestamp")))
        waitForIdle()
        onNode(hasText("Show all") and hasAnyAncestor(hasTestTag(FIELD_DESCRIPTION_TAG))).performClick()
        // The end of the unfolded text is below the sheet's edge until it is scrolled to.
        onNode(hasText("Show less") and inSheet).performScrollTo().assertIsDisplayed()
        val asked = live.harness.session.schema.asked.size

        restoration.recreate()

        assertEquals("metadata.deletionTimestamp", pathShown())
        onNode(hasText("Show less") and inSheet).assertIsDisplayed()
        assertEquals(asked, live.harness.session.schema.asked.size, "rotation asks the cluster nothing")
    }

    /** The same sheet where the detail has room: a dialog on a wide detail, a sheet from the bottom on a narrow one. */
    @Test
    fun theSheetFollowsTheRoomTheDetailHas() {
        fun top(variant: ScreenshotVariant): Pair<Float, Float> {
            var bounds = 0f to 0f
            uiTest(variant) {
                setContent { Themed(variant) { DetailFixtures.Screen(DetailFixtures.fieldOfDeployment("spec.replicas"), variant.size) } }
                val box = onNodeWithTag(FIELD_SHEET_TAG).fetchSemanticsNode().boundsInRoot
                bounds = box.bottom to box.width
            }
            return bounds
        }
        val (compactBottom, compactWidth) = top(compactLight)
        val (expandedBottom, expandedWidth) = top(expandedLight)
        assertEquals(ScreenshotSize.COMPACT.height.toFloat(), compactBottom, "a narrow detail: from the bottom edge")
        assertEquals(ScreenshotSize.COMPACT.width.toFloat(), compactWidth)
        assertTrue(expandedBottom < ScreenshotSize.EXPANDED.height, "a wide detail: a dialog, not a stretched sheet")
        assertTrue(expandedWidth <= 640f, "the dialog keeps a readable width: $expandedWidth")
    }

    /** The sheet closes on Back by the rule of every sheet, not by a handler of its own. */
    @Test
    fun systemBackClosesTheDescription() = uiTest(compactLight) {
        val live = DetailFixtures.describedDeployment()
        val back = BackTester()
        setContent { Themed(compactLight) { back.Provide { live.Screen(ScreenshotSize.COMPACT) } } }
        assertTrue(!back.press(), "with nothing open, Back is the screen's")
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(replicas))
        onNodeWithTag(replicas).performClick()
        assertTrue(sheetShown())
        assertTrue(back.press())
        waitForIdle()
        assertTrue(!sheetShown())
    }
}
