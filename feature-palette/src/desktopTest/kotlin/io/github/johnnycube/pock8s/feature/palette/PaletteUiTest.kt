package io.github.johnnycube.pock8s.feature.palette

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SearchScope
import io.github.johnnycube.pock8s.domain.model.SearchStatus
import io.github.johnnycube.pock8s.domain.palette.PaletteEdit
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.testing.BackTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The palette with its keyboard and its gestures: it opens focused, Enter runs the line, Tab and the right arrow
 * complete, a long press or the insert arrow fills the line, a tap runs, a token inserts grammar.
 */
class PaletteUiTest {
    private fun namespaceRow(viewModel: PaletteViewModel, name: String): PaletteRow =
        viewModel.state.value.rows.first { it is PaletteRow.Namespace && it.name == name }

    private fun DesktopComposeUiTest.fieldText(): String =
        onNodeWithTag(PaletteTags.INPUT).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private val copied = mutableListOf<String>()

    private fun palette(
        size: ScreenshotSize,
        harness: PaletteHarness = PaletteHarness(),
        block: DesktopComposeUiTest.(PaletteHarness, PaletteViewModel) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val viewModel = harness.viewModel(scope)
        try {
            ScreenshotMatrix.render(ScreenshotVariant(size, ScreenshotTheme.DARK), content = {
                val state by viewModel.state.collectAsState()
                PaletteScreen(state, viewModel::onIntent, onCopy = { copied += it })
            }) { block(harness, viewModel) }
        } finally {
            scope.cancel()
        }
    }

    /** A tablet's keyboard takes half of the window: the suggestions scroll to the last one above it, over the key hints. */
    @Test
    fun `the last suggestion and the key hints stand above the keyboard of a tablet`() {
        val rows = (1..40).map { PaletteRow.Choice("choice-$it", PaletteEdit("choice-$it", 0)) }
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.DARK), content = {
            PaletteScreen(PaletteState(rows = rows, kindsKnown = true), onIntent = {}, keyboard = WindowInsets(bottom = 412.dp))
        }) {
            val top = onRoot().getUnclippedBoundsInRoot().bottom - 412.dp
            onNodeWithTag(PaletteTags.LIST).performScrollToIndex(rows.lastIndex + 1)
            waitForIdle()
            val hints = onNodeWithText("complete").getUnclippedBoundsInRoot()
            val last = onNodeWithTag(PaletteTags.row(rows.last())).getUnclippedBoundsInRoot()
            assertTrue(hints.bottom <= top, "the hints end at ${hints.bottom}, the keyboard begins at $top")
            assertTrue(last.bottom <= hints.top, "the last suggestion ends at ${last.bottom}, the hints begin at ${hints.top}")
        }
    }

    @Test
    fun `typing deploy and Enter goes to deployments at every width`() = ScreenshotSize.entries.forEach { size ->
        palette(size) { harness, _ ->
            onNodeWithTag(PaletteTags.INPUT).assertIsFocused()
            onNodeWithTag(PaletteTags.INPUT).performTextInput("deploy")
            waitForIdle()
            onNodeWithTag(PaletteTags.INPUT).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertEquals(GroupKind.DEPLOYMENT, harness.navigation.state(harness.lab.id).value.kind, "$size")
        }
    }

    /**
     * While typing, the reason a selector is invalid shows quietly, so a screen reader does not read it on every
     * keystroke. Enter sends nothing and makes the reason a polite live region, so it is announced then, once.
     */
    @Test
    fun `a refused selector is announced on Enter and Enter runs nothing`() = palette(ScreenshotSize.COMPACT) { harness, _ ->
        val before = harness.navigator.stack.value
        val live = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        onNodeWithTag(PaletteTags.INPUT).performTextInput("po -l app=-web")
        waitForIdle()
        onNodeWithTag(PaletteTags.SELECTOR_PROBLEM, useUnmergedTree = true)
            .assert(!live)
            .assertTextContains("The value “-web” must start and end with a letter or digit", substring = true)
        onNodeWithTag(PaletteTags.INPUT).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        onNodeWithTag(PaletteTags.SELECTOR_PROBLEM, useUnmergedTree = true)
            .assert(live)
            .assertTextContains("The value “-web” must start and end with a letter or digit", substring = true)
        assertEquals(before, harness.navigator.stack.value)
        onNodeWithTag(PaletteTags.INPUT).performTextInput("b")
        waitForIdle()
        onNodeWithTag(PaletteTags.SELECTOR_PROBLEM, useUnmergedTree = true).assert(!live)
    }

    /**
     * Shells, port-forwards and the write actions are in the app, only not on the palette's line: it says where they start,
     * never that they come in a later release or that this one is read-only.
     */
    @Test
    fun `a shell, a port-forward and a write verb say where they start`() = palette(ScreenshotSize.COMPACT) { _, _ ->
        listOf(
            "sh" to "Start a shell from a pod's detail",
            "pf 8080" to "Start a port-forward from a pod or a service",
            "restart" to "Start them from a row's actions or the object's detail",
            // A write verb without its argument.
            "scale" to "Start them from a row's actions or the object's detail",
        ).forEach { (line, where) ->
            onNodeWithTag(PaletteTags.INPUT).performTextClearance()
            onNodeWithTag(PaletteTags.INPUT).performTextInput(line)
            waitForIdle()
            val verb = line.substringBefore(' ')
            onNodeWithText("$verb does not run from the palette", substring = true).assertExists(line)
            onNodeWithText(where, substring = true).assertExists(line)
            onAllNodesWithText("release", substring = true).assertCountEquals(0)
            onAllNodesWithText("later", substring = true).assertCountEquals(0)
        }
    }

    /** Reconcile, suspend and resume are the Flux pack's, on the detail alone; a CronJob also suspends from its row. */
    @Test
    fun `reconcile, suspend and resume say where Flux objects and CronJobs have them`() = palette(ScreenshotSize.COMPACT) { _, _ ->
        listOf(
            "reconcile" to listOf(
                "reconcile does not run from the palette",
                "Reconcile a Flux Kustomization, HelmRelease or GitRepository from its detail, under From the Flux pack.",
            ),
            "suspend" to listOf("suspend does not run from the palette", "Suspend and resume a CronJob from its row's actions"),
            "resume" to listOf(
                "resume does not run from the palette",
                "Resume rollout",
                "and a Flux Kustomization, HelmRelease or GitRepository from its detail, under From the Flux pack.",
            ),
        ).forEach { (line, texts) ->
            onNodeWithTag(PaletteTags.INPUT).performTextClearance()
            onNodeWithTag(PaletteTags.INPUT).performTextInput(line)
            waitForIdle()
            texts.forEach { onNodeWithText(it, substring = true).assertExists(line) }
            onAllNodesWithText("Start them from a row's actions", substring = true).assertCountEquals(0)
            // Neither "not yet" nor a promise for a later release.
            onAllNodesWithText("yet", substring = true).assertCountEquals(0)
            onAllNodesWithText("release", substring = true).assertCountEquals(0)
        }
    }

    /** Esc, Back and a tap beside the palette close it too; a screen reader and a switch need something to press. */
    @Test
    fun `the palette has a Close button at every width`() = ScreenshotSize.entries.forEach { size ->
        val sent = mutableListOf<PaletteIntent>()
        ScreenshotMatrix.render(
            ScreenshotVariant(size, ScreenshotTheme.DARK),
            content = { PaletteScreen(PaletteState(), onIntent = { sent += it }) },
        ) {
            onNodeWithContentDescription("Close")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
        }
        assertEquals(1, sent.count { it == PaletteIntent.Close }, "$size: $sent")
    }

    /** A screen reader goes through a line from left to right: field, Close, and nothing between them. */
    @Test
    fun `Close stands right after the field for a screen reader`() = palette(ScreenshotSize.COMPACT) { _, _ ->
        val field = onNodeWithTag(PaletteTags.INPUT).fetchSemanticsNode().boundsInRoot
        val close = onNodeWithContentDescription("Close").fetchSemanticsNode().boundsInRoot
        assertTrue(close.left >= field.right, "$close after $field")
        assertTrue(close.top < field.bottom && field.top < close.bottom, "$close on the line of $field")
        val between = onAllNodes(
            SemanticsMatcher("stands between them") { node ->
                val at = node.boundsInRoot
                at.left >= field.right && at.right <= close.left && at.top < field.bottom && at.bottom > field.top
            },
        )
        between.assertCountEquals(0)
    }

    @Test
    fun `Tab completes the highlighted kind`() = palette(ScreenshotSize.EXPANDED) { _, viewModel ->
        onNodeWithTag(PaletteTags.INPUT).performTextInput("dep")
        waitForIdle()
        onNodeWithTag(PaletteTags.INPUT).performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithTag(PaletteTags.INPUT).performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        assertEquals("deployments ", viewModel.state.value.input)
        assertEquals("deployments ", fieldText())
    }

    @Test
    fun `the right arrow takes the ghost text`() = palette(ScreenshotSize.EXPANDED) { _, viewModel ->
        onNodeWithTag(PaletteTags.INPUT).performTextInput("dep")
        waitForIdle()
        assertEquals("loyments", viewModel.state.value.ghost)
        onNodeWithTag(PaletteTags.INPUT).performKeyInput { pressKey(Key.DirectionRight) }
        waitForIdle()
        assertEquals("deployments ", viewModel.state.value.input)
    }

    @Test
    fun `a long press on a namespace fills the line and keeps the keyboard, a tap runs it`() =
        palette(ScreenshotSize.COMPACT) { harness, viewModel ->
            onNodeWithTag(PaletteTags.INPUT).performTextInput("deploy kub")
            waitForIdle()
            onNodeWithTag(PaletteTags.row(namespaceRow(viewModel, "kube-system"))).performTouchInput { longClick() }
            waitForIdle()

            assertEquals("deploy kube-system ", viewModel.state.value.input)
            assertEquals("deploy kube-system ", fieldText())
            assertEquals(null, harness.navigation.state(harness.lab.id).value.kind, "the long press did not also tap")
            onNodeWithTag(PaletteTags.INPUT).assertIsFocused()

            onNodeWithTag(PaletteTags.INPUT).performTextClearance()
            onNodeWithTag(PaletteTags.INPUT).performTextInput("deploy kub")
            waitForIdle()
            onNodeWithTag(PaletteTags.row(namespaceRow(viewModel, "kube-system"))).performClick()
            waitForIdle()
            assertEquals(NamespaceScope.Named("kube-system"), harness.navigation.state(harness.lab.id).value.namespace)
        }

    @Test
    fun `the insert arrow and the accessibility action do what the long press does`() = palette(ScreenshotSize.MEDIUM) { _, viewModel ->
        onNodeWithTag(PaletteTags.INPUT).performTextInput("deploy kub")
        waitForIdle()
        onNodeWithTag(PaletteTags.insert(namespaceRow(viewModel, "kube-public"))).performClick()
        waitForIdle()
        assertEquals("deploy kube-public ", viewModel.state.value.input)

        onNodeWithTag(PaletteTags.INPUT).performTextClearance()
        onNodeWithTag(PaletteTags.INPUT).performTextInput("deploy kub")
        waitForIdle()
        onNodeWithTag(PaletteTags.row(namespaceRow(viewModel, "kube-system")))
            .performCustomAccessibilityActionWithLabel("Insert into command")
        waitForIdle()
        assertEquals("deploy kube-system ", viewModel.state.value.input)
    }

    /** For the narrow role `logs` is disabled ahead of time, names the permission and offers the command. */
    @Test
    fun `denied logs cannot run and offer the kubectl command to copy at every width`() = ScreenshotSize.entries.forEach { size ->
        val pod = ObjectRef(GroupKind.POD, "default", "api-7d9f8-x2k4q")
        palette(size, PaletteHarness().apply { actAs(AccessRoles.narrow) }) { harness, viewModel ->
            val detail = Route.Detail(harness.lab.id, pod)
            harness.navigator.drill(detail)
            onNodeWithTag(PaletteTags.INPUT).performTextInput("logs")
            waitForIdle()
            val row = viewModel.state.value.rows.first()
            onNodeWithTag(PaletteTags.row(row)).assertIsNotEnabled()
            val command = "kubectl auth can-i get pods/api-7d9f8-x2k4q --subresource=log -n default --as=system:serviceaccount:shop:scaler"
            onNodeWithText("No permission for logs").assertExists()
            onNodeWithText("needs get on pods/log in namespace default").assertExists()
            onNodeWithText(command).assertExists()

            onNodeWithTag(PaletteTags.INPUT).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertEquals(detail, harness.navigator.stack.value.top, "$size: Enter opened nothing")

            copied.clear()
            onNodeWithTag(PaletteTags.COPY).performClick()
            assertEquals(listOf(command), copied, "$size")
        }
    }

    /** One rule for every copied command: a pod whose name is not a plain word gets the permission and no button. */
    @Test
    fun `denied logs of an object whose name is not plain show the permission without a command`() {
        val pod = ObjectRef(GroupKind.POD, "default", "x;id")
        palette(ScreenshotSize.COMPACT, PaletteHarness().apply { actAs(AccessRoles.narrow) }) { harness, _ ->
            harness.navigator.drill(Route.Detail(harness.lab.id, pod))
            onNodeWithTag(PaletteTags.INPUT).performTextInput("logs")
            waitForIdle()
            onNodeWithText("No permission for logs").assertExists()
            onNodeWithText("needs get on pods/log in namespace default").assertExists()
            onNodeWithTag(PaletteTags.COPY).assertDoesNotExist()
            assertEquals(0, onAllNodes(hasText("kubectl", substring = true)).fetchSemanticsNodes().size)
        }
    }

    @Test
    fun `the viewer's logs run and a kind it may not list is labelled restricted`() {
        val pod = ObjectRef(GroupKind.POD, "default", "api-7d9f8-x2k4q")
        palette(ScreenshotSize.COMPACT, PaletteHarness().apply { actAs(AccessRoles.namespaceViewer) }) { harness, viewModel ->
            harness.navigator.drill(Route.Detail(harness.lab.id, pod))
            onNodeWithTag(PaletteTags.INPUT).performTextInput("logs")
            waitForIdle()
            onNodeWithTag(PaletteTags.COPY).assertDoesNotExist()
            onNodeWithTag(PaletteTags.INPUT).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertEquals(Route.Logs(harness.lab.id, LogTarget.Pod(pod)), harness.navigator.stack.value.top)

            onNodeWithTag(PaletteTags.INPUT).performTextClearance()
            onNodeWithTag(PaletteTags.INPUT).performTextInput("sec")
            waitForIdle()
            val secrets = viewModel.state.value.rows.first { it is PaletteRow.Kind && it.plural == "secrets" }
            onNodeWithTag(PaletteTags.row(secrets)).assertIsEnabled()
            onNodeWithTag(PaletteTags.row(secrets), useUnmergedTree = true)
                .assert(hasAnyDescendant(hasText("restricted")))
        }
    }

    @Test
    fun `a token inserts grammar on touch screens`() = palette(ScreenshotSize.COMPACT) { _, viewModel ->
        onNodeWithTag(PaletteTags.INPUT).performTextInput("po")
        waitForIdle()
        onNodeWithTag(PaletteTags.token("-A")).performClick()
        waitForIdle()
        assertEquals("po -A", viewModel.state.value.input)
    }

    /** The scope chip searches every cluster; a cluster that needs a login opens it on a tap, never before. */
    @Test
    fun `the scope chip searches all clusters and sign in is a tap away at every width`() = ScreenshotSize.entries.forEach { size ->
        val harness = PaletteHarness().apply {
            sessions.session(lab.id).names.objects += ObjectRef(GroupKind.POD, "default", "api-lab")
            sessions.failures[prod.id] = KubeFailure.LoginRequired(IdentityId("ops"))
        }
        palette(size, harness) { _, viewModel ->
            onNodeWithTag(PaletteTags.INPUT).performTextInput("api")
            onNodeWithTag(PaletteTags.scope(SearchScope.ALL_CLUSTERS)).performClick()
            waitForIdle()
            assertEquals(SearchScope.ALL_CLUSTERS, viewModel.state.value.scope)
            // The line settles before the search starts.
            waitUntil(timeoutMillis = 5_000) {
                viewModel.state.value.rows.any { it is PaletteRow.ClusterResult && it.status == SearchStatus.SIGN_IN }
            }
            waitForIdle()
            val prod = viewModel.state.value.rows.filterIsInstance<PaletteRow.ClusterResult>().single { it.cluster.id == harness.prod.id }
            assertEquals(Route.Home, harness.navigator.stack.value.top, "the search opened nothing by itself")

            onNodeWithTag(PaletteTags.resolve(prod)).performClick()
            waitForIdle()
            assertEquals(Route.ClusterLogin(harness.prod.id), harness.navigator.stack.value.top)
        }
    }

    /** Android gives a test tag to other apps as a resource id, and a cluster's id is not to be read anywhere. */
    @Test
    fun `no tag holds the id of a cluster`() {
        val badge = ClusterBadge(ClusterId("secret-id"), "PRD", "prod-eu-1", Environment.PRODUCTION, readOnly = false)
        val rows = listOf(
            PaletteRow.Cluster(badge, null, null, active = false, PaletteEdit("@prod-eu-1 ", 11), ghost = null),
            PaletteRow.ClusterResult(badge, SearchStatus.SIGN_IN, found = 0, more = 0),
            PaletteRow.Object(ObjectRef(GroupKind.POD, "shop", "api"), null, null, badge),
        )
        assertEquals(rows.size, rows.map { it.key }.count { "secret-id" in it }, "the list still tells clusters apart by id")
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
            PaletteScreen(PaletteState(rows = rows), onIntent = {})
        }) {
            val tags = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag), useUnmergedTree = true)
                .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
            assertTrue(rows.all { PaletteTags.row(it) in tags } && "palette-resolve-PRD" in tags, "$tags")
            assertEquals(emptyList(), tags.filter { "secret-id" in it })
        }
    }

    /** Regression: "deploy shop" typed at a normal pace came out as "deoy ". The model answered a few letters late. */
    @Test
    fun `fast typing keeps every character while the model answers late`() {
        var state by mutableStateOf(PaletteState())
        val typed = mutableListOf<PaletteIntent.Type>()
        fun answer(type: PaletteIntent.Type) {
            state = state.copy(input = type.input, caret = type.caret, typed = maxOf(state.typed, type.edit))
        }
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
            PaletteScreen(state, onIntent = { if (it is PaletteIntent.Type) typed += it })
        }) {
            "deploy shop".forEachIndexed { index, letter ->
                onNodeWithTag(PaletteTags.INPUT).performTextInput(letter.toString())
                waitForIdle()
                typed.getOrNull(index - 2)?.let(::answer)
                waitForIdle()
            }
            assertEquals("deploy shop", fieldText())
            // A token goes into the line as it stands, not as the model last heard it.
            onNodeWithTag(PaletteTags.token("-A")).performClick()
            waitForIdle()
            assertEquals("deploy shop -A", fieldText())
            typed.toList().forEach {
                answer(it)
                waitForIdle()
            }
            assertEquals("deploy shop -A", fieldText())
            // What the model says by itself, a completion, still reaches the field.
            answer(PaletteIntent.Type("deployments "))
            waitForIdle()
            assertEquals("deployments ", fieldText())
        }
    }

    /** Back closes the palette, not the screen below it. */
    @Test
    fun `system back closes the palette`() {
        val back = BackTester()
        val sent = mutableListOf<PaletteIntent>()
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
            back.Provide { PaletteScreen(PaletteState(), onIntent = { sent += it }) }
        }) {
            assertTrue(back.press())
            assertEquals<List<PaletteIntent>>(listOf(PaletteIntent.Close), sent)
        }
    }
}
