package io.github.johnnycube.pock8s.ui.action

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.johnnycube.pock8s.ui.keys.rememberFocusRule
import io.github.johnnycube.pock8s.ui.speech.AnnouncerHost
import io.github.johnnycube.pock8s.ui.speech.rememberAnnouncer
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.WHOLE_MAX_LENGTH

/**
 * Says for a screen reader that a countdown was stopped and nothing was sent: it goes without a trace, which the eye sees
 * and nobody else would know of. Held beside the countdowns and not in one, as that is gone by then.
 */
@Stable
internal class StoppedCountdown {
    var pending by mutableStateOf<Stop?>(null)
        private set

    /** Cancel was pressed on the countdown [of]; [now] is what its host shows of its writes at that moment. */
    fun pressed(sentence: String, now: Trace?, of: Any = Unit) {
        pending = Stop(of, sentence, now?.shown)
    }

    fun settled() {
        pending = null
    }

    class Stop(val of: Any, val sentence: String, val shown: Any?)

    /** What a host shows of its writes: whether one still counts, and those that went out or ended ([shown]). */
    data class Trace(val counting: Boolean, val shown: Any?)
}

/**
 * [traceOf] is the host's state for the countdown a Cancel was pressed on; null once nothing of it is left. Where a write
 * went out all the same, because the last moment had passed, its result says so and this says nothing.
 */
@Composable
internal fun rememberStoppedCountdown(traceOf: (of: Any) -> StoppedCountdown.Trace?): StoppedCountdown {
    val stopped = remember { StoppedCountdown() }
    val rule = rememberFocusRule()
    val announcer = rememberAnnouncer()
    val stop = stopped.pending
    val trace = stop?.let { traceOf(it.of) }
    LaunchedEffect(stop, trace?.counting) {
        if (stop == null || trace?.counting == true) return@LaunchedEffect
        if (trace == null || trace.shown == stop.shown) {
            // After the control the reader comes back to, which would cut it short.
            rule.waitUntilKnown()
            // It names an object of the cluster: hidden characters are said as they are drawn.
            announcer.say(UntrustedString.of(stop.sentence, WHOLE_MAX_LENGTH).visibleText)
        }
        stopped.settled()
    }
    AnnouncerHost(announcer)
    return stopped
}
