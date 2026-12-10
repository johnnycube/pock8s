package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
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
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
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
import io.github.johnnycube.pock8s.ui.activity.ACTIVITY_BAR_TAG
import io.github.johnnycube.pock8s.ui.activity.BUTTON_PROGRESS_TAG
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.text.EXPANDABLE_TEXT_TAG
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration

@OptIn(ExperimentalTestApi::class)
class DetailInteractionTest {
    private fun stateContains(text: String) = SemanticsMatcher("stateDescription contains '$text'") {
        it.config.getOrNull(SemanticsProperties.StateDescription)?.contains(text) == true
    }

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

    /** Product rule: forbidden actions stay visible and disabled, and say why; an allowed one starts its action. */
    @Test
    fun writeActionsAreVisibleDisabledAndSayWhy() = uiTest(compactLight) {
        val intents = mutableListOf<DetailIntent>()
        setContent {
            Themed(compactLight) { DetailFixtures.Screen(DetailFixtures.deploymentOverview(), ScreenshotSize.COMPACT) { intents += it } }
        }
        val writes = hasAnyAncestor(hasTestTag(WRITE_ACTIONS_TAG))

        val delete = onNode(hasText("Delete") and writes)
        delete.assertIsDisplayed().assertIsNotEnabled()
        delete.assert(stateContains("needs delete on deployments.apps in namespace shop"))
        onNode(hasText("Edit YAML") and writes).assertIsEnabled().performClick()
        assertEquals(DetailIntent.Edit, intents.last())
        onNode(hasText("Restart") and writes).assertIsEnabled().performClick()
        assertEquals(DetailIntent.Act(StandardAction.RESTART), intents.last())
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

    /** Backlog M5-3: Shell on the pod and on a container card send their intents; the terminal does the rest. */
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

    @Test
    fun aDeniedShellIsVisibleDisabledAndSaysWhy() = uiTest(compactLight) {
        var state by mutableStateOf(DetailFixtures.shellDenied())
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }

        onNodeWithTag(SHELL_ACTION_TAG).assertIsDisplayed().assertIsNotEnabled()
        onNodeWithTag(SHELL_ACTION_TAG).assert(stateContains("pods/exec"))
        state = DetailFixtures.shellDenied(DetailTab.CONTAINERS)
        waitForIdle()
        onNodeWithTag(containerShellTag("api")).assertIsNotEnabled().assert(stateContains("pods/exec"))
    }

    @Test
    fun deniedLogsAreVisibleDisabledAndSayWhy() = uiTest(compactLight) {
        var state by mutableStateOf(DetailFixtures.logsDenied())
        setContent { Themed(compactLight) { DetailFixtures.Screen(state, ScreenshotSize.COMPACT) } }

        onNodeWithTag(LOGS_ACTION_TAG).assertIsDisplayed().assertIsNotEnabled()
            .assert(stateContains("needs get on pods/log in namespace shop"))
        state = DetailFixtures.logsDenied(DetailTab.CONTAINERS)
        waitForIdle()
        onNodeWithTag(containerTag("api")).assertIsNotEnabled()
    }

    /**
     * Acceptance M4-3 for the narrow role: every denied action names its permission and has its own command to copy;
     * Scale, which the role may do, is enabled.
     */
    @Test
    fun theNarrowRolesDeniedActionsEachNameTheirPermissionAndCopyTheirCommand() = uiTest(compactLight) {
        val copied = mutableListOf<String>()
        setContent {
            Themed(compactLight) {
                DetailFixtures.Screen(DetailFixtures.deploymentAs(AccessRoles.narrow), ScreenshotSize.COMPACT, onCopy = { copied += it })
            }
        }

        onNodeWithTag(LOGS_ACTION_TAG).assertIsNotEnabled().assert(stateContains("needs get on pods/log in namespace shop"))
        val writes = hasAnyAncestor(hasTestTag(WRITE_ACTIONS_TAG))
        onNode(hasText("Scale") and writes).assertIsEnabled().assert(!stateContains("needs"))
        onNode(hasText("Restart") and writes).assert(stateContains("needs patch on deployments.apps in namespace shop"))
        onNode(hasText("Delete") and writes).assert(stateContains("needs delete on deployments.apps in namespace shop"))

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
        // permission the button is short; screen readers hear whom the check is for.
        onAllNodes(hasContentDescription("Copy check for admin")).assertCountEquals(4)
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
     * M3-7: a 5,000-line object scrolls through without work proportional to its length. Three checks that do not
     * depend on the machine's speed (see [Budget]): the lazy list composes a screenful of lines, the jumps cost about
     * what the same jumps through 250 lines cost, and a ceiling far above both.
     */
    @Test
    fun fiveThousandLineYamlScrollsWithinBudget() = uiTest(expandedDark) {
        val small = YamlDocument.parse(YamlSamples.large(250))
        val document = YamlDocument.parse(YamlSamples.large(5_000))
        var shown by mutableStateOf(small)
        setContent { Themed(expandedDark) { YamlViewer(shown, onCopy = {}) } }
        waitForIdle()

        fun jumpThrough(lines: YamlDocument) {
            for (index in 0 until lines.lineCount step lines.lineCount / 20) onNodeWithTag(YAML_LIST_TAG).performScrollToIndex(index)
            onNodeWithTag(YAML_LIST_TAG).performScrollToIndex(lines.lineCount - 1)
        }
        fun measure(lines: YamlDocument, runs: Int = 2): Duration {
            shown = lines
            waitForIdle()
            assertComposesOnScreenOnly("yaml-line:", lines.lineCount)
            return Budget.bestOf(runs = runs, between = { onNodeWithTag(YAML_LIST_TAG).performScrollToIndex(0) }) { jumpThrough(lines) }
        }
        // one unmeasured pass on the small input, so the JIT's warm-up does not make the reference look slow
        measure(small, runs = 1)
        val reference = measure(small)
        val elapsed = measure(document)

        onNodeWithTag(yamlLineTag(document.lineCount - 1)).assertIsDisplayed()
        Budget.assertScalesLikeReference("jumps through ${document.lineCount} lines", reference, elapsed, maxRatio = 3.0)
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
                DetailFixtures.Screen(state, ScreenshotSize.COMPACT, onCopy = { plain += it }, onCopySensitive = { sensitive += it }) { intents += it }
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
}

