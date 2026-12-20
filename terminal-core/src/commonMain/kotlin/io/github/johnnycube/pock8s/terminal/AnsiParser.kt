package io.github.johnnycube.pock8s.terminal

/** What the parser recognised. The emulator implements it; tests record it. */
internal interface ParserHandler {
    /** A graphic character. */
    fun print(codePoint: Int)

    /** A C0 or C1 control. */
    fun execute(code: Int)

    /**
     * A control sequence. [prefix] is the private marker (`?`, `>`, `<`, `=`) or 0; [intermediates] packs up to two
     * intermediate bytes, the first in the higher byte. The parameters stay valid only during the call.
     */
    fun csiDispatch(params: CsiParams, prefix: Int, intermediates: Int, final: Int)

    fun escDispatch(intermediates: Int, final: Int)

    /** An OSC string ended. Only its command number is known, -1 when it had none; the payload is never kept. */
    fun oscDispatch(command: Int)
}

/** The parameters of one control sequence, reused by the parser for every sequence. */
internal class CsiParams {
    private val values = IntArray(TerminalLimits.MAX_PARAMS)

    /** Bit i is set when parameter i followed a colon: a sub-parameter of the one before (ITU T.416, SGR 38:2). */
    private var subMask = 0

    var count: Int = 0
        private set

    /** The parameter, or [default] when it is missing or 0, which mean the same for every sequence but SGR. */
    fun get(index: Int, default: Int): Int {
        val value = raw(index)
        return if (value == 0) default else value
    }

    fun raw(index: Int): Int = if (index < count) values[index] else 0

    fun isSub(index: Int): Boolean = index in 1 until count && (subMask ushr index) and 1 == 1

    internal fun clear() {
        count = 0
        subMask = 0
        values[0] = 0
    }

    internal fun digit(digit: Int) {
        if (count == 0) count = 1
        val index = count - 1
        val value = values[index]
        values[index] = if (value >= TerminalLimits.MAX_PARAM_VALUE / 10) TerminalLimits.MAX_PARAM_VALUE else value * 10 + digit
    }

    internal fun separator(colon: Boolean) {
        if (count == 0) count = 1
        if (count >= TerminalLimits.MAX_PARAMS) {
            // Further parameters are dropped. Writing into the last slot keeps the parser busy but bounded.
            values[TerminalLimits.MAX_PARAMS - 1] = 0
            return
        }
        values[count] = 0
        if (colon) subMask = subMask or (1 shl count)
        count++
    }

    override fun toString(): String = (0 until count).joinToString(";") { values[it].toString() }
}

/**
 * The state machine of Paul Williams' "A parser for DEC's ANSI-compatible video terminals" (vt100.net/emu/dec_ansi_parser),
 * fed with code points instead of bytes because UTF-8 is decoded first. Two documented changes, both as xterm does it:
 * a colon separates sub-parameters instead of sending the sequence to CSI IGNORE, and BEL ends an OSC string as ST does.
 * Code points from U+00A0 on print in GROUND and are ignored in every other state but the string states.
 *
 * Nothing here allocates while parsing: parameters, intermediates and the OSC command number live in fixed fields, the
 * payloads of OSC, DCS, SOS, PM and APC strings are skipped, so an unterminated string costs no memory.
 */
internal class AnsiParser(private val handler: ParserHandler) {
    private var state = GROUND
    private val params = CsiParams()
    private var prefix = 0
    private var intermediates = 0
    private var intermediateCount = 0
    private var oscCommand = 0
    private var oscDigits = 0

    fun reset() {
        state = GROUND
        clear()
    }

    fun advance(cp: Int) {
        // Transitions from "anywhere".
        when (cp) {
            0x18, 0x1A -> {
                handler.execute(cp)
                state = GROUND
                return
            }
            0x1B -> {
                leaveString()
                clear()
                state = ESCAPE
                return
            }
        }
        if (cp in 0x80..0x9F) {
            anywhereC1(cp)
            return
        }
        when (state) {
            GROUND -> ground(cp)
            ESCAPE -> escape(cp)
            ESCAPE_INTERMEDIATE -> escapeIntermediate(cp)
            CSI_ENTRY -> csiEntry(cp)
            CSI_PARAM -> csiParam(cp)
            CSI_INTERMEDIATE -> csiIntermediate(cp)
            CSI_IGNORE -> if (isC0(cp)) {
                handler.execute(cp)
            } else if (cp in 0x40..0x7E) {
                state = GROUND
            }
            DCS_ENTRY -> dcsEntry(cp)
            DCS_PARAM -> dcsParam(cp)
            DCS_INTERMEDIATE -> dcsIntermediate(cp)
            DCS_PASSTHROUGH, DCS_IGNORE, SOS_PM_APC_STRING -> Unit
            OSC_STRING -> osc(cp)
        }
    }

    private fun anywhereC1(cp: Int) {
        leaveString()
        when (cp) {
            0x90 -> {
                clear()
                state = DCS_ENTRY
            }
            0x9B -> {
                clear()
                state = CSI_ENTRY
            }
            0x9D -> {
                clear()
                state = OSC_STRING
            }
            0x98, 0x9E, 0x9F -> state = SOS_PM_APC_STRING
            0x9C -> state = GROUND
            else -> {
                handler.execute(cp)
                state = GROUND
            }
        }
    }

    /** Leaving OSC STRING by ST, ESC or a C1 control ends the string, as Williams' osc_end does. */
    private fun leaveString() {
        if (state == OSC_STRING) {
            state = GROUND
            handler.oscDispatch(oscNumber())
        }
    }

    private fun ground(cp: Int) {
        when {
            cp >= 0x20 && cp != 0x7F -> handler.print(cp)
            isC0(cp) -> handler.execute(cp)
        }
    }

    private fun escape(cp: Int) {
        when (cp) {
            in 0x20..0x2F -> {
                collect(cp)
                state = ESCAPE_INTERMEDIATE
            }
            0x5B -> {
                clear()
                state = CSI_ENTRY
            }
            0x5D -> {
                clear()
                state = OSC_STRING
            }
            0x50 -> {
                clear()
                state = DCS_ENTRY
            }
            0x58, 0x5E, 0x5F -> state = SOS_PM_APC_STRING
            in 0x30..0x7E -> {
                state = GROUND
                handler.escDispatch(intermediates, cp)
            }
            else -> if (isC0(cp)) handler.execute(cp)
        }
    }

    private fun escapeIntermediate(cp: Int) {
        when (cp) {
            in 0x20..0x2F -> collect(cp)
            in 0x30..0x7E -> {
                state = GROUND
                if (intermediateCount <= TerminalLimits.MAX_INTERMEDIATES) handler.escDispatch(intermediates, cp)
            }
            else -> if (isC0(cp)) handler.execute(cp)
        }
    }

    private fun csiEntry(cp: Int) {
        when (cp) {
            in 0x30..0x39 -> {
                params.digit(cp - 0x30)
                state = CSI_PARAM
            }
            0x3A, 0x3B -> {
                params.separator(colon = cp == 0x3A)
                state = CSI_PARAM
            }
            in 0x3C..0x3F -> {
                prefix = cp
                state = CSI_PARAM
            }
            else -> csiCommon(cp)
        }
    }

    private fun csiParam(cp: Int) {
        when (cp) {
            in 0x30..0x39 -> params.digit(cp - 0x30)
            0x3A, 0x3B -> params.separator(colon = cp == 0x3A)
            in 0x3C..0x3F -> state = CSI_IGNORE
            else -> csiCommon(cp)
        }
    }

    private fun csiIntermediate(cp: Int) {
        if (cp in 0x30..0x3F) state = CSI_IGNORE else csiCommon(cp)
    }

    private fun csiCommon(cp: Int) {
        when (cp) {
            in 0x20..0x2F -> {
                collect(cp)
                state = CSI_INTERMEDIATE
            }
            in 0x40..0x7E -> {
                state = GROUND
                if (intermediateCount <= TerminalLimits.MAX_INTERMEDIATES) handler.csiDispatch(params, prefix, intermediates, cp)
            }
            else -> if (isC0(cp)) handler.execute(cp)
        }
    }

    private fun dcsEntry(cp: Int) {
        when (cp) {
            in 0x30..0x39, 0x3B -> state = DCS_PARAM
            0x3A -> state = DCS_IGNORE
            in 0x3C..0x3F -> state = DCS_PARAM
            else -> dcsCommon(cp)
        }
    }

    private fun dcsParam(cp: Int) {
        when (cp) {
            in 0x30..0x39, 0x3B -> Unit
            0x3A, in 0x3C..0x3F -> state = DCS_IGNORE
            else -> dcsCommon(cp)
        }
    }

    private fun dcsIntermediate(cp: Int) {
        if (cp in 0x30..0x3F) state = DCS_IGNORE else dcsCommon(cp)
    }

    /** No DCS is supported (no DECRQSS, no sixel), so a hooked string is passed through to nowhere. */
    private fun dcsCommon(cp: Int) {
        when (cp) {
            in 0x20..0x2F -> state = DCS_INTERMEDIATE
            in 0x40..0x7E -> state = DCS_PASSTHROUGH
        }
    }

    private fun osc(cp: Int) {
        when {
            cp == 0x07 -> {
                state = GROUND
                handler.oscDispatch(oscNumber())
            }
            cp < 0x20 -> Unit
            cp in 0x30..0x39 && oscDigits >= 0 -> {
                if (oscDigits < TerminalLimits.MAX_OSC_COMMAND_DIGITS) {
                    oscCommand = oscCommand * 10 + (cp - 0x30)
                    oscDigits++
                } else {
                    oscDigits = OSC_NOT_NUMERIC
                }
            }
            cp == 0x3B && oscDigits > 0 -> oscDigits = OSC_DONE
            oscDigits >= 0 -> oscDigits = OSC_NOT_NUMERIC
        }
    }

    private fun oscNumber(): Int = if (oscDigits > 0 || oscDigits == OSC_DONE) oscCommand else -1

    private fun collect(cp: Int) {
        intermediateCount++
        if (intermediateCount <= TerminalLimits.MAX_INTERMEDIATES) intermediates = (intermediates shl 8) or cp
    }

    private fun clear() {
        params.clear()
        prefix = 0
        intermediates = 0
        intermediateCount = 0
        oscCommand = 0
        oscDigits = 0
    }

    private fun isC0(cp: Int) = cp < 0x20

    private companion object {
        const val GROUND = 0
        const val ESCAPE = 1
        const val ESCAPE_INTERMEDIATE = 2
        const val CSI_ENTRY = 3
        const val CSI_PARAM = 4
        const val CSI_INTERMEDIATE = 5
        const val CSI_IGNORE = 6
        const val DCS_ENTRY = 7
        const val DCS_PARAM = 8
        const val DCS_INTERMEDIATE = 9
        const val DCS_PASSTHROUGH = 10
        const val DCS_IGNORE = 11
        const val OSC_STRING = 12
        const val SOS_PM_APC_STRING = 13

        /** OSC command states besides a digit count: the number ended with `;`, or the string has no number. */
        const val OSC_DONE = -2
        const val OSC_NOT_NUMERIC = -1
    }
}
