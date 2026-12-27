package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.ui.input.key.Key
import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShellKeysTest {
    private fun char(c: Char, key: Key = Key.Unknown, shift: Boolean = false) = KeyPress(key, c.code, shift = shift)

    @Test
    fun `colon and Ctrl or Cmd with K open the palette`() {
        assertEquals(ShellIntent.OpenPalette(), ShellKeys.intentFor(char(':', Key.Semicolon, shift = true)))
        assertEquals(ShellIntent.OpenPalette(), ShellKeys.intentFor(KeyPress(Key.K, ctrl = true)))
        assertEquals(ShellIntent.OpenPalette(), ShellKeys.intentFor(KeyPress(Key.K, meta = true)))
    }

    @Test
    fun `the typed character decides so a colon on another key of another layout still works`() {
        assertEquals(ShellIntent.OpenPalette(), ShellKeys.intentFor(char(':', Key.Period, shift = true)))
        assertNull(ShellKeys.intentFor(char(';', Key.Semicolon)))
    }

    @Test
    fun `slash opens the palette as a filter and Esc goes back and zero picks all namespaces`() {
        assertEquals(ShellIntent.OpenPalette(prefill = "/"), ShellKeys.intentFor(char('/', Key.Slash)))
        assertEquals(ShellIntent.Back, ShellKeys.intentFor(KeyPress(Key.Escape)))
        assertEquals(ShellIntent.SelectNamespace(NamespaceScope.All), ShellKeys.intentFor(char('0', Key.Zero)))
    }

    @Test
    fun `l opens the logs and a capital L or Ctrl with L does not`() {
        assertEquals(ShellIntent.OpenLogs, ShellKeys.intentFor(char('l', Key.L)))
        assertEquals(ShellIntent.OpenLogs, ShellKeys.intentFor(KeyPress(Key.L)))
        assertNull(ShellKeys.intentFor(char('L', Key.L, shift = true)))
        assertNull(ShellKeys.intentFor(KeyPress(Key.L, ctrl = true)))
    }

    @Test
    fun `Ctrl with a digit picks a cluster by position and other modified keys are left alone`() {
        assertEquals(ShellIntent.SelectClusterAt(0), ShellKeys.intentFor(KeyPress(Key.One, ctrl = true)))
        assertEquals(ShellIntent.SelectClusterAt(8), ShellKeys.intentFor(KeyPress(Key.Nine, meta = true)))
        assertNull(ShellKeys.intentFor(KeyPress(Key.C, ctrl = true)))
        assertNull(ShellKeys.intentFor(KeyPress(Key.Zero, alt = true, codePoint = '0'.code)))
        assertNull(ShellKeys.intentFor(char('a', Key.A)))
    }
}

class PaneLayoutTest {
    private val cluster = ClusterId("lab")
    private val list = Route.ResourceList(cluster, GroupKind.DEPLOYMENT, NamespaceScope.Named("shop"))
    private val detail = Route.Detail(cluster, ObjectRef(GroupKind.DEPLOYMENT, "shop", "api"))
    private val stack = DrillStack(list).push(detail)

    @Test
    fun `compact shows the detail on its own`() {
        assertEquals(Panes(detail), PaneLayout.panesFor(stack, LayoutClass.COMPACT))
    }

    @Test
    fun `medium and expanded show the list beside the detail`() {
        assertEquals(Panes(list, detail), PaneLayout.panesFor(stack, LayoutClass.MEDIUM))
        assertEquals(Panes(list, detail), PaneLayout.panesFor(stack, LayoutClass.EXPANDED))
    }

    @Test
    fun `a list on its own and or a detail not opened from a list is one pane`() {
        assertEquals(Panes(list), PaneLayout.panesFor(DrillStack(list), LayoutClass.EXPANDED))
        assertEquals(Panes(detail), PaneLayout.panesFor(DrillStack(detail), LayoutClass.EXPANDED))
    }

    @Test
    fun `an expanded window shows a licence text beside the licence list and the others show it alone`() {
        val licences = DrillStack(Route.Settings).push(Route.Licences).push(Route.LicenceText("okhttp"))
        assertEquals(Panes(Route.Licences, Route.LicenceText("okhttp")), PaneLayout.panesFor(licences, LayoutClass.EXPANDED))
        assertEquals(Panes(Route.LicenceText("okhttp")), PaneLayout.panesFor(licences, LayoutClass.MEDIUM))
        assertEquals(Panes(Route.LicenceText("okhttp")), PaneLayout.panesFor(licences, LayoutClass.COMPACT))
        // A text that was not opened from the list is one pane, and so is the list.
        assertEquals(Panes(Route.LicenceText("okhttp")), PaneLayout.panesFor(DrillStack(Route.LicenceText("okhttp")), LayoutClass.EXPANDED))
        assertEquals(Panes(Route.Licences), PaneLayout.panesFor(DrillStack(Route.Settings).push(Route.Licences), LayoutClass.EXPANDED))
    }
}

class ShellNavigatorTest {
    private companion object {
        /** A stack as 0.1.3 saved it: a list, a detail and the pods of a ReplicaSet drilled by selector. */
        const val SAVED_BY_0_1_3: String = "{\"root\":{\"type\":\"list\",\"cluster\":\"lab\",\"kind\":{\"group\":\"apps\"," +
            "\"kind\":\"Deployment\"},\"scope\":{\"type\":\"named\",\"name\":\"shop\"}},\"above\":[{\"type\":\"detail\"," +
            "\"cluster\":\"lab\",\"ref\":{\"kind\":{\"group\":\"apps\",\"kind\":\"Deployment\"},\"namespace\":\"shop\"," +
            "\"name\":\"api\"}},{\"type\":\"list\",\"cluster\":\"lab\",\"kind\":{\"group\":\"\",\"kind\":\"Pod\"}," +
            "\"scope\":{\"type\":\"named\",\"name\":\"shop\"},\"filter\":{\"type\":\"label\",\"selector\":\"app=api\"}," +
            "\"ownerUid\":\"rs-1\"}]}"

        /** A stack with the events screen that versions up to 0.4.0 had, over a list. */
        const val SAVED_WITH_EVENTS: String = "{\"root\":{\"type\":\"list\",\"cluster\":\"lab\",\"kind\":{\"group\":\"\"," +
            "\"kind\":\"Pod\"},\"scope\":{\"type\":\"all\"}},\"above\":[{\"type\":\"events\",\"cluster\":\"lab\"," +
            "\"scope\":{\"type\":\"named\",\"name\":\"shop\"}}]}"
    }

    private val cluster = ClusterId("lab")
    private val list = Route.ResourceList(cluster, GroupKind.POD, NamespaceScope.All)
    private val detail = Route.Detail(cluster, ObjectRef(GroupKind.POD, "shop", "api-1"))

    @Test
    fun `the stack is restored from the saved state`() {
        val saved = SavedStateHandle()
        ShellNavigator(saved).apply {
            navigate(list)
            drill(detail)
        }
        assertEquals(DrillStack(list).push(detail), ShellNavigator(saved).stack.value)
    }

    /** 0.1.3 saved stacks before lists had a tapped label; such a stack restores as it was, every list unfiltered. */
    @Test
    fun `a stack saved before lists had a tapped label restores unchanged`() {
        val saved = SavedStateHandle(mapOf("shell.stack" to SAVED_BY_0_1_3))
        val deployments = Route.ResourceList(cluster, GroupKind.DEPLOYMENT, NamespaceScope.Named("shop"))
        val api = Route.Detail(cluster, ObjectRef(GroupKind.DEPLOYMENT, "shop", "api"))
        val pods = Route.ResourceList(cluster, GroupKind.POD, NamespaceScope.Named("shop"), ListFilter.Label("app=api"), ownerUid = "rs-1")

        val restored = ShellNavigator(saved).stack.value

        assertEquals(DrillStack(deployments, listOf(api, pods)), restored)
        assertTrue(restored.routes.filterIsInstance<Route.ResourceList>().all { it.labelFilter == null })
        assertEquals(DrillStack(deployments, listOf(api)), restored.back(), "Back pops as it did in 0.1.3")
        assertEquals(SAVED_BY_0_1_3, saved.get<String>("shell.stack"))
    }

    @Test
    fun `a saved stack that no longer parses starts over at Home`() {
        val saved = SavedStateHandle(mapOf("shell.stack" to "{\"root\":{\"type\":\"renamed\"}}"))
        assertEquals(DrillStack(Route.Home), ShellNavigator(saved).stack.value)
    }

    /** The route of a screen that no longer exists must not end the app at its start: the stack is dropped, and the next one is saved. */
    @Test
    fun `a stack saved with the former events screen starts over at Home`() {
        val saved = SavedStateHandle(mapOf("shell.stack" to SAVED_WITH_EVENTS))
        val navigator = ShellNavigator(saved)
        assertEquals(DrillStack(Route.Home), navigator.stack.value)
        navigator.navigate(list)
        assertEquals(DrillStack(list), ShellNavigator(saved).stack.value)
    }

    @Test
    fun `navigate replaces the stack and back pops and reports the root and popTo serves the breadcrumb`() {
        val navigator = ShellNavigator(SavedStateHandle())
        navigator.navigate(list)
        navigator.drill(detail)
        navigator.drill(Route.HelmReleases(cluster, NamespaceScope.Named("shop")))
        navigator.popTo(1)
        assertEquals(detail, navigator.stack.value.top)
        assertTrue(navigator.back())
        assertFalse(navigator.back())
        navigator.navigate(Route.Settings)
        assertEquals(DrillStack(Route.Settings), navigator.stack.value)
    }

    @Test
    fun `forgetting a removed cluster goes Home only when the stack shows it`() {
        val navigator = ShellNavigator(SavedStateHandle())
        navigator.navigate(list)
        navigator.forget(ClusterId("other"))
        assertEquals(list, navigator.stack.value.top)
        navigator.forget(cluster)
        assertEquals(DrillStack(Route.Home), navigator.stack.value)
    }
}

class ShellBadgesTest {
    @Test
    fun `a kind uses its discovery short name else a known one before discovery else its lower-case name`() {
        assertEquals("wd", ShellBadges.kind(GroupKind("example.com", "Widget"), Fixtures.catalog).shortName)
        assertEquals("deploy", ShellBadges.kind(GroupKind.DEPLOYMENT, null).shortName)
        assertEquals("job", ShellBadges.kind(GroupKind("batch", "Job"), null).shortName)
        assertEquals("jobs", ShellBadges.kind(GroupKind("batch", "Job"), Fixtures.catalog).shortName)
    }
}
