package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.ui.input.key.Key
import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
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
}

class ShellNavigatorTest {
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

    @Test
    fun `a saved stack that no longer parses starts over at Home`() {
        val saved = SavedStateHandle(mapOf("shell.stack" to "{\"root\":{\"type\":\"renamed\"}}"))
        assertEquals(DrillStack(Route.Home), ShellNavigator(saved).stack.value)
    }

    @Test
    fun `navigate replaces the stack and back pops and reports the root and popTo serves the breadcrumb`() {
        val navigator = ShellNavigator(SavedStateHandle())
        navigator.navigate(list)
        navigator.drill(detail)
        navigator.drill(Route.Events(cluster, NamespaceScope.Named("shop")))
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
