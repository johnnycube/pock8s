package io.github.johnnycube.pock8s.terminal

/**
 * Every bound of the emulator in one place. The bytes come from a program in a pod, which may be hostile, so no input
 * can make a buffer, a loop or a count grow past these values (docs/decisions/0004, "Hostile input").
 */
object TerminalLimits {
    /** The scrollback of a new terminal, the same as the log ring of the log viewer. */
    const val DEFAULT_SCROLLBACK: Int = 5_000

    /** The largest scrollback a caller may ask for. */
    const val MAX_SCROLLBACK: Int = 100_000

    /**
     * The scrollback never holds more cells than this, so a wide screen keeps fewer lines: 5,000 lines up to 400
     * columns, 2,000 lines at 1,000 columns. About 24 MB of cells, plus at most one combining mark per cell.
     */
    const val MAX_SCROLLBACK_CELLS: Int = 2_000_000

    /** Size bounds. A phone in landscape at the smallest font shows about 200 columns. */
    const val MAX_COLUMNS: Int = 1_000
    const val MAX_ROWS: Int = 500

    /** Parameters of one control sequence. Further parameters are dropped. */
    const val MAX_PARAMS: Int = 32

    /** A larger parameter value is clamped. No sequence needs more; a count larger than the screen is clamped anyway. */
    const val MAX_PARAM_VALUE: Int = 65_535

    /** Intermediate bytes of one sequence. A sequence with more is ignored, as Paul Williams' parser says. */
    const val MAX_INTERMEDIATES: Int = 2

    /**
     * Combining marks kept on one cell. Further marks are dropped, so "zalgo" text cannot grow a cell. A line keeps at
     * most as many marks as it has cells.
     */
    const val MAX_COMBINING_MARKS: Int = 8

    /**
     * Report bytes one [Terminal.write] sends at most. Reports past this are dropped, so a flood of queries cannot make
     * the terminal send more than this per write, however short the queries (a DECREQTPARM of 3 bytes is answered
     * with 20).
     */
    const val MAX_REPLY_BYTES_PER_WRITE: Int = 4_096

    /** Digits read of an OSC command number. The payload of an OSC string is never stored. */
    const val MAX_OSC_COMMAND_DIGITS: Int = 5
}
