package io.github.johnnycube.pock8s.feature.terminal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The lines and blocks the terminal draws itself, pixel by pixel in small cells. */
class CellDrawingTest {
    /** [text] as the terminal puts it on the screen, each character in a cell of [width] by [height] pixels. */
    private fun picture(text: String, width: Int = 9, height: Int = 9): String {
        val lines = text.lines()
        val pixels = Array(lines.size * height) { CharArray(lines.maxOf { it.length } * width) { '.' } }
        lines.forEachIndexed { row, line ->
            line.forEachIndexed { column, char ->
                cellRects(char.code, width, height) { left, top, right, bottom ->
                    for (y in top until bottom) for (x in left until right) pixels[row * height + y][column * width + x] = '#'
                }
            }
        }
        return pixels.joinToString("\n") { it.concatToString() }
    }

    @Test
    fun lightLinesMeetInTheMiddle() = assertEquals(
        """
        .......
        .......
        .......
        ...####
        ...#...
        ...#...
        ...#...
        """.trimIndent(),
        picture("┌", 7, 7),
    )

    @Test
    fun aHeavyLineFillsTheCornerWithALightOne() = assertEquals(
        """
        .......
        .......
        ...####
        ...####
        ...#...
        ...#...
        ...#...
        """.trimIndent(),
        picture("┍", 7, 7),
    )

    @Test
    fun aDoubleFrameIsOpenInside() = assertEquals(
        """
        .........|.........
        .........|.........
        ..#######|#######..
        ..#......|......#..
        ..#......|......#..
        ..#......|......#..
        ..#...###|###...#..
        ..#...#..|..#...#..
        ..#...#..|..#...#..
        """.trimIndent().replace("|", ""),
        picture("╔╗"),
    )

    @Test
    fun aDoubleCrossingLeavesItsMiddleOpen() = assertEquals(
        """
        ..#...#..
        ..#...#..
        ###...###
        .........
        .........
        .........
        ###...###
        ..#...#..
        ..#...#..
        """.trimIndent(),
        picture("╬"),
    )

    @Test
    fun aLightBranchStartsAtTheNearStrokeOfADoubleLine() = assertEquals(
        """
        ..#...#..
        ..#...#..
        ..#...#..
        ..#...#..
        ..#...###
        ..#...#..
        ..#...#..
        ..#...#..
        ..#...#..
        """.trimIndent(),
        picture("╟"),
    )

    @Test
    fun aLightLineEndsAtTheFarStrokeOfADoubleCorner() = assertEquals(
        """
        .........
        .........
        .........
        .........
        ..#######
        ..#...#..
        ..#...#..
        ..#...#..
        ..#...#..
        """.trimIndent(),
        picture("╓"),
    )

    @Test
    fun halvesAndEighthsAndQuadrants() {
        assertEquals("####\n####\n....\n....", picture("▀", 4, 4))
        assertEquals("....\n....\n####\n####", picture("▄", 4, 4))
        assertEquals("##..\n##..\n##..\n##..", picture("▌", 4, 4))
        assertEquals("..##\n..##\n..##\n..##", picture("▐", 4, 4))
        assertEquals("##..\n##..\n####\n####", picture("▙", 4, 4))
        assertEquals("..##\n..##\n##..\n##..", picture("▞", 4, 4))
        ('▁'..'█').forEachIndexed { index, bar -> assertEquals(8 * (index + 1), picture("$bar", 8, 8).count { it == '#' }, "$bar") }
        ('▉'..'▏').forEachIndexed { index, bar -> assertEquals(8 * (7 - index), picture("$bar", 8, 8).count { it == '#' }, "$bar") }
        assertEquals("#".repeat(8), picture("▔", 8, 8).lines().first())
        assertTrue(picture("▕", 8, 8).lines().all { it == ".......#" })
    }

    @Test
    fun theShadesCoverAQuarterAHalfAndThreeQuarters() {
        assertEquals(listOf(0.25f, 0.5f, 0.75f, 1f), "░▒▓█".map { shadeOf(it.code) })
        assertFalse('.' in picture("░▒▓█"))
    }

    @Test
    fun aDashedLineHasItsDashesAndTheWeightOfTheWholeOne() {
        listOf("╌" to 2, "┄" to 3, "┈" to 4).forEach { (line, dashes) ->
            val row = picture(line, 24, 24).lines().filter { '#' in it }.distinct().single()
            assertEquals(dashes, Regex("#+").findAll(row).count(), line)
            assertTrue(row.startsWith(".") && row.endsWith("."), "$line: a gap to the next cell")
        }
        listOf("╎" to 2, "┆" to 3, "┊" to 4).forEach { (line, dashes) ->
            val column = picture(line, 9, 24).lines().map { it[4] }.joinToString("")
            assertEquals(dashes, Regex("#+").findAll(column).count(), line)
        }
    }

    /** At every size of the cell: an arm reaches its edge, and the next cell's arm goes on in the same pixels. */
    @Test
    fun everyArmReachesTheEdgeWhereTheStraightLineDoes() {
        val lines = listOf(LIGHT to "─│", HEAVY to "━┃", DOUBLE to "═║")
        for (width in listOf(8, 9, 13, 21, 34)) {
            val height = width * 2 + 1
            for (code in FIRST_BOX until FIRST_BLOCK) {
                val arms = armsOf(code)
                if (arms.all { it == NONE } || code in DASHED) continue
                val drawn = edges(picture(Char(code).toString(), width, height))
                arms.forEachIndexed { side, weight ->
                    val straight = lines.firstOrNull { it.first == weight }?.second?.get(side % 2)
                    val expected = straight?.let { edges(picture("$it", width, height))[side] }
                    // Without an arm the edge is empty.
                    assertEquals(expected ?: ".".repeat(drawn[side].length), drawn[side], "${Char(code)} side $side at $width")
                }
            }
        }
    }

    /** The pixels along the left, upper, right and lower edge. */
    private fun edges(picture: String): List<String> {
        val rows = picture.lines()
        return listOf(rows.map { it.first() }.joinToString(""), rows.first(), rows.map { it.last() }.joinToString(""), rows.last())
    }

    @Test
    fun onlyLinesAndBlocksAreDrawnHere() {
        assertTrue(isDrawnByCell('─'.code) && isDrawnByCell('▟'.code))
        assertFalse(isDrawnByCell(0x24FF) || isDrawnByCell(0x25A0) || isDrawnByCell('a'.code))
    }

    private companion object {
        val DASHED = (0x2504..0x250B) + (0x254C..0x254F)
    }
}
