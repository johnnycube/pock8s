package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant

internal val compactLight = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)
internal val mediumLight = ScreenshotVariant(ScreenshotSize.MEDIUM, ScreenshotTheme.LIGHT)
internal val expandedDark = ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.DARK)
internal val expandedLight = ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.LIGHT)

/**
 * A UI test in a window of [variant]'s size. Tests that set their content themselves (with `Themed`) use this instead
 * of `ScreenshotMatrix.render`, because `RecreationTester` must own `setContent`.
 */
@OptIn(ExperimentalTestApi::class)
internal fun uiTest(variant: ScreenshotVariant, block: DesktopComposeUiTest.() -> Unit) = runDesktopComposeUiTest(
    width = variant.size.width,
    height = variant.size.height,
    testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    block = block,
)
