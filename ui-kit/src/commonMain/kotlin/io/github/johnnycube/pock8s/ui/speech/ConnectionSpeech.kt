package io.github.johnnycube.pock8s.ui.speech

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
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
 * say it once between them, and a screen that is opened meanwhile does not say it again.
 */
@Stable
class ConnectionSpeech {
    private val lost = mutableSetOf<String>()

    internal fun lost(cluster: String): Boolean = lost.add(cluster)

    internal fun back(cluster: String): Boolean = lost.remove(cluster)
}

val LocalConnectionSpeech = staticCompositionLocalOf<ConnectionSpeech?> { null }

/** What a screen knows of the connection behind its content: null while it loads or failed. */
enum class Connection { LIVE, LOST }

/**
 * Says once that the [cluster] stopped answering while its last known data stays on the screen, and once that it is back. The
 * banner and the bar say the same to the eye; they change with every second and every attempt, so no screen reader hears them.
 * A break shorter than [LOST_AFTER] is none to talk about. A cluster whose name is not known yet (null, as after a restore) is
 * talked about once it is, so nothing is said twice.
 */
@Composable
fun ConnectionAnnouncer(cluster: String?, connection: Connection?) {
    val speech = LocalConnectionSpeech.current ?: remember { ConnectionSpeech() }
    val announcer = rememberAnnouncer()
    val lost by rememberUpdatedState(stringResource(Res.string.connection_lost, cluster.orEmpty()))
    val back by rememberUpdatedState(stringResource(Res.string.connection_back, cluster.orEmpty()))
    val steppedBack by rememberUpdatedState(rememberSteppedBack())
    LaunchedEffect(speech, cluster, connection) {
        if (cluster == null || connection == null) return@LaunchedEffect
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
