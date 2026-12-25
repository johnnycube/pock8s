package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterScreen
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterTags
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsScreen
import io.github.johnnycube.pock8s.ui.testing.AtPhoneDensity
import io.github.johnnycube.pock8s.ui.testing.MARK_CONTRAST
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.contrastOf
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Production's stripes on the chip that has it chosen, on every screen that offers the choice. They keep 3:1 where the
 * chip stands on the canvas, and would not on a surface or a raised ground, so the chip's ground is read from the picture.
 */
@OptIn(ExperimentalTestApi::class)
class EnvironmentContrastTest {
    @Test
    fun theStripesStandOutInTheSettingsOfACluster() {
        val settings = ClustersSamples.settings()
        val production = settings.copy(cluster = settings.cluster?.copy(environment = Environment.PRODUCTION))
        assertStriped { ClusterSettingsScreen(production, onIntent = {}) }
    }

    @Test
    fun theStripesStandOutInTheReviewOfAFile() {
        val review = ClustersSamples.addReviewBlocked()
        assertStriped { AddClusterScreen(review, onIntent = {}) }
    }

    @Test
    fun theStripesStandOutInTheFormOfACluster() {
        val form = ClustersSamples.addManual().let { it.copy(manual = it.manual.copy(environment = Environment.PRODUCTION)) }
        assertStriped { AddClusterScreen(form, onIntent = {}) }
    }

    private fun assertStriped(screen: @Composable () -> Unit) = ScreenshotTheme.entries.forEach { theme ->
        for (size in listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
            runDesktopComposeUiTest(width = size.width * 3, height = size.height * 3, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
                setContent { AtPhoneDensity { Themed(ScreenshotVariant(size, theme), screen) } }
                val chip = onAllNodes(
                    hasTestTag(ClusterTags.environment(Environment.PRODUCTION)) and isSelected(),
                ).onFirst().performScrollTo()
                val pixels = chip.captureToImage().toPixelMap()
                val counts = HashMap<Color, Int>()
                for (x in 0 until pixels.width) for (y in 0 until pixels.height) counts.merge(pixels[x, y], 1, Int::plus)
                val colors = Pock8sColors.of(theme.variant)
                val stripes = colors.environment(Environment.PRODUCTION)
                assertTrue(stripes in counts, "$theme, $size: no stripes drawn")
                val between = colors.hatchGround(Environment.PRODUCTION).compositeOver(counts.maxBy { it.value }.key)
                val ratio = contrastOf(stripes, between)
                assertTrue(ratio >= MARK_CONTRAST, "$theme, $size: $ratio")
            }
        }
    }
}
