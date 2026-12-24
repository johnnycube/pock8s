package io.github.johnnycube.pock8s.domain.time

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * An age as the API server writes it in its tables: the second unit stands while it still says something (`5m12s`, `3h`,
 * `2d4h`), and a minute counts from two on (`90s`). A written age is rounded down, so read back it is a span: from
 * [atLeast] on, and less than one [step] more (`12m` is twelve minutes and up to 59 seconds).
 */
data class ServerAge(val atLeast: Duration, val step: Duration) {
    /** [age] brought into what the words say: the same words come out of [format]. */
    fun hold(age: Duration): Duration = age.coerceIn(atLeast, atLeast + step - 1.seconds)

    companion object {
        /** The age [text] says, alone (`12s`) or in a cell with more before it (`3 (2m ago)`); null when it says none. */
        fun read(text: String): ServerAge? {
            val written = if (text.endsWith(AGO)) text.substringAfterLast('(').removeSuffix(AGO) else text
            val seconds = seconds(written) ?: return null
            // Only what the server would write itself: anything else is some other text that looks like an age.
            if (format(seconds.seconds) != written) return null
            val step = UNITS.first { format((seconds + it - 1).seconds) == written }
            return ServerAge(seconds.seconds, step.seconds)
        }

        fun format(age: Duration): String {
            val seconds = age.inWholeSeconds.coerceAtLeast(0)
            val minutes = seconds / MINUTE
            val hours = seconds / HOUR
            val days = seconds / DAY
            fun two(large: String, small: Long, unit: String) = if (small == 0L) large else "$large$small$unit"
            return when {
                seconds < 2 * MINUTE -> "${seconds}s"
                minutes < 10 -> two("${minutes}m", seconds % MINUTE, "s")
                hours < 3 -> "${minutes}m"
                hours < 8 -> two("${hours}h", minutes % MINUTE, "m")
                hours < 48 -> "${hours}h"
                days < 8 -> two("${days}d", hours % (DAY / HOUR), "h")
                days < 2 * YEAR / DAY -> "${days}d"
                days < 8 * YEAR / DAY -> two("${seconds / YEAR}y", days % (YEAR / DAY), "d")
                else -> "${seconds / YEAR}y"
            }
        }

        private fun seconds(text: String): Long? {
            var total = 0L
            var number = ""
            for (char in text) {
                if (char in '0'..'9') {
                    number += char
                    if (number.length > MAX_DIGITS) return null
                } else {
                    total += (number.toLongOrNull() ?: return null) * (unitOf(char) ?: return null)
                    number = ""
                }
            }
            return total.takeIf { text.isNotEmpty() && number.isEmpty() }
        }

        private fun unitOf(char: Char): Long? = when (char) {
            's' -> 1
            'm' -> MINUTE
            'h' -> HOUR
            'd' -> DAY
            'y' -> YEAR
            else -> null
        }

        private const val AGO = " ago)"
        private const val MAX_DIGITS = 6
        private const val MINUTE = 60L
        private const val HOUR = 60 * MINUTE
        private const val DAY = 24 * HOUR
        private const val YEAR = 365 * DAY
        private val UNITS = listOf(YEAR, DAY, HOUR, MINUTE, 1L)
    }
}
