package io.github.johnnycube.pock8s.ui.status

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.status_failed
import io.github.johnnycube.pock8s.ui.resources.status_healthy
import io.github.johnnycube.pock8s.ui.resources.status_progressing
import io.github.johnnycube.pock8s.ui.resources.status_suspended
import io.github.johnnycube.pock8s.ui.resources.status_unknown
import io.github.johnnycube.pock8s.ui.resources.status_warning
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The word of a state when no reason is known: Ready, Progressing, Warning, Failed, Suspended, Unknown. */
@Composable
fun statusWord(state: HealthState): String = stringResource(statusWordResource(state))

private fun statusWordResource(state: HealthState): StringResource = when (state) {
    HealthState.HEALTHY -> Res.string.status_healthy
    HealthState.PROGRESSING -> Res.string.status_progressing
    HealthState.WARNING -> Res.string.status_warning
    HealthState.FAILED -> Res.string.status_failed
    HealthState.SUSPENDED -> Res.string.status_suspended
    HealthState.UNKNOWN -> Res.string.status_unknown
}

/**
 * Glyph and word, never colour alone (CONTRIBUTING.md). [reason] comes from the cluster (`CrashLoopBackOff`,
 * `ProgressDeadlineExceeded`), so it is drawn through [UntrustedText]; without one the state's own word is shown. The
 * state word is the semantic state wherever the badge shows another one, so a screen reader hears "Failed" beside the
 * reason, and never the same word twice. [ownStop] is false in a row that is one control: the badge is then a part of the
 * row's words and no stop beside them.
 */
@Composable
fun StatusBadge(
    state: HealthState,
    modifier: Modifier = Modifier,
    reason: String? = null,
    style: TextStyle = MaterialTheme.typography.labelMedium,
    ownStop: Boolean = true,
) {
    val word = statusWord(state)
    val shown = reason?.takeIf { it.isNotBlank() } ?: word
    val beside = Modifier.semantics { stateBeside(shown, word)?.let { stateDescription = it } }
    Row(
        modifier = if (ownStop) modifier.semantics(mergeDescendants = true) {}.then(beside) else modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusGlyph(state, if (ownStop) Modifier else beside)
        if (reason.isNullOrBlank()) {
            Text(word, style = style, color = Pock8sTheme.colors.text)
        } else {
            UntrustedText(reason, style = style, color = Pock8sTheme.colors.text)
        }
    }
}

/** The state's [word] where it says more than the [shown] one, else null: a word that is drawn is not said again. */
fun stateBeside(shown: String, word: String): String? = word.takeUnless { it.equals(shown.trim(), ignoreCase = true) }
