package io.github.johnnycube.pock8s.app.navigation

import android.Manifest
import android.app.Application
import android.os.Build
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.WriteAnswer
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.testing.EditRig
import io.github.johnnycube.pock8s.feature.detail.edit.EditArgs
import io.github.johnnycube.pock8s.feature.detail.edit.EditIntent
import io.github.johnnycube.pock8s.feature.detail.edit.EditStep
import io.github.johnnycube.pock8s.feature.detail.edit.EditUseCases
import io.github.johnnycube.pock8s.feature.detail.edit.EditViewModel
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDiagnostic
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditor
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditorFactory
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlMatch
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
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
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Regression, seen on an emulator, on the app's own route scopes: a discarded draft came back when the same object was
 * edited again, with its undo history, because the edit's ViewModel outlived its route. Now Edit YAML opened again
 * starts from the object, after a discard and after a saved edit; a rotation still keeps the draft.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class EditRouteTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val rig = EditRig()
    private val ref = ObjectRef(GroupKind.CONFIG_MAP, "shop", "settings")
    private val cluster = rig.lab.profile.id
    private val detail = Route.Detail(cluster, ref)
    private val edit = Route.Edit(cluster, ref)
    private val navigator = TestNavigator(DrillStack(Route.Home, listOf(detail, edit)))
    private val editors = DraftEditor.Factory()
    private val useCases = EditUseCases(
        rig.openEdit,
        rig.prepareEdit,
        rig.previewEdit,
        rig.applyEdit,
        rig.readEditConflict,
        rig.rebaseEdit,
        rig.requestWriteWindow,
        rig.observeClusters,
    )
    private var shown: EditViewModel? = null

    init {
        val edits = rig.edits(cluster)
        edits.objects[ref] = rig.authority.edits.base(ref, "v1", UID, "7", TEXT, content("alpha"))
        edits.prepared = { base, text ->
            if (text == base.text) {
                EditPreparation.Unchanged
            } else {
                EditPreparation.Ready(rig.authority.edits.prepared(base, BODY, content("beta")))
            }
        }
        rig.writes(cluster).result = { WriteResult.Accepted(answer = WriteAnswer(content("beta"), "8")) }
    }

    @Composable
    private fun Host() {
        val routes = rememberRouteViewModels()
        val stack by navigator.stack.collectAsState()
        KeepRoutes(routes, stack.kept.mapTo(HashSet()) { it.toString() })
        val top = stack.top
        if (top is Route.Edit) {
            RouteScope(routes, top.toString()) {
                val vm = viewModel(key = "edit:$top") {
                    // Computes on the calling thread: awaitStep moves the main looper's clock, which waits for no other thread.
                    useCases.viewModel(
                        EditArgs(top.cluster, top.ref),
                        navigator,
                        createSavedStateHandle(),
                        editors,
                        computation = Dispatchers.Unconfined,
                    )
                }
                SideEffect { shown = vm }
            }
        }
    }

    /** The edit on screen once its object is open. */
    private fun opened(): EditViewModel {
        compose.waitUntil(TIMEOUT) { shown?.let { it.editor != null && it.state.value.step is EditStep.Editing } == true }
        return shown!!
    }

    private val EditViewModel.draft: DraftEditor get() = editor as DraftEditor

    /** Waits for a step of type [T], and names the step it got when none came. */
    private inline fun <reified T : EditStep> EditViewModel.awaitStep(): T {
        repeat(ROUNDS) {
            if (state.value.step is T) return state.value.step as T
            // Main's timers run on the looper's clock, which a paused Robolectric looper moves only when told.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(STEP_MILLIS))
            compose.waitForIdle()
        }
        throw AssertionError("expected ${T::class.simpleName}, got ${state.value}; sent ${rig.writes(cluster).sent.size}")
    }

    private fun openAgain(): EditViewModel {
        navigator.drill(edit)
        compose.waitForIdle()
        return opened()
    }

    @Test
    fun `a discarded draft does not come back when the object is edited again`() {
        compose.setContent { Host() }
        val first = opened()
        first.draft.type(TEXT.replace("mode: alpha", "mode: beta"))
        first.onIntent(EditIntent.Leave)
        assertTrue(first.state.value.confirmingDiscard)
        first.onIntent(EditIntent.Discard)
        compose.waitForIdle()
        assertEquals(detail, navigator.stack.value.top)
        assertFalse(first.viewModelScope.isActive, "the ViewModel went with its route")

        val again = openAgain()
        assertNotSame(first, again)
        assertEquals(TEXT, again.draft.text, "the object as the server holds it")
        assertFalse(again.draft.canUndo, "no undo into the discarded draft")
        assertFalse(again.state.value.dirty)
    }

    @Test
    fun `after a saved edit and Back the object is edited afresh`() {
        compose.setContent { Host() }
        val first = opened()
        first.draft.type(TEXT.replace("mode: alpha", "mode: beta"))
        first.onIntent(EditIntent.Review)
        val review = first.awaitStep<EditStep.Review>()
        first.onIntent(EditIntent.Confirm(Confirmation.DiffAccepted(review.preview.receipt)))
        first.awaitStep<EditStep.Saved>()
        first.onIntent(EditIntent.Leave)
        compose.waitForIdle()
        assertEquals(detail, navigator.stack.value.top)
        assertFalse(first.viewModelScope.isActive)

        val again = openAgain()
        assertNotSame(first, again)
        assertIs<EditStep.Editing>(again.state.value.step)
        assertFalse(again.draft.canUndo)
        assertFalse(again.state.value.dirty)
    }

    @Test
    fun `a rotation keeps the draft`() {
        compose.setContent { Host() }
        val first = opened()
        val draft = TEXT.replace("mode: alpha", "mode: beta")
        first.draft.type(draft)
        compose.activityRule.scenario.recreate()
        compose.activityRule.scenario.onActivity { it.setContent { Host() } }
        compose.waitForIdle()
        assertSame(first, shown)
        assertTrue(first.viewModelScope.isActive)
        assertEquals(draft, first.draft.text)
        assertTrue(first.draft.canUndo)
        assertTrue(first.state.value.dirty)
    }

    /** The shell's navigator, as far as the edit uses it. */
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

    /** The whole text in one string; [type] is the user's edit, with an undo step, as the real editor's. */
    private class DraftEditor(initial: String, private val onChange: () -> Unit) : YamlEditor {
        override var text: String = initial
            private set
        override var diagnostics: List<YamlDiagnostic> = emptyList()
        private val history = ArrayList<String>()

        fun type(new: String) {
            history += text
            text = new
            onChange()
        }

        override fun replaceText(text: String) {
            history.clear()
            this.text = text
        }

        override fun removeLines(text: String, removed: List<IntRange>) = type(text)

        override val canUndo: Boolean get() = history.isNotEmpty()
        override val canRedo: Boolean get() = false

        override fun undo() {
            text = history.removeLastOrNull() ?: return
            onChange()
        }

        override fun redo() = Unit

        override fun search(query: String): List<YamlMatch> = emptyList()

        override fun reveal(match: YamlMatch) = Unit

        override val wholeEditable: Boolean get() = true
        override val editing: Boolean get() = false

        override fun edit(line: Int) = Unit

        @Composable
        override fun Content(modifier: Modifier) = Unit

        class Factory : YamlEditorFactory {
            override fun create(text: String, onChange: () -> Unit): YamlEditor = DraftEditor(text, onChange)
        }
    }

    private companion object {
        const val UID = "u-1"
        const val TIMEOUT = 5_000L
        const val ROUNDS = 100
        const val STEP_MILLIS = 100L
        val TEXT = """
            |apiVersion: v1
            |kind: ConfigMap
            |metadata:
            |  name: settings
            |  namespace: shop
            |  resourceVersion: "7"
            |  uid: $UID
            |data:
            |  mode: alpha
            |
        """.trimMargin()
        const val BODY =
            """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"settings","namespace":"shop","resourceVersion":"7",""" +
                """"uid":"$UID"},"data":{"mode":"beta"}}"""

        fun content(mode: String): FieldNode.Fields = FieldNode.Fields(
            listOf(
                Field("apiVersion", FieldNode.Text("v1")),
                Field("kind", FieldNode.Text("ConfigMap")),
                Field(
                    "metadata",
                    FieldNode.Fields(
                        listOf(
                            Field("name", FieldNode.Text("settings")),
                            Field("namespace", FieldNode.Text("shop")),
                            Field("resourceVersion", FieldNode.Text("7")),
                            Field("uid", FieldNode.Text(UID)),
                        ),
                    ),
                ),
                Field("data", FieldNode.Fields(listOf(Field("mode", FieldNode.Text(mode))))),
            ),
        )
    }
}
