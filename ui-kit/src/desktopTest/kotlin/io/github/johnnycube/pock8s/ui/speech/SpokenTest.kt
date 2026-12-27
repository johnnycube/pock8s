package io.github.johnnycube.pock8s.ui.speech

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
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
        "CPU 587m" to { spokenCell("CPU", "587m") },
        "Size 5d" to { spokenCell("Size", "5d") },
        null to { spokenCell("", "5m") },
        "Node worker-1" to { spokenCell("Node", "worker-1") },
        "Ready True" to { spokenCell("Ready", "True") },
        "Ready 99999999999/1" to { spokenCell("Ready", "99999999999/1") },
    )

    /** A screen reader ends each cell of a row with a full stop of its own. */
    @Test
    fun aMessageInACellLeavesItsFullStopOut() = check(
        "Message Pulled the image in 2 seconds" to { spokenCell("Message", "Pulled the image in 2 seconds.") },
        "Message Back-off restarting" to { spokenCell("Message", "Back-off restarting") },
        "Message Back-off..." to { spokenCell("Message", "Back-off...") },
    )

    /** Three dots are no full stop: none of them is taken away, in a sentence and in a row's words as in a cell. */
    @Test
    fun threeDotsAtTheEndStay() = runDesktopComposeUiTest {
        setContent {
            Pock8sTheme {
                Box(Modifier.testTag("sentence").spokenInRow("Waiting..."))
                Box(Modifier.testTag("stop").spokenInRow("Done."))
                Box(Modifier.testTag("row").rowWords("Loading...", "Ready."))
            }
        }
        fun said(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)
        assertEquals(null, said("sentence"), "said as it is drawn")
        assertEquals(listOf("Done"), said("stop"))
        val row = onNodeWithTag("row").fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertEquals("Loading..., Ready", row)
    }

    /** kubectl's brackets say that the server knows no value; a screen reader makes "less than none greater than" of them. */
    @Test
    fun aCellWithoutAValueSaysSo() = check(
        "External-IP none" to { spokenCell("External-IP", "<none>") },
        "age unknown" to { spokenCell("Age", "<unknown>") },
        null to { spokenCell("Class", "") },
    )

    /** As it is drawn: the cut is counted, and the name of the column stays before it. */
    @Test
    fun aLongCellSaysWhatWasCut() = check(
        "Message ${"m".repeat(256)} 344 more characters" to { spokenCell("Message", "m".repeat(600)) },
    )

    @Test
    fun whatIsCutFromASpokenFormIsCounted() = runDesktopComposeUiTest {
        setContent {
            Pock8sTheme {
                UntrustedText("0/1", spoken = "s".repeat(5000))
                Box(Modifier.testTag("row").rowWords("name", "w".repeat(1100)))
            }
        }
        val spoken = onNodeWithText("0/1").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertEquals("s".repeat(4096) + " 904 more characters", spoken)
        val row = onNodeWithTag("row").fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertEquals("name, ${"w".repeat(1024)} 76 more characters", row)
    }

    @Test
    fun aSpokenFormIsAddedAndTheDrawnWordsStay() = runDesktopComposeUiTest {
        setContent { Pock8sTheme { UntrustedText("0/1", spoken = "0 of 1 ready\u202E") } }
        val node = onNodeWithText("0/1").fetchSemanticsNode().config
        // A column's name can be in it, so it is escaped as the drawn text is.
        assertEquals(listOf("0 of 1 ready‹U+202E›"), node.getOrNull(SemanticsProperties.ContentDescription))
    }
}
