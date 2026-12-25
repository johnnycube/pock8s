package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Constraints
import io.github.johnnycube.pock8s.feature.terminal.generated.Res
import io.github.johnnycube.pock8s.feature.terminal.generated.output_back
import io.github.johnnycube.pock8s.feature.terminal.generated.output_full_screen
import io.github.johnnycube.pock8s.feature.terminal.generated.output_missed
import io.github.johnnycube.pock8s.feature.terminal.generated.output_said
import io.github.johnnycube.pock8s.feature.terminal.generated.output_said_last
import io.github.johnnycube.pock8s.feature.terminal.generated.output_still_coming
import io.github.johnnycube.pock8s.feature.terminal.generated.row_cursor
import io.github.johnnycube.pock8s.ui.keys.LocalReaderPlace
import io.github.johnnycube.pock8s.ui.speech.Announcer
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** How long the output stands still before the lines a screen reader reads follow it. */
private val ROWS_REST = 250.milliseconds

/** How long it stands still before it is announced, and how long after a sheet closed the notice of what came under it waits. */
private val ANNOUNCED_REST = 700.milliseconds

/** After this long without a rest the user hears that output is still coming. */
private val FLOOD = 5.seconds

/** From one announcement to the next. */
private val ANNOUNCEMENT_GAP = 1.seconds

private const val ROW_TAG = "terminal-row:"

internal fun terminalRowTag(row: Int): String = "$ROW_TAG$row"

/**
 * The lines in view for a screen reader, one node for each that has text, over the row it is drawn in. They draw nothing
 * and take no touch: only the canvas shows what the program printed (decision 0004).
 */
@Composable
internal fun SpokenRows(frame: TerminalFrame, cell: Cell, modifier: Modifier) {
    val rested = rememberRestedFrame(frame)
    val cursor = stringResource(Res.string.row_cursor)
    val rows = remember(rested) {
        rested.lines.mapIndexedNotNull { row, line -> spokenLine(line.text).takeIf { it.isNotEmpty() }?.let { row to it } }
    }
    Layout(
        content = {
            for ((row, line) in rows) {
                key(row) {
                    Box(
                        Modifier
                            .semantics {
                                text = AnnotatedString(line)
                                if (rested.cursorVisible && rested.cursorRow == row) stateDescription = cursor
                            }
                            .testTag(terminalRowTag(row)),
                    )
                }
            }
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = cell.height.roundToInt()
        val placeables = measurables.map { it.measure(Constraints.fixed(width, height)) }
        layout(width, constraints.maxHeight) {
            placeables.forEachIndexed { index, placeable -> placeable.place(0, (rows[index].first * cell.height).roundToInt()) }
        }
    }
}

/**
 * [frame] once it stood still, so a flood does not change the lines under a screen reader many times a second. While the
 * reader is on a line they stay as they were when it came; when it leaves, they are the newest. The user's own scrolling,
 * another size and another screen are followed at once: there the lines did not change, others are in view.
 */
@Composable
private fun rememberRestedFrame(frame: TerminalFrame): TerminalFrame {
    val newest by rememberUpdatedState(frame)
    var rested by remember { mutableStateOf(frame) }
    val reader = LocalReaderPlace.current
    LaunchedEffect(reader) {
        snapshotFlow { newest to (reader.tag?.startsWith(ROW_TAG) == true) }.collectLatest { (next, read) ->
            if (next.sameView(rested)) {
                if (read) return@collectLatest
                delay(ROWS_REST)
            }
            rested = next
        }
    }
    return rested
}

/** Scrolled back, new output takes the view further from the end and leaves the same line at its top. */
private fun TerminalFrame.sameView(other: TerminalFrame): Boolean = columns == other.columns && rows == other.rows &&
    alternateScreen == other.alternateScreen &&
    (scrolledBack == other.scrolledBack || (scrolledBack > 0 && other.scrolledBack > 0 && topLine == other.topLine))

/** The first line in view, counted from the first one the terminal showed. */
private val TerminalFrame.topLine: Long get() = scrolledOff - scrolledBack

/**
 * Tells [announcer] what [speech] makes of the output while the shell runs; a new shell starts over. While the terminal is
 * [covered] by a sheet nothing is said. When the sheet has closed and output came meanwhile, that is said in one sentence.
 */
@Composable
internal fun OutputAnnouncements(frame: TerminalFrame, covered: () -> Boolean, speech: OutputSpeech, announcer: Announcer) {
    val newest by rememberUpdatedState(frame)
    LaunchedEffect(covered, speech, announcer) {
        snapshotFlow { covered() }.collectLatest { silent ->
            if (silent) {
                announcer.hush()
                snapshotFlow { newest }.collect { speech.unheard(it) }
            } else {
                speech.uncovered(newest)
                announceOutput({ newest }, speech, announcer)
            }
        }
    }
}

internal suspend fun announceOutput(
    newest: () -> TerminalFrame,
    speech: OutputSpeech,
    announcer: Announcer,
    words: suspend (Said) -> String = ::sentence,
) = coroutineScope {
    var flood: Job? = null
    var gap: Job? = null
    fun say(said: Said?) {
        if (said == null) return
        // Beside the pictures: the next one must not take back what is already counted as said.
        // Its words may take a moment to load. A sheet that opens in it ends this scope, and nothing was heard yet.
        launch(start = CoroutineStart.UNDISPATCHED) {
            var heard = false
            try {
                announcer.say(words(said))
                heard = true
            } finally {
                if (!heard) speech.unsaid()
            }
        }
        gap = launch { delay(ANNOUNCEMENT_GAP) }
    }
    launch {
        // The focus returns within a few frames of the closing, and a screen reader breaks off for it: the notice comes after.
        // Another sheet within this time ends the wait, and its closing starts it again.
        delay(ANNOUNCED_REST)
        say(speech.missed())
    }
    snapshotFlow { newest() }.collectLatest { picture ->
        speech.arrived()
        if (flood == null) {
            flood = launch {
                delay(FLOOD)
                say(speech.flooding(newest()))
            }
        }
        delay(ANNOUNCED_REST)
        gap?.join()
        flood?.cancel()
        flood = null
        say(speech.rested(picture))
    }
}

private suspend fun sentence(said: Said): String = when (said) {
    is Said.Lines -> {
        val lines = said.last.joinToString(", ")
        if (said.count == said.last.size) {
            getString(Res.string.output_said, lines)
        } else {
            getPluralString(Res.plurals.output_said_last, said.count, said.count, said.last.size, lines)
        }
    }
    Said.StillComing -> getString(Res.string.output_still_coming)
    Said.FullScreen -> getString(Res.string.output_full_screen)
    Said.BackAtShell -> getString(Res.string.output_back)
    Said.Missed -> getString(Res.string.output_missed)
}
