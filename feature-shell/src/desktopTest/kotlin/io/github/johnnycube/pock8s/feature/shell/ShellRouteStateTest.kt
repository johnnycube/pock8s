package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.testing.RecreationTester
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test

/**
 * A route keeps its screen state while it is on the stack, also under another route, and loses it once it left: opened
 * again it starts afresh, as its ViewModels do (M4-1 A5, the edit draft that came back after a discard).
 */
@OptIn(ExperimentalTestApi::class)
class ShellRouteStateTest {
    private val lab = ClusterId("lab")
    private val first = Route.Detail(lab, ObjectRef(GroupKind.POD, "shop", "api-1"))
    private val second = Route.Detail(lab, ObjectRef(GroupKind.POD, "shop", "api-2"))

    @Test
    fun `a route that left the stack starts afresh and one still on it keeps its state`() =
        runDesktopComposeUiTest(400, 860, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            var stack by mutableStateOf(DrillStack(Route.Home, listOf(first)))
            setContent {
                Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)) {
                    ShellScreen(ShellSamples.home.copy(stack = stack), onIntent = {}, routeContent = { Counter() })
                }
            }
            onNodeWithTag(COUNTER).performClick().performClick()
            onNodeWithTag(COUNTER).assertTextEquals("2")

            stack = DrillStack(Route.Home, listOf(first, second))
            waitForIdle()
            onNodeWithTag(COUNTER).assertTextEquals("0")
            stack = DrillStack(Route.Home, listOf(first))
            waitForIdle()
            onNodeWithTag(COUNTER).assertTextEquals("2")

            stack = DrillStack(Route.Home)
            waitForIdle()
            stack = DrillStack(Route.Home, listOf(first))
            waitForIdle()
            onNodeWithTag(COUNTER).assertTextEquals("0")
        }

    @Test
    fun `routes that left together after a recreation start afresh when opened again`() =
        runDesktopComposeUiTest(400, 860, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            val recreation = RecreationTester(this)
            var stack by mutableStateOf(DrillStack(Route.Home, listOf(first)))
            recreation.setContent {
                Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK)) {
                    ShellScreen(ShellSamples.home.copy(stack = stack), onIntent = {}, routeContent = { Counter() })
                }
            }
            onNodeWithTag(COUNTER).performClick().performClick()
            stack = DrillStack(Route.Home, listOf(first, second))
            waitForIdle()
            onNodeWithTag(COUNTER).performClick().performClick().performClick()
            onNodeWithTag(COUNTER).assertTextEquals("3")

            recreation.recreate()
            onNodeWithTag(COUNTER).assertTextEquals("3")

            // Breadcrumb: both routes below and at the top leave at once, and none is composed in between.
            stack = DrillStack(Route.Home)
            waitForIdle()
            stack = DrillStack(Route.Home, listOf(first))
            waitForIdle()
            onNodeWithTag(COUNTER).assertTextEquals("0")
            stack = DrillStack(Route.Home, listOf(first, second))
            waitForIdle()
            onNodeWithTag(COUNTER).assertTextEquals("0")
        }

    @Composable
    private fun Counter() {
        var count by rememberSaveable { mutableIntStateOf(0) }
        Text("$count", Modifier.testTag(COUNTER).clickable { count++ })
    }

    private companion object {
        const val COUNTER = "route-counter"
    }
}
