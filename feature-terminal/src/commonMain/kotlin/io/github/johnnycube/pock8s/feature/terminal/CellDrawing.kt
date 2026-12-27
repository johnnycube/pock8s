package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * Box drawing (U+2500 to U+257F) and block elements (U+2580 to U+259F): the terminal draws them itself, as many terminals
 * do. The app's monospace font has none of them, so the system would pick another font, which differs from one device to the
 * next, and its glyphs are made for a cell of another size: frames get gaps and bars get seams. Drawn here, they fill the cell
 * to its edges, so that neighbours meet, and look the same on every device and in the screenshot tests.
 */
internal fun isDrawnByCell(codePoint: Int): Boolean = codePoint in FIRST_BOX..LAST_BLOCK

/** Draws the box or block character [codePoint] into the cell between [left] and [right], which are whole pixels as [top] is. */
internal fun DrawScope.drawCell(codePoint: Int, left: Int, top: Int, right: Int, height: Int, color: Color) {
    val width = right - left
    val line = lineOf(width)
    when (codePoint) {
        in ARC_DOWN_RIGHT..ARC_UP_RIGHT -> drawPath(arc(codePoint, left, top, width, height, line), color, style = Stroke(line.toFloat()))
        in RISING_DIAGONAL..CROSSED_DIAGONALS -> {
            val end = right.toFloat()
            val bottom = (top + height).toFloat()
            if (codePoint != FALLING_DIAGONAL) {
                drawLine(color, Offset(left.toFloat(), bottom), Offset(end, top.toFloat()), line.toFloat())
            }
            if (codePoint != RISING_DIAGONAL) {
                drawLine(color, Offset(left.toFloat(), top.toFloat()), Offset(end, bottom), line.toFloat())
            }
        }
        else -> cellRects(codePoint, width, height) { fromX, fromY, toX, toY ->
            drawRect(
                color,
                Offset((left + fromX).toFloat(), (top + fromY).toFloat()),
                Size((toX - fromX).toFloat(), (toY - fromY).toFloat()),
                alpha = shadeOf(codePoint),
            )
        }
    }
}

/** How much of the ground the three shades cover; every other character covers it whole. */
internal fun shadeOf(codePoint: Int): Float = if (codePoint in LIGHT_SHADE..DARK_SHADE) (codePoint - LIGHT_SHADE + 1) / 4f else 1f

/**
 * The rectangles of a box or block character in a cell of [width] by [height] pixels, as left, top, right and bottom. They may
 * overlap. Nothing for the arcs and the diagonals, which are no rectangles.
 */
internal inline fun cellRects(codePoint: Int, width: Int, height: Int, rect: (Int, Int, Int, Int) -> Unit) {
    val rects = if (codePoint < FIRST_BLOCK) boxRects(codePoint, width, height) else blockRects(codePoint, width, height)
    rects.forEach { (left, top, right, bottom) ->
        val fromX = left.coerceIn(0, width)
        val fromY = top.coerceIn(0, height)
        val toX = right.coerceIn(0, width)
        val toY = bottom.coerceIn(0, height)
        if (fromX < toX && fromY < toY) rect(fromX, fromY, toX, toY)
    }
}

internal data class CellRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

/**
 * The weights of the four arms of a box character, from the middle of the cell to its [LEFT], [UP], [RIGHT] and [DOWN] edge:
 * [NONE], [LIGHT], [HEAVY] or [DOUBLE]. A dashed line has the arms of the whole line. All [NONE] for the arcs and diagonals.
 */
internal fun armsOf(codePoint: Int): IntArray {
    val from = (codePoint - FIRST_BOX) * ARM_COUNT
    return IntArray(ARM_COUNT) { BOX_ARMS[from + it] - '0' }
}

/** The dashes of a dashed line; 1 for a whole one. */
private fun dashesOf(codePoint: Int): Int = when (codePoint) {
    in 0x2504..0x2507 -> 3
    in 0x2508..0x250B -> 4
    in 0x254C..0x254F -> 2
    else -> 1
}

private fun boxRects(codePoint: Int, width: Int, height: Int): List<CellRect> {
    val arms = armsOf(codePoint)
    val line = lineOf(width)
    val dashes = dashesOf(codePoint)
    if (dashes > 1) {
        val lengthwise = if (arms[LEFT] != NONE) LEFT else UP
        val across = if (lengthwise == LEFT) height else width
        val along = if (lengthwise == LEFT) width else height
        val thickness = thicknessOf(arms[lengthwise], line)
        val from = across / 2 - thickness / 2
        return List(dashes) { dash ->
            val start = along * dash / dashes
            val end = along * (dash + 1) / dashes
            val gap = ((end - start) / 3).coerceAtLeast(1)
            // Half a gap at each end of the cell, so that the dashes of neighbours stand as far apart as those within it.
            rectAlong(lengthwise, start + gap / 2, end - (gap - gap / 2), from, from + thickness)
        }
    }
    return buildList {
        for (side in 0 until ARM_COUNT) {
            if (arms[side] == NONE) continue
            val along = if (side == LEFT || side == RIGHT) width else height
            val across = if (side == LEFT || side == RIGHT) height else width
            val thickness = thicknessOf(arms[side], line)
            val strokes = if (arms[side] == DOUBLE) DOUBLE_STROKES else SINGLE_STROKE
            for (stroke in strokes) {
                val start = armStart(arms, side, stroke, along, line)
                val from = across / 2 + stroke * doubleOffset(line) - thickness / 2
                val forward = side == RIGHT || side == DOWN
                add(rectAlong(side, if (forward) start else 0, if (forward) along else start, from, from + thickness))
            }
        }
    }
}

/**
 * Where a stroke of the arm to [side] begins, on the axis of the arm: at the far edge of the stroke across it that it meets, so
 * that corners are filled and a double line stays open where it branches. [stroke] is -1 for the upper or left one of a double
 * line, 1 for the other one and 0 for a single line.
 */
private fun armStart(arms: IntArray, side: Int, stroke: Int, length: Int, line: Int): Int {
    val before = arms[if (side == LEFT || side == RIGHT) UP else LEFT]
    val after = arms[if (side == LEFT || side == RIGHT) DOWN else RIGHT]
    if (before == NONE && after == NONE) return length / 2
    val opposite = arms[(side + 2) % ARM_COUNT]
    // Outwards from the middle, in steps of a double line's offset: 1 is its stroke on this side, -1 the one beyond the middle.
    val meets = if (stroke != 0) {
        val near = if (stroke < 0) before else after
        val far = if (stroke < 0) after else before
        when {
            near == DOUBLE -> 1
            far == DOUBLE -> -1
            else -> 0
        }
    } else {
        when {
            before == DOUBLE && after == DOUBLE -> if (opposite == NONE) 1 else 0
            before == DOUBLE || after == DOUBLE -> -1
            else -> 0
        }
    }
    val thickness = if (meets == 0) maxOf(thicknessOf(before, line), thicknessOf(after, line)) else line
    val forward = side == RIGHT || side == DOWN
    val from = length / 2 + (if (forward) meets else -meets) * doubleOffset(line) - thickness / 2
    return if (forward) from else from + thickness
}

/** [start] until [end] along the axis of the arm to [side], [from] until [to] across it. */
private fun rectAlong(side: Int, start: Int, end: Int, from: Int, to: Int): CellRect =
    if (side == LEFT || side == RIGHT) CellRect(start, from, end, to) else CellRect(from, start, to, end)

private fun blockRects(codePoint: Int, width: Int, height: Int): List<CellRect> {
    fun eighth(of: Int, count: Int) = (of * count + EIGHTHS / 2) / EIGHTHS
    val middleX = eighth(width, 4)
    val middleY = eighth(height, 4)
    return when (codePoint) {
        0x2580 -> listOf(CellRect(0, 0, width, middleY))
        // From one eighth to the whole cell, from below.
        in 0x2581..0x2588 -> listOf(CellRect(0, height - eighth(height, codePoint - 0x2580), width, height))
        // From seven eighths to one, from the left.
        in 0x2589..0x258F -> listOf(CellRect(0, 0, eighth(width, 0x2590 - codePoint), height))
        0x2590 -> listOf(CellRect(middleX, 0, width, height))
        in LIGHT_SHADE..DARK_SHADE -> listOf(CellRect(0, 0, width, height))
        0x2594 -> listOf(CellRect(0, 0, width, eighth(height, 1)))
        0x2595 -> listOf(CellRect(width - eighth(width, 1), 0, width, height))
        else -> {
            val quadrants = QUADRANTS[codePoint - FIRST_QUADRANT]
            listOfNotNull(
                CellRect(0, 0, middleX, middleY).takeIf { quadrants and UPPER_LEFT != 0 },
                CellRect(middleX, 0, width, middleY).takeIf { quadrants and UPPER_RIGHT != 0 },
                CellRect(0, middleY, middleX, height).takeIf { quadrants and LOWER_LEFT != 0 },
                CellRect(middleX, middleY, width, height).takeIf { quadrants and LOWER_RIGHT != 0 },
            )
        }
    }
}

/** A rounded corner: from the middle of one edge of the cell to that of another, on the lines the straight characters have. */
private fun arc(codePoint: Int, left: Int, top: Int, width: Int, height: Int, line: Int): Path {
    val middleX = left + width / 2 - line / 2 + line / 2f
    val middleY = top + height / 2 - line / 2 + line / 2f
    val toRight = codePoint == ARC_DOWN_RIGHT || codePoint == ARC_UP_RIGHT
    val down = codePoint == ARC_DOWN_RIGHT || codePoint == ARC_DOWN_LEFT
    val radius = minOf(width, height) / 2f
    val x = if (toRight) 1 else -1
    val y = if (down) 1 else -1
    return Path().apply {
        moveTo(middleX, (if (down) top + height else top).toFloat())
        lineTo(middleX, middleY + y * radius)
        cubicTo(
            middleX,
            middleY + y * radius * (1 - CIRCLE),
            middleX + x * radius * (1 - CIRCLE),
            middleY,
            middleX + x * radius,
            middleY,
        )
        lineTo((if (toRight) left + width else left).toFloat(), middleY)
    }
}

/** A light line, in whole pixels: about as thick as the stems of the font. */
private fun lineOf(width: Int): Int = ((width + LINE_PART / 2) / LINE_PART).coerceAtLeast(1)

private fun thicknessOf(weight: Int, line: Int): Int = if (weight == HEAVY) 2 * line else line

/** From the middle of the cell to each stroke of a double line. */
private fun doubleOffset(line: Int): Int = (3 * line + 1) / 2

internal const val LEFT = 0
internal const val UP = 1
internal const val RIGHT = 2
internal const val DOWN = 3
private const val ARM_COUNT = 4

internal const val NONE = 0
internal const val LIGHT = 1
internal const val HEAVY = 2
internal const val DOUBLE = 3
private val SINGLE_STROKE = intArrayOf(0)
private val DOUBLE_STROKES = intArrayOf(-1, 1)

internal const val FIRST_BOX = 0x2500
internal const val FIRST_BLOCK = 0x2580
internal const val LAST_BLOCK = 0x259F
private const val ARC_DOWN_RIGHT = 0x256D
private const val ARC_DOWN_LEFT = 0x256E
private const val ARC_UP_RIGHT = 0x2570
private const val RISING_DIAGONAL = 0x2571
private const val FALLING_DIAGONAL = 0x2572
private const val CROSSED_DIAGONALS = 0x2573
private const val LIGHT_SHADE = 0x2591
private const val DARK_SHADE = 0x2593

private const val EIGHTHS = 8
private const val LINE_PART = 9

/** Of the radius: how far the control points of a quarter circle are from its ends. */
private const val CIRCLE = 0.5523f

/** Left, up, right and down of each character from U+2500 on, sixteen to a line. `CellDrawingNamesTest` holds it to Unicode. */
private val BOX_ARMS = (
    "1010202001010202101020200101020210102020010102020011002100120022" +
        "1001200110022002011001200210022011002100120022000111012102110112" +
        "0212022101220222110121011201110212022201210222021011201110212021" +
        "1012201210222022111021101120212012102210122022201111211111212121" +
        "1211111212122211122121121122222121222212122222221010202001010202" +
        "3030030300310013003330011003300301300310033031001300330001310313" +
        "0333310113033303303110133033313013103330313113133333000000000000" +
        "0000000000000000100001000010000120000200002000021020010220100201"
    )

private const val FIRST_QUADRANT = 0x2596
private const val UPPER_LEFT = 1
private const val UPPER_RIGHT = 2
private const val LOWER_LEFT = 4
private const val LOWER_RIGHT = 8

/** U+2596 to U+259F. */
private val QUADRANTS = intArrayOf(
    LOWER_LEFT,
    LOWER_RIGHT,
    UPPER_LEFT,
    UPPER_LEFT or LOWER_LEFT or LOWER_RIGHT,
    UPPER_LEFT or LOWER_RIGHT,
    UPPER_LEFT or UPPER_RIGHT or LOWER_LEFT,
    UPPER_LEFT or UPPER_RIGHT or LOWER_RIGHT,
    UPPER_RIGHT,
    UPPER_RIGHT or LOWER_LEFT,
    UPPER_RIGHT or LOWER_LEFT or LOWER_RIGHT,
)
