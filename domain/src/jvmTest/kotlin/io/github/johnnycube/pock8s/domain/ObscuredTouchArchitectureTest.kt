package io.github.johnnycube.pock8s.domain

import io.github.johnnycube.pock8s.domain.testing.KotlinSource
import io.github.johnnycube.pock8s.domain.testing.ShippedSources
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A tap that is itself a decision refuses a touch under another app's window (`ObscuredTouchGuard` in `ui-kit`, review
 * M5): every control of [GUARDED] stands inside the guard. A write off production has no sheet, so there the tap that
 * starts it is the confirmation: whoever sends without a sheet is listed too, and its controls belong in [GUARDED].
 */
class ObscuredTouchArchitectureTest {
    private val repository = File(".").canonicalFile.parentFile

    private val sources: Map<String, String> = ShippedSources.files(repository)
        .associate { it.relativeTo(repository).invariantSeparatorsPath to it.readText() }

    @Test
    fun everyControlThatDecidesStandsInsideTheGuard() {
        val problems = GUARDED.flatMap { control ->
            val source = sources.entries.singleOrNull { it.key.endsWith("/${control.file}") }
                ?: return@flatMap listOf("${control.file}: not found, or not one file")
            val code = KotlinSource.code(source.value)
            val guards = guarded(code)
            val uses = Regex(control.use).findAll(code).toList()
            val open = uses.count { use -> guards.none { use.range.first in it } }
            listOfNotNull(
                "${control.file}: ${control.use} occurs ${uses.size} times, not ${control.times}".takeIf { uses.size != control.times },
                "${control.file}: ${control.use} stands outside ObscuredTouchGuard $open times".takeIf { open > 0 },
            )
        }
        assertEquals(emptyList(), problems)
    }

    /** A new way to send without a sheet needs its control in [GUARDED], then its file here. */
    @Test
    fun onlyTheKnownFlowsSendWithoutASheet() {
        val senders = sources.filterValues { SENDS_WITHOUT_A_SHEET.containsMatchIn(KotlinSource.code(it)) }.keys
        assertEquals(
            setOf("ActionFlow.kt", "PortForwardViewModel.kt", "TerminalViewModel.kt"),
            senders.map {
                it.substringAfterLast('/')
            }.toSet(),
        )
    }

    @Test
    fun theScanSeesWhatIsInsideTheGuard() {
        fun inside(code: String) = guarded(code).any { code.indexOf("tap()") in it }
        listOf(
            "ObscuredTouchGuard { tap() }",
            "ObscuredTouchGuard(Modifier.weight(1f, fill = false)) { Row { tap() } }",
            "fun a() = ObscuredTouchGuard(\n    horizontalAlignment = Alignment.End,\n) {\n    tap()\n}",
        ).forEach { assertEquals(true, inside(it), it) }
        listOf(
            "ObscuredTouchGuard { other() }\ntap()",
            "tap()\nObscuredTouchGuard { other() }",
            "import a.ObscuredTouchGuard\nfun a() { tap() }",
            "Row { ObscuredTouchGuard { other() }; tap() }",
        ).forEach { assertEquals(false, inside(it), it) }
    }

    /** One control: [use] is how its file sends the decision, [times] how often. */
    private class Control(val file: String, val use: String, val times: Int = 1)

    private companion object {
        val GUARDED = listOf(
            // The confirmations' own buttons.
            Control("ui/guard/WriteConfirmation.kt", """\bButton\s*\(\s*onClick = onClick"""),
            Control("ui/guard/HoldToConfirm.kt", """(?<!fun )\bHoldButton\("""),
            Control("ui/guard/WriteSnackbars.kt", """onClick = onOpenWindow"""),
            Control("picker/PickerOverlay.kt", """ShellIntent\.OpenWriteWindow\b"""),
            // A write off production goes out with these taps.
            Control("ui/guard/WriteSnackbars.kt", """onClick = onUndo"""),
            Control("ui/action/ActionFlowHost.kt", """ActionEvent\.Next\b"""),
            Control("feature/detail/DetailScreen.kt", """\bWriteButton\(write\b""", times = 2),
            Control("feature/detail/DetailScreen.kt", """DetailIntent\.OpenShell\(""", times = 2),
            Control("feature/resources/ActionSheet.kt", """\bWriteItem\(it\b""", times = 2),
            Control("portforward/PortForwardScreen.kt", """PortForwardIntent\.Start\b"""),
            Control("terminal/TerminalScreen.kt", """TerminalIntent\.Reconnect\b"""),
            Control("terminal/TerminalScreen.kt", """TerminalIntent\.SendPaste\b"""),
            // A paste of one line goes to the shell with this tap, without the question.
            Control("terminal/TerminalScreen.kt", """\bPASTE_TAG, close, onPaste\b"""),
            // A value revealed, a server, a login or a descriptor trusted, another app's request answered.
            Control("detail/reveal/RevealViews.kt", """onClick = onShow"""),
            Control("helm/HelmReleaseScreen.kt", """HelmReleaseIntent\.ShowValues\b"""),
            Control("trust/ServerTrustScreen.kt", """ServerTrustIntent\.Pin\b"""),
            Control("trust/ServerTrustScreen.kt", """ServerTrustIntent\.AcceptChange\b"""),
            Control("login/ClusterLoginScreen.kt", """ClusterLoginIntent\.AllowServer\b"""),
            Control("descriptors/DescriptorsScreen.kt", """DescriptorsIntent\.Trust\b"""),
            Control("shell/OpenClusterOverlay.kt", """ShellIntent\.OpenRequestedCluster\b""", times = 2),
        )

        val SENDS_WITHOUT_A_SHEET = Regex("""(?<!fun )\bconfirmationWithoutSheet\s*\(""")

        /** The bodies of the calls of `ObscuredTouchGuard` in [code], a source without comments and strings. */
        fun guarded(code: String): List<IntRange> = Regex("""\bObscuredTouchGuard\b""").findAll(code).mapNotNull { call ->
            var at = skipSpace(code, call.range.last + 1)
            if (code.getOrNull(at) == '(') at = skipSpace(code, closing(code, at) + 1)
            if (code.getOrNull(at) == '{') at..closing(code, at) else null
        }.toList()

        private fun skipSpace(code: String, from: Int): Int =
            (from until code.length).firstOrNull { !code[it].isWhitespace() } ?: code.length

        /** The index of the bracket that closes the one at [from]. */
        private fun closing(code: String, from: Int): Int {
            var depth = 0
            for (at in from until code.length) {
                when (code[at]) {
                    '(', '{' -> depth++
                    ')', '}' -> if (--depth == 0) return at
                }
            }
            return code.length
        }
    }
}
