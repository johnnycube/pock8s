package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.descriptor.SectionField
import io.github.johnnycube.pock8s.domain.descriptor.SectionReading
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.actAs
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_LIST_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.YAML_SEARCH_TAG
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDocument
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlSamples
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlViewer
import io.github.johnnycube.pock8s.feature.detail.yaml.yamlLineTag
import io.github.johnnycube.pock8s.ui.action.ACTION_NOTICE_TAG
import io.github.johnnycube.pock8s.ui.action.ActionFlowState
import io.github.johnnycube.pock8s.ui.action.ActionNotice
import io.github.johnnycube.pock8s.ui.action.PackEvent
import io.github.johnnycube.pock8s.ui.activity.ACTIVITY_BAR_TAG
import io.github.johnnycube.pock8s.ui.activity.BUTTON_PROGRESS_TAG
import io.github.johnnycube.pock8s.ui.activity.SKELETON_TAG
import io.github.johnnycube.pock8s.ui.clipboard.LocalTextCopier
import io.github.johnnycube.pock8s.ui.clipboard.TextCopier
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.ThemedInRealTime
import io.github.johnnycube.pock8s.ui.testing.assertLoadingIsSaidOnce
import io.github.johnnycube.pock8s.ui.text.EXPANDABLE_TEXT_TAG
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DetailInteractionTest {
    /** Said after the control's name; a state would be said before it. */
    private fun saysAfterName(text: String) = SemanticsMatcher("says '$text' after its name") {
        val said = it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()
        said.indexOf(text) > 0 && !said.endsWith('.') && SemanticsProperties.StateDescription !in it.config
    }

    /**
     * A locked action whose tap opens its hint: a screen reader hears "Not available", and its double tap still
     * clicks. Android offers no click on a node marked disabled, so it is not marked so.
     */
    private fun SemanticsNodeInteraction.assertUnavailable(): SemanticsNodeInteraction = assert(saysAfterName("Not available"))
        .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Disabled))
        .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))

    /** A controller message longer than its row folds to four lines and opens in full with "Show all". */
    @Test
    fun aLongConditionMessageOpensInFull() = uiTest(compactLight) {
        setContent { Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.longConditionOverview(), ScreenshotSize.COMPACT) } }

        // The condition's row is one node for screen readers since it leads to its field's description.
        val message = onNode(hasText(DetailFixtures.LONG_CONDITION_MESSAGE) and hasTestTag(EXPANDABLE_TEXT_TAG), useUnmergedTree = true)
        val folded = message.fetchSemanticsNode().layoutInfo.height
        onNodeWithText("Show all").performClick()
        waitForIdle()
        assertTrue(message.fetchSemanticsNode().layoutInfo.height > folded, "the message did not open")
        onNodeWithText("Show less").assertIsDisplayed()
    }

    /** The header said "Available" over a page that says the object is gone. */
    @Test
    fun theHeaderOfADeletedObjectSaysDeletedAndNotItsLastHealth() = listOf(compactLight, mediumLight).forEach { variant ->
        uiTest(variant) {
            setContent { Themed(variant) { DetailFixtures.Screen(DetailFixtures.deletedLastKnown(), variant.size) } }
            onNodeWithTag(DELETED_TAG, useUnmergedTree = true).assertIsDisplayed()
            onNodeWithText("Deleted", useUnmergedTree = true).assertIsDisplayed()
            onNodeWithTag(WRITE_ACTIONS_TAG).assertDoesNotExist()
            onNodeWithText("Copy name").assertExists()
        }
    }

    /** A link to an object that was never there: the app cannot know that somebody deleted it. */
    @Test
    fun thePageOfAnObjectThatWasNeverThereDoesNotSayDeleted() = listOf(compactLight, mediumLight).forEach { variant ->
        uiTest(variant) {
            setContent { Themed(variant) { DetailFixtures.Screen(DetailFixtures.deleted(), variant.size) } }
            onNodeWithText("This object does not exist.").assertIsDisplayed()
            onNodeWithTag(DELETED_TAG, useUnmergedTree = true).assertDoesNotExist()
        }
    }

    /** The demo cluster has no admin who could run a check; a real cluster's page keeps it. */
    @Test
    fun theDemoNamesAMissingPermissionWithoutACheckToCopy() {
        val state = DetailFixtures.deploymentOverview()
        for ((cluster, checks) in listOf(state.clusterId to true, ClusterId.DEMO to false)) {
            uiTest(compactLight) {
                setContent { Themed(compactLight) { DetailFixtures.Screen(state.copy(clusterId = cluster), ScreenshotSize.COMPACT) } }
                onAllNodes(hasTestTag(MISSING_PERMISSION_TAG))[0].assertExists()
                val copies = onAllNodes(hasText("Copy check")).fetchSemanticsNodes().size
                assertEquals(checks, copies > 0, "$cluster: $copies")
            }
        }
    }

    /** The target of a relation that may not be read kept its button on the demo: the Secret of its certificate. */
    @Test
    fun aRelationOfTheDemoNamesTheMissingPermissionWithoutACheckToCopy() {
        val state = DetailFixtures.describedWidget()
        val inFrame = hasAnyAncestor(hasTestTag(DESCRIPTOR_GROUP_TAG))
        for ((cluster, checks) in listOf(state.clusterId to true, ClusterId.DEMO to false)) {
            uiTest(compactLight) {
                setContent { Themed(compactLight) { DetailFixtures.Screen(state.copy(clusterId = cluster), ScreenshotSize.COMPACT) } }
                onNode(hasText("Forbidden", substring = true) and inFrame).assertExists()
                val copies = onAllNodes(hasText("Copy check") and inFrame).fetchSemanticsNodes().size
                assertEquals(checks, copies > 0, "$cluster: $copies")
            }
        }
    }

    /** cert-manager's certificate showed "Issuing reason" and "Last failure" with nothing beside them. */
    @Test
    fun aFieldTheObjectDoesNotHaveIsLeftOut() = uiTest(compactLight) {
        val state = DetailFixtures.describedWidget()
        val sections = listOf(
            SectionReading("Issuance", listOf(SectionField("Issuing reason", ""), SectionField("Revision", "2"))),
            SectionReading("Failures", listOf(SectionField("Last failure", ""))),
        )
        setContent {
            Themed(compactLight) {
                DetailFixtures.Screen(state.copy(described = state.described.copy(sections = sections)), ScreenshotSize.COMPACT)
            }
        }
        onNodeWithText("Revision").assertExists()
        for (left in listOf("Issuing reason", "Failures", "Last failure")) onNodeWithText(left).assertDoesNotExist()
    }

    /** At twice the font a tablet's detail pane has no room for all tabs: the last one is a swipe away, and then whole. */
    @Test
    fun theTabsScrollSoThatTheLastOneIsWhole() = ScreenshotMatrix.renderWindow(420, 700, fontScale = 2f, content = {
        DetailFixtures.Screen(DetailFixtures.podOverview(), ScreenshotSize.COMPACT)
    }) {
        val tab = onNode(hasText("YAML") and hasClickAction())
        tab.performScrollTo()
        waitForIdle()
        val bounds = tab.getUnclippedBoundsInRoot()
        assertTrue(bounds.left >= 0.dp && bounds.right <= 420.dp, "$bounds")
    }

    /** The outcome of an action stands over the page's bottom: the page ends above it, so its last row can be read. */
    @Test
    fun thePageEndsAboveANotice() = uiTest(compactLight) {
        val failed = ActionNotice.Failed(DetailHarness.deployment, StandardAction.RESTART, KubeFailure.Timeout)
        var state by mutableStateOf(DetailFixtures.deploymentOverview())
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }
        val whole = onNodeWithTag(OVERVIEW_TAG).getUnclippedBoundsInRoot().bottom
        state = state.copy(action = ActionFlowState(notice = failed))
        waitForIdle()
        val notice = onNodeWithTag(ACTION_NOTICE_TAG).assertIsDisplayed().getUnclippedBoundsInRoot().top
        assertTrue(onNodeWithTag(OVERVIEW_TAG).getUnclippedBoundsInRoot().bottom <= notice)
        state = state.copy(action = ActionFlowState())
        waitForIdle()
        assertEquals(whole, onNodeWithTag(OVERVIEW_TAG).getUnclippedBoundsInRoot().bottom, "and takes the room back")
    }

    /** Product rule: forbidden actions stay visible and disabled, and say why; an allowed one starts its action. */
    @Test
    fun writeActionsAreVisibleDisabledAndSayWhy() = uiTest(compactLight) {
        val intents = mutableListOf<DetailIntent>()
        setContent {
            Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.deploymentOverview(), ScreenshotSize.COMPACT) { intents += it } }
        }
        val writes = hasAnyAncestor(hasTestTag(WRITE_ACTIONS_TAG))

        val delete = onNode(hasText("Delete") and writes)
        delete.assertIsDisplayed().assertUnavailable()
        delete.assert(saysAfterName("needs delete on deployments.apps in namespace shop"))
        delete.performClick()
        assertEquals(DetailIntent.Explain(HintedAction.Write(StandardAction.DELETE)), intents.last(), "a tap asks why, never deletes")
        onNode(hasText("Edit YAML") and writes).assertIsEnabled().performClick()
        assertEquals(DetailIntent.Edit, intents.last())
        onNode(hasText("Restart") and writes).assertIsEnabled().performClick()
        assertEquals(DetailIntent.Act(StandardAction.RESTART), intents.last())
        // Every cluster of a released app is behind a write window, where the guard asks for each of them (`ActionGuard.decide`).
        onNodeWithText(
            "Every action asks first. A delete then counts down so that you can cancel it, also after you left this screen. " +
                "Edit YAML shows the server's diff before it saves.",
        ).assertExists()
    }

    /** Spec, "Lists and drill-down": a container opens its log; the pod's Logs action opens all of them. */
    @Test
    fun containersAndTheLogsActionOpenTheLog() = uiTest(compactLight) {
        val intents = mutableListOf<DetailIntent>()
        var state by mutableStateOf(DetailFixtures.podOverview(DetailTab.CONTAINERS))
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) { intents += it } } }

        onNodeWithTag(containerTag("sidecar")).performClick()
        state = DetailFixtures.podOverview()
        waitForIdle()
        onNodeWithTag(LOGS_ACTION_TAG).performClick()

        assertEquals(listOf<DetailIntent>(DetailIntent.OpenLogs("sidecar"), DetailIntent.OpenLogs()), intents)
    }

    /** Shell on the pod and on a container card send their intents; the terminal does the rest. */
    @Test
    fun shellOnThePodAndOnAContainerSendTheirIntents() = uiTest(compactLight) {
        val intents = mutableListOf<DetailIntent>()
        var state by mutableStateOf(DetailFixtures.podOverview())
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) { intents += it } } }

        onNodeWithTag(SHELL_ACTION_TAG).performClick()
        state = DetailFixtures.podOverview(DetailTab.CONTAINERS)
        waitForIdle()
        onNodeWithTag(containerShellTag("api")).performClick()
        onNodeWithTag(containerShellTag("migrate")).assertDoesNotExist()

        assertEquals(listOf<DetailIntent>(DetailIntent.OpenShell(), DetailIntent.OpenShell("api")), intents)
    }

    /**
     * A pack's action it may not run is locked, and a tap asks for its hint, never its start. The hint names the
     * call's permission, copies the check for an admin and closes; one the cluster could not check says so.
     */
    @Test
    fun aGreyedPackActionAsksForItsHintAndTheHintNamesThePermission() = uiTest(compactLight) {
        val intents = mutableListOf<DetailIntent>()
        val copied = mutableListOf<String>()
        var state by mutableStateOf(DetailFixtures.packActionsBlocked())
        setContent {
            Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT, onCopy = copied::add) { intents += it } }
        }

        onNodeWithTag(packActionTag("suspend")).performScrollTo().assertUnavailable()
            .assert(saysAfterName("needs patch on widgets.example.com in namespace shop"))
            .performClick()
        onNodeWithTag(packActionTag("reconcile")).assertUnavailable().assert(saysAfterName("Permission not checked")).performClick()
        onNodeWithTag(packActionTag("resume")).assertIsEnabled().performClick()
        assertEquals(
            listOf<DetailIntent>(
                DetailIntent.Explain(HintedAction.Pack("suspend", "Suspend")),
                DetailIntent.Explain(HintedAction.Pack("reconcile", "Reconcile")),
                DetailIntent.Pack(PackEvent.Start("resume", "Resume")),
            ),
            intents,
        )

        state = DetailFixtures.packActionsBlocked(hinted = "suspend")
        waitForIdle()
        val hint = hasAnyAncestor(hasTestTag(ACTION_HINT_TAG))
        onNodeWithTag(ACTION_HINT_TAG).performScrollTo().assertIsDisplayed()
        onNode(hasText("Suspend from the Flux pack is not allowed") and hint).assertExists()
        onNode(hasText("No permission: needs patch on widgets.example.com in namespace shop") and hint).assertExists()
        onNode(hasText("Copy check", substring = true) and hint).performClick()
        assertEquals(listOf("kubectl auth can-i patch widgets.example.com/blue -n shop --as=ada@example.com --as-group=platform"), copied)
        onNodeWithTag(ACTION_HINT_CLOSE_TAG).performClick()
        assertEquals(DetailIntent.DismissHint, intents.last())

        state = DetailFixtures.packActionsBlocked(hinted = "reconcile")
        waitForIdle()
        onNode(hasText("Reconcile from the Flux pack is not available") and hint).assertExists()
        onNode(hasText("The cluster could not say whether you may", substring = true) and hint).assertExists()
    }

    /** The standard actions answer a tap the same way: a denied one asks for its hint, not its action. */
    @Test
    fun aDeniedStandardActionAsksForItsHint() = uiTest(compactLight) {
        val intents = mutableListOf<DetailIntent>()
        setContent {
            Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.logsDenied(), ScreenshotSize.COMPACT) { intents += it } }
        }
        onNodeWithTag(LOGS_ACTION_TAG).performClick()
        assertEquals(listOf<DetailIntent>(DetailIntent.Explain(HintedAction.Logs)), intents)
        // A screen reader's double tap is the click action, which a node marked disabled would not offer.
        onNodeWithTag(LOGS_ACTION_TAG).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf<DetailIntent>(DetailIntent.Explain(HintedAction.Logs), DetailIntent.Explain(HintedAction.Logs)), intents)
    }

    @Test
    fun aDeniedShellIsVisibleDisabledAndSaysWhy() = uiTest(compactLight) {
        var state by mutableStateOf(DetailFixtures.shellDenied())
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }

        onNodeWithTag(SHELL_ACTION_TAG).assertIsDisplayed().assertUnavailable()
        onNodeWithTag(SHELL_ACTION_TAG).assert(saysAfterName("pods/exec"))
        state = DetailFixtures.shellDenied(DetailTab.CONTAINERS)
        waitForIdle()
        onNodeWithTag(containerShellTag("api")).assertIsNotEnabled().assert(saysAfterName("pods/exec"))
    }

    @Test
    fun deniedLogsAreVisibleDisabledAndSayWhy() = uiTest(compactLight) {
        var state by mutableStateOf(DetailFixtures.logsDenied())
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }

        onNodeWithTag(LOGS_ACTION_TAG).assertIsDisplayed().assertUnavailable()
            .assert(saysAfterName("needs get on pods/log in namespace shop"))
        state = DetailFixtures.logsDenied(DetailTab.CONTAINERS)
        waitForIdle()
        onNodeWithTag(containerTag("api")).assertIsNotEnabled()
    }

    /**
     * For the narrow role every denied action names its permission and has its own command to copy; Scale, which the
     * role may do, is enabled.
     */
    @Test
    fun theNarrowRolesDeniedActionsEachNameTheirPermissionAndCopyTheirCommand() = uiTest(compactLight) {
        val copied = mutableListOf<String>()
        setContent {
            Themed(compactLight) {
                DetailFixtures.Screen(DetailFixtures.deploymentAs(AccessRoles.narrow), ScreenshotSize.COMPACT, onCopy = copied::add)
            }
        }

        onNodeWithTag(LOGS_ACTION_TAG).assertUnavailable().assert(saysAfterName("needs get on pods/log in namespace shop"))
        val writes = hasAnyAncestor(hasTestTag(WRITE_ACTIONS_TAG))
        onNode(hasText("Scale") and writes).assertIsEnabled().assert(!saysAfterName("needs"))
        onNode(hasText("Restart") and writes).assert(saysAfterName("needs patch on deployments.apps in namespace shop"))
        onNode(hasText("Delete") and writes).assert(saysAfterName("needs delete on deployments.apps in namespace shop"))

        val lines = onAllNodesWithTag(MISSING_PERMISSION_TAG)
        lines.assertCountEquals(4)
        lines[0].assert(hasAnyDescendant(hasText("Logs")))
        lines[0].assert(hasAnyDescendant(hasText("No permission: needs get on pods/log in namespace shop")))
        lines[1].assert(hasAnyDescendant(hasText("Restart, Pause rollout, Undo rollout, Edit labels, Edit annotations")))
        lines[1].assert(hasAnyDescendant(hasText("No permission: needs patch on deployments.apps in namespace shop")))
        lines[2].assert(hasAnyDescendant(hasText("Edit YAML")))
        lines[2].assert(hasAnyDescendant(hasText("No permission: needs update on deployments.apps in namespace shop")))
        lines[3].assert(hasAnyDescendant(hasText("Delete")))
        lines[3].assert(hasAnyDescendant(hasText("No permission: needs delete on deployments.apps in namespace shop")))

        // The command is the admin's check: it names the object and asks for the subject that was denied. Beside a
        // permission the button is short; screen readers hear whom the check is for, and of which action.
        val copies = onAllNodes(hasContentDescription("Copy check for admin", substring = true)).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.ContentDescription].single() }
        assertEquals(
            listOf("Logs", "Restart, Pause rollout, Undo rollout, Edit labels, Edit annotations", "Edit YAML", "Delete")
                .map { "Copy check for admin, $it" },
            copies,
        )
        onAllNodes(hasText("Copy check") and hasAnyAncestor(hasTestTag(MISSING_PERMISSION_TAG)))[3].performClick()
        assertEquals(listOf("kubectl auth can-i delete deployments.apps/api -n shop --as=system:serviceaccount:shop:scaler"), copied)
    }

    /** One rule for every copied command: an object whose name is not a plain word gets the permission and no button. */
    @Test
    fun anObjectWhoseNameIsNotPlainShowsThePermissionsWithoutACopyButton() = uiTest(compactLight) {
        val hostile = DetailHarness.deployment.copy(name = "api;id")
        val state = DetailFixtures.state(hostile, access = null) {
            session.actAs(AccessRoles.namespaceViewer, "shop")
            obj(hostile).value = ObjectState.Ready(DetailHarness.deploymentDetail)
        }
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }

        val lines = onAllNodesWithTag(MISSING_PERMISSION_TAG)
        lines.assertCountEquals(4)
        lines[0].assert(hasAnyDescendant(hasText("No permission: needs patch on deployments.apps/scale in namespace shop")))
        lines[1].assert(hasAnyDescendant(hasText("No permission: needs patch on deployments.apps in namespace shop")))
        lines[2].assert(hasAnyDescendant(hasText("No permission: needs update on deployments.apps in namespace shop")))
        lines[3].assert(hasAnyDescendant(hasText("No permission: needs delete on deployments.apps in namespace shop")))
        onAllNodes(hasText("Copy check")).assertCountEquals(0)
        onNodeWithText("Copy name").assertIsDisplayed()
    }

    /**
     * The YAML tab has Edit YAML at its top, the overview's own model. Enabled, it opens the edit by a tap and from the
     * hardware keyboard, and it is named for screen readers.
     */
    @Test
    fun theYamlTabsEditYamlOpensTheEditByTapAndByKey() = uiTest(compactLight) {
        val intents = mutableListOf<DetailIntent>()
        setContent {
            Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.deploymentYaml(), ScreenshotSize.COMPACT) { intents += it } }
        }

        val edit = onNodeWithTag(YAML_EDIT_TAG)
        edit.assertIsDisplayed().assertIsEnabled().assert(hasText("Edit YAML"))
        edit.performClick()
        assertEquals(listOf<DetailIntent>(DetailIntent.Edit), intents)

        edit.performSemanticsAction(SemanticsActions.RequestFocus)
        edit.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        assertEquals(listOf<DetailIntent>(DetailIntent.Edit, DetailIntent.Edit), intents)
    }

    /** Denied as on the overview: visible, disabled, with the permission it needs beside it and as its spoken state. */
    @Test
    fun theYamlTabsEditYamlIsDisabledAndSaysWhy() = uiTest(compactLight) {
        setContent {
            Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.deploymentYamlAs(AccessRoles.narrow), ScreenshotSize.COMPACT) }
        }

        onNodeWithTag(YAML_EDIT_TAG).assertIsDisplayed().assertUnavailable()
            .assert(saysAfterName("needs update on deployments.apps in namespace shop"))
        val row = hasAnyAncestor(hasTestTag(YAML_EDIT_ROW_TAG))
        onNode(hasText("No permission: needs update on deployments.apps in namespace shop") and row).assertIsDisplayed()
    }

    /** A kind whose API offers no update has no Edit YAML on the overview, nor on its YAML tab. */
    @Test
    fun aKindWithoutUpdateHasNoEditYamlOnItsYamlTab() = uiTest(compactLight) {
        setContent { Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.deploymentYamlWithoutUpdate(), ScreenshotSize.COMPACT) } }

        onNodeWithTag(yamlLineTag(0)).assertIsDisplayed()
        onNodeWithTag(YAML_EDIT_TAG).assertDoesNotExist()
        onNodeWithTag(YAML_EDIT_ROW_TAG).assertDoesNotExist()
    }

    /** At most one row above the YAML on a phone, also denied with its reason; the YAML's search and scroll stay. */
    @Test
    fun editYamlTakesOneRowAndKeepsTheYamlsSearchAndScroll() = uiTest(compactLight) {
        var state by mutableStateOf(DetailFixtures.deploymentYamlWithoutUpdate())
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }
        val bare = onNodeWithTag(yamlLineTag(0)).fetchSemanticsNode().boundsInRoot.top

        state = DetailFixtures.deploymentYamlAs(AccessRoles.narrow)
        waitForIdle()
        val pushed = (onNodeWithTag(yamlLineTag(0)).fetchSemanticsNode().boundsInRoot.top - bare) / density.density
        assertTrue(pushed <= ONE_ROW, "the YAML's first line moved $pushed dp")

        val long = YamlSamples.large(200)
        state = DetailFixtures.deploymentYaml(long)
        waitForIdle()
        onNodeWithTag(YAML_SEARCH_TAG).performTextInput("data")
        onNodeWithTag(YAML_LIST_TAG).performScrollToIndex(LINE_SCROLLED_TO)
        waitForIdle()
        // The cluster's answer to the access review changes the action, as after a refresh; the YAML stays where it was.
        state =
            state.copy(
                actions = state.actions.copy(
                    writes = state.actions.writes.map {
                        if (it.action ==
                            null
                        ) {
                            it.copy(checked = false)
                        } else {
                            it
                        }
                    },
                ),
            )
        waitForIdle()
        onNodeWithTag(YAML_EDIT_TAG).assertIsNotEnabled()
        onNodeWithTag(YAML_SEARCH_TAG).assert(hasText("data"))
        onNodeWithTag(yamlLineTag(0)).assertDoesNotExist()
        onNodeWithTag(yamlLineTag(LINE_SCROLLED_TO)).assertIsDisplayed()
    }

    /**
     * Regression: denied at twice the font size on a 320 dp phone, the reason beside the button wrapped into eight
     * narrow lines and left no line of the YAML on 320 by 640. It stands whole on its own line under the button there,
     * and the viewer's toolbar, whose line count wrapped a letter a line, flows onto a second line.
     */
    @Test
    fun aDeniedEditAtTwiceTheFontSizeOnANarrowPhoneLeavesTheYamlInView() = runDesktopComposeUiTest(
        width = ScreenshotMatrix.LARGE_FONT_WIDTH,
        height = SMALL_PHONE_HEIGHT,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, ScreenshotMatrix.LARGE_FONT_SCALE)) {
                Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.deploymentYamlAs(AccessRoles.narrow), ScreenshotSize.COMPACT) }
            }
        }
        waitForIdle()
        val reason = onNode(
            hasText("No permission: needs update on deployments.apps in namespace shop") and hasAnyAncestor(hasTestTag(YAML_EDIT_ROW_TAG)),
        )
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val button = onNodeWithTag(YAML_EDIT_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue(reason.top >= button.bottom, "the reason under the button: ${reason.top} below ${button.bottom}")
        // Unclipped: a line the list's viewport cuts off has clipped bounds inside it, which would pass.
        val first = onNodeWithTag(yamlLineTag(0)).fetchSemanticsNode()
        val end = (first.positionInRoot.y + first.size.height) / density.density
        assertTrue(end <= SMALL_PHONE_HEIGHT, "the YAML's first line in view: it ends at $end dp of $SMALL_PHONE_HEIGHT")
    }

    @Test
    fun theClusterAdminHasNoMissingPermission() = uiTest(compactLight) {
        val state = DetailFixtures.deploymentAs(AccessRoles.clusterAdmin)
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }

        onNodeWithTag(LOGS_ACTION_TAG).assertIsEnabled()
        onAllNodesWithTag(MISSING_PERMISSION_TAG).assertCountEquals(0)
        onNode(hasText("Delete") and hasAnyAncestor(hasTestTag(WRITE_ACTIONS_TAG))).assertIsEnabled()
        onNode(hasText("Edit YAML") and hasAnyAncestor(hasTestTag(WRITE_ACTIONS_TAG))).assertIsEnabled()
    }

    @Test
    fun tabsSendIntentsAndOwnersOpenTheirDetail() = uiTest(mediumLight) {
        val intents = mutableListOf<DetailIntent>()
        setContent { Themed(mediumLight) { DetailFixtures.Screen(DetailFixtures.podOverview(), ScreenshotSize.MEDIUM) { intents += it } } }

        onNode(hasText("Containers") and hasClickAction() and !hasAnyAncestor(hasTestTag(OVERVIEW_TAG))).performClick()
        onNodeWithText("deployment/api", substring = true).performClick()

        assertEquals(
            listOf(DetailIntent.SelectTab(DetailTab.CONTAINERS), DetailIntent.OpenOwner(DetailHarness.deployment)),
            intents,
        )
    }

    @Test
    fun treeBranchesFold() = uiTest(compactLight) {
        setContent { Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.deploymentOverview(), ScreenshotSize.COMPACT) } }
        val selector = treeLineTag("spec.selector.matchLabels")
        val label = treeLineTag("spec.selector.matchLabels.app")

        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(selector))
        assertEquals(0, onAllNodesWithTag(label).fetchSemanticsNodes().size, "deeper branches start closed")
        onNodeWithTag(selector).performClick()
        onNodeWithTag(OVERVIEW_TAG).performScrollToNode(hasTestTag(label))
        onNodeWithTag(label).assertIsDisplayed()
    }

    @Test
    fun yamlSearchRevealsAHitInsideAClosedFold() = uiTest(mediumLight) {
        val document = YamlDocument.parse(YamlSamples.deployment)
        setContent { Themed(mediumLight) { YamlViewer(document, onCopy = {}) } }
        val spec = document.lines.indexOfFirst { it.text == "spec:" }
        val port = document.lines.indexOfFirst { it.text.contains("--port=8080") }

        onNodeWithTag(yamlLineTag(spec)).performClick()
        assertEquals(0, onAllNodesWithTag(yamlLineTag(port)).fetchSemanticsNodes().size, "folded away")

        onNodeWithTag(YAML_SEARCH_TAG).performTextInput("8080")
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag(yamlLineTag(port)).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag(yamlLineTag(port)).assertIsDisplayed()
        onNodeWithText("1 of 1").assertIsDisplayed()
    }

    /** Spec, "Loading and waiting": placeholders say what loads, and the overview takes their place. */
    @Test
    fun theOverviewLoadsBehindPlaceholdersThatSayWhatLoads() = uiTest(compactLight) {
        var state by mutableStateOf(DetailFixtures.loading())
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }

        onNodeWithTag(DETAIL_SKELETON_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Loading deployment/api")))
        state = DetailFixtures.deploymentOverview()
        waitForIdle()
        assertEquals(0, onAllNodesWithTag(DETAIL_SKELETON_TAG).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithTag(ACTIVITY_BAR_TAG).fetchSemanticsNodes().size, "a running watch shows no activity")
    }

    /** The bar stays for its minimum time over the answer, and must not say then what the placeholders said before. */
    @Test
    fun theFirstLoadOfTheOverviewAndOfATabIsAnnouncedOnce() {
        loadingIsSaidOnce("Loading deployment/api", DETAIL_SKELETON_TAG, DetailFixtures.loading(), DetailFixtures.deploymentOverview())
        loadingIsSaidOnce(
            "Loading the events of deployment/api",
            SKELETON_TAG,
            DetailFixtures.eventsLoading(),
            DetailFixtures.deploymentEvents(),
        )
        loadingIsSaidOnce("Loading the YAML of deployment/api", SKELETON_TAG, DetailFixtures.yamlLoading(), DetailFixtures.deploymentYaml())
    }

    private fun loadingIsSaidOnce(description: String, from: String, loading: DetailState, answer: DetailState) = uiTest(compactLight) {
        mainClock.autoAdvance = false
        var state by mutableStateOf(loading)
        setContent { ThemedInRealTime(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }
        assertLoadingIsSaidOnce(description, from) { state = answer }
    }

    /**
     * The failure stays on the screen while its Retry runs, without placeholders that could say so: the bar over it does, once,
     * whether the YAML comes or another failure. The retry after that is announced as the first one was.
     */
    @Test
    fun aRetryOfTheYamlIsAnnouncedOnce() = uiTest(compactLight) {
        mainClock.autoAdvance = false
        val ready = DetailFixtures.deploymentYaml()
        val failed = ready.copy(yaml = YamlTabState.Failed(KubeFailure.Timeout))
        var state by mutableStateOf(failed)
        setContent {
            ThemedInRealTime(compactLight) {
                DetailFixtures.Screen(state, ScreenshotSize.COMPACT) { intent ->
                    if (intent == DetailIntent.ReloadYaml) state = ready.copy(yaml = YamlTabState.Loading)
                }
            }
        }
        for (answer in listOf(failed.copy(yaml = YamlTabState.Failed(KubeFailure.SessionClosed)), ready)) {
            onNodeWithText("Retry").performClick()
            assertLoadingIsSaidOnce("Loading the YAML of deployment/api", ACTIVITY_BAR_TAG) { state = answer }
        }
    }

    @Test
    fun theBannerRetryKeepsItsFocusWhileTheRetryRuns() = uiTest(compactLight) {
        val intents = mutableListOf<DetailIntent>()
        val unreachable = DetailFixtures.unreachable()
        var state by mutableStateOf(unreachable)
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) { intents += it } } }

        onNodeWithText("Retry").performClick()
        val asked = intents.toList()
        assertEquals(1, asked.size)
        onNodeWithText("Retry").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithText("Retry").assertIsFocused()
        state = unreachable.copy(phase = DetailPhase.Loading)
        waitForIdle()

        // Enabled and in focus while it retries; a tap runs no second retry.
        onNodeWithText("Retry").assertIsEnabled().assertIsFocused().performClick()
        assertEquals(asked, intents)
        onNodeWithTag(BUTTON_PROGRESS_TAG, useUnmergedTree = true).assertExists()
    }

    @Test
    fun aFailedYamlRequestStaysWhileItsRetryRuns() = uiTest(compactLight) {
        val intents = mutableListOf<DetailIntent>()
        val failed = DetailFixtures.deploymentYaml().copy(yaml = YamlTabState.Failed(KubeFailure.Timeout))
        var state by mutableStateOf(failed)
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) { intents += it } } }

        onNodeWithText("Retry").performClick()
        assertEquals(listOf<DetailIntent>(DetailIntent.ReloadYaml), intents)
        onNodeWithText("Retry").performSemanticsAction(SemanticsActions.RequestFocus)
        state = failed.copy(yaml = YamlTabState.Loading)
        waitForIdle()

        // Enabled and focused while it retries; a tap runs no second retry.
        onNodeWithText("Retry").assertIsEnabled().assertIsFocused().performClick()
        assertEquals(listOf<DetailIntent>(DetailIntent.ReloadYaml), intents)
        onNodeWithTag(BUTTON_PROGRESS_TAG, useUnmergedTree = true).assertExists()
        state = DetailFixtures.deploymentYaml()
        waitForIdle()
        onNodeWithTag(YAML_LIST_TAG).assertIsDisplayed()
    }

    /**
     * A 5,000-line object scrolls through without work proportional to its length. Checks that hold on a
     * slow or busy machine (see [Budget]): the lazy list composes a screenful of lines, the jumps cost about what the
     * same jumps through 250 lines cost, and a ceiling far above both.
     */
    @Test
    fun fiveThousandLineYamlScrollsWithinBudget() = uiTest(expandedDark) {
        val small = YamlDocument.parse(YamlSamples.large(250))
        val document = YamlDocument.parse(YamlSamples.large(5_000))
        var shown by mutableStateOf(small)
        setContent { Themed(expandedDark) { YamlViewer(shown, onCopy = {}) } }
        waitForIdle()

        fun jumpThrough(lines: YamlDocument) {
            for (index in Budget.stops(lines.lineCount)) onNodeWithTag(YAML_LIST_TAG).performScrollToIndex(index)
        }
        fun measure(lines: YamlDocument): Budget.Cost {
            shown = lines
            waitForIdle()
            assertComposesOnScreenOnly("yaml-line:", lines.lineCount)
            onNodeWithTag(YAML_LIST_TAG).performScrollToIndex(0)
            return Budget.cost { jumpThrough(lines) }
        }
        val what = "jumps through ${document.lineCount} lines"
        Budget.assertScalesLikeReference(what, { measure(small) }, { measure(document) }, maxRatio = 1.5)
        onNodeWithTag(yamlLineTag(document.lineCount - 1)).assertIsDisplayed()
    }

    /** Names and commands are plain copies; YAML may hold a secret and takes the sensitive path (spec, "Security model"). */
    @Test
    fun theYamlIsCopiedAsSensitiveAndTheNameAsPlainText() = uiTest(compactLight) {
        val plain = mutableListOf<String>()
        val sensitive = mutableListOf<String>()
        val intents = mutableListOf<DetailIntent>()
        var state by mutableStateOf(DetailFixtures.deploymentYaml())
        setContent {
            Themed(compactLight) {
                DetailFixtures.Screen(state, ScreenshotSize.COMPACT, onCopy = plain::add, onCopySensitive = sensitive::add) {
                    intents +=
                        it
                }
            }
        }

        onNodeWithText("Copy").performClick()
        assertEquals(listOf(YamlSamples.deployment), sensitive)
        assertEquals(emptyList(), plain)
        assertEquals(listOf<DetailIntent>(DetailIntent.CopiedSensitive), intents)

        state = DetailFixtures.deploymentYaml { onIntent(DetailIntent.CopiedSensitive) }
        onNodeWithText("Copied. pock8s clears it from the clipboard after 60 seconds.").assertIsDisplayed()

        state = DetailFixtures.deploymentOverview()
        onNodeWithText("Copy name").performClick()
        assertEquals(listOf(DetailHarness.deployment.name), plain)
        assertEquals(1, sensitive.size)
    }

    /**
     * Regression: "Copied…" stayed on screen after the lock had cleared the clipboard. The notice goes as soon as the
     * copier says the copy left the clipboard, also when that happened while the screen was not composed (the lock
     * removes it): the copier's state, not an event, says so.
     */
    @Test
    fun theCopiedNoticeGoesWhenTheCopyLeavesTheClipboard() = uiTest(compactLight) {
        val held = MutableStateFlow(true)
        val copier = object : TextCopier {
            override fun copy(text: String, sensitive: Boolean): Boolean = true

            override val sensitiveCopyHeld: StateFlow<Boolean> = held
        }
        val intents = mutableListOf<DetailIntent>()
        var state by mutableStateOf(DetailFixtures.deploymentYaml { onIntent(DetailIntent.CopiedSensitive) })
        setContent {
            Themed(compactLight) {
                CompositionLocalProvider(LocalTextCopier provides copier) {
                    DetailFixtures.Screen(state, ScreenshotSize.COMPACT) {
                        intents +=
                            it
                    }
                }
            }
        }
        onNodeWithText("Copied. pock8s clears it from the clipboard after 60 seconds.").assertIsDisplayed()
        assertEquals(emptyList(), intents, "still on the clipboard")

        held.value = false
        waitForIdle()
        assertEquals(listOf<DetailIntent>(DetailIntent.CopyCleared), intents)

        // A plain copy's notice stays: names and commands are never cleared.
        intents.clear()
        state = DetailFixtures.deploymentYaml { onIntent(DetailIntent.Copied) }
        waitForIdle()
        assertEquals(emptyList(), intents)
    }

    /** Android can refuse a copy. The shell says so; the screen does not call the text copied. */
    @Test
    fun aCopyThatWasRefusedIsNotCalledCopied() = uiTest(compactLight) {
        val intents = mutableListOf<DetailIntent>()
        var state by mutableStateOf(DetailFixtures.deploymentYaml())
        val refused = { _: String -> false }
        setContent {
            Themed(compactLight) {
                DetailFixtures.Screen(state, ScreenshotSize.COMPACT, onCopy = refused, onCopySensitive = refused, onIntent = {
                    intents += it
                })
            }
        }
        onNodeWithText("Copy").performClick()
        state = DetailFixtures.deploymentOverview()
        onNodeWithText("Copy name").performClick()
        assertEquals(emptyList(), intents)
    }
}

/** One row of buttons with its padding, in dp. */
private const val ONE_ROW = 64f

/** A line of a long YAML far below the first screen of a phone. */
private const val LINE_SCROLLED_TO = 120

/** A small phone's window height, in dp. */
private const val SMALL_PHONE_HEIGHT = 640
