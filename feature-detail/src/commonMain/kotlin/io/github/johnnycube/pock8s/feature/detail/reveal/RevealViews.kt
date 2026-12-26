package io.github.johnnycube.pock8s.feature.detail.reveal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.guard.RevealEnd
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.RevealedValue
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_as_base64
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_as_base64_label
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_as_text
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_as_text_label
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_binary
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_bytes
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_cancelled
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_changed
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_controls
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_copy
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_copy_label
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_countdown
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_empty
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_ended_hidden
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_ended_lock
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_ended_timeout
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_failed
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_hidden_spoken
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_hidden_spoken_unknown
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_hide
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_hide_label
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_interrupted
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_kib
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_mib
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_missing
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_not_accepted
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_not_recorded
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_not_shown
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_open
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_part
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_part_copy
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_replaced
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_show
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_show_label
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_stale
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_stored
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_text
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_too_large
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_values_shown
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_verifying
import io.github.johnnycube.pock8s.ui.activity.ButtonProgress
import io.github.johnnycube.pock8s.ui.chips.RowAction
import io.github.johnnycube.pock8s.ui.clipboard.SECRET_COPY_LIMIT
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.guard.ObscuredTouchGuard
import io.github.johnnycube.pock8s.ui.keys.focusBackAfter
import io.github.johnnycube.pock8s.ui.layout.keepsReach
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.speech.spokenCountdown
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.text.sensitiveValue
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

/** Test tags. They name the key's path, never a value. */
internal fun revealShowTag(path: ObjectPath): String = "reveal-show:" + pathText(path)

internal fun revealValueTag(path: ObjectPath): String = "reveal-value:" + pathText(path)

internal fun revealCopyTag(path: ObjectPath): String = "reveal-copy:" + pathText(path)

internal fun revealBase64Tag(path: ObjectPath): String = "reveal-base64:" + pathText(path)

internal fun revealProblemTag(path: ObjectPath): String = "reveal-problem:" + pathText(path)

internal fun revealTooLargeTag(path: ObjectPath): String = "reveal-too-large:" + pathText(path)

internal fun revealControlsTag(path: ObjectPath): String = "reveal-controls:" + pathText(path)

internal const val REVEAL_BAR_TAG = "reveal-bar"
internal const val REVEAL_STATUS_TAG = "reveal-status"
internal const val REVEAL_COUNTDOWN_TAG = "reveal-countdown"
internal const val REVEAL_HIDE_TAG = "reveal-hide"

private fun pathText(path: ObjectPath): String = path.steps.joinToString(".") { (it as? ObjectPath.Step.Key)?.name ?: "?" }

/**
 * The reveal's line above a Secret's values, in its Data section or its annotations: what the reveal is doing, the countdown and Hide, or why it
 * ended. The status is a polite live region, so a screen reader hears "Values of db can be shown for two minutes",
 * "1 value shown" and "Values hidden" — never a value, a key or a length. The countdown is no live region: it would speak
 * every second. [withHide] false leaves Hide all to a place that stays in view ([HideAllButton]), as the apply screen's
 * sealed values panel has it in its header.
 */
@Composable
internal fun RevealBar(
    reveal: RevealModel,
    secretName: String,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
    withHide: Boolean = true,
) {
    val status = when (reveal.phase) {
        RevealPhase.Verifying -> stringResource(Res.string.reveal_verifying, secretName)
        RevealPhase.Open -> if (reveal.shown.isEmpty()) {
            stringResource(Res.string.reveal_open, secretName)
        } else {
            pluralStringResource(Res.plurals.reveal_values_shown, reveal.shown.size, reveal.shown.size)
        }
        RevealPhase.Closed -> reveal.notice?.let { noticeText(it) }
    } ?: return
    val failed = reveal.phase == RevealPhase.Closed && reveal.notice !is RevealNotice.Ended
    Column(
        modifier.fillMaxWidth().keepsReach().testTag(REVEAL_BAR_TAG).padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // Why it failed may be the server's words, so it is drawn as those are everywhere.
        WholeUntrustedText(
            status,
            modifier = Modifier.testTag(REVEAL_STATUS_TAG).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = if (failed) Pock8sTheme.colors.status(HealthState.WARNING) else Pock8sTheme.colors.text,
        )
        if (reveal.phase == RevealPhase.Open) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.Center) {
                Text(
                    stringResource(Res.string.reveal_countdown, clock(reveal.secondsLeft)),
                    modifier = Modifier
                        .testTag(REVEAL_COUNTDOWN_TAG)
                        .padding(vertical = 14.dp)
                        .spokenAs(stringResource(Res.string.reveal_countdown, spokenCountdown(reveal.secondsLeft.seconds))),
                    style = Pock8sTheme.type.monoSmall,
                    color = Pock8sTheme.colors.textMuted,
                )
                if (withHide) HideAllButton(onHide)
            }
        }
    }
}

/** Hide all, which ends the reveal: one per screen, in the reveal's bar or where the screen keeps it in view. */
@Composable
internal fun HideAllButton(
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
) {
    val hideLabel = stringResource(Res.string.reveal_hide_label)
    OutlinedButton(
        onClick = onHide,
        modifier = modifier.heightIn(min = 48.dp).testTag(REVEAL_HIDE_TAG).semantics {
            onClick(hideLabel) {
                onHide()
                true
            }
        },
        contentPadding = contentPadding,
    ) { Text(stringResource(Res.string.reveal_hide)) }
}

@Composable
private fun noticeText(notice: RevealNotice): String = when (notice) {
    is RevealNotice.Ended -> when (notice.reason) {
        RevealEnd.HIDDEN -> stringResource(Res.string.reveal_ended_hidden)
        RevealEnd.LOCKED_OR_BACKGROUND -> stringResource(Res.string.reveal_ended_lock)
        RevealEnd.TIMED_OUT -> stringResource(Res.string.reveal_ended_timeout)
    }
    RevealNotice.Cancelled -> stringResource(Res.string.reveal_cancelled)
    RevealNotice.NotAccepted -> stringResource(Res.string.reveal_not_accepted)
    RevealNotice.Interrupted -> stringResource(Res.string.reveal_interrupted)
    RevealNotice.Replaced -> stringResource(Res.string.reveal_replaced)
    RevealNotice.NotRecorded -> stringResource(Res.string.reveal_not_recorded)
    is RevealNotice.Failed -> stringResource(Res.string.reveal_failed, failureText(notice.failure))
}

/** `1:42`: minutes and seconds of what is left. */
internal fun clock(seconds: Long): String = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

/**
 * The Show of one hidden value, or its Hide once it is shown. Show is disabled while the prompt is up, so a second tap
 * does not ask twice; it asks for a verification when no reveal is open. 48 dp, as every button.
 */
@Composable
internal fun RevealToggle(
    path: ObjectPath,
    key: String,
    reveal: RevealModel,
    onShow: () -> Unit,
    onHide: () -> Unit,
    hideUnderValue: Boolean = true,
) {
    val shown = path in reveal.shown
    val reading = path in reveal.reading
    if (shown && !hideUnderValue) return
    if (shown) {
        val label = stringResource(Res.string.reveal_hide_label)
        RowAction(
            onClick = onHide,
            modifier = Modifier.semantics {
                onClick(label) {
                    onHide()
                    true
                }
            },
        ) {
            Text(stringResource(Res.string.reveal_hide))
        }
    } else {
        val label = stringResource(Res.string.reveal_show_label, UntrustedString.of(key).visibleText)
        ObscuredTouchGuard {
            RowAction(
                onClick = onShow,
                enabled = reveal.phase != RevealPhase.Verifying && !reading,
                modifier = Modifier.focusBackAfter(
                    reveal.phase == RevealPhase.Verifying || reading,
                ).testTag(revealShowTag(path)).semantics {
                    onClick(label) {
                        onShow()
                        true
                    }
                },
            ) { ButtonProgress(reading) { Text(stringResource(Res.string.reveal_show)) } }
        }
    }
}

/** What a screen reader says of a hidden value. */
@Composable
internal fun hiddenSpoken(length: Int?): String = if (length == null) {
    stringResource(Res.string.reveal_hidden_spoken_unknown)
} else {
    pluralStringResource(Res.plurals.reveal_hidden_spoken, length, length)
}

/**
 * A shown value, inline below its masked line, in the same window: never a dialog, sheet, popup or menu. Its text is read
 * from the value only while this is drawn ([RevealedText.of]); a value whose reveal ended draws nothing. It is drawn as
 * untrusted text: control, bidi and zero-width characters as markers, never obeyed; at most 16 KiB of it.
 *
 * The text carries password semantics, so the accessibility node is marked as a password, and is marked as sensitive
 * data, so on Android 14 and later only accessibility tools (services that declare themselves such, as TalkBack does)
 * get it; below that, like the screen, every accessibility service gets the text while it is drawn. Nothing announces it. It is not selectable (no `SelectionContainer`): the
 * one way to the clipboard is Copy, which copies the whole value exactly, only on its own tap, through [onCopy].
 */
@Composable
internal fun ShownValueBlock(
    path: ObjectPath,
    key: String,
    shown: ShownValue,
    onCopy: (String) -> Unit,
    onToggleBase64: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val text = remember(shown.value, shown.base64) { RevealedText.of(shown.value, shown.base64) } ?: return
    val name = UntrustedString.of(key).visibleText
    val mono = Pock8sTheme.type.monoSmall
    Column(modifier.fillMaxWidth().testTag(revealValueTag(path)), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (shown.changed) {
            Text(
                stringResource(Res.string.reveal_changed),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.status(HealthState.WARNING),
            )
        }
        val size = size(text.bytes)
        Text(
            when {
                text.empty -> stringResource(Res.string.reveal_empty)
                text.binary -> stringResource(Res.string.reveal_binary, size)
                text.base64 -> stringResource(Res.string.reveal_stored)
                else -> stringResource(Res.string.reveal_text, size)
            },
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
        )
        // Said before the value, so the cut, a copy that keeps control characters and a value too large to copy are known
        // before the reading starts and before Copy.
        if (text.cut) {
            val part = stringResource(Res.string.reveal_part, RevealedText.ON_SCREEN.toString(), text.length.toString())
            Text(
                if (text.copyable) part + " " + stringResource(Res.string.reveal_part_copy) else part,
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
            )
        }
        if (!text.copyable) {
            Text(
                stringResource(Res.string.reveal_too_large, SECRET_COPY_LIMIT.toString()),
                modifier = Modifier.testTag(revealTooLargeTag(path)),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
            )
        } else if (text.controls) {
            Text(
                stringResource(Res.string.reveal_controls),
                modifier = Modifier.testTag(revealControlsTag(path)),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.status(HealthState.WARNING),
            )
        }
        val actions: @Composable () -> Unit = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val copyLabel = stringResource(Res.string.reveal_copy_label, name)
                val copy = {
                    // Read now, on the tap, and only while the reveal holds; nothing when it ended.
                    RevealedText.whole(shown.value, shown.base64)?.let(onCopy)
                    Unit
                }
                if (text.copyable) {
                    RowAction(
                        onClick = copy,
                        modifier = Modifier.testTag(revealCopyTag(path)).semantics {
                            onClick(copyLabel) {
                                copy()
                                true
                            }
                        },
                    ) { Text(stringResource(Res.string.reveal_copy)) }
                }
                if (!text.binary && !text.empty && shown.value.encoding == RevealedValue.Encoding.BASE64) {
                    val toggleLabel =
                        stringResource(if (text.base64) Res.string.reveal_as_text_label else Res.string.reveal_as_base64_label, name)
                    RowAction(
                        onClick = onToggleBase64,
                        modifier = Modifier.testTag(revealBase64Tag(path)).semantics {
                            onClick(toggleLabel) {
                                onToggleBase64()
                                true
                            }
                        },
                    ) { Text(stringResource(if (text.base64) Res.string.reveal_as_text else Res.string.reveal_as_base64)) }
                }
            }
        }
        // A long value has its actions above it, so Copy is not pages away at a large font.
        if (text.cut) actions()
        if (!text.empty) {
            UntrustedText(
                text.shown,
                Modifier.fillMaxWidth().sensitiveValue(),
                style = mono,
                color = Pock8sTheme.colors.text,
                maxLength = RevealedText.ON_SCREEN,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
                allowLineBreaks = true,
            )
        }
        if (!text.cut) actions()
    }
}

/** Why one value could not be shown; the reveal stays open for the others. */
@Composable
internal fun ValueProblemText(path: ObjectPath, problem: ValueProblem) {
    WholeUntrustedText(
        when (problem) {
            ValueProblem.Missing -> stringResource(Res.string.reveal_missing)
            ValueProblem.Stale -> stringResource(Res.string.reveal_stale)
            ValueProblem.NotShown -> stringResource(Res.string.reveal_not_shown)
            is ValueProblem.Failed -> failureText(problem.failure)
        },
        modifier = Modifier.testTag(revealProblemTag(path)),
        style = MaterialTheme.typography.bodySmall,
        color = Pock8sTheme.colors.status(HealthState.WARNING),
    )
}

@Composable
private fun size(bytes: Int): String = when {
    bytes < KIB -> pluralStringResource(Res.plurals.reveal_bytes, bytes, bytes.toString())
    bytes < MIB -> stringResource(Res.string.reveal_kib, oneDecimal(bytes, KIB))
    else -> stringResource(Res.string.reveal_mib, oneDecimal(bytes, MIB))
}

private fun oneDecimal(bytes: Int, unit: Int): String {
    val tenths = (bytes.toLong() * 10 + unit / 2) / unit
    return "${tenths / 10}.${tenths % 10}"
}

private const val KIB = 1024
private const val MIB = 1024 * 1024
