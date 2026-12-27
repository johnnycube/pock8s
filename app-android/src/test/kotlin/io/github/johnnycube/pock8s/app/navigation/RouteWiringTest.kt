package io.github.johnnycube.pock8s.app.navigation

import android.Manifest
import android.app.Application
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.RouteStore
import io.github.johnnycube.pock8s.app.ShellHost
import io.github.johnnycube.pock8s.app.navigation.RouteViewModelsTest.Probe
import io.github.johnnycube.pock8s.app.ownsViewModels
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.feature.shell.ShellIntent
import io.github.johnnycube.pock8s.feature.shell.ShellState
import io.github.johnnycube.pock8s.feature.shell.ShellTags
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.layout.AdaptiveLayout
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The app's real route wiring: the shell host the app composes, with its real list of routes that own ViewModels and
 * its real `KeepRoutes`, and the way the saved state of a dead process reaches a route again through
 * `rememberRouteViewModels`. Before, no test composed this wiring, so deleting `KeepRoutes` or flipping an entry of
 * `ownsViewModels` passed every test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class RouteWiringTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val lab = ClusterId("lab")
    private val first = Route.Detail(lab, ObjectRef(GroupKind.POD, "shop", "api-1"))
    private val second = Route.Detail(lab, ObjectRef(GroupKind.POD, "shop", "api-2"))

    private var stack by mutableStateOf(DrillStack(Route.Home))
    private val probes = HashMap<Route, Probe>()
    private var routes: RouteViewModels? = null
    private var sheet by mutableStateOf(false)
    private val intents = ArrayList<ShellIntent>()

    /** What the screen on top does with Back; null for a screen without a rule of its own. */
    private var ownBack by mutableStateOf<(() -> Unit)?>(null)

    /** The shell host the app composes, with a probe ViewModel in every route that is on screen. */
    @Composable
    private fun Host() {
        val holder = rememberRouteViewModels()
        SideEffect { routes = holder }
        Pock8sTheme {
            AdaptiveLayout {
                ShellHost(
                    state = ShellState(ready = true, stack = stack),
                    onIntent = { intents += it },
                    routes = holder,
                    palette = {},
                    routeContent = { route ->
                        val probe = viewModel(key = "probe:$route") { Probe(createSavedStateHandle()) }
                        SideEffect { probes[route] = probe }
                        ownBack?.takeIf { route == stack.top }?.let { BackHandler(onBack = it) }
                        if (sheet && route == stack.top) {
                            Overlay("Delete", OverlayPlacement.BOTTOM_SHEET, onDismiss = { sheet = false }) { Text("Sure?") }
                        }
                    },
                )
            }
        }
    }

    private fun show(top: DrillStack): Probe {
        stack = top
        compose.waitForIdle()
        return probes.getValue(top.top)
    }

    @Test
    fun `the real host clears the ViewModels of a route that left the stack and keeps the others`() {
        compose.setContent { Host() }
        val one = show(DrillStack(Route.Home, listOf(first)))
        one.handle["value"] = 7
        show(DrillStack(Route.Home, listOf(first, second)))
        assertFalse(one.cleared, "a route under another keeps its ViewModels")
        assertSame(one, show(DrillStack(Route.Home, listOf(first))))
        assertEquals(7, one.handle.get<Int>("value"))

        show(DrillStack(Route.Home))
        assertTrue(one.cleared, "KeepRoutes clears the route that left")
        assertTrue(probes.getValue(second).cleared)
        val again = show(DrillStack(Route.Home, listOf(first)))
        assertNotSame(one, again)
        assertNull(again.handle.get<Int>("value"))
    }

    /** Back closes the open sheet and leaves its screen where it is; the next Back is the screen's. */
    @Test
    fun `back closes an open sheet before its screen`() {
        var left = 0
        compose.setContent {
            BackHandler { left++ }
            Host()
        }
        show(DrillStack(Route.Home, listOf(first)))
        sheet = true
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertFalse(sheet)
        assertEquals(0, left)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(1, left)
    }

    private fun pressEscape() {
        compose.onNodeWithTag(ShellTags.ROOT).performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
    }

    /** Regression: Esc left a screen past its own Back, so Edit YAML dropped a changed draft without its question. */
    @Test
    fun `Escape goes to the screen's own Back before the shell's`() {
        var left = 0
        var asked = 0
        compose.setContent {
            BackHandler { left++ }
            Host()
        }
        ownBack = { asked++ }
        show(DrillStack(Route.Home, listOf(first)))
        pressEscape()
        assertEquals(1, asked, "the screen is asked")
        assertEquals(0, left, "the shell does not leave it")
        ownBack = null
        compose.waitForIdle()
        pressEscape()
        assertEquals(1, asked)
        assertEquals(1, left, "without a rule of the screen, Esc is the shell's Back")
        assertFalse(ShellIntent.Back in intents, "no way back beside the system's")
    }

    /** On Home Back closes the app. Esc never did. */
    @Test
    fun `Escape with nothing to go back to leaves the app open`() {
        compose.setContent { Host() }
        show(DrillStack(Route.Home))
        pressEscape()
        assertFalse(compose.activity.isFinishing)
    }

    @Test
    fun `a route owns a store of its own exactly when ownsViewModels says so`() {
        compose.setContent { Host() }
        val stacked = listOf(Route.Settings, Route.Licences, Route.Clusters, Route.Activity, Route.ImportCluster, first)
        val owning = stacked.filter { it.ownsViewModels }
        assertEquals(listOf<Route>(first), owning, "the one-of-a-kind screens share the activity's store")
        stacked.forEach { route ->
            show(DrillStack(Route.Home, listOf(route)))
            assertEquals(route.ownsViewModels, route.toString() in routes!!.keys, "$route")
        }
        // The one-of-a-kind screens keep their ViewModels in the activity's store, so they outlive the stack.
        show(DrillStack(Route.Home))
        assertFalse(probes.getValue(Route.Settings).cleared)
        assertTrue(probes.getValue(first).cleared)
    }

    @Test
    fun `a route store is the route's own only when the route owns ViewModels`() {
        var seen: ViewModelStoreOwner? = null
        var route: Route by mutableStateOf(first)
        val routes = RouteViewModels()
        compose.setContent { RouteStore(route, routes) { seen = LocalViewModelStoreOwner.current } }
        compose.waitForIdle()
        assertSame(routes.owner(first.toString()), seen)
        route = Route.Settings
        compose.waitForIdle()
        assertSame(compose.activity as ViewModelStoreOwner, seen)
    }

    @Test
    fun `after the process died a route still on the stack gets its saved state through the real holder and one that left gets none`() {
        val before = FakeProcess(null)
        var process by mutableStateOf(before)
        stack = DrillStack(Route.Home, listOf(first))
        compose.setContent { key(process) { WithProcess(process) { Host() } } }
        compose.waitForIdle()
        probes.getValue(first).handle["value"] = 7
        show(DrillStack(Route.Home, listOf(first, second))).handle["value"] = 8
        val saved = compose.runOnIdle { before.save() }

        // A new process: a fresh store and the registry restored from what the old one saved. `second` is not on the stack
        // any more when the app is back.
        probes.clear()
        stack = DrillStack(Route.Home, listOf(first))
        process = FakeProcess(saved)
        compose.waitForIdle()
        assertEquals(7, probes.getValue(first).handle.get<Int>("value"), "the route still on the stack gets its state back")

        show(DrillStack(Route.Home, listOf(first, second)))
        assertNull(probes.getValue(second).handle.get<Int>("value"), "a route that left before the death gets nothing")
    }

    @Test
    fun `Unlocked composes the shell host, and the host keeps the routes`() {
        val source = File("src/main/kotlin/io/github/johnnycube/pock8s/app/Pock8sApp.kt").readText()
        val unlocked = source.substringAfter("private fun Unlocked(").substringBefore("\n}\n")
        assertTrue("ShellHost(" in unlocked, "the app's unlocked content is composed through ShellHost")
        val host = source.substringAfter("internal fun ShellHost(").substringBefore("\n}\n")
        assertTrue("KeepRoutes(routes, " in host)
        assertTrue("RouteStore(route, routes)" in host)
    }

    @Composable
    private fun WithProcess(process: FakeProcess, content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalViewModelStoreOwner provides process,
            LocalSavedStateRegistryOwner provides process,
            content = content,
        )
    }

    /** What a new process gives the activity: an empty store, and a saved state registry restored from [restored]. */
    private class FakeProcess(restored: Bundle?) : ViewModelStoreOwner, SavedStateRegistryOwner {
        private val lifecycleRegistry = LifecycleRegistry(this)
        private val controller = SavedStateRegistryController.create(this)
        override val viewModelStore = ViewModelStore()
        override val lifecycle: Lifecycle get() = lifecycleRegistry
        override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry

        init {
            controller.performAttach()
            controller.performRestore(restored)
            lifecycleRegistry.currentState = Lifecycle.State.CREATED
        }

        fun save(): Bundle = Bundle().also(controller::performSave)
    }
}
