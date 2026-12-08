package io.github.johnnycube.pock8s.feature.shell

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.navigation.ClusterRoute
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * The one [Navigator] of the app, on the navigation module's own [DrillStack] (architecture review, finding 10, option
 * c): the stack is plain data, so it is saved as JSON in the [SavedStateHandle] on every change and survives rotation,
 * resizing and process death without a navigation library deciding what a back stack is.
 *
 * A saved stack that no longer parses (an app update renamed a route) starts over at Home instead of crashing.
 */
class ShellNavigator(private val savedState: SavedStateHandle) : Navigator {
    private val mutableStack = MutableStateFlow(restore() ?: DrillStack(Route.Home))
    override val stack: StateFlow<DrillStack> = mutableStack.asStateFlow()

    override fun navigate(route: Route) {
        val current = mutableStack.value
        if (current.root == route && !current.canPop) return
        set(DrillStack(route))
    }

    override fun drill(route: Route) {
        if (mutableStack.value.top == route) return
        set(mutableStack.value.push(route))
    }

    override fun replaceTop(route: Route) {
        if (mutableStack.value.top == route) return
        set(mutableStack.value.replaceTop(route))
    }

    override fun back(): Boolean {
        val current = mutableStack.value
        if (!current.canGoBack) return false
        set(current.back())
        return true
    }

    override fun setLabelFilter(list: Route.ResourceList, selector: LabelSelector?) =
        set(mutableStack.value.withLabelFilter(list, selector))

    override fun reset(root: Route) = set(DrillStack(root))

    /** Shows [above] one level over [root], whatever was shown before, so Back leads to [root]. */
    fun show(root: Route, above: Route) = set(DrillStack(root, listOf(above)))

    /** Pops until [level] is on top, 0 being the root. For breadcrumb segments. */
    fun popTo(level: Int) {
        var current = mutableStack.value
        while (current.size > level + 1 && current.canPop) current = current.pop()
        set(current)
    }

    /** Drops every route of a removed cluster, so no screen shows objects under a chip that no longer exists. */
    fun forget(cluster: ClusterId) {
        val current = mutableStack.value
        if (current.routes.none { it is ClusterRoute && it.cluster == cluster }) return
        set(DrillStack(Route.Home))
    }

    private fun set(stack: DrillStack) {
        mutableStack.value = stack
        savedState[KEY] = json.encodeToString(DrillStack.serializer(), stack)
    }

    private fun restore(): DrillStack? {
        val saved = savedState.get<String>(KEY) ?: return null
        return try {
            json.decodeFromString(DrillStack.serializer(), saved)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private companion object {
        const val KEY = "shell.stack"
        val json = Json { ignoreUnknownKeys = true }
    }
}
