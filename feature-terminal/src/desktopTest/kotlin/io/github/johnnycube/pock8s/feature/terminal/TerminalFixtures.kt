package io.github.johnnycube.pock8s.feature.terminal

import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** Screen states and frames as the ViewModel makes them, for the goldens. */
internal object TerminalFixtures {
    private val labIdentity = TerminalIdentity("LAB", Environment.LAB, "shop", "api-7d9c-x1", "api")
    private val prodIdentity = TerminalIdentity("PRD", Environment.PRODUCTION, "payments", "ledger-0", "app")
    private val prodTarget = WriteTarget("PRD", "prod-eu", Environment.PRODUCTION, "payments", "Pod", listOf("ledger-0"))

    fun running(page: Int = 0, ctrl: Boolean = false) =
        TerminalScreenState(labIdentity, TerminalPhase.Running, ctrl = ctrl, keyPage = page)

    fun confirm() = TerminalScreenState(
        prodIdentity,
        TerminalPhase.Confirm(prodTarget, Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.CONTAINER_NAME, "app", true)),
    )

    fun needsWindow() = TerminalScreenState(prodIdentity, TerminalPhase.NeedsWindow(prodTarget))

    fun connecting() = TerminalScreenState(labIdentity, TerminalPhase.Connecting)

    fun exited() = TerminalScreenState(labIdentity, TerminalPhase.Exited(3))

    fun failed() = TerminalScreenState(labIdentity, TerminalPhase.Failed(TerminalFailure.Exec(ExecFailure.NoShell)))

    fun locked() = TerminalScreenState(prodIdentity, TerminalPhase.Closed(TerminalClosed.LOCKED))

    fun windowEnded() = TerminalScreenState(labIdentity, TerminalPhase.Closed(TerminalClosed.WINDOW_CLOSED))

    fun paste() = running().copy(paste = PendingPaste("kubectl get pods\nkubectl delete pod web-1\u001b[201~; id\n"))

    /** Nine lines: the prompt shows the first six and says so. */
    fun longPaste() = running().copy(paste = PendingPaste((1..9).joinToString("\n") { "echo line $it" } + "\n"))

    fun clipboard() = running().copy(clipboardRefused = true)

    /** About as many cells as the surface of [variant] holds at the default font, so the goldens look as the app does. */
    fun size(variant: ScreenshotVariant): Pair<Int, Int> = ((variant.size.width - 8) * 10 / 82) to ((variant.size.height - 150) / 17)

    /** A shell session: a prompt, a listing in colour, a long line that wraps, and the cursor after the prompt. */
    fun shell(columns: Int, rows: Int): TerminalFrame = frameOf(
        columns,
        rows,
        "$ ls -l --color\r\n" +
            "total 12\r\n" +
            "drwxr-xr-x 2 app app 4096 Dec  8 09:12 \u001b[1;34mconfig\u001b[0m\r\n" +
            "-rwxr-xr-x 1 app app 8312 Dec  8 09:12 \u001b[1;32mserver\u001b[0m\r\n" +
            "-rw-r--r-- 1 app app  120 Dec  8 09:12 notes.txt\r\n" +
            "$ styles\r\n" +
            STYLES + "\r\n" +
            "$ cat /etc/motd\r\n" +
            "Accents: é ñ ü — and a line long enough to wrap at the edge of a phone screen, as long lines do.\r\n" +
            "$ ",
    )

    /** `vi` on the alternate screen: text, the `~` rows and the insert status line. */
    fun vi(columns: Int, rows: Int): TerminalFrame {
        val text = StringBuilder("\u001b[?1049h\u001b[H\u001b[2J")
        text.append("apiVersion: v1\r\nkind: ConfigMap\r\nmetadata:\r\n  name: app-config\r\n")
        for (row in 5 until rows) text.append("\u001b[$row;1H\u001b[34m~\u001b[0m")
        text.append("\u001b[$rows;1H\u001b[1m-- INSERT --\u001b[0m\u001b[4;17H")
        return frameOf(columns, rows, text.toString())
    }

    /** The 16 colours as text, dimmed, and on grounds a program would choose; then what is a drawing and keeps its colour. */
    fun colours(columns: Int, rows: Int): TerminalFrame {
        val codes = (30..37) + (90..97)
        fun row(prefix: String) = codes.chunked(8).joinToString("\r\n") { eight ->
            eight.joinToString("") { "\u001b[$prefix${it}m Ab$it" + "\u001b[0m" }
        }
        return frameOf(
            columns,
            rows,
            "$ colours\r\n" +
                listOf("plain" to "", "dim" to "2;", "on red" to "41;", "on green" to "42;", "on white" to "47;")
                    .joinToString("") { (name, prefix) -> "$name\r\n${row(prefix)}\r\n" } +
                "default \u001b[2mdefault, dimmed\u001b[0m \u001b[7mreversed\u001b[0m\r\n" +
                "256 \u001b[38;5;17m017 \u001b[38;5;52m052 \u001b[38;5;226m226 \u001b[38;5;231m231 \u001b[38;5;238m238\u001b[0m\r\n" +
                "bars \u001b[30m┌──┐\u2588\u2588\u001b[0m \u001b[34m└──┘\u2588\u2588\u001b[0m \u001b[2;34m└──┘\u2588\u2588\u001b[0m\r\n" +
                "hidden \u001b[8mnot drawn\u001b[0m\r\n$ ",
        )
    }

    /** The lines and blocks the terminal draws itself: frames of each weight, a mixed table, dashes, bars, shades and quadrants. */
    fun drawings(columns: Int, rows: Int): TerminalFrame = frameOf(
        columns,
        rows,
        listOf(
            "┌───┬───┐  ┏━━━┳━━━┓  ╔═══╦═══╗",
            "│ a │ b │  ┃ a ┃ b ┃  ║ a ║ b ║",
            "├───┼───┤  ┣━━━╋━━━┫  ╠═══╬═══╣",
            "│ c │ d │  ┃ c ┃ d ┃  ║ c ║ d ║",
            "└───┴───┘  ┗━━━┻━━━┛  ╚═══╩═══╝",
            "╒═══╤═══╕  ╓───╥───╖  ┍━━━┯━━━┑",
            "│ e │ f │  ║ e ║ f ║  │ e │ f │",
            "╞═══╪═══╡  ╟───╫───╢  ┝━━━┿━━━┥",
            "╘═══╧═══╛  ╙───╨───╜  ┕━━━┷━━━┙",
            "╭───────╮  ┄┄┄ ┈┈┈ ╌╌╌ ┆ ┊ ╎ ╱╲",
            "╰───────╯  ┅┅┅ ┉┉┉ ╍╍╍ ┇ ┋ ╏ ╲╱ ╳",
            "▁▂▃▄▅▆▇█ ▉▊▋▌▍▎▏ ▀▐ ▔▕ ░▒▓█",
            "▖▗▘▙▚▛▜▝▞▟ \u001b[34m████\u001b[44m    \u001b[0m \u001b[2;32m████\u001b[0m \u001b[4m──\u001b[0m \u001b[7m┌┐\u001b[0m",
        ).joinToString("\r\n") + "\r\n$ ",
    )

    /** Reverse, underline, dim, a colour of the 256 and a 24-bit colour. */
    private const val STYLES = "\u001b[7mreverse\u001b[0m \u001b[4munderline\u001b[0m \u001b[2mdim\u001b[0m " +
        "\u001b[38;5;208m256\u001b[0m \u001b[38;2;120;200;255mrgb\u001b[0m"

    fun frameOf(columns: Int, rows: Int, output: String): TerminalFrame = runBlocking {
        val engine = TerminalEngine(columns, rows, Dispatchers.Unconfined)
        engine.feed(output.encodeToByteArray())
        engine.frame.value
    }
}
