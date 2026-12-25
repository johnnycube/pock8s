package io.github.johnnycube.pock8s.feature.clusters.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.HoldAnswer
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.clusters.common.IconLine
import io.github.johnnycube.pock8s.feature.clusters.common.Section
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_confirm
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_confirm_damaged
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_confirm_hint
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_confirm_hold
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_confirm_hold_meaning
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_confirm_type
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_confirm_type_meaning
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_confirm_unreadable
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * How a write that asks for a hold is confirmed on this cluster: the button held, or the text typed, for whom holding a
 * button for a second is hard. Offered on every cluster, also where nothing asks for a hold now: a write window or another
 * environment changes that, and the choice then holds already.
 */
@Composable
internal fun ConfirmationSection(confirmation: ConfirmationState, busy: Boolean, onIntent: (ClusterSettingsIntent) -> Unit) {
    val answer = confirmation.answer
    Section(stringResource(Res.string.settings_confirm)) {
        if (answer == HoldAnswer.UNREADABLE) {
            IconLine(Pock8sIcons.Insecure, Pock8sTheme.colors.status(HealthState.WARNING)) {
                Text(
                    stringResource(
                        if (confirmation.damaged) Res.string.settings_confirm_damaged else Res.string.settings_confirm_unreadable,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        // A document that cannot be read takes no change, and says Type, which is what holds until it can be read.
        val enabled = !busy && !confirmation.damaged
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            SettingChoiceRow(
                selected = answer == HoldAnswer.HOLD,
                label = stringResource(Res.string.settings_confirm_hold),
                meaning = stringResource(Res.string.settings_confirm_hold_meaning),
                tag = SettingsTags.CONFIRM_HOLD,
                enabled = enabled,
            ) { onIntent(ClusterSettingsIntent.SetHoldAnswer(HoldAnswer.HOLD)) }
            SettingChoiceRow(
                selected = answer == HoldAnswer.TYPE || confirmation.damaged,
                label = stringResource(Res.string.settings_confirm_type),
                meaning = stringResource(Res.string.settings_confirm_type_meaning),
                tag = SettingsTags.CONFIRM_TYPE,
                enabled = enabled,
            ) { onIntent(ClusterSettingsIntent.SetHoldAnswer(HoldAnswer.TYPE)) }
        }
        Text(
            stringResource(Res.string.settings_confirm_hint),
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
        )
    }
}

/** One choice of a setting with what it means below it; the whole row is the radio button. Stands in a `selectableGroup`. */
@Composable
internal fun SettingChoiceRow(
    selected: Boolean,
    label: String,
    meaning: String,
    tag: String,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Dimensions.MinTouchTarget)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .testTag(tag)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Column(Modifier.padding(start = 12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                meaning,
                Modifier.spokenInRow(meaning),
                style = MaterialTheme.typography.bodyMedium,
                color = Pock8sTheme.colors.textMuted,
            )
        }
    }
}
