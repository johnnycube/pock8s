package io.github.johnnycube.pock8s.ui.context

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The dock names cluster, kind and namespace at every font size: at 200 % on a narrow phone the namespace was not drawn (M27). */
@OptIn(ExperimentalTestApi::class)
class ContextDockTest {
    private val prod = ClusterBadge(ClusterId("prod"), "PRD", "prod-eu-west", Environment.PRODUCTION, readOnly = true)
    private val deployments = KindBadge(GroupKind.DEPLOYMENT, "deploy", "deployments")
    private val state = ContextBarState(prod, NamespaceScope.Named("payments"), deployments)

    private fun dock(width: Int, fontScale: Float, state: ContextBarState = this.state, check: DesktopComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = width, height = 400, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)) {
                        Box { ContextDock(state, ContextBarActions(), Modifier.testTag("dock")) }
                    }
                }
            }
            waitForIdle()
            check()
        }

    private fun DesktopComposeUiTest.bounds(tag: String): DpRect = onNodeWithTag(tag).getUnclippedBoundsInRoot()

    @Test
    fun atTwiceTheFontSizeKindAndNamespaceAreBothReadable() = dock(ScreenshotMatrix.LARGE_FONT_WIDTH, 2f) {
        val kind = bounds(ContextTags.KIND)
        val namespace = bounds(ContextTags.NAMESPACE)
        // Six and eight characters, and the chip's padding.
        assertTrue(kind.width >= 90.dp, "kind whole, is ${kind.width}")
        assertTrue(namespace.width >= 150.dp, "namespace whole, is ${namespace.width}")
        assertTrue(namespace.right <= 320.dp && namespace.left >= kind.right, "beside the kind and inside the window")
        assertTrue(namespace.bottom <= bounds("dock").bottom, "inside the dock")
    }

    @Test
    fun aLongKindLeavesTheNamespaceItsRoom() = dock(
        ScreenshotMatrix.LARGE_FONT_WIDTH,
        2f,
        state.copy(kind = KindBadge(GroupKind("example.com", "Very"), "verylongshortnameofacustomkind", "very")),
    ) {
        val namespace = bounds(ContextTags.NAMESPACE)
        assertTrue(namespace.width >= 100.dp, "is ${namespace.width}")
        assertTrue(namespace.right <= 320.dp, "ends at ${namespace.right}")
    }

    @Test
    fun atTheNormalFontSizeTheDockKeepsItsOneLine() = dock(400, 1f) {
        assertEquals(bounds(ContextTags.CLUSTER).top, bounds(ContextTags.NAMESPACE).top)
        assertEquals(68.dp, bounds("dock").height, "the dock and its band")
    }

    /** A glyph beside a word grows with it (poctos ux-18). */
    @Test
    fun aStatusGlyphGrowsWithTheText() = runDesktopComposeUiTest(width = 320, height = 100) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)) {
                    Box { StatusGlyph(HealthState.FAILED, Modifier.testTag("glyph")) }
                }
            }
        }
        assertEquals(32.dp, bounds("glyph").height)
    }
}
