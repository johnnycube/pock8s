package io.github.johnnycube.pock8s.ui.speech

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import io.github.johnnycube.pock8s.ui.keys.LocalReaderPlace
import io.github.johnnycube.pock8s.ui.metrics.UsageFormat
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.spoken_age
import io.github.johnnycube.pock8s.ui.resources.spoken_days
import io.github.johnnycube.pock8s.ui.resources.spoken_hours
import io.github.johnnycube.pock8s.ui.resources.spoken_mebibytes
import io.github.johnnycube.pock8s.ui.resources.spoken_millicores
import io.github.johnnycube.pock8s.ui.resources.spoken_milliseconds
import io.github.johnnycube.pock8s.ui.resources.spoken_minutes
import io.github.johnnycube.pock8s.ui.resources.spoken_named
import io.github.johnnycube.pock8s.ui.resources.spoken_of
import io.github.johnnycube.pock8s.ui.resources.spoken_ready
import io.github.johnnycube.pock8s.ui.resources.spoken_restarts
import io.github.johnnycube.pock8s.ui.resources.spoken_restarts_last
import io.github.johnnycube.pock8s.ui.resources.spoken_seconds
import io.github.johnnycube.pock8s.ui.resources.spoken_times
import io.github.johnnycube.pock8s.ui.resources.spoken_two
import io.github.johnnycube.pock8s.ui.resources.spoken_years
import io.github.johnnycube.pock8s.ui.text.WHOLE_MAX_LENGTH
import io.github.johnnycube.pock8s.ui.text.drawnWords
import io.github.johnnycube.pock8s.ui.time.formatAge
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Instant

/*
 * What a screen reader says where the screen shows a short written form: `5m31s`, `250m`, `980Mi`, `0/1`. Read out as
 * written, the first two are the same letter for a minute and a thousandth of a core. The drawn text never changes; the
 * spoken one is added with [spokenAs] or the `spoken` parameter of `UntrustedText`.
 */

/** Says [words] in place of the drawn text; null leaves the text as it is. */
fun Modifier.spokenAs(words: String?): Modifier = if (words == null) this else semantics { contentDescription = words }

/**
 * An age as kubectl and the server write it (`63m`, `3h25m`) in words, or null for any other text. Seconds beside a larger
 * unit are left out: they are gone before the sentence ends.
 */
@Composable
fun spokenAge(written: String): String? {
    val parts =
        ageParts(written)?.let { all -> all.filterIndexed { index, part -> index == 0 || part.unit != AgeUnit.SECONDS } } ?: return null
    return joined(parts)
}

/** The age that [formatAge] writes, in words. */
@Composable
fun spokenAge(from: Instant, now: Instant): String = spokenAge(now - from)

@Composable
fun spokenAge(age: Duration): String = formatAge(age).let { spokenAge(it) ?: it }

/** The time left that `countdown` writes as `4:32`. */
@Composable
fun spokenCountdown(left: Duration): String {
    val seconds = left.inWholeSeconds.coerceAtLeast(0)
    val minutes = AgePart((seconds / SECONDS_PER_MINUTE).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), AgeUnit.MINUTES)
    val rest = AgePart((seconds % SECONDS_PER_MINUTE).toInt(), AgeUnit.SECONDS)
    return joined(listOf(minutes, rest).filter { it.number > 0 }.ifEmpty { listOf(rest) })
}

/** The CPU that [UsageFormat.cpu] writes as `250m`. */
@Composable
fun spokenCpu(nanocores: Long): String = counted(Res.plurals.spoken_millicores, UsageFormat.millicores(nanocores))

/** The memory that [UsageFormat.memory] writes as `980Mi`. */
@Composable
fun spokenMemory(bytes: Long): String = counted(Res.plurals.spoken_mebibytes, UsageFormat.mebibytes(bytes))

@Composable
fun spokenLatency(milliseconds: Long): String = counted(Res.plurals.spoken_milliseconds, milliseconds)

/** How often an event was seen, written as `5×`. */
@Composable
fun spokenTimes(count: Int): String = counted(Res.plurals.spoken_times, count.toLong())

/**
 * What a cell of the server's table says: restarts with the last one's age, `0/1` as ready or as what the column counts,
 * an age in words, and every other value after the name of its column, since the head of the table is far away or not
 * there at all. A message leaves its full stop out: the screen reader puts one of its own between the cells of a row. The
 * value and the name are the cluster's text: each is said as it is drawn ([drawnWords]). Null for an empty cell and for a value without a column's name, which names itself.
 *
 * Only a column that [holdsAges] has ages: `587m` in a column for CPU is a part of a core.
 */
@Composable
fun spokenCell(column: String, value: String, holdsAges: Boolean = isAgeColumn(column)): String? {
    if (column.isEmpty() || value.isBlank()) return null
    val name = column.lowercase()
    val named = drawnWords(column)
    if (name == "restarts") RESTARTS.matchEntire(value)?.let { return restarts(it) }
    COUNT.matchEntire(value)?.let { match ->
        val (have, want) = match.destructured
        return if (name == "ready") {
            stringResource(Res.string.spoken_ready, have, want)
        } else {
            stringResource(Res.string.spoken_named, named, stringResource(Res.string.spoken_of, have, want))
        }
    }
    // `<none>` and `<unknown>`, without the brackets that a screen reader would call "less than".
    val said = (if (holdsAges) spokenAge(value) else null) ?: drawnWords(value.removeSurrounding("<", ">")).withoutFullStop()
    return if (name == "age") stringResource(Res.string.spoken_age, said) else stringResource(Res.string.spoken_named, named, said)
}

/** Whether [column] is one of those in which the server's own tables write an age. */
fun isAgeColumn(column: String): Boolean = column.lowercase() in AGE_COLUMNS

private val AGE_COLUMNS = setOf("age", "duration", "last schedule", "last seen", "first seen")

@Composable
private fun restarts(match: MatchResult): String {
    val (count, last) = match.destructured
    val said = counted(Res.plurals.spoken_restarts, count.toLong())
    return spokenAge(last)?.let { stringResource(Res.string.spoken_restarts_last, said, it) } ?: said
}

@Composable
private fun joined(parts: List<AgePart>): String {
    val words = parts.map { counted(it.unit.words, it.number.toLong()) }
    return if (words.size == 1) words.single() else stringResource(Res.string.spoken_two, words[0], words[1])
}

@Composable
private fun counted(words: PluralStringResource, count: Long): String =
    // The number itself is a text argument: a value beyond an Int keeps its digits and takes the form of a large number.
    pluralStringResource(words, count.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), count.toString())

internal data class AgePart(val number: Int, val unit: AgeUnit)

internal enum class AgeUnit(val letter: Char, val words: PluralStringResource) {
    YEARS('y', Res.plurals.spoken_years),
    DAYS('d', Res.plurals.spoken_days),
    HOURS('h', Res.plurals.spoken_hours),
    MINUTES('m', Res.plurals.spoken_minutes),
    SECONDS('s', Res.plurals.spoken_seconds),
}

/** One or two parts, each a number and its letter; null for anything else, which is no age. */
internal fun ageParts(written: String): List<AgePart>? {
    val match = AGE.matchEntire(written) ?: return null
    return match.groupValues.drop(1).filter { it.isNotEmpty() }.chunked(2).map { (number, letter) ->
        AgePart(number.toInt(), AgeUnit.entries.first { it.letter == letter.single() })
    }
}

private const val SECONDS_PER_MINUTE = 60L

/** At most nine digits: what a cluster sends as an age is not longer, and it always fits an Int. */
private val AGE = Regex("([0-9]{1,9})([smhdy])(?:([0-9]{1,9})([smhdy]))?")
private val COUNT = Regex("([0-9]{1,9})/([0-9]{1,9})")
private val RESTARTS = Regex("([0-9]{1,9})(?: \\(([0-9smhdy]+) ago\\))?")

/**
 * A sentence that is drawn inside a row, without its full stop: the screen reader puts one of its own between the texts of a
 * row and would say two. Made safe here, as it may be the cluster's, and cut at the [maxLength] of the text it stands on.
 */
@Composable
fun Modifier.spokenInRow(sentence: String, maxLength: Int = WHOLE_MAX_LENGTH): Modifier = if (sentence.endsWithFullStop()) {
    spokenAs(drawnWords(sentence, maxLength, allowLineBreaks = true).withoutFullStop())
} else {
    this
}

/**
 * [words] as the row's own text, for a row that is one control; what is drawn in it is silent then. Android leaves out what
 * is scrolled out of view, so a row that is spoken by the texts in it is "Button" alone once those are. Escaped and without
 * a full stop each, as the cluster's text and a sentence in a row are.
 */
@Composable
fun Modifier.rowWords(vararg words: String?): Modifier {
    val said = words.filterNot { it.isNullOrBlank() }.map { drawnWords(it.orEmpty(), WHOLE_MAX_LENGTH).withoutFullStop() }
    return semantics(mergeDescendants = true) { text = AnnotatedString(said.joinToString()) }
}

/**
 * [words], and while a screen reader is on the control [tag] those it had when the reader came, unless [subject] is another
 * one: a screen reader says the row it is on again whenever its words change, as an age does each minute.
 */
@Composable
fun <T> keptWhileRead(tag: String, words: T, subject: Any? = null): T {
    val place = LocalReaderPlace.current
    val here by remember(place, tag) { derivedStateOf { place.tag == tag } }
    val kept = remember(here, subject) { words }
    return if (here) kept else words
}

/** Whether a full stop ends this text; the last of several dots, as in "Back-off...", is none. */
private fun String.endsWithFullStop(): Boolean = endsWith(".") && !endsWith("..")

/** A sentence at the end of a control's description, without the full stop that a screen reader says itself ([spokenInRow]). */
fun String.withoutFullStop(): String = if (endsWithFullStop()) dropLast(1) else this

/** [parts] one after the other, each with one full stop, whether it came with one or not. */
fun sentences(parts: List<String>): String = parts.filter { it.isNotBlank() }.joinToString(" ") { it.trimEnd('.', ' ') + "." }
