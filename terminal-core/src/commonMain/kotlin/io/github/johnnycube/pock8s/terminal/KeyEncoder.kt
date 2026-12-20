package io.github.johnnycube.pock8s.terminal

/** The terminal modes that change what a key sends. Read them from [Terminal.inputModes] for every key. */
data class InputModes(
    /** DECCKM: arrows, Home and End send SS3 sequences, as `less` and `vi` ask for. */
    val applicationCursorKeys: Boolean = false,
    /** DECKPAM. Kept for a future keypad; the key row has none. */
    val applicationKeypad: Boolean = false,
    /** Mode 2004: a paste is wrapped in ESC [200~ and ESC [201~, so the shell does not run it line by line. */
    val bracketedPaste: Boolean = false,
    /** LNM: Enter sends CR LF. */
    val newLineMode: Boolean = false,
)

/** A key that is not a character: the key row's and a hardware keyboard's. */
enum class TerminalKey {
    Enter,
    Tab,
    Backspace,
    Escape,
    Up,
    Down,
    Left,
    Right,
    Home,
    End,
    PageUp,
    PageDown,
    Insert,
    Delete,
    F1,
    F2,
    F3,
    F4,
    F5,
    F6,
    F7,
    F8,
    F9,
    F10,
    F11,
    F12,
}

/** Modifiers held with a key. The key row's sticky Ctrl and Alt end up here. */
data class KeyModifiers(val ctrl: Boolean = false, val alt: Boolean = false, val shift: Boolean = false) {
    /** The xterm modifier parameter: 1 plus 1 for Shift, 2 for Alt, 4 for Ctrl. */
    internal val xtermParameter: Int get() = 1 + (if (shift) 1 else 0) + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)
    internal val any: Boolean get() = ctrl || alt || shift

    companion object {
        val None: KeyModifiers = KeyModifiers()
    }
}

/**
 * Turns keys, typed text and pastes into the bytes xterm sends, so a shell, `vi` and `less` in the pod understand them.
 * Alt is sent as an ESC before the key (xterm's `metaSendsEscape`).
 */
object KeyEncoder {
    private const val ESC = "\u001b"

    fun encode(key: TerminalKey, modifiers: KeyModifiers = KeyModifiers.None, modes: InputModes = InputModes()): ByteArray {
        val text = when (key) {
            TerminalKey.Enter -> if (modes.newLineMode) "\r\n" else "\r"
            // Back tab is a sequence without a modifier parameter, so Alt goes in front of it, as xterm sends it.
            TerminalKey.Tab -> if (modifiers.shift) return "${if (modifiers.alt) ESC else ""}$ESC[Z".encodeToByteArray() else "\t"
            TerminalKey.Backspace -> if (modifiers.ctrl) "\b" else "\u007f"
            TerminalKey.Escape -> ESC
            TerminalKey.Up -> cursorKey('A', modifiers, modes)
            TerminalKey.Down -> cursorKey('B', modifiers, modes)
            TerminalKey.Right -> cursorKey('C', modifiers, modes)
            TerminalKey.Left -> cursorKey('D', modifiers, modes)
            TerminalKey.Home -> cursorKey('H', modifiers, modes)
            TerminalKey.End -> cursorKey('F', modifiers, modes)
            TerminalKey.Insert -> tilde(2, modifiers)
            TerminalKey.Delete -> tilde(3, modifiers)
            TerminalKey.PageUp -> tilde(5, modifiers)
            TerminalKey.PageDown -> tilde(6, modifiers)
            TerminalKey.F1 -> function('P', modifiers)
            TerminalKey.F2 -> function('Q', modifiers)
            TerminalKey.F3 -> function('R', modifiers)
            TerminalKey.F4 -> function('S', modifiers)
            TerminalKey.F5 -> tilde(15, modifiers)
            TerminalKey.F6 -> tilde(17, modifiers)
            TerminalKey.F7 -> tilde(18, modifiers)
            TerminalKey.F8 -> tilde(19, modifiers)
            TerminalKey.F9 -> tilde(20, modifiers)
            TerminalKey.F10 -> tilde(21, modifiers)
            TerminalKey.F11 -> tilde(23, modifiers)
            TerminalKey.F12 -> tilde(24, modifiers)
        }
        // Keys that send a sequence carry Alt in it; single-byte keys get the ESC prefix.
        val prefixAlt = modifiers.alt && !text.startsWith("$ESC[") && !text.startsWith("${ESC}O")
        return (if (prefixAlt) ESC + text else text).encodeToByteArray()
    }

    /**
     * A typed character. With Ctrl, letters and `@[\]^_?/` become their control codes, as do space and the digits
     * 2 to 8 (xterm's legacy mapping); other characters are sent as they are.
     */
    fun encodeChar(codePoint: Int, modifiers: KeyModifiers = KeyModifiers.None): ByteArray {
        val control = if (modifiers.ctrl) controlCode(codePoint) else -1
        val builder = StringBuilder()
        if (modifiers.alt) builder.append(ESC)
        if (control >= 0) builder.append(control.toChar()) else builder.appendCodePointCompat(codePoint)
        return builder.toString().encodeToByteArray()
    }

    /**
     * Pasted text. ESC and the other control characters but tab, newline and carriage return are dropped, so a paste
     * can neither end the bracket early (ESC [201~) nor send keys of its own; newlines become carriage returns, as
     * a typed Enter would.
     */
    fun encodePaste(text: String, modes: InputModes = InputModes()): ByteArray {
        val builder = StringBuilder(text.length + 12)
        if (modes.bracketedPaste) builder.append("$ESC[200~")
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                char == '\r' && index + 1 < text.length && text[index + 1] == '\n' -> {
                    builder.append('\r')
                    index++
                }
                char == '\n' || char == '\r' -> builder.append('\r')
                char == '\t' -> builder.append('\t')
                char.code < 0x20 || char.code == 0x7F || char.code in 0x80..0x9F -> Unit
                else -> builder.append(char)
            }
            index++
        }
        if (modes.bracketedPaste) builder.append("$ESC[201~")
        return builder.toString().encodeToByteArray()
    }

    private fun controlCode(codePoint: Int): Int = when (codePoint) {
        in 'a'.code..'z'.code -> codePoint - 'a'.code + 1
        in '@'.code..'_'.code -> codePoint - '@'.code
        ' '.code, '2'.code -> 0
        in '3'.code..'7'.code -> codePoint - '3'.code + 0x1B
        '8'.code, '?'.code -> 0x7F
        '/'.code -> 0x1F
        else -> -1
    }

    private fun cursorKey(final: Char, modifiers: KeyModifiers, modes: InputModes): String = when {
        modifiers.any -> "$ESC[1;${modifiers.xtermParameter}$final"
        modes.applicationCursorKeys -> "${ESC}O$final"
        else -> "$ESC[$final"
    }

    private fun tilde(number: Int, modifiers: KeyModifiers): String =
        if (modifiers.any) "$ESC[$number;${modifiers.xtermParameter}~" else "$ESC[$number~"

    private fun function(final: Char, modifiers: KeyModifiers): String =
        if (modifiers.any) "$ESC[1;${modifiers.xtermParameter}$final" else "${ESC}O$final"
}
