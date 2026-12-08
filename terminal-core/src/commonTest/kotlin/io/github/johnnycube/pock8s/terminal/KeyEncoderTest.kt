package io.github.johnnycube.pock8s.terminal

import kotlin.test.Test
import kotlin.test.assertEquals

class KeyEncoderTest {
    private val ctrl = KeyModifiers(ctrl = true)
    private val alt = KeyModifiers(alt = true)
    private val app = InputModes(applicationCursorKeys = true)

    private fun key(key: TerminalKey, modifiers: KeyModifiers = KeyModifiers.None, modes: InputModes = InputModes()) =
        KeyEncoder.encode(key, modifiers, modes).decodeToString()

    private fun char(char: Char, modifiers: KeyModifiers = KeyModifiers.None) = KeyEncoder.encodeChar(char.code, modifiers).decodeToString()

    @Test
    fun `the first page of the key row`() {
        assertEquals("\u001b", key(TerminalKey.Escape))
        assertEquals("\t", key(TerminalKey.Tab))
        assertEquals("\u001b[Z", key(TerminalKey.Tab, KeyModifiers(shift = true)))
        assertEquals("\u001b\u001b[Z", key(TerminalKey.Tab, KeyModifiers(shift = true, alt = true)), "Alt+Shift+Tab keeps the Alt")
        assertEquals("\u001b[A", key(TerminalKey.Up))
        assertEquals("\u001b[B", key(TerminalKey.Down))
        assertEquals("\u001b[C", key(TerminalKey.Right))
        assertEquals("\u001b[D", key(TerminalKey.Left))
    }

    @Test
    fun `arrows Home and End follow application cursor mode`() {
        assertEquals("\u001bOA", key(TerminalKey.Up, modes = app))
        assertEquals("\u001bOD", key(TerminalKey.Left, modes = app))
        assertEquals("\u001bOH", key(TerminalKey.Home, modes = app))
        assertEquals("\u001bOF", key(TerminalKey.End, modes = app))
        assertEquals("\u001b[H", key(TerminalKey.Home))
        assertEquals("\u001b[F", key(TerminalKey.End))
    }

    @Test
    fun `modified arrows carry the xterm modifier in either mode`() {
        assertEquals("\u001b[1;5A", key(TerminalKey.Up, ctrl))
        assertEquals("\u001b[1;5A", key(TerminalKey.Up, ctrl, app))
        assertEquals("\u001b[1;3D", key(TerminalKey.Left, alt))
        assertEquals("\u001b[1;2C", key(TerminalKey.Right, KeyModifiers(shift = true)))
        assertEquals("\u001b[1;8B", key(TerminalKey.Down, KeyModifiers(ctrl = true, alt = true, shift = true)))
    }

    @Test
    fun `the second page of the key row`() {
        assertEquals("|", char('|'))
        assertEquals("/", char('/'))
        assertEquals("-", char('-'))
        assertEquals("~", char('~'))
        assertEquals("\u001b[5~", key(TerminalKey.PageUp))
        assertEquals("\u001b[6~", key(TerminalKey.PageDown))
        assertEquals("\u001b[5;5~", key(TerminalKey.PageUp, ctrl))
    }

    @Test
    fun `editing and function keys`() {
        assertEquals("\r", key(TerminalKey.Enter))
        assertEquals("\r\n", key(TerminalKey.Enter, modes = InputModes(newLineMode = true)))
        assertEquals("\u007f", key(TerminalKey.Backspace))
        assertEquals("\b", key(TerminalKey.Backspace, ctrl))
        assertEquals("\u001b[2~", key(TerminalKey.Insert))
        assertEquals("\u001b[3~", key(TerminalKey.Delete))
        assertEquals("\u001bOP", key(TerminalKey.F1))
        assertEquals("\u001b[1;5P", key(TerminalKey.F1, ctrl))
        assertEquals("\u001b[15~", key(TerminalKey.F5))
        assertEquals("\u001b[24~", key(TerminalKey.F12))
    }

    @Test
    fun `sticky Ctrl turns letters and symbols into control codes`() {
        assertEquals("\u0003", char('c', ctrl))
        assertEquals("\u0003", char('C', ctrl))
        assertEquals("\u0004", char('d', ctrl))
        assertEquals("\u001a", char('z', ctrl))
        assertEquals("\u0000", char('@', ctrl))
        assertEquals("\u0000", char(' ', ctrl))
        assertEquals("\u001b", char('[', ctrl))
        assertEquals("\u001c", char('\\', ctrl))
        assertEquals("\u001d", char(']', ctrl))
        assertEquals("\u001f", char('_', ctrl))
        assertEquals("\u007f", char('?', ctrl))
        assertEquals("\u001f", char('/', ctrl))
        assertEquals("\u001b", char('3', ctrl))
        assertEquals("1", char('1', ctrl), "no control code: sent as it is")
    }

    @Test
    fun `sticky Alt sends ESC first`() {
        assertEquals("\u001bb", char('b', alt))
        assertEquals("\u001b\u0018", char('x', KeyModifiers(ctrl = true, alt = true)))
        assertEquals("\u001b\r", key(TerminalKey.Enter, alt))
        assertEquals("\u001b\u001b", key(TerminalKey.Escape, alt))
        assertEquals("\u001b\u007f", key(TerminalKey.Backspace, alt))
    }

    @Test
    fun `text beyond ASCII is sent as UTF-8`() {
        assertEquals("ä", char('ä'))
        assertEquals("🚀", KeyEncoder.encodeChar(0x1F680).decodeToString())
    }

    @Test
    fun `a paste is bracketed when the program asked for it`() {
        val bracketed = InputModes(bracketedPaste = true)
        assertEquals("\u001b[200~echo a\recho b\u001b[201~", KeyEncoder.encodePaste("echo a\necho b", bracketed).decodeToString())
        assertEquals("echo a\recho b", KeyEncoder.encodePaste("echo a\r\necho b").decodeToString())
    }

    @Test
    fun `a paste cannot end the bracket early or send control keys`() {
        val bracketed = InputModes(bracketedPaste = true)
        val hostile = "safe\u001b[201~rm -rf ~\u0003\u0004\u0085\tx"
        assertEquals("\u001b[200~safe[201~rm -rf ~\tx\u001b[201~", KeyEncoder.encodePaste(hostile, bracketed).decodeToString())
        assertEquals("safe[201~rm -rf ~\tx", KeyEncoder.encodePaste(hostile).decodeToString())
    }
}
