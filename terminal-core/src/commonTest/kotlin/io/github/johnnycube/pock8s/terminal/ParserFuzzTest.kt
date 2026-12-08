package io.github.johnnycube.pock8s.terminal

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Feeds random and half-structured input with fixed seeds, so a failure reproduces. Every input must leave the
 * terminal consistent: cursor on screen, every line as wide as the screen, no half of a wide character, bounded
 * scrollback and marks, and only fixed reports.
 */
class ParserFuzzTest {
    private val pieces = listOf(
        "\u001b", "\u001b[", "\u001b]", "\u001bP", "\u001b_", "\u001b(", "\u001b#", "\u009b", "\u009d", "\u009c", "\u0007",
        "\u0018", "\u001a", "\r", "\n", "\b", "\t", "\u000e", "\u000f", ";", ":", "?", ">", "!", " ", "$", "\u001b\\",
        "1049h", "1049l", "47h", "6h", "7l", "m", "H", "J", "K", "L", "M", "@", "P", "X", "S", "T", "r", "b", "c", "n",
        "6n", "38;2;", "38:5:", "4:3", "65535", "99999999", "漢", "🚀", "́", "‍", "️", "é", "a", "Z",
        "\u001b7", "\u001b8", "\u001bc", "\u001b#8", "\u001bM", "\u001bD", "\u001bE", "52;", "8;;", "2;", "\u001b[?2004h",
        "\u001b[?47h", "\u001b[?47l", "\u001b[?1048h", "\u001b[?1048l", "\u001b[?1049h", "\u001b[?1049l", "\u001b[?6h", "\u001b[?6l",
    )

    /** The reviewer's sequences around saved cursors, margins and screens (review of 8 December 2026). */
    private val cursorPieces = listOf(
        "\u001b[6n", "\u001b[?6n", "\u001b[?6h", "\u001b[?6l", "\u001b7", "\u001b8", "\u001b[s", "\u001b[u",
        "\u001b[?1048h", "\u001b[?1048l", "\u001b[?1049h", "\u001b[?1049l", "\u001b[?47h", "\u001b[?47l", "\u001b[?1047h",
        "\u001b[?1047l", "\u001b[5;20r", "\u001b[2;3r", "\u001b[r", "\u001b[10;1H", "\u001b[99B", "\u001b[99A", "\n", "\u001bM",
        "\u001bc", "\u001b[!p", "\u001b[c", "\u001b[>c", "\u001b[5n", "\u001b[x", "\u001b[1x", "x", "\u009b6n", "\u001b[0;0r",
        "\u001b[1;65535r",
    )

    @Test
    fun `random bytes keep the terminal consistent`() {
        repeat(200) { seed ->
            val random = Random(seed)
            val host = RecordingHost()
            val terminal = Terminal(random.nextInt(1, 90), random.nextInt(1, 30), scrollbackLines = 50, host = host)
            repeat(20) {
                terminal.write(random.nextBytes(random.nextInt(0, 512)))
                if (random.nextInt(10) == 0) terminal.resize(random.nextInt(1, 90), random.nextInt(1, 30))
            }
            terminal.checkInvariants(scrollbackCapacity = 50)
            assertFixedReports(host, seed)
        }
    }

    @Test
    fun `half-structured sequences keep the terminal consistent`() {
        repeat(300) { seed ->
            val random = Random(10_000 + seed)
            val host = RecordingHost()
            val terminal = Terminal(random.nextInt(1, 60), random.nextInt(1, 20), scrollbackLines = 30, host = host)
            repeat(40) {
                val text = StringBuilder()
                repeat(random.nextInt(1, 60)) {
                    if (random.nextInt(4) == 0) text.append(random.nextInt(0, 400)) else text.append(pieces.random(random))
                }
                val bytes = text.toString().encodeToByteArray()
                // Split at a random byte, so sequences and characters cross writes.
                val cut = random.nextInt(0, bytes.size + 1)
                terminal.write(bytes, 0, cut)
                terminal.write(bytes, cut, bytes.size - cut)
                when (random.nextInt(15)) {
                    0 -> terminal.resize(random.nextInt(1, 60), random.nextInt(1, 20))
                    1 -> terminal.resize(terminal.columns, random.nextInt(1, 20))
                }
                terminal.checkInvariants(scrollbackCapacity = 30)
            }
            assertFixedReports(host, seed)
        }
    }

    @Test
    fun `saved cursors margins screens and resizes keep the terminal consistent and the reports exact`() {
        repeat(3_000) { seed ->
            val random = Random(seed)
            val host = RecordingHost()
            val terminal = Terminal(random.nextInt(1, 100), random.nextInt(1, 40), scrollbackLines = 20, host = host)
            val log = StringBuilder()
            try {
                repeat(60) {
                    val piece = cursorPieces.random(random)
                    log.append(piece.replace("\u001b", "ESC"))
                    terminal.write(piece)
                    if (random.nextInt(8) == 0) {
                        val columns = if (random.nextBoolean()) terminal.columns else random.nextInt(1, 100)
                        val rows = random.nextInt(1, 40)
                        log.append("<resize $columns x $rows>")
                        terminal.resize(columns, rows)
                    }
                }
                terminal.checkInvariants(scrollbackCapacity = 20)
            } catch (error: Throwable) {
                throw AssertionError("seed $seed: $error after $log", error)
            }
            assertFixedReports(host, seed)
        }
    }

    private fun assertFixedReports(host: RecordingHost, seed: Int) {
        host.replies.forEach { assertTrue(REPORT.matches(it), "seed $seed: unexpected report ${it.replace("\u001b", "ESC")}") }
    }
}
