package io.github.johnnycube.pock8s.app.text

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.text.NAME_LINES
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A name cut on the last of its lines must show that it was cut. Android draws a middle ellipsis, the default of
 * `UntrustedText`, only on one line; on more it clips at the end with no mark, so a long object name in the detail's
 * two-line header (with large text) read as whole. Desktop's text layout draws the ellipsis anyway, so only Android's
 * layout shows the fault: native graphics, on API 30 like the other activity tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.R])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UntrustedTextEllipsisTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a name cut on its second line ends with an ellipsis`() {
        var layout: TextLayoutResult? = null
        compose.setContent {
            Pock8sTheme {
                Box(Modifier.width(120.dp)) { UntrustedText(LONG_NAME, maxLines = 2, onTextLayout = { layout = it }) }
            }
        }
        compose.waitForIdle()
        val result = assertNotNull(layout)
        assertEquals(2, result.lineCount)
        assertTrue(result.hasVisualOverflow, "the name should not fit in two lines of 120 dp")
        assertTrue(result.isLineEllipsized(1), "the second line should end with an ellipsis")
    }

    /**
     * M24: the hash at the end tells two pods of one Deployment apart. The width is what a list row leaves its name on a
     * 320 dp phone at twice the font size.
     */
    @Test
    fun `the name of a pod is whole in large text and a longer one is marked as cut`() {
        val layouts = mutableMapOf<String, TextLayoutResult>()
        compose.setContent {
            Pock8sTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        (POD_NAMES + LONG_NAME).forEach { name ->
                            Box(Modifier.width(210.dp)) {
                                UntrustedText(
                                    name,
                                    style = Pock8sTheme.type.mono,
                                    maxLines = NAME_LINES,
                                    onTextLayout = { layouts[name] = it },
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        POD_NAMES.forEach { name -> assertFalse(layouts.getValue(name).hasVisualOverflow, "$name is cut") }
        val long = layouts.getValue(LONG_NAME)
        assertEquals(NAME_LINES, long.lineCount)
        assertTrue(long.isLineEllipsized(NAME_LINES - 1), "the last line should end with an ellipsis")
    }

    private companion object {
        /** The second has 63 characters, the most Kubernetes generates for a pod. */
        val POD_NAMES = listOf(
            "ingress-nginx-controller-admission-7d9f8c6b5-x2k4q",
            "payments-reconciler-worker-europe-west-canary-b-7d9f8c6b5-x2k4q",
        )

        /** 253 characters, the longest name Kubernetes allows: far more than two lines of 120 dp. */
        val LONG_NAME = "deployment/" + "payments-reconciler-worker-eu-west-1-".repeat(7).take(242)
    }
}
