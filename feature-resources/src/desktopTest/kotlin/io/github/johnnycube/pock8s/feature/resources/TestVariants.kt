package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import com.sun.management.OperatingSystemMXBean
import java.lang.management.ManagementFactory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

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

/**
 * CPU time of this test JVM while [block] runs. Composition, measurement and layout run on the test's own threads, so
 * budget tests use this instead of wall time: a machine busy with other builds slows them down without failing them,
 * while a list that does work per item still blows the budget.
 */
internal inline fun cpuTime(block: () -> Unit): Duration {
    val os = ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean
    val start = os.processCpuTime
    block()
    return (os.processCpuTime - start).nanoseconds
}

/**
 * CPU budget for 21 jumps through 5,000 items. The JIT and the garbage collector count as well, so a virtualised list
 * uses about 3 s on a laptop; composing every item would take several times that.
 */
internal val CPU_BUDGET: Duration = 8.seconds
