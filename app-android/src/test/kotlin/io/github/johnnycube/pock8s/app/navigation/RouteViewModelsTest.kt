package io.github.johnnycube.pock8s.app.navigation

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A route's ViewModels live as long as the route is kept on the stack, through rotation and, by their saved state,
 * through the death of the process; a route that left the stack takes them with it, so one opened again starts afresh.
 * Regression, seen on an emulator: a discarded edit draft was back on the screen, because its ViewModel lived in the
 * activity's store.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA])
class RouteViewModelsTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var stack by mutableStateOf(listOf(ROOT, ROUTE))
    private val shown = HashMap<String, Probe>()
    private var holder: RouteViewModels? = null

    @Composable
    private fun Host() {
        val routes = rememberRouteViewModels()
        KeepRoutes(routes, stack.toSet())
        val top = stack.last()
        RouteScope(routes, top) {
            val probe = viewModel(key = "probe:$top") { Probe(createSavedStateHandle()) }
            SideEffect {
                shown[top] = probe
                holder = routes
            }
        }
    }

    private fun show(vararg routes: String): Probe {
        stack = routes.toList()
        compose.waitForIdle()
        return shown.getValue(routes.last())
    }

    @Test
    fun `a route that left the stack takes its ViewModels and their state with it`() {
        compose.setContent { Host() }
        val first = show(ROOT, ROUTE)
        first.handle[KEY] = 7

        val above = show(ROOT, ROUTE, OTHER)
        assertSame(first, show(ROOT, ROUTE), "a route under another keeps its ViewModels")
        assertFalse(first.cleared)
        assertTrue(above.cleared, "the route above left")

        show(ROOT)
        assertTrue(first.cleared, "popped")
        val again = show(ROOT, ROUTE)
        assertNotSame(first, again)
        assertNull(again.handle.get<Int>(KEY), "and its saved state went with it")
        assertEquals(setOf(ROOT, ROUTE), holder!!.keys)
    }

    @Test
    fun `rotation keeps the ViewModels of every route`() {
        compose.setContent { Host() }
        val first = show(ROOT, ROUTE)
        first.handle[KEY] = 7
        compose.activityRule.scenario.recreate()
        compose.activityRule.scenario.onActivity { it.setContent { Host() } }
        compose.waitForIdle()
        assertSame(first, shown.getValue(ROUTE))
        assertFalse(first.cleared)
        assertEquals(7, first.handle.get<Int>(KEY))
    }

    @Test
    fun `the saved state of a route kept comes back after the process died and of one that left does not`() {
        compose.setContent { Host() }
        show(ROOT, ROUTE).handle[KEY] = 7
        show(ROOT, ROUTE, OTHER).handle[KEY] = 8
        val saved = assertNotNull(compose.activity.savedStateRegistry.getSavedStateProvider(ROUTES_STATE_KEY)).saveState()

        val restored = RouteViewModels(saved)
        assertEquals(7, probe(restored.owner(ROUTE), ROUTE).handle.get<Int>(KEY))
        restored.keepOnly(setOf(ROOT, ROUTE))
        assertNull(probe(restored.owner(OTHER), OTHER).handle.get<Int>(KEY), "a route that left before gets nothing back")
    }

    @Test
    fun `a list's pane keeps the ViewModels of the object it shows only`() {
        val routes = RouteViewModels()
        val one = probe(routes.owner(ROUTE, child = "pane:one"), "one")
        val two = probe(routes.owner(ROUTE, child = "pane:two"), "two")
        routes.keepOnlyChild(ROUTE, "pane:two")
        assertTrue(one.cleared)
        assertFalse(two.cleared)
        routes.keepOnly(setOf(ROOT))
        assertTrue(two.cleared, "the pane goes with its list")
    }

    private var selected by mutableStateOf<String?>(null)
    private var closePane: (() -> Unit)? = null

    @Composable
    private fun ListHost() {
        val routes = rememberRouteViewModels()
        SideEffect { holder = routes }
        RouteScope(routes, ROUTE) {
            val pane = selected
            if (pane != null) {
                PaneScope(routes, ROUTE, "pane:$pane", onClose = { selected = null }) { close ->
                    val probe = viewModel(key = "probe:$pane") { Probe(createSavedStateHandle()) }
                    SideEffect {
                        shown[pane] = probe
                        closePane = close
                    }
                }
            }
        }
    }

    @Test
    fun `closing a list's pane clears its ViewModels, selecting another one clears the one before, rotation clears nothing`() {
        compose.setContent { ListHost() }
        selected = "one"
        compose.waitForIdle()
        val one = shown.getValue("one")
        selected = "two"
        compose.waitForIdle()
        val two = shown.getValue("two")
        assertTrue(one.cleared, "another object selected")
        assertFalse(two.cleared)

        compose.activityRule.scenario.recreate()
        compose.activityRule.scenario.onActivity { it.setContent { ListHost() } }
        compose.waitForIdle()
        assertFalse(two.cleared, "rotation keeps the pane's ViewModels")
        assertSame(two, shown.getValue("two"))

        compose.runOnIdle { closePane!!.invoke() }
        compose.waitForIdle()
        assertNull(selected)
        assertTrue(two.cleared, "the selection was cleared, so nobody shows the object any more")
        assertTrue(holder!!.keys.none { it.startsWith("$ROUTE\u0000") }, "and no pane is left in the list's store")
        selected = "two"
        compose.waitForIdle()
        assertNotSame(two, shown.getValue("two"), "selected again it starts afresh")
    }

    @Test
    fun `a pane closed and another object selected in the same frame keeps the new pane's ViewModels through rotation`() {
        compose.setContent { ListHost() }
        selected = "one"
        compose.waitForIdle()
        val one = shown.getValue("one")

        compose.runOnIdle {
            closePane!!.invoke()
            selected = "two"
        }
        compose.waitForIdle()
        val two = shown.getValue("two")
        assertTrue(one.cleared, "another object selected")
        assertFalse(two.cleared)

        compose.activityRule.scenario.recreate()
        compose.activityRule.scenario.onActivity { it.setContent { ListHost() } }
        compose.waitForIdle()
        assertFalse(two.cleared, "the pane was shown again after the close, so rotation keeps its ViewModels")
        assertSame(two, shown.getValue("two"))

        compose.runOnIdle { closePane!!.invoke() }
        compose.waitForIdle()
        assertTrue(two.cleared, "a close after that still clears them")
    }

    @Test
    fun `an object closed while another was selected and selected again later keeps its ViewModels through rotation`() {
        compose.setContent { ListHost() }
        selected = "one"
        compose.waitForIdle()
        compose.runOnIdle {
            closePane!!.invoke()
            selected = "two"
        }
        compose.waitForIdle()
        selected = "one"
        compose.waitForIdle()
        val again = shown.getValue("one")

        compose.activityRule.scenario.recreate()
        compose.activityRule.scenario.onActivity { it.setContent { ListHost() } }
        compose.waitForIdle()
        assertFalse(again.cleared, "the old close of the same object does not count for its new selection")
        assertSame(again, shown.getValue("one"))
    }

    /** The probe of [route] in [owner], under the key [Host] gives it: a saved state comes back under its ViewModel's key. */
    private fun probe(owner: ViewModelStoreOwner, route: String): Probe {
        val factory = viewModelFactory { initializer { Probe(createSavedStateHandle()) } }
        val extras = (owner as HasDefaultViewModelProviderFactory).defaultViewModelCreationExtras
        return ViewModelProvider.create(owner.viewModelStore, factory, extras)["probe:$route", Probe::class]
    }

    class Probe(val handle: SavedStateHandle) : ViewModel() {
        var cleared = false
            private set

        override fun onCleared() {
            cleared = true
        }
    }

    private companion object {
        const val ROOT = "home"
        const val ROUTE = "list"
        const val OTHER = "detail"
        const val KEY = "value"
    }
}
