package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterTags
import io.github.johnnycube.pock8s.feature.clusters.common.FingerprintBlock
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A pinned CA's fingerprint at twice the font size on the narrowest phone was cut at the right edge (followups 149): its
 * lines did not wrap, so the last group of each line lost characters and the two fingerprints could not be compared.
 * Each line now wraps between groups, and no group is split or cut.
 */
@OptIn(ExperimentalTestApi::class)
class FingerprintWrapTest {
    @Test
    fun atTwiceTheFontSizeEveryGroupIsDrawnWhole() = runDesktopComposeUiTest(
        width = ScreenshotMatrix.LARGE_FONT_WIDTH,
        height = 1600,
        testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    ) {
        val fingerprint = CaFingerprint("3f9a0c41d27be86554e1a9c3077b2f18c6de0f5a9b14736e2c58d90a1fb4e627")
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, ScreenshotMatrix.LARGE_FONT_SCALE)) {
                Themed(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)) { FingerprintBlock("Pinned CA", fingerprint) }
            }
        }
        waitForIdle()
        val lines = onAllNodes(hasAnyAncestor(hasTestTag(ClusterTags.FINGERPRINT))).fetchSemanticsNodes()
            .mapNotNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text?.let { it to node } }
            .filter { (text, _) -> text != "Pinned CA" }
        assertEquals(4, lines.size, "four lines of four groups")
        var wrapped = false
        lines.forEach { (text, node) ->
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.single()
            assertFalse(layout.hasVisualOverflow, "$text drawn whole")
            wrapped = wrapped || layout.lineCount > 1
            (0 until layout.lineCount).forEach { line ->
                val drawn = text.substring(layout.getLineStart(line), layout.getLineEnd(line)).trim()
                assertTrue(drawn.split(' ').all { it.length == 4 }, "line ${line + 1} of '$text' splits a group: '$drawn'")
            }
        }
        assertTrue(wrapped, "at this size a line of four groups does not fit: the test no longer measures the wrap")
    }
}
