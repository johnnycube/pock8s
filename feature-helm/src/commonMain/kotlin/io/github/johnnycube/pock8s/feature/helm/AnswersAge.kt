package io.github.johnnycube.pock8s.feature.helm

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import io.github.johnnycube.pock8s.feature.helm.generated.Res
import io.github.johnnycube.pock8s.feature.helm.generated.answers_from
import io.github.johnnycube.pock8s.ui.speech.spokenAge
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.time.formatAge
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

internal const val HELM_ANSWERS_AGE_TAG = "helm-answers-age"

/**
 * How old what the screen shows is, from a minute on, as in poctos. The Helm screens read once and do not watch, so a list left
 * open would say "deployed" for hours, beside an "updated 5m ago" that keeps counting and looks live.
 *
 * Its room is that of the longest age, so nothing below moves when the line comes. No live region: a screen reader comes to it
 * after the title and is not told every minute that nothing happened.
 */
@Composable
internal fun AnswersAge(answeredAt: Instant?, now: Instant) {
    Box {
        AgeLine(formatAge(LONGEST), Modifier.alpha(0f).clearAndSetSemantics {})
        if (answeredAt != null && now - answeredAt >= OLD) {
            val spoken = stringResource(Res.string.answers_from, spokenAge(answeredAt, now))
            AgeLine(formatAge(answeredAt, now), Modifier.testTag(HELM_ANSWERS_AGE_TAG).spokenAs(spoken))
        }
    }
}

@Composable
private fun AgeLine(age: String, modifier: Modifier) {
    Text(
        stringResource(Res.string.answers_from, age),
        modifier,
        style = MaterialTheme.typography.bodySmall,
        color = Pock8sTheme.colors.textMuted,
    )
}

/** Younger answers need no age: the user has just opened the screen or tapped Refresh. */
private val OLD = 1.minutes

/** As wide as an age gets. */
private val LONGEST = 364.days
