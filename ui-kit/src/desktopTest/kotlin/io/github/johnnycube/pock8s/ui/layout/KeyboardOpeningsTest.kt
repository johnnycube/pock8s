package io.github.johnnycube.pock8s.ui.layout

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals

/** Who scrolls up to read the target while a name is typed stays there, although the keyboard changes its height. */
@OptIn(ExperimentalTestApi::class)
class KeyboardOpeningsTest {
    @Test
    fun aFieldIsShownOnceForEachOpeningOfTheKeyboard() {
        var bottom by mutableIntStateOf(0)
        val shownAt = mutableListOf<Int>()
        ScreenshotMatrix.render(ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.DARK), content = {
            LaunchedEffect(Unit) { onKeyboardOpenings({ bottom }) { shownAt += bottom } }
        }) {
            fun slide(vararg heights: Int) {
                heights.forEach {
                    bottom = it
                    mainClock.advanceTimeByFrame()
                }
                waitForIdle()
            }
            waitForIdle()
            assertEquals(listOf(0), shownAt, "the focus alone, with a hardware keyboard")
            slide(40, 160, 290, 300)
            assertEquals(listOf(0, 300), shownAt, "where it stops, not on its way")
            slide(340)
            slide(300)
            assertEquals(listOf(0, 300), shownAt, "its strip of suggestions comes and goes")
            slide(120, 0)
            assertEquals(listOf(0, 300), shownAt, "closing shows nothing new")
            slide(150, 300)
            assertEquals(listOf(0, 300, 300), shownAt)
        }
    }
}
