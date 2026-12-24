package io.github.johnnycube.pock8s.ui.layout

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test
import kotlin.test.assertEquals

/** The class the root of the app gives a window, at density 1. */
@OptIn(ExperimentalTestApi::class)
class AdaptiveLayoutTest {
    private fun classOf(width: Int, height: Int): LayoutClass {
        var seen: LayoutClass? = null
        runDesktopComposeUiTest(width = width, height = height, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            setContent { AdaptiveLayout { seen = LocalLayoutClass.current } }
            waitForIdle()
        }
        return checkNotNull(seen)
    }

    /** Emulator walk F4: a phone held sideways is 915 dp wide and got the tablet's rail, table and panes. */
    @Test
    fun aPhoneKeepsItsLayoutWhenItIsTurned() {
        assertEquals(LayoutClass.COMPACT, classOf(412, 915))
        assertEquals(LayoutClass.COMPACT, classOf(915, 412))
        assertEquals(LayoutClass.COMPACT, classOf(732, 360))
    }

    @Test
    fun aTabletAndAFoldableKeepTheirs() {
        assertEquals(LayoutClass.EXPANDED, classOf(1280, 800))
        assertEquals(LayoutClass.EXPANDED, classOf(960, 600))
        assertEquals(LayoutClass.MEDIUM, classOf(720, 960))
        assertEquals(LayoutClass.MEDIUM, classOf(673, 841))
    }

    /** Below 480 dp a window is a phone held sideways; from there on its width decides, also below a tablet's 600 dp. */
    @Test
    fun aWindowIsLowBelow480Dp() {
        assertEquals(LayoutClass.COMPACT, classOf(915, 479))
        assertEquals(LayoutClass.EXPANDED, classOf(915, 480))
        assertEquals(LayoutClass.EXPANDED, classOf(960, 540))
        assertEquals(LayoutClass.MEDIUM, classOf(720, 540))
        assertEquals(LayoutClass.COMPACT, classOf(599, 540))
    }
}
