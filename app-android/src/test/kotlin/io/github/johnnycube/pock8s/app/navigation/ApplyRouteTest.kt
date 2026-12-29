package io.github.johnnycube.pock8s.app.navigation

import android.Manifest
import android.app.Application
import android.os.Build
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.ApplyBranch
import io.github.johnnycube.pock8s.app.ShellHost
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.AnswerManager
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WriteAnswer
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.testing.EditRig
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveNamespaces
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveSessionRenewals
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveVaultState
import io.github.johnnycube.pock8s.domain.usecase.manifest.ApplyManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.LeaveFieldsToOwners
import io.github.johnnycube.pock8s.domain.usecase.manifest.PreviewManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.RemoveServerFields
import io.github.johnnycube.pock8s.domain.usecase.reveal.RequestSealedReveal
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyArgs
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyIntent
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyStep
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyUseCases
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyViewModel
import io.github.johnnycube.pock8s.feature.detail.manifest.ObjectStatus
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDiagnostic
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditorFactory
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlMatch
import io.github.johnnycube.pock8s.feature.shell.ShellIntent
import io.github.johnnycube.pock8s.feature.shell.ShellState
import io.github.johnnycube.pock8s.feature.shell.ShellTags
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ContextTags
import io.github.johnnycube.pock8s.ui.layout.AdaptiveLayout
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.ZERO

/**
 * The apply screen on the app's own route scopes, through the app's own [ApplyBranch] as `Pock8sApp` hosts it: Back
 * from a review returns to the text and Back from the text asks first; a rotation keeps the text and the review on
 * screen; leaving drops the manifest and its statuses, so the screen opened again starts empty; after process death
 * nothing of the manifest, its review or its receipt comes back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class ApplyRouteTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val rig = EditRig()
    private val cluster = rig.lab.profile.id
    private val ref = ObjectRef(GroupKind.CONFIG_MAP, "shop", "settings")
    private val list = Route.ResourceList(cluster, GroupKind.CONFIG_MAP, NamespaceScope.Named("shop"))
    private val apply = Route.Apply(cluster, "shop")
    private val navigator = TestNavigator(DrillStack(Route.Home, listOf(list, apply)))
    private val editors = DraftEditor.Factory()
    private val session = rig.sessions.session(cluster)
    private val previewWrite = rig.authority.previewWrite(rig.clusters, rig.sessions, rig.log, rig.time, SequentialIds("dry"))
    private val plan = PlanWrite(rig.clusters, rig.authority.guard, FakeClusterSettingsStore())
    private val useCases = ApplyUseCases(
        rig.authority.readManifest(rig.sessions),
        RemoveServerFields(rig.sessions),
        rig.observeClusters,
        ObserveNamespaces(rig.sessions, rig.clusters, FakeNavigationStateStore()),
        ObserveVaultState(FakeCredentialVault()),
        ObserveSessionRenewals(rig.sessions),
        rig.authority.prepareManifest(rig.sessions),
        PreviewManifest(previewWrite, plan),
        rig.authority.forceManifest(previewWrite, plan),
        LeaveFieldsToOwners(rig.sessions),
        ApplyManifest(rig.authority.writeGate(rig.clusters, rig.sessions, rig.log, rig.time, SequentialIds("send")), rig.sessions),
        rig.requestWriteWindow,
        rig.authority.sealManifest(rig.sessions),
        RequestSealedReveal({ purpose -> rig.reauth(purpose) }, rig.authority.openSealedReveal),
        rig.authority.revealSealedValue(FakeSecurityLog(), rig.time),
    )
    private var shown: ApplyViewModel? = null

    init {
        val edits = rig.authority.edits
        session.manifests.reading = { text, namespace ->
            val lines = text.removeSuffix("\n").split('\n')
            val document = edits.manifestDocument(text, namespace, 0, 1..lines.size, "v1", ref, namespaceFromDefault = true)
            Outcome.Success(edits.manifestReading(text, namespace, listOf(document)))
        }
        session.manifests.prepared = { document -> ManifestPreparation.Ready(edits.manifest(document, "v1", ref, null, BODY, CONTENT)) }
        session.writes.result = {
            WriteResult.Accepted(answer = WriteAnswer(CONTENT, "1", managers = listOf(AnswerManager("pock8s", "Apply"))))
        }
    }

    /**
     * The app's ViewModel, with its computation on the calling thread: the waits below move the main looper's clock, which
     * does not wait for a background thread.
     */
    private fun applyViewModel(args: ApplyArgs, saved: SavedStateHandle): ApplyViewModel =
        useCases.viewModel(args, navigator, saved, editors, debounce = ZERO, computation = Dispatchers.Unconfined)

    @Composable
    private fun Host() {
        val routes = rememberRouteViewModels()
        val stack by navigator.stack.collectAsState()
        KeepRoutes(routes, stack.kept.mapTo(HashSet()) { it.toString() })
        val top = stack.top
        if (top is Route.Apply) {
            RouteScope(routes, top.toString()) {
                val vm = viewModel(key = "apply:$top") {
                    applyViewModel(ApplyArgs(top.cluster, top.namespace), createSavedStateHandle())
                }
                // The app's own branch, with its BackHandler, as Pock8sApp composes it.
                ApplyBranch(vm, overlay = false)
                SideEffect { shown = vm }
            }
        }
    }

    /** The apply screen in the shell the app composes, with the shell's rule for Back below it. */
    @Composable
    private fun InShell() {
        val stack by navigator.stack.collectAsState()
        BackHandler { navigator.back() }
        AdaptiveLayout {
            ShellHost(
                state = ShellState(ready = true, stack = stack),
                onIntent = { if (it == ShellIntent.Back) navigator.back() },
                routes = rememberRouteViewModels(),
                palette = {},
                routeContent = { route ->
                    if (route is Route.Apply) {
                        val vm = viewModel(key = "apply:$route") {
                            applyViewModel(ApplyArgs(route.cluster, route.namespace), createSavedStateHandle())
                        }
                        ApplyBranch(vm, overlay = false)
                        SideEffect { shown = vm }
                    }
                },
            )
        }
    }

    /**
     * Waits until [done] holds for the apply on screen, moving the main looper's clock, and names the state it got. The
     * screen has composed that state when this returns: Back goes to the handler the state enables.
     */
    private fun await(what: String, done: (ApplyViewModel) -> Boolean): ApplyViewModel {
        repeat(ROUNDS) {
            compose.waitForIdle()
            shown?.let { if (done(it)) return it }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(STEP_MILLIS))
        }
        throw AssertionError("expected $what, got ${shown?.state?.value}; sent ${session.writes.sent.size}")
    }

    private fun pasted(): ApplyViewModel {
        val vm = await("the start") { it.state.value.step == ApplyStep.Start }
        vm.onIntent(ApplyIntent.Paste(TEXT))
        return await("the object read") { it.state.value.canReview }
    }

    private fun reviewed(): Pair<ApplyViewModel, ApplyStep.Review> {
        val vm = pasted()
        vm.onIntent(ApplyIntent.Review)
        val done = await("the review") { it.state.value.step is ApplyStep.Review }
        return done to done.state.value.step as ApplyStep.Review
    }

    private fun back() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun `Back from a review returns to the text and Back from the text asks first`() {
        compose.setContent { Pock8sTheme { Host() } }
        val (vm, _) = reviewed()
        back()
        assertIs<ApplyStep.Objects>(vm.state.value.step)
        assertEquals(TEXT, vm.editor?.text)
        assertEquals(apply, navigator.stack.value.top)
        back()
        assertTrue(vm.state.value.confirmingLeave, "a manifest in the editor is asked about")
        assertEquals(apply, navigator.stack.value.top)
        assertTrue(session.writes.sent.isEmpty(), "nothing applied")
    }

    /** The screen takes Esc itself while it has the focus. From the dock the key reaches the shell only. */
    @Test
    fun `Escape with the focus on the dock asks before the manifest is dropped`() {
        compose.setContent { Pock8sTheme { InShell() } }
        val vm = pasted()
        compose.onNodeWithTag(ContextTags.COMMAND).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        compose.onNodeWithTag(ContextTags.COMMAND).assertIsFocused()
        compose.onNodeWithTag(ShellTags.ROOT).performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
        assertEquals(apply, navigator.stack.value.top)
        assertTrue(vm.state.value.confirmingLeave, "a manifest in the editor is asked about")
        assertEquals(TEXT, vm.editor?.text)
    }

    @Test
    fun `a rotation keeps the text and the review on screen`() {
        compose.setContent { Pock8sTheme { Host() } }
        val (vm, review) = reviewed()
        compose.activityRule.scenario.recreate()
        compose.activityRule.scenario.onActivity { it.setContent { Pock8sTheme { Host() } } }
        compose.waitForIdle()
        assertSame(vm, shown)
        assertSame(review, vm.state.value.step)
        assertEquals(TEXT, vm.editor?.text)
        vm.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        await("the applied object") { it.state.value.objects.single().status == ObjectStatus.Applied }
    }

    @Test
    fun `after an apply and Back the screen opened again starts empty`() {
        compose.setContent { Pock8sTheme { Host() } }
        val (first, review) = reviewed()
        first.onIntent(ApplyIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        await("the applied object") { it.state.value.objects.single().status == ObjectStatus.Applied }
        first.onIntent(ApplyIntent.Leave)
        assertTrue(first.state.value.confirmingLeave)
        first.onIntent(ApplyIntent.Discard)
        compose.waitForIdle()
        assertEquals(list, navigator.stack.value.top)
        assertFalse(first.viewModelScope.isActive, "the ViewModel went with its route")

        navigator.drill(apply)
        compose.waitForIdle()
        val again = await("the start") { it !== first }
        assertNotSame(first, again)
        assertEquals(ApplyStep.Start, again.state.value.step)
        assertNull(again.editor)
    }

    @Test
    fun `after process death no manifest, review or receipt comes back`() {
        val saved = SavedStateHandle()
        val vm = applyViewModel(ApplyArgs(cluster, "shop"), saved)
        vm.onIntent(ApplyIntent.Paste(TEXT))
        idle { vm.state.value.canReview }
        vm.onIntent(ApplyIntent.Review)
        idle { vm.state.value.step is ApplyStep.Review }

        // What the system keeps of the route: its saved state, every value it holds, and nothing else.
        val kept = saved.keys().associateWith { saved.get<Any?>(it) }
        kept.values.forEach { value -> assertFalse(value.toString().contains("settings") || value.toString().contains("fast"), "$value") }
        val restored = applyViewModel(ApplyArgs(cluster, "shop"), SavedStateHandle(kept))
        assertEquals(ApplyStep.NotStored, restored.state.value.step)
        assertNull(restored.editor)
        assertTrue(restored.state.value.objects.isEmpty())
        assertNull(restored.state.value.outcome)
    }

    private fun idle(done: () -> Boolean) {
        repeat(ROUNDS) {
            if (done()) return
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(STEP_MILLIS))
        }
        throw AssertionError("not reached")
    }

    /** The shell's navigator, as far as the apply screen uses it. */
    private class TestNavigator(start: DrillStack) : Navigator {
        private val mutable = MutableStateFlow(start)
        override val stack: StateFlow<DrillStack> = mutable

        override fun navigate(route: Route) = drill(route)

        override fun drill(route: Route) {
            mutable.value = mutable.value.push(route)
        }

        override fun back(): Boolean = mutable.value.canGoBack.also { mutable.value = mutable.value.back() }

        override fun setLabelFilter(list: Route.ResourceList, selector: LabelSelector?) {
            mutable.value = mutable.value.withLabelFilter(list, selector)
        }

        override fun reset(root: Route) {
            mutable.value = DrillStack(root)
        }
    }

    /** The whole text in one string, as the real editor holds it. */
    private class DraftEditor(initial: String, private val onChange: () -> Unit) : YamlEditor {
        override var text: String = initial
            private set
        override var diagnostics: List<YamlDiagnostic> = emptyList()

        override fun replaceText(text: String) {
            this.text = text
        }

        override fun removeLines(text: String, removed: List<IntRange>) {
            this.text = text
            onChange()
        }

        override val canUndo: Boolean get() = false
        override val canRedo: Boolean get() = false

        override fun undo() = Unit

        override fun redo() = Unit

        override fun search(query: String): List<YamlMatch> = emptyList()

        override fun reveal(match: YamlMatch) = Unit

        override val wholeEditable: Boolean get() = true
        override val editing: Boolean get() = false

        override fun edit(line: Int) = Unit

        @Composable
        override fun Content(modifier: Modifier, end: Dp) = Unit

        class Factory : YamlEditorFactory {
            override fun create(text: String, onChange: () -> Unit): YamlEditor = DraftEditor(text, onChange)
        }
    }

    private companion object {
        const val ROUNDS = 100
        const val STEP_MILLIS = 100L
        val TEXT = """
            |apiVersion: v1
            |kind: ConfigMap
            |metadata:
            |  name: settings
            |data:
            |  mode: fast
            |
        """.trimMargin()
        const val BODY = """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"settings","namespace":"shop"},""" +
            """"data":{"mode":"fast"}}"""
        val CONTENT = FieldNode.Fields(
            listOf(
                Field("apiVersion", FieldNode.Text("v1")),
                Field("kind", FieldNode.Text("ConfigMap")),
                Field(
                    "metadata",
                    FieldNode.Fields(listOf(Field("name", FieldNode.Text("settings")), Field("namespace", FieldNode.Text("shop")))),
                ),
                Field("data", FieldNode.Fields(listOf(Field("mode", FieldNode.Text("fast"))))),
            ),
        )
    }
}
