package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import io.github.johnnycube.pock8s.ui.testing.AtPhoneDensity
import io.github.johnnycube.pock8s.ui.testing.PHONE_DENSITY
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import io.github.johnnycube.pock8s.ui.testing.TEXT_CONTRAST
import io.github.johnnycube.pock8s.ui.testing.Themed
import io.github.johnnycube.pock8s.ui.testing.drawnContrast
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * `TerminalContrastTest` has the colours the terminal works out; this one looks at the pixels of the surface: each word a program
 * wrote, in each of the 16 colours, dimmed, reversed and on the grounds it chose, in every theme.
 */
@OptIn(ExperimentalTestApi::class)
class TerminalDrawnContrastTest {
    /** Columns [from] until [until] of line [row]: letters without a space between them. */
    private data class Word(val text: String, val row: Int, val from: Int, val until: Int)

    @Test
    fun everyWordIsReadableAsItIsDrawn() = ScreenshotTheme.entries.forEach { theme ->
        val frame = TerminalFixtures.colours(COLUMNS, ROWS)
        runDesktopComposeUiTest(WIDTH, HEIGHT, testTimeout = ScreenshotMatrix.TEST_TIMEOUT) {
            var cell = Cell(0f, 0f)
            setContent {
                AtPhoneDensity {
                    Themed(ScreenshotVariant(ScreenshotSize.COMPACT, theme)) {
                        cell =
                            cellOf(
                                rememberTextMeasurer(),
                                Pock8sTheme.type.mono.copy(fontSize = SIZE.sp, lineHeight = (SIZE * LINE_HEIGHT).sp),
                            )
                        TerminalSurface(frame, SIZE, onIntent = {}, modifier = Modifier.fillMaxSize(), acceptsInput = false)
                    }
                }
            }
            val drawn = onNodeWithTag(TERMINAL_SURFACE_TAG).captureToImage().toPixelMap()
            val words = words(frame)
            assertTrue(words.size > 80, "${words.size} words")
            val edge = (SURFACE_EDGE.value * PHONE_DENSITY).toInt()
            val low = words.map { word ->
                val columns = edge + (word.from * cell.width).toInt() + 1 until edge + (word.until * cell.width).toInt()
                val rows = edge + (word.row * cell.height).toInt() + 1 until edge + ((word.row + 1) * cell.height).toInt()
                word to drawn.drawnContrast(columns, rows)
            }.filter { it.second < TEXT_CONTRAST }
            assertTrue(low.isEmpty(), "$theme: $low")
        }
    }

    private fun words(frame: TerminalFrame): List<Word> = frame.lines.flatMapIndexed { row, line ->
        val text = line.codes.map { if (it == 0) ' ' else it.toChar() }.joinToString("")
        // Drawings keep their colour, and what is hidden is meant to be.
        if (text.startsWith("bars") || text.startsWith("hidden")) return@flatMapIndexed emptyList()
        Regex("[A-Za-z0-9]{2,}").findAll(text).map { Word(it.value, row, it.range.first, it.range.last + 1) }.toList()
    }

    private companion object {
        const val SIZE = 13f
        const val COLUMNS = 60
        const val ROWS = 22
        const val WIDTH = 60 * 26
        const val HEIGHT = 22 * 55
    }
}
