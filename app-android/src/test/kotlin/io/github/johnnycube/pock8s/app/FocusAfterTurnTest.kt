package io.github.johnnycube.pock8s.app

import android.Manifest
import android.app.Application
import android.graphics.Rect
import android.os.Build
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.app.navigation.rememberRouteViewModels
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.feature.shell.ShellState
import io.github.johnnycube.pock8s.feature.shell.ShellTags
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.layout.AdaptiveLayout
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * When the phone is turned, Android makes the activity anew and gives its focus away before the shell has asked for it. It went to
 * the control that lay where the focus was, such as the filter of a list, which opened the keyboard over the rows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], qualifiers = "w411dp-h891dp")
class FocusAfterTurnTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    /** Its effects wait for their turn, as in the app. */
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val list = Route.ResourceList(ClusterId("lab"), GroupKind.POD, NamespaceScope.Named("shop"))

    private fun focused(): List<String?> =
        compose.onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.TestTag) }

    @Test
    fun theFocusAndroidGivesAwayGoesToNoControl() {
        // As with a keyboard or a screen reader, where buttons take the focus too. Compose asks when its view is made.
        val attached = ReflectionHelpers.getField<Any>(compose.activity.window.decorView, "mAttachInfo")
        ReflectionHelpers.setField(attached, "mInTouchMode", false)
        var given = false
        compose.setContent {
            val view = LocalView.current
            // The first layout: Android gives the focus then, and the shell's effects are still to come.
            val android = Modifier.onGloballyPositioned {
                if (!given) given = view.requestFocus(View.FOCUS_DOWN, Rect(0, 0, view.width, 1))
            }
            Pock8sTheme {
                AdaptiveLayout(modifier = Modifier.fillMaxSize().then(android)) {
                    ShellHost(
                        state = ShellState(ready = true, stack = DrillStack(Route.Home, listOf(list))),
                        onIntent = {},
                        routes = rememberRouteViewModels(),
                        writes = emptyList(),
                        palette = {},
                        routeContent = {
                            Column {
                                TextAction(onClick = {}, Modifier.testTag("sort")) { Text("Sort") }
                                BasicTextField(rememberTextFieldState(), Modifier.testTag("filter"))
                            }
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        assertTrue(given)
        assertEquals(listOf<String?>(ShellTags.ROOT), focused())
    }
}
