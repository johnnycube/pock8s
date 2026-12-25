package io.github.johnnycube.pock8s.feature.clusters.settings

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.DetectionStatus
import io.github.johnnycube.pock8s.domain.model.FoundBy
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpointField
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.clusters.add.LabelledCheckbox
import io.github.johnnycube.pock8s.feature.clusters.common.FormField
import io.github.johnnycube.pock8s.feature.clusters.common.IconLine
import io.github.johnnycube.pock8s.feature.clusters.common.Section
import io.github.johnnycube.pock8s.feature.clusters.common.failureText
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_automatic
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_automatic_meaning
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_by_name
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_by_operator
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_by_stack
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_by_user
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_by_vmsingle
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_check_again
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_custom
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_custom_meaning
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_damaged
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_error_namespace
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_error_path
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_error_port
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_error_service
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_found
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_hint
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_look_again
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_looking
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_namespace
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_no_service
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_not_checked
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_not_looked
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_off
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_off_meaning
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_path
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_path_hint
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_port
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_port_hint
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_save
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_service
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_unknown
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_unreadable
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_use
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_use_named
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_charts_warn
import io.github.johnnycube.pock8s.navigation.ClusterSettingsSection
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.metrics.PrometheusWarningText
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Where the Prometheus charts of this cluster come from: the choice, what is known of the Prometheus, the endpoint the user
 * enters, and the warning's switch. Opened for [ClusterSettingsSection.METRICS] the page scrolls here, once, and
 * a screen reader goes on from the heading. The heading takes the focus for that alone: once the focus has moved on, it is
 * no stop of the Tab key.
 *
 * An endpoint saved or a check asked for is answered in the status above the fields, so the status comes into view as soon
 * as it changes.
 */
@Composable
internal fun ChartsSection(
    charts: ChartsState,
    typed: Int,
    busy: Boolean,
    section: ClusterSettingsSection?,
    onIntent: (ClusterSettingsIntent) -> Unit,
) {
    val place = remember { BringIntoViewRequester() }
    val heading = remember { FocusRequester() }
    val opensHere = section == ClusterSettingsSection.METRICS
    var shown by rememberSaveable { mutableStateOf(false) }
    var takesFocus by remember { mutableStateOf(opensHere && !shown) }
    LaunchedEffect(Unit) {
        if (!opensHere || shown) return@LaunchedEffect
        // When the page opens the effect runs before the first layout, and there is no place to scroll to yet.
        withFrameNanos {}
        place.bringIntoView()
        heading.requestFocus()
        // Last, so that a page recreated while it still scrolled goes there again.
        shown = true
    }
    val mode = charts.setting.mode
    val status = remember { BringIntoViewRequester() }
    // What stood there when the user asked, until the answer is there; null while nothing is asked. The answer before stays
    // on the page until the model looks, and is not taken for the new one.
    var askedOver by remember { mutableStateOf<DetectionStatus?>(null) }
    LaunchedEffect(charts.detection, askedOver) {
        val before = askedOver ?: return@LaunchedEffect
        val now = charts.detection
        if (now == DetectionStatus.NotLooked || (now == before && now != DetectionStatus.Looking)) return@LaunchedEffect
        // From here on any answer is the new one, also one that says the same as before.
        if (now == DetectionStatus.Looking) askedOver = now
        withFrameNanos {}
        status.bringIntoView()
        if (now is DetectionStatus.Done) askedOver = null
    }
    val ask = { intent: ClusterSettingsIntent ->
        askedOver = charts.detection
        onIntent(intent)
    }
    // Until a Service is saved there is nothing to check.
    val nothingEntered = mode == PrometheusMode.CUSTOM && charts.setting.endpoint == null
    Section(
        stringResource(Res.string.settings_charts),
        Modifier.bringIntoViewRequester(place).testTag(SettingsTags.CHARTS),
        heading = if (takesFocus) {
            Modifier.focusRequester(heading).onFocusChanged { if (shown && !it.isFocused) takesFocus = false }.focusable()
        } else {
            Modifier
        },
    ) {
        if (mode == PrometheusMode.UNREADABLE) {
            IconLine(Pock8sIcons.Insecure, Pock8sTheme.colors.status(HealthState.WARNING)) {
                Text(
                    stringResource(if (charts.damaged) Res.string.settings_charts_damaged else Res.string.settings_charts_unreadable),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        // A document that cannot be read takes no change, so no choice is offered.
        ModeChoice(mode, enabled = !busy && !charts.damaged) { onIntent(ClusterSettingsIntent.SetChartsMode(it)) }
        if (mode.reads) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .bringIntoViewRequester(status)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(SettingsTags.CHARTS_STATUS),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (nothingEntered) Words(stringResource(Res.string.settings_charts_no_service)) else Status(charts, busy, ask)
            }
            if (!nothingEntered) {
                OutlinedButton(
                    onClick = { ask(ClusterSettingsIntent.LookAgain) },
                    enabled = !busy && charts.detection != DetectionStatus.Looking,
                    modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(SettingsTags.CHARTS_LOOK),
                ) {
                    val custom = mode == PrometheusMode.CUSTOM
                    Text(stringResource(if (custom) Res.string.settings_charts_check_again else Res.string.settings_charts_look_again))
                }
            }
        }
        if (mode == PrometheusMode.CUSTOM) {
            EndpointFields(charts, typed, busy, onIntent, onSave = { ask(ClusterSettingsIntent.SaveEndpoint) })
        }
        charts.warns?.let { warns ->
            LabelledCheckbox(
                checked = warns,
                onChange = { onIntent(ClusterSettingsIntent.SetChartsWarning(it)) },
                text = stringResource(Res.string.settings_charts_warn),
                tag = SettingsTags.CHARTS_WARN,
                enabled = !busy,
            )
        }
        Text(
            stringResource(Res.string.settings_charts_hint),
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
        )
    }
}

@Composable
private fun ModeChoice(selected: PrometheusMode, enabled: Boolean, onSelect: (PrometheusMode) -> Unit) {
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        for (mode in listOf(PrometheusMode.AUTOMATIC, PrometheusMode.CUSTOM, PrometheusMode.OFF)) {
            val (label, meaning) = when (mode) {
                PrometheusMode.AUTOMATIC -> Res.string.settings_charts_automatic to Res.string.settings_charts_automatic_meaning
                PrometheusMode.CUSTOM -> Res.string.settings_charts_custom to Res.string.settings_charts_custom_meaning
                else -> Res.string.settings_charts_off to Res.string.settings_charts_off_meaning
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = Dimensions.MinTouchTarget)
                    .selectable(selected = mode == selected, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(mode) })
                    .testTag(SettingsTags.charts(mode))
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = mode == selected, onClick = null, enabled = enabled)
                Column(Modifier.padding(start = 12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(meaning),
                        Modifier.spokenInRow(stringResource(meaning)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Pock8sTheme.colors.textMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Status(charts: ChartsState, busy: Boolean, onIntent: (ClusterSettingsIntent) -> Unit) {
    val custom = charts.setting.mode == PrometheusMode.CUSTOM
    when (val status = charts.detection) {
        DetectionStatus.NotLooked -> Words(
            stringResource(if (custom) Res.string.settings_charts_not_checked else Res.string.settings_charts_not_looked),
        )
        DetectionStatus.Looking -> Words(stringResource(Res.string.settings_charts_looking))
        is DetectionStatus.Done -> when (val result = status.result) {
            is PrometheusDetection.Found -> {
                Words(stringResource(Res.string.settings_charts_found))
                WholeUntrustedText(result.endpoint.label, style = Pock8sTheme.type.mono)
                Words(stringResource(foundBy(result.how)))
            }
            is PrometheusDetection.Unknown -> Words(stringResource(Res.string.settings_charts_unknown, failureText(result.failure)))
            else -> {
                PrometheusWarningText(result, onCopy = rememberCopyText())
                if (result is PrometheusDetection.Ambiguous) {
                    result.candidates.forEach { candidate ->
                        WholeUntrustedText(candidate.endpoint.label, style = Pock8sTheme.type.mono)
                        // Drawn below its Service; a screen reader hears it by itself, so it says which one.
                        val use =
                            stringResource(Res.string.settings_charts_use_named, UntrustedString.of(candidate.endpoint.label).visibleText)
                        OutlinedButton(
                            onClick = { onIntent(ClusterSettingsIntent.UseCandidate(candidate.endpoint)) },
                            enabled = !busy,
                            modifier = Modifier
                                .heightIn(min = Dimensions.MinTouchTarget)
                                .testTag(SettingsTags.useCandidate(candidate.endpoint))
                                .semantics { contentDescription = use },
                        ) { Text(stringResource(Res.string.settings_charts_use)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Words(text: String) = WholeUntrustedText(text, style = MaterialTheme.typography.bodyMedium)

private fun foundBy(how: FoundBy): StringResource = when (how) {
    FoundBy.KUBE_PROMETHEUS_STACK -> Res.string.settings_charts_by_stack
    FoundBy.PROMETHEUS_OPERATOR -> Res.string.settings_charts_by_operator
    FoundBy.PROMETHEUS_NAME -> Res.string.settings_charts_by_name
    FoundBy.VM_SINGLE -> Res.string.settings_charts_by_vmsingle
    FoundBy.CUSTOM -> Res.string.settings_charts_by_user
}

/** The endpoint's four values: below each other on a phone, two in a row where there is room. */
@Composable
private fun EndpointFields(
    charts: ChartsState,
    typed: Int,
    busy: Boolean,
    onIntent: (ClusterSettingsIntent) -> Unit,
    onSave: () -> Unit,
) {
    val field = @Composable { field: PrometheusEndpointField, modifier: Modifier ->
        EndpointField(field, charts, typed, busy, onIntent, modifier)
    }
    if (LocalLayoutClass.current == LayoutClass.COMPACT) {
        PrometheusEndpointField.entries.forEach { field(it, Modifier) }
    } else {
        PrometheusEndpointField.entries.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { pair.forEach { field(it, Modifier.weight(1f)) } }
        }
    }
    OutlinedButton(
        onClick = onSave,
        enabled = charts.endpointChanged && !busy,
        modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(SettingsTags.CHARTS_SAVE),
    ) { Text(stringResource(Res.string.settings_charts_save)) }
}

@Composable
private fun EndpointField(
    field: PrometheusEndpointField,
    charts: ChartsState,
    typed: Int,
    busy: Boolean,
    onIntent: (ClusterSettingsIntent) -> Unit,
    modifier: Modifier,
) {
    val label = when (field) {
        PrometheusEndpointField.NAMESPACE -> Res.string.settings_charts_namespace
        PrometheusEndpointField.SERVICE -> Res.string.settings_charts_service
        PrometheusEndpointField.PORT -> Res.string.settings_charts_port
        PrometheusEndpointField.PATH_PREFIX -> Res.string.settings_charts_path
    }
    val error = when (field) {
        PrometheusEndpointField.NAMESPACE -> Res.string.settings_charts_error_namespace
        PrometheusEndpointField.SERVICE -> Res.string.settings_charts_error_service
        PrometheusEndpointField.PORT -> Res.string.settings_charts_error_port
        PrometheusEndpointField.PATH_PREFIX -> Res.string.settings_charts_error_path
    }
    val hint = when (field) {
        PrometheusEndpointField.PORT -> Res.string.settings_charts_port_hint
        PrometheusEndpointField.PATH_PREFIX -> Res.string.settings_charts_path_hint
        else -> null
    }
    FormField(
        value = charts.endpointDraft.of(field),
        typed = typed,
        onChange = { text, edit -> onIntent(ClusterSettingsIntent.EditEndpoint(field, text, edit)) },
        label = stringResource(label),
        tag = SettingsTags.endpoint(field),
        modifier = modifier,
        error = if (field in charts.endpointErrors) stringResource(error) else null,
        hint = hint?.let { stringResource(it) },
        enabled = !busy,
        clean = field::clean,
        mono = true,
        keysOnly = true,
    )
}
