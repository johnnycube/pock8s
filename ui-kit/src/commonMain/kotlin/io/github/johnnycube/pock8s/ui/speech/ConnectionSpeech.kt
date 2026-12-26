package io.github.johnnycube.pock8s.ui.speech

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.ui.overlay.rememberSteppedBack
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.connection_back
import io.github.johnnycube.pock8s.ui.resources.connection_lost
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

/**
 * The clusters whose loss was said and whose return was not. One for the whole shell, so that a list and the detail beside it
 * say it once between them, and a screen that is opened meanwhile does not say it again. By id: a code can change while its
 * cluster is lost, and two clusters can have the same one.
 */
@Stable
class ConnectionSpeech {
    private val lost = mutableSetOf<ClusterId>()

    internal fun lost(cluster: ClusterId): Boolean = lost.add(cluster)

    internal fun back(cluster: ClusterId): Boolean = lost.remove(cluster)
}

val LocalConnectionSpeech = staticCompositionLocalOf<ConnectionSpeech?> { null }

/** What a screen knows of the connection behind its content: null while it loads or failed. */
enum class Connection { LIVE, LOST }

/**
 * Says once that the [cluster], by its [label], stopped answering while its last known data stays on the screen, and once that
 * it is back. The banner and the bar say the same to the eye; they change with every second and every attempt, so no screen
 * reader hears them. A break shorter than [LOST_AFTER] is none to talk about. A cluster whose [label] is not known yet (null,
 * as after a restore) is talked about once it is, so nothing is said twice. One that is renamed meanwhile is back under its
 * new label.
 */
@Composable
fun ConnectionAnnouncer(cluster: ClusterId, label: String?, connection: Connection?) {
    val speech = LocalConnectionSpeech.current ?: remember { ConnectionSpeech() }
    val announcer = rememberAnnouncer()
    val lost by rememberUpdatedState(stringResource(Res.string.connection_lost, label.orEmpty()))
    val back by rememberUpdatedState(stringResource(Res.string.connection_back, label.orEmpty()))
    val steppedBack by rememberUpdatedState(rememberSteppedBack())
    LaunchedEffect(speech, cluster, label != null, connection) {
        if (label == null || connection == null) return@LaunchedEffect
        if (connection == Connection.LOST) delay(LOST_AFTER)
        // Under a sheet nothing is heard; what is so still when it closes is said then.
        snapshotFlow { steppedBack() }.first { !it }
        when (connection) {
            Connection.LOST -> if (speech.lost(cluster)) announcer.say(lost)
            Connection.LIVE -> if (speech.back(cluster)) announcer.say(back)
        }
    }
    AnnouncerHost(announcer)
}

private val LOST_AFTER = 2.seconds
