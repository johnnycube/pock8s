package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import io.github.johnnycube.pock8s.feature.clusters.common.PrimaryButton
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class PrimaryButtonFocusTest {
    /** A wrong address or a refused login leaves the page as it was: Enter tries again, without a way there with Tab. */
    @Test
    fun theFocusIsBackOnTheButtonAfterItsRequest() = runComposeUiTest {
        var busy by mutableStateOf(false)
        setContent {
            Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)) {
                PrimaryButton("Test", onClick = {}, busy = busy, modifier = Modifier.testTag("test"))
            }
        }
        onRoot().performKeyInput { pressKey(Key.Tab) }
        onNodeWithTag("test").assertIsFocused()
        busy = true
        waitForIdle()
        busy = false
        waitForIdle()
        onNodeWithTag("test").assertIsFocused()
    }
}
