package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import io.github.johnnycube.pock8s.domain.time.ServerAge
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * The ages in the server's cells, kept running. The server writes `12s` or `3 (2m ago)` once, when it sends the row, and
 * a pod that does not change is not sent again: the list said "12s" for as long as it was open (emulator walk F6).
 */
internal object RunningAges {
    private const val AGE = "[0-9]+[smhdy](?:[0-9]+[smhdy])?"
    private val whole = Regex(AGE)
    private val ago = Regex("\\((?:$AGE) ago\\)")

    /** Whether [text] holds an age to keep running: `<unknown>` and `<none>` do not. */
    fun runs(text: String): Boolean = whole.matches(text) || ago.containsMatchIn(text)

    /** [text] with its age as [age], in the server's own way of writing it. */
    fun at(text: String, age: Duration): String {
        val written = ServerAge.format(age)
        return if (whole.matches(text)) written else ago.replace(text) { "($written ago)" }
    }
}

/**
 * The one tick of a list, a second at a time; null where the server's own words stay as they came. It is read by the
 * text of an age only, and there through a derived state: a row whose words stay the same is not composed again.
 */
internal val LocalListClock = staticCompositionLocalOf<(() -> Instant)?> { null }

/**
 * The words [text] makes of the time, drawn as the cluster's text. [text] gets null where there is no clock or nothing
 * [runs]; it may change from one composition to the next, as any parameter does.
 */
@Composable
internal fun RunningText(
    runs: Boolean,
    text: (Instant?) -> String,
    modifier: Modifier = Modifier,
    style: TextStyle,
    color: Color = Color.Unspecified,
    maxLines: Int = 1,
) {
    val clock = LocalListClock.current.takeIf { runs }
    val shown = if (clock == null) text(null) else ticking(clock, text)
    UntrustedText(shown, modifier = modifier, style = style, color = color, maxLines = maxLines)
}

@Composable
private fun ticking(clock: () -> Instant, text: (Instant?) -> String): String {
    val latest by rememberUpdatedState(text)
    val shown by remember(clock) { derivedStateOf { latest(clock()) } }
    return shown
}
