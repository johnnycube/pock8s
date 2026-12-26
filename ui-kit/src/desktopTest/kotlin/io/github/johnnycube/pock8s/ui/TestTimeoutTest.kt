package io.github.johnnycube.pock8s.ui

import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration

/**
 * The limit of a UI test is the one [ScreenshotMatrix] states. Compose's `runDesktopComposeUiTest` wraps the test in a second
 * `runTest` that does not get the test's own limit but the default of the JVM, one minute unless the build sets it, so
 * a screenshot on a busy machine failed with "After waiting for 1m" whatever the test had asked for.
 */
class TestTimeoutTest {
    @Test
    fun theOuterLimitOfAUiTestIsTheDeclaredOne() {
        val outer = System.getProperty("kotlinx.coroutines.test.default_timeout")
        assertEquals(ScreenshotMatrix.TEST_TIMEOUT, outer?.let(Duration::parse), "set in the root build file")
    }
}
