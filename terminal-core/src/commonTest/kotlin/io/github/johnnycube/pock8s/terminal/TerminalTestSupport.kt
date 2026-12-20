package io.github.johnnycube.pock8s.terminal

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

internal const val ESC = "\u001b"
internal const val CSI = "\u001b["

/**
 * The exact forms of every report the terminal sends: positions are 1 or more, the rest are fixed strings. Nothing
 * a program wrote can appear in one.
 */
internal val REPORT = Regex("""\u001b\[(\??[1-9][0-9]*;[1-9][0-9]*R|\?1;2c|>0;0;0c|0n|[23];1;1;112;112;1;0x)""")

/** Records what the terminal sends back, one entry per report; [replyCalls] counts the calls. */
internal class RecordingHost : TerminalHost {
    val replies = mutableListOf<String>()
    var replyCalls = 0
    var bells = 0
    var clipboardRefusals = 0

    override fun reply(bytes: ByteArray) {
        replyCalls++
        val text = bytes.decodeToString()
        var start = 0
        while (start < text.length) {
            val next = text.indexOf('\u001b', start + 1).let { if (it < 0) text.length else it }
            replies += text.substring(start, next)
            start = next
        }
    }

    override fun bell() {
        bells++
    }

    override fun clipboardWriteRefused() {
        clipboardRefusals++
    }
}

internal fun cup(row: Int, column: Int) = "$CSI$row;${column}H"

internal fun hvp(row: Int, column: Int) = "$CSI$row;${column}f"

internal fun cuu(count: Int) = "$CSI${count}A"

internal fun cud(count: Int) = "$CSI${count}B"

internal fun cuf(count: Int) = "$CSI${count}C"

internal fun cub(count: Int) = "$CSI${count}D"

internal fun ed(mode: Int) = "$CSI${mode}J"

internal fun el(mode: Int) = "$CSI${mode}K"

internal fun decstbm(top: Int, bottom: Int) = if (top == 0) "${CSI}r" else "$CSI$top;${bottom}r"

internal fun decset(mode: Int) = "$CSI?${mode}h"

internal fun decrst(mode: Int) = "$CSI?${mode}l"

internal const val IND = "\u001bD"
internal const val NEL = "\u001bE"
internal const val RI = "\u001bM"
internal const val DECALN = "\u001b#8"

/**
 * vttest writes through the tty, whose line discipline turns "\n" into CR LF (ONLCR). The tests send what the tty
 * would hand the terminal.
 */
internal fun tty(text: String) = text.replace("\n", "\r\n")

/**
 * Compares the screen with a golden dump: one line per row, trailing blanks cut, rows missing at the end are empty.
 * Each golden row starts with `|`, so leading blanks stay visible in the source.
 */
internal fun Terminal.assertScreen(golden: String) {
    val expected = golden.trimMargin("|").lines().map { it.trimEnd() }
    val actual = screenText().lines()
    val padded = expected + List((rows - expected.size).coerceAtLeast(0)) { "" }
    if (padded != actual) {
        fail("screen differs\n--- expected\n${padded.joinToString("\n") { "|$it" }}\n--- actual\n${actual.joinToString("\n") { "|$it" }}")
    }
}

/** The structural invariants every input must keep. */
internal fun Terminal.checkInvariants(scrollbackCapacity: Int = TerminalLimits.DEFAULT_SCROLLBACK) {
    assertTrue(cursorRow in 0 until rows, "cursor row $cursorRow outside $rows rows")
    assertTrue(cursorColumn in 0 until columns, "cursor column $cursorColumn outside $columns columns")
    assertTrue(scrollbackSize in 0..scrollbackCapacity, "scrollback $scrollbackSize over $scrollbackCapacity")
    for (index in -scrollbackSize until rows) {
        val line = line(index)
        assertEquals(columns, line.columns, "line $index has ${line.columns} cells, the terminal $columns columns")
        for (column in 0 until line.columns) {
            val style = line.style(column)
            if (style.isWide) {
                assertTrue(
                    column + 1 < line.columns && line.style(column + 1).isWideContinuation,
                    "wide head without tail at $index:$column",
                )
            }
            if (style.isWideContinuation) {
                assertTrue(column > 0 && line.style(column - 1).isWide, "wide tail without head at $index:$column")
            }
            val marks = line.combiningMarks(column)
            if (marks != null) assertTrue(marks.size <= TerminalLimits.MAX_COMBINING_MARKS, "too many marks at $index:$column")
        }
        assertTrue(line.markPairs <= line.columns, "line $index has ${line.markPairs} marks")
        for (pair in 0 until line.markPairs) {
            assertTrue(line.markColumn(pair) in 0 until line.columns, "mark $pair of line $index outside the line")
            if (pair > 0) assertTrue(line.markColumn(pair - 1) <= line.markColumn(pair), "marks of line $index not sorted")
        }
    }
}
