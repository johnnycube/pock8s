package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.activity.ActivitySpinner
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.LocalReaderPlace
import io.github.johnnycube.pock8s.ui.keys.ReaderMark
import io.github.johnnycube.pock8s.ui.keys.readerMark
import io.github.johnnycube.pock8s.ui.keys.rememberFocusRule
import io.github.johnnycube.pock8s.ui.layout.keepsReach
import io.github.johnnycube.pock8s.ui.overlay.FocusAfterOverlay
import io.github.johnnycube.pock8s.ui.overlay.LocalFocusAfterOverlay
import io.github.johnnycube.pock8s.ui.overlay.stepTitle
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.guard_connecting
import io.github.johnnycube.pock8s.ui.resources.guard_countdown_starts
import io.github.johnnycube.pock8s.ui.resources.guard_open_window
import io.github.johnnycube.pock8s.ui.resources.guard_read_only_body
import io.github.johnnycube.pock8s.ui.resources.guard_read_only_title
import io.github.johnnycube.pock8s.ui.resources.guard_sending
import io.github.johnnycube.pock8s.ui.resources.guard_sends_in
import io.github.johnnycube.pock8s.ui.resources.guard_snackbar_cancel
import io.github.johnnycube.pock8s.ui.resources.guard_snackbar_undo
import io.github.johnnycube.pock8s.ui.resources.guard_unknown_check
import io.github.johnnycube.pock8s.ui.resources.guard_unknown_dismiss
import io.github.johnnycube.pock8s.ui.resources.guard_unknown_outcome
import io.github.johnnycube.pock8s.ui.resources.guard_unknown_outcome_of
import io.github.johnnycube.pock8s.ui.resources.std_dismiss
import io.github.johnnycube.pock8s.ui.speech.AnnouncerHost
import io.github.johnnycube.pock8s.ui.speech.rememberAnnouncer
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.WHOLE_MAX_LENGTH
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource
import kotlin.math.ceil
import kotlin.time.Duration

/**
 * Where a write acts, for the line below its result: the object, and the cluster by its code and colour as soon as its
 * stored profile was read. A result that names all three still reads right after a cluster switch, and below another screen.
 */
@Immutable
data class WritePlace(val ref: ObjectRef, val cluster: ClusterProfile?)

/** The muted line of a [WritePlace]; the names come from the cluster and are drawn as untrusted text. */
@Composable
private fun PlaceLine(place: WritePlace) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        place.cluster?.let { cluster ->
            EnvironmentSwatch(cluster.environment)
            Text(cluster.code, style = Pock8sTheme.type.code)
        }
        val name = listOfNotNull(place.ref.namespace, place.ref.name).joinToString("/")
        WholeUntrustedText(
            "${place.ref.kind.kind} $name",
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
        )
    }
}

/** What a snackbar says, heard once as a whole when it appears: the sentence, then where it acts. */
@Composable
private fun Announced(message: String, place: WritePlace?, modifier: Modifier = Modifier) {
    Column(
        modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        WholeUntrustedText(
            message,
            if (place == null) Modifier else Modifier.spokenInRow(message),
            style = MaterialTheme.typography.bodyMedium,
        )
        place?.let { PlaceLine(it) }
    }
}

/** How a write ended, or that it was not sent, with Dismiss. */
@Composable
fun WriteResultSnackbar(message: String, place: WritePlace?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    SnackbarFrame(modifier) {
        // The message above and Dismiss below it: at twice the font a row of both leaves the message a column of syllables.
        Announced(message, place, Modifier.fillMaxWidth().padding(top = 4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(onClick = onDismiss) { Text(stringResource(Res.string.std_dismiss)) }
        }
    }
}

/**
 * The writes on their way, each by its sentence and where it acts. [sent] is false while none of them went out, because
 * the cluster's session is still being opened.
 */
@Composable
fun SendingSnackbar(writes: List<Pair<String, WritePlace>>, sent: Boolean, modifier: Modifier = Modifier) {
    SnackbarFrame(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ActivitySpinner(Modifier.size(20.dp.scaledLikeText()))
            Text(
                stringResource(if (sent) Res.string.guard_sending else Res.string.guard_connecting),
                style = MaterialTheme.typography.labelMedium,
                color = Pock8sTheme.colors.textMuted,
            )
        }
        writes.forEach { (message, place) -> Announced(message, place, Modifier.fillMaxWidth()) }
    }
}

/**
 * The snackbar every delete waits in (spec, "Production guard rails"): [message] names what goes, the countdown says
 * when, and Cancel stops it. The message names the cluster's objects, so it is drawn as untrusted text. Nothing is sent
 * while it shows; `WriteGate` holds the request for the plan's cancel delay and cancelling its flow sends nothing. The
 * cluster's code is in the message, so a snackbar that outlives a cluster switch still says where it acts. A screen
 * reader finds it before the screen behind it, and the keyboard's focus is on Cancel from the start: the time is short.
 * Without [takesFocus] it stays where the user is typing.
 */
@Composable
fun DelayedWriteSnackbar(
    message: String,
    environment: Environment,
    clusterCode: String,
    remaining: Duration,
    total: Duration,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    takesFocus: Boolean = true,
) {
    val seconds = ceil(remaining.inWholeMilliseconds / 1000.0).toInt().coerceAtLeast(0)
    // A screen reader hears the start and the last three seconds, not every tick: five announcements in five seconds
    // talk over the Cancel button the user is looking for. The start names what goes; the stop says the seconds left.
    val sendsIn = stringResource(Res.string.guard_sends_in, seconds)
    val start = stringResource(Res.string.guard_countdown_starts, UntrustedString.of(message, WHOLE_MAX_LENGTH).visibleText, sendsIn)
    val announcer = rememberAnnouncer()
    val cancel = remember { CountdownCancel() }
    val rule = rememberFocusRule()
    val reader = LocalReaderPlace.current
    val focusAfter = LocalFocusAfterOverlay.current
    LaunchedEffect(Unit) {
        if (takesFocus) {
            cancel.place = focusAfter?.place()
            cancel.requester.requestFocus()
            // The focus of a finger is none a screen reader could follow.
            rule.waitUntilKnown()
            if (rule.reader) reader.bring(cancel.mark)
        }
        announcer.say(start)
    }
    // Cancel goes with the countdown: who was on it goes back to where the write was asked for.
    DisposableEffect(focusAfter, reader) {
        onDispose { if (cancel.pressed || cancel.focused || reader.tag == COUNTDOWN_CANCEL_TAG) focusAfter?.backTo(cancel.place) }
    }
    // Beside the snackbar and not above it, where it would take the gap of a list of them.
    Box {
        SnackbarFrame(
            modifier.semantics {
                isTraversalGroup = true
                traversalIndex = -1f
            },
        ) {
            // Code and message above, countdown and Cancel below: at twice the font size a row of all four leaves the
            // message a column of syllables.
            Row(
                // One sentence to a screen reader: the environment, the cluster's code and what is about to happen.
                Modifier.semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EnvironmentSwatch(environment)
                Text(clusterCode, style = Pock8sTheme.type.code)
                WholeUntrustedText(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            // The bar below says its progress on more than its own height, which was the lower edge of Cancel.
            Row(Modifier.keepsReach(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(
                    sendsIn,
                    style = MaterialTheme.typography.labelMedium,
                    color = Pock8sTheme.colors.textMuted,
                    modifier = Modifier.weight(1f).clearAndSetSemantics {
                        contentDescription = sendsIn
                        if (seconds <= ANNOUNCED_FROM) liveRegion = LiveRegionMode.Polite
                    },
                )
                TextAction(
                    onClick = {
                        cancel.pressed = true
                        onCancel()
                    },
                    modifier = Modifier
                        .testTag(COUNTDOWN_CANCEL_TAG)
                        .readerMark(cancel.mark)
                        .onFocusChanged { cancel.focused = it.isFocused }
                        .focusRequester(cancel.requester),
                ) {
                    Text(stringResource(Res.string.guard_snackbar_cancel))
                }
            }
            val fraction = if (total <= Duration.ZERO) 0f else (remaining / total).toFloat().coerceIn(0f, 1f)
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        }
        AnnouncerHost(announcer)
    }
}

/**
 * A reversible write (T1) runs at once; this offers the inverse action for a few seconds. Undo is such a write itself, so
 * its tap is refused under another app's window ([ObscuredTouchGuard]).
 */
@Composable
fun UndoSnackbar(message: String, onUndo: () -> Unit, modifier: Modifier = Modifier, place: WritePlace? = null) {
    SnackbarFrame(modifier) {
        ObscuredTouchGuard {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Announced(message, place, Modifier.weight(1f))
                TextAction(onClick = onUndo) { Text(stringResource(Res.string.guard_snackbar_undo)) }
            }
        }
    }
}

/**
 * A write whose answer never came back (`WriteResult.Unknown`): the cluster may have applied it or not. It is its own
 * state, neither success nor failure, and it offers no retry: a second delete or create could run twice. The object
 * is named below the sentence by [WriteTargetHeader], which renders the cluster's names as untrusted text, and Check
 * opens it so the user sees what happened before trying again; it is null where opening would lose the user's work.
 * [action] names what was sent.
 */
@Composable
fun UnknownOutcomeSnackbar(
    target: WriteTarget,
    onCheck: (() -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    action: String? = null,
) {
    SnackbarFrame(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Pock8sIcons.Info,
                contentDescription = null,
                modifier = Modifier.size(20.dp.scaledLikeText()),
                tint = Pock8sTheme.colors.status(HealthState.UNKNOWN),
            )
            Text(
                action?.let { stringResource(Res.string.guard_unknown_outcome_of, it) } ?: stringResource(Res.string.guard_unknown_outcome),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        WriteTargetHeader(target)
        // What the request may have made, such as a run now's Job: named, so the user looks for it before trying again.
        detail?.let { WholeUntrustedText(it, style = MaterialTheme.typography.bodyMedium) }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextAction(onClick = onDismiss) { Text(stringResource(Res.string.guard_unknown_dismiss)) }
            onCheck?.let { TextAction(onClick = it) { Text(stringResource(Res.string.guard_unknown_check)) } }
        }
    }
}

@Composable
private fun SnackbarFrame(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier.widthIn(max = 560.dp).fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = Pock8sTheme.colors.raised,
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

/**
 * What a write on a read-only cluster shows instead of a confirmation: the cluster is read-only, and a fresh
 * authentication opens a write window. [minutes] is the window's length.
 */
@Composable
fun ReadOnlyNotice(target: WriteTarget, minutes: Int, onOpenWindow: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Pock8sIcons.Lock,
                contentDescription = null,
                modifier = Modifier.size(20.dp.scaledLikeText()),
                tint = Pock8sTheme.colors.textMuted,
            )
            Text(
                stringResource(Res.string.guard_read_only_title, target.clusterCode),
                Modifier.stepTitle(),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        WriteTargetHeader(target)
        Text(stringResource(Res.string.guard_read_only_body, minutes), style = MaterialTheme.typography.bodyMedium)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextAction(onClick = onCancel) { Text(stringResource(Res.string.guard_snackbar_cancel)) }
            ObscuredTouchGuard(horizontalAlignment = Alignment.End) {
                Button(onClick = onOpenWindow) { Text(stringResource(Res.string.guard_open_window)) }
            }
        }
    }
}

/** The Cancel of a countdown, and where the focus and the reader were before it. */
private class CountdownCancel {
    val requester = FocusRequester()
    val mark = ReaderMark()
    var place: FocusAfterOverlay.OpenSheet? = null
    var focused = false
    var pressed = false
}

const val COUNTDOWN_CANCEL_TAG = "countdown-cancel"

/** The countdown is announced at its start and from this many seconds on. */
private const val ANNOUNCED_FROM = 3
