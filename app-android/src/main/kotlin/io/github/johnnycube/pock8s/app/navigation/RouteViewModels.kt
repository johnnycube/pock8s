package io.github.johnnycube.pock8s.app.navigation

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SAVED_STATE_REGISTRY_OWNER_KEY
import androidx.lifecycle.SavedStateViewModelFactory
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.enableSavedStateHandles
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner

/**
 * The ViewModels of the routes on the drill stack: one store and one saved state per route, as a back stack entry of
 * Jetpack Navigation has. The activity's store would keep a route's ViewModels after the route left the stack, and the
 * same route opened again got them back: a discarded edit draft came back with its undo history, a list kept watching
 * a namespace nobody showed (M4-1 A5).
 *
 * The holder lives in the activity's store, so rotation, resizing and split screen keep every route's ViewModels; only
 * [keepOnly] clears them, when their route is no longer kept (`DrillStack.kept`). What a route's ViewModels put into
 * their `SavedStateHandle` is saved with the activity's state, per route, and given back to the same route after the
 * process died; a route that left the stack before then gets nothing back.
 *
 * [restored] holds the routes' saved states of before the process died, which no screen has asked for yet. Only a fresh
 * holder gets them, in its constructor: one that outlived a rotation has its own.
 */
class RouteViewModels(private var restored: Bundle? = null) : ViewModel() {
    private val owners = LinkedHashMap<String, RouteOwner>()

    /** The owner of the route with [key]; for a pane inside a route, [child] names the pane. */
    fun owner(key: String, child: String? = null): ViewModelStoreOwner {
        val id = if (child == null) key else key + CHILD + child
        return owners.getOrPut(id) { RouteOwner(restored?.take(id)) }
    }

    /** Clears every route, and the panes inside it, whose key is not in [keys]. */
    fun keepOnly(keys: Set<String>) {
        owners.keys.filter { it.substringBefore(CHILD) !in keys }.forEach { owners.remove(it)?.clear() }
        restored?.let { state -> state.keySet().filter { it.substringBefore(CHILD) !in keys }.forEach(state::remove) }
    }

    /** Clears the panes inside the route with [key] other than [child]: a list's own pane shows one object at a time. */
    fun keepOnlyChild(key: String, child: String) {
        val prefix = key + CHILD
        owners.keys.filter { it.startsWith(prefix) && it != prefix + child }.forEach { owners.remove(it)?.clear() }
    }

    /** Clears every pane inside the route with [key]: its list's selection was cleared, nothing shows an object. */
    fun clearPanes(key: String) {
        val prefix = key + CHILD
        owners.keys.filter { it.startsWith(prefix) }.forEach { owners.remove(it)?.clear() }
    }

    /** The routes' saved states, for the activity's. */
    fun save(): Bundle = Bundle().apply {
        restored?.let(::putAll)
        owners.forEach { (key, owner) -> putBundle(key, owner.save()) }
    }

    internal val keys: Set<String> get() = owners.keys

    override fun onCleared() {
        owners.values.forEach(RouteOwner::clear)
        owners.clear()
    }

    private fun Bundle.take(key: String): Bundle? = getBundle(key)?.also { remove(key) }

    private companion object {
        const val CHILD = "\u0000"
    }
}

/**
 * One route's [ViewModelStore] and [SavedStateRegistry]. Its lifecycle is its own and only goes as far as created: it
 * exists for the registry, which may not be restored once its owner started; the screen follows the activity's.
 */
private class RouteOwner(restored: Bundle?) : ViewModelStoreOwner, SavedStateRegistryOwner, HasDefaultViewModelProviderFactory {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val controller = SavedStateRegistryController.create(this)

    override val viewModelStore: ViewModelStore = ViewModelStore()
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory = SavedStateViewModelFactory()
    override val defaultViewModelCreationExtras: CreationExtras
        get() = MutableCreationExtras().apply {
            set(SAVED_STATE_REGISTRY_OWNER_KEY, this@RouteOwner)
            set(VIEW_MODEL_STORE_OWNER_KEY, this@RouteOwner)
        }

    init {
        controller.performAttach()
        controller.performRestore(restored)
        enableSavedStateHandles()
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    fun save(): Bundle = Bundle().also(controller::performSave)

    fun clear() {
        viewModelStore.clear()
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
    }
}

/**
 * The app's [RouteViewModels], with their saved states in the activity's. Called outside the app lock, so a state saved
 * while the app is locked still holds every route's.
 */
@Composable
fun rememberRouteViewModels(): RouteViewModels {
    val registry = LocalSavedStateRegistryOwner.current.savedStateRegistry
    // Runs only for a fresh holder, after the process died or on a first start; the activity restored its registry in
    // onCreate, before its content.
    val routes = viewModel { RouteViewModels(registry.consumeRestoredStateForKey(ROUTES_STATE_KEY)) }
    DisposableEffect(routes, registry) {
        registry.registerSavedStateProvider(ROUTES_STATE_KEY, routes::save)
        onDispose { registry.unregisterSavedStateProvider(ROUTES_STATE_KEY) }
    }
    return routes
}

/** Keeps the routes with [keys] and clears the rest, after the frame that stopped showing them. */
@Composable
fun KeepRoutes(routes: RouteViewModels, keys: Set<String>) {
    SideEffect { routes.keepOnly(keys) }
}

/**
 * [content] in the pane of the list with key [list] that shows the object [pane]: the pane's ViewModels are the list's
 * and live inside its store, one object at a time. Selecting another object clears the one before, and closing the pane
 * through the `close` given to [content] (which calls [onClose], the list's selection cleared) clears them when the pane
 * left the composition. Rotation and resizing also leave it, and keep the ViewModels.
 *
 * A close counts only for the object it closed, and only until another object shows: another object selected before
 * the pane left (a close and a new selection in one frame) keeps its ViewModels through a later rotation, and so does
 * the closed object when it is selected again after that. The selection of the same object again in the frame of its
 * close cannot be told from a list that has not cleared its selection yet, so that one still counts as closed.
 */
@Composable
fun PaneScope(routes: RouteViewModels, list: String, pane: String, onClose: () -> Unit, content: @Composable (close: () -> Unit) -> Unit) {
    val panes = remember { PaneClose() }
    SideEffect {
        routes.keepOnlyChild(list, pane)
        panes.shown = pane
        if (panes.closed != pane) panes.closed = null
    }
    DisposableEffect(routes, list) {
        panes.closed = null
        onDispose { if (panes.closed != null && panes.closed == panes.shown) routes.clearPanes(list) }
    }
    RouteScope(routes, list, child = pane) {
        content {
            panes.closed = pane
            onClose()
        }
    }
}

/** The object a [PaneScope] last showed and the one its `close` closed, read when the pane leaves the composition. */
private class PaneClose {
    var shown: String? = null
    var closed: String? = null
}

/** [content] with the ViewModels of the route with [key]: `viewModel()` inside it creates and finds them there. */
@Composable
fun RouteScope(routes: RouteViewModels, key: String, child: String? = null, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalViewModelStoreOwner provides routes.owner(key, child), content = content)
}

internal const val ROUTES_STATE_KEY: String = "io.github.johnnycube.pock8s.routes"
