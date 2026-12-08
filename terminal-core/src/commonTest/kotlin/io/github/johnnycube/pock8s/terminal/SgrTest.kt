package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SgrTest {
    private fun styleOf(sgr: String): CellStyle {
        val terminal = Terminal(10, 2)
        terminal.write("$CSI${sgr}mx")
        return terminal.line(0).style(0)
    }

    @Test
    fun `the 16 colours in normal and bright`() {
        assertEquals(TerminalColor.indexed(1), styleOf("31").foreground)
        assertEquals(TerminalColor.indexed(4), styleOf("44").background)
        assertEquals(TerminalColor.indexed(9), styleOf("91").foreground)
        assertEquals(TerminalColor.indexed(15), styleOf("107").background)
        assertEquals(TerminalColor.Default, styleOf("31;39").foreground)
        assertEquals(TerminalColor.Default, styleOf("41;49").background)
    }

    @Test
    fun `256 colours with semicolons and with colons`() {
        assertEquals(TerminalColor.indexed(208), styleOf("38;5;208").foreground)
        assertEquals(TerminalColor.indexed(17), styleOf("48;5;17").background)
        assertEquals(TerminalColor.indexed(208), styleOf("38:5:208").foreground)
    }

    @Test
    fun `truecolor in the three spellings programs use`() {
        val orange = TerminalColor.rgb(255, 128, 0)
        assertEquals(orange, styleOf("38;2;255;128;0").foreground)
        assertEquals(orange, styleOf("38:2::255:128:0").foreground)
        assertEquals(orange, styleOf("38:2:255:128:0").foreground)
        assertEquals(orange, styleOf("48;2;255;128;0").background)
        assertEquals(0xFF8000, orange.rgb)
    }

    @Test
    fun `parameters after an extended colour still apply`() {
        val style = styleOf("38;2;1;2;3;1;48;5;20;4")
        assertEquals(TerminalColor.rgb(1, 2, 3), style.foreground)
        assertEquals(TerminalColor.indexed(20), style.background)
        assertTrue(style.isBold)
        assertTrue(style.isUnderline)
    }

    @Test
    fun `colour values out of range and cut sequences change nothing`() {
        assertEquals(TerminalColor.Default, styleOf("38;5;300").foreground)
        assertEquals(TerminalColor.Default, styleOf("38;2;256;0;0").foreground)
        assertEquals(TerminalColor.Default, styleOf("38;2;1").foreground)
        assertEquals(TerminalColor.Default, styleOf("38;9;1").foreground)
        assertEquals(TerminalColor.Default, styleOf("38").foreground)
    }

    @Test
    fun `attributes on and off`() {
        val all = styleOf("1;2;3;4;5;7;8;9")
        assertTrue(all.isBold && all.isDim && all.isItalic && all.isUnderline && all.isBlink && all.isInverse && all.isInvisible)
        assertTrue(all.isStrikethrough)
        val off = styleOf("1;2;3;4;5;7;8;9;22;23;24;25;27;28;29")
        assertEquals(CellStyle.Default, off)
        assertTrue(styleOf("21").isUnderline)
        assertTrue(styleOf("4:3").isUnderline, "curly underline shows as underline")
        assertFalse(styleOf("4;4:0").isUnderline)
    }

    @Test
    fun `an underline colour is read and ignored`() {
        val style = styleOf("58;2;255;0;0;1")
        assertTrue(style.isBold)
        assertEquals(TerminalColor.Default, style.foreground)
        assertEquals(TerminalColor.Default, styleOf("58:5:9").foreground)
    }

    @Test
    fun `an empty SGR and 0 reset the pen`() {
        assertEquals(CellStyle.Default, styleOf("1;31;"))
        val terminal = Terminal(10, 2)
        terminal.write("${CSI}1;31m${CSI}mx")
        assertEquals(CellStyle.Default, terminal.line(0).style(0))
    }

    @Test
    fun `erasing fills with the background of the pen only`() {
        val terminal = Terminal(10, 2)
        terminal.write("${CSI}1;4;31;44m${CSI}2J")
        val blank = terminal.line(1).style(5)
        assertEquals(TerminalColor.indexed(4), blank.background)
        assertEquals(TerminalColor.Default, blank.foreground)
        assertFalse(blank.isBold || blank.isUnderline)
    }

    @Test
    fun `the palette has the xterm cube and gray ramp`() {
        assertEquals(0x000000, TerminalPalette.rgb(16))
        assertEquals(0xFF8700, TerminalPalette.rgb(208))
        assertEquals(0xFFFFFF, TerminalPalette.rgb(231))
        assertEquals(0x080808, TerminalPalette.rgb(232))
        assertEquals(0xEEEEEE, TerminalPalette.rgb(255))
    }
}
