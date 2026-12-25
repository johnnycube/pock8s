package io.github.johnnycube.pock8s.ui.speech

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val MI = 1024L * 1024

/** What a screen reader says for the short written forms, with their plural forms. */
@OptIn(ExperimentalTestApi::class)
class SpokenTest {
    /** Reads several texts in one composition: a window per word would take a second each. */
    private fun check(vararg cases: Pair<String?, @Composable () -> String?>) = runDesktopComposeUiTest {
        val spoken = mutableListOf<String?>()
        setContent {
            Pock8sTheme {
                spoken.clear()
                cases.forEach { (_, words) -> spoken += words() }
            }
        }
        waitForIdle()
        assertEquals(cases.map { it.first }, spoken.toList())
    }

    @Test
    fun agesAreWordsAndSecondsBesideAnythingLargerAreLeftOut() = check(
        "1 second" to { spokenAge("1s") },
        "45 seconds" to { spokenAge("45s") },
        "63 minutes" to { spokenAge("63m") },
        "5 minutes" to { spokenAge("5m31s") },
        "3 hours 25 minutes" to { spokenAge("3h25m") },
        "1 day" to { spokenAge("1d") },
        "2 years 1 day" to { spokenAge("2y1d") },
        null to { spokenAge("<unknown>") },
        null to { spokenAge("5m31") },
        null to { spokenAge("web-5m") },
        null to { spokenAge("99999999999999m") },
        "3 hours" to { spokenAge(3.hours + 20.minutes) },
    )

    @Test
    fun usageLatencyAndCountdownSpeakTheirUnits() = check(
        "250 millicores" to { spokenCpu(250_000_000) },
        "1 millicore" to { spokenCpu(1) },
        "980 mebibytes" to { spokenMemory(980 * MI) },
        "1 mebibyte" to { spokenMemory(MI) },
        "8 milliseconds" to { spokenLatency(8) },
        "1 millisecond" to { spokenLatency(1) },
        "4 minutes 32 seconds" to { spokenCountdown(4.minutes + 32.seconds) },
        "2 minutes" to { spokenCountdown(2.minutes) },
        "1 second" to { spokenCountdown(1.seconds) },
        "0 seconds" to { spokenCountdown((-3).seconds) },
    )

    @Test
    fun aCellOfTheServersTableSaysWhatItsNumbersAre() = check(
        "17 restarts, last 5 minutes ago" to { spokenCell("Restarts", "17 (5m31s ago)") },
        "1 restart, last 2 days ago" to { spokenCell("Restarts", "1 (2d ago)") },
        "0 restarts" to { spokenCell("Restarts", "0") },
        "0 of 1 ready" to { spokenCell("Ready", "0/1") },
        "0 of 1 ready" to { spokenCell("READY", "0/1") },
        "Completions 1 of 3" to { spokenCell("Completions", "1/3") },
        "age 63 minutes" to { spokenCell("Age", "63m") },
        "Duration 12 seconds" to { spokenCell("Duration", "12s") },
        "Last Schedule 5 minutes" to { spokenCell("Last Schedule", "5m") },
        null to { spokenCell("CPU", "587m") },
        null to { spokenCell("Size", "5d") },
        null to { spokenCell("", "5m") },
        null to { spokenCell("Node", "worker-1") },
        null to { spokenCell("Ready", "True") },
        null to { spokenCell("Ready", "99999999999/1") },
    )

    @Test
    fun aSpokenFormIsAddedAndTheDrawnWordsStay() = runDesktopComposeUiTest {
        setContent { Pock8sTheme { UntrustedText("0/1", spoken = "0 of 1 ready\u202E") } }
        val node = onNodeWithText("0/1").fetchSemanticsNode().config
        // A column's name can be in it, so it is escaped as the drawn text is.
        assertEquals(listOf("0 of 1 ready‹U+202E›"), node.getOrNull(SemanticsProperties.ContentDescription))
    }
}
