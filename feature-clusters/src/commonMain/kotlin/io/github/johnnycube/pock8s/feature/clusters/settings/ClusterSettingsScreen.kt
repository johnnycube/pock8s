package io.github.johnnycube.pock8s.feature.clusters.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpointField
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.clusters.add.LabelledCheckbox
import io.github.johnnycube.pock8s.feature.clusters.add.ManualField
import io.github.johnnycube.pock8s.feature.clusters.common.AuthKind
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterPage
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterSummary
import io.github.johnnycube.pock8s.feature.clusters.common.Columns
import io.github.johnnycube.pock8s.feature.clusters.common.EnvironmentChoice
import io.github.johnnycube.pock8s.feature.clusters.common.FingerprintBlock
import io.github.johnnycube.pock8s.feature.clusters.common.FormField
import io.github.johnnycube.pock8s.feature.clusters.common.IconLine
import io.github.johnnycube.pock8s.feature.clusters.common.LabelledValue
import io.github.johnnycube.pock8s.feature.clusters.common.NoticeCard
import io.github.johnnycube.pock8s.feature.clusters.common.NoticeTone
import io.github.johnnycube.pock8s.feature.clusters.common.Section
import io.github.johnnycube.pock8s.feature.clusters.common.authKindText
import io.github.johnnycube.pock8s.feature.clusters.common.failureText
import io.github.johnnycube.pock8s.feature.clusters.common.tlsText
import io.github.johnnycube.pock8s.feature.clusters.common.violationText
import io.github.johnnycube.pock8s.feature.clusters.login.StatusLine
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.cluster_gone
import io.github.johnnycube.pock8s.feature.clusters.resources.insecure
import io.github.johnnycube.pock8s.feature.clusters.resources.login_issuer
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_app_link
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_app_link_body
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_app_link_uri
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_code
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_credential
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_demo_production
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_environment
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_environment_hint
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_exec_counts
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_exec_counts_hint
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_identity
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_name
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_notice_cancelled
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_notice_refused
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_notice_saved
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_open_login
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_open_trust
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_pin
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_pin_none
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_remove
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_remove_body
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_remove_confirm
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_remove_demo_body
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_remove_keep
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_remove_title
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_save_name
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_server
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_server_name
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_title
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_tls
import io.github.johnnycube.pock8s.navigation.ClusterSettingsSection
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.context.DemoMark
import io.github.johnnycube.pock8s.ui.environment.EnvironmentTag
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.focusBackAfter
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.overlay.SheetRegion
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.overlay.sheetTitle
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

object SettingsTags {
    const val EXEC_POLICY = "settings-exec-policy"
    const val NAME = "settings-name"
    const val CODE = "settings-code"
    const val SAVE_NAME = "settings-save-name"
    const val OPEN_TRUST = "settings-open-trust"
    const val OPEN_LOGIN = "settings-open-login"
    const val APP_LINK = "settings-app-link"
    const val CONFIRM_HOLD = "settings-confirm-hold"
    const val CONFIRM_TYPE = "settings-confirm-type"
    const val CHARTS = "settings-prometheus"
    const val CHARTS_STATUS = "settings-prometheus-status"
    const val CHARTS_LOOK = "settings-prometheus-look"
    const val CHARTS_SAVE = "settings-prometheus-save"
    const val CHARTS_WARN = "settings-prometheus-warn"
    const val REMOVE = "settings-remove"
    const val CONFIRM_REMOVE = "settings-confirm-remove"
    const val KEEP = "settings-keep"

    fun charts(mode: PrometheusMode) = "settings-prometheus-${mode.name.lowercase()}"

    fun endpoint(field: PrometheusEndpointField) = "settings-prometheus-${field.name.lowercase()}"

    fun useCandidate(endpoint: PrometheusEndpoint) = "settings-prometheus-use-${endpoint.label}"
}

/**
 * Settings of one cluster. Removal is a button with a confirmation naming the cluster, never a swipe. The page opens at
 * [section] when it was opened for one.
 */
@Composable
fun ClusterSettingsScreen(
    state: ClusterSettingsState,
    onIntent: (ClusterSettingsIntent) -> Unit,
    modifier: Modifier = Modifier,
    section: ClusterSettingsSection? = null,
) {
    Box(modifier.fillMaxSize()) {
        SheetRegion { SettingsPage(state, section, onIntent) }
        val cluster = state.cluster
        if (state.confirmRemove && cluster != null) RemoveConfirmation(cluster, state.busy, onIntent)
    }
}

@Composable
private fun SettingsPage(state: ClusterSettingsState, section: ClusterSettingsSection?, onIntent: (ClusterSettingsIntent) -> Unit) {
    val notice: (@Composable () -> Unit)? = state.notice?.takeIf { state.cluster != null }?.let { notice ->
        {
            NoticeCard(
                noticeText(notice),
                if (notice == SettingsNotice.Saved) NoticeTone.INFO else NoticeTone.WARNING,
                onDismiss = { onIntent(ClusterSettingsIntent.DismissNotice) },
            )
        }
    }
    ClusterPage(stringResource(Res.string.settings_title), onBack = { onIntent(ClusterSettingsIntent.Back) }, notice = notice) {
        val cluster = state.cluster
        if (cluster == null) {
            if (state.loaded) Text(stringResource(Res.string.cluster_gone))
            return@ClusterPage
        }
        if (cluster.demo) DemoTitle(cluster)
        Columns(
            first = {
                // The demo keeps its name.
                if (!cluster.demo) {
                    Section(title = null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FormField(
                                state.nameDraft,
                                state.typed,
                                { text, edit -> onIntent(ClusterSettingsIntent.EditName(text, edit)) },
                                stringResource(Res.string.settings_name),
                                SettingsTags.NAME,
                                modifier = Modifier.weight(1f),
                                error = state.nameErrors.firstOrNull { it !in CODE_ERRORS }?.let { violationText(it) },
                                clean = ManualField.NAME::clean,
                            )
                            FormField(
                                state.codeDraft,
                                state.typed,
                                { text, edit -> onIntent(ClusterSettingsIntent.EditCode(text, edit)) },
                                stringResource(Res.string.settings_code),
                                SettingsTags.CODE,
                                modifier = Modifier.width(110.dp),
                                error = state.nameErrors.firstOrNull { it in CODE_ERRORS }?.let { violationText(it) },
                                clean = ManualField.CODE::clean,
                                mono = true,
                                capitalization = KeyboardCapitalization.Characters,
                            )
                        }
                        OutlinedButton(
                            onClick = { onIntent(ClusterSettingsIntent.SaveName) },
                            enabled = state.nameChanged && !state.busy,
                            modifier = Modifier
                                .focusBackAfter(state.busy)
                                .heightIn(min = Dimensions.MinTouchTarget)
                                .testTag(SettingsTags.SAVE_NAME),
                        ) { Text(stringResource(Res.string.settings_save_name)) }
                    }
                }
                Section(stringResource(Res.string.settings_environment)) {
                    EnvironmentChoice(cluster.environment, { onIntent(ClusterSettingsIntent.SetEnvironment(it)) }, enabled = !state.busy)
                    Text(
                        stringResource(Res.string.settings_environment_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = Pock8sTheme.colors.textMuted,
                    )
                    // Spec, "Production guard rails": exec and port-forward count as writes unless turned off here.
                    LabelledCheckbox(
                        checked = cluster.execCountsAsWrite,
                        onChange = { onIntent(ClusterSettingsIntent.SetExecCountsAsWrite(it)) },
                        text = stringResource(Res.string.settings_exec_counts),
                        tag = SettingsTags.EXEC_POLICY,
                        enabled = !state.busy,
                    )
                    Text(
                        stringResource(Res.string.settings_exec_counts_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = Pock8sTheme.colors.textMuted,
                    )
                }
                if (!cluster.demo) state.confirmation?.let { ConfirmationSection(it, state.busy, onIntent) }
            },
            second = {
                // The demo has no server, no login and no Prometheus, so what it has fills both columns.
                if (cluster.demo) {
                    state.confirmation?.let { ConfirmationSection(it, state.busy, onIntent) }
                } else {
                    ServerSection(cluster, onIntent)
                    if (cluster.auth == AuthKind.OIDC) IdentitySection(state, onIntent)
                    state.charts?.let { ChartsSection(it, state.typed, state.busy, section, onIntent) }
                }
            },
        )
        // Last on the page, below both columns: nobody passes it on the way to a setting.
        RemoveSection(cluster, onIntent)
    }
}

/** Which cluster the page is of, and why it asks so much: any other shows its name in the fields. */
@Composable
private fun DemoTitle(cluster: ClusterSummary) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(
            Modifier.semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(cluster.code, style = Pock8sTheme.type.code)
            UntrustedText(cluster.name, style = MaterialTheme.typography.titleMedium)
            DemoMark()
        }
        Text(
            stringResource(Res.string.settings_demo_production),
            style = MaterialTheme.typography.bodyMedium,
            color = Pock8sTheme.colors.textMuted,
        )
    }
}

@Composable
private fun ServerSection(cluster: ClusterSummary, onIntent: (ClusterSettingsIntent) -> Unit) {
    val colors = Pock8sTheme.colors
    Section(stringResource(Res.string.settings_server)) {
        LabelledValue(stringResource(Res.string.settings_server), cluster.server, mono = true)
        LabelledValue(stringResource(Res.string.settings_tls), tlsText(cluster.tls))
        if (cluster.insecure) {
            IconLine(Pock8sIcons.Insecure, colors.status(HealthState.WARNING)) {
                Text(stringResource(Res.string.insecure), style = MaterialTheme.typography.bodyMedium)
            }
        }
        cluster.serverName?.let { LabelledValue(stringResource(Res.string.settings_server_name), it, mono = true) }
        val pin = cluster.pin
        if (pin != null) {
            FingerprintBlock(stringResource(Res.string.settings_pin), pin)
        } else if (!cluster.insecure) {
            LabelledValue(stringResource(Res.string.settings_pin), stringResource(Res.string.settings_pin_none))
        }
        LabelledValue(stringResource(Res.string.settings_credential), authKindText(cluster.auth))
        OutlinedButton(
            onClick = { onIntent(ClusterSettingsIntent.OpenTrust) },
            modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(SettingsTags.OPEN_TRUST),
        ) { Text(stringResource(Res.string.settings_open_trust)) }
    }
}

@Composable
private fun IdentitySection(state: ClusterSettingsState, onIntent: (ClusterSettingsIntent) -> Unit) {
    Section(stringResource(Res.string.settings_identity)) {
        state.identityIssuer?.let { LabelledValue(stringResource(Res.string.login_issuer), it, mono = true) }
        state.identityStatus?.let { StatusLine(it) }
        OutlinedButton(
            onClick = { onIntent(ClusterSettingsIntent.OpenLogin) },
            modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(SettingsTags.OPEN_LOGIN),
        ) { Text(stringResource(Res.string.settings_open_login)) }
        state.loginRedirect?.let { redirect ->
            LabelledCheckbox(
                checked = redirect == RedirectStyle.APP_LINK,
                onChange = { onIntent(ClusterSettingsIntent.SetAppLink(it)) },
                text = stringResource(Res.string.settings_app_link),
                tag = SettingsTags.APP_LINK,
                enabled = !state.busy,
            )
            Text(
                stringResource(Res.string.settings_app_link_body),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
            )
            // The app's own address, to be copied into the provider's settings: never cut, at any font size.
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(Res.string.settings_app_link_uri),
                    style = MaterialTheme.typography.labelMedium,
                    color = Pock8sTheme.colors.textMuted,
                )
                Text(RedirectStyle.APP_LINK_URI, style = Pock8sTheme.type.mono)
            }
        }
    }
}

@Composable
private fun RemoveSection(cluster: ClusterSummary, onIntent: (ClusterSettingsIntent) -> Unit) {
    val danger = Pock8sTheme.colors.status(HealthState.FAILED)
    Section(stringResource(Res.string.settings_remove)) {
        Text(
            removeBody(cluster),
            style = MaterialTheme.typography.bodyMedium,
            color = Pock8sTheme.colors.textMuted,
        )
        OutlinedButton(
            onClick = { onIntent(ClusterSettingsIntent.AskRemove) },
            colors = ButtonDefaults.outlinedButtonColors(contentColor = danger),
            modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).focusReturnsHere().testTag(SettingsTags.REMOVE),
        ) { Text(stringResource(Res.string.settings_remove)) }
    }
}

/** What the removal does. The demo's own words: it has no credentials, and its made-up objects live as long as the app's process. */
@Composable
private fun removeBody(cluster: ClusterSummary): String =
    stringResource(if (cluster.demo) Res.string.settings_remove_demo_body else Res.string.settings_remove_body)

/**
 * The removal confirmation, drawn in the window like every overlay (a bottom sheet on phones, a dialog on wider windows).
 * It names the cluster with its code and environment, and the destructive button repeats the name.
 */
@Composable
private fun RemoveConfirmation(cluster: ClusterSummary, busy: Boolean, onIntent: (ClusterSettingsIntent) -> Unit) {
    val danger = Pock8sTheme.colors.status(HealthState.FAILED)
    val placement = if (LocalLayoutClass.current == LayoutClass.COMPACT) OverlayPlacement.BOTTOM_SHEET else OverlayPlacement.DIALOG
    Overlay(
        title = stringResource(Res.string.settings_remove_title, cluster.name),
        placement = placement,
        onDismiss = { onIntent(ClusterSettingsIntent.CancelRemove) },
        showTitle = false,
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            UntrustedText(
                stringResource(Res.string.settings_remove_title, cluster.name),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                modifier = Modifier.sheetTitle(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(cluster.code, style = Pock8sTheme.type.code)
                EnvironmentTag(cluster.environment)
                if (cluster.demo) DemoMark()
            }
            Text(removeBody(cluster), style = MaterialTheme.typography.bodyMedium)
            // In large text the button that names the cluster takes a line of its own.
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextAction(
                    onClick = { onIntent(ClusterSettingsIntent.CancelRemove) },
                    modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(SettingsTags.KEEP),
                ) { Text(stringResource(Res.string.settings_remove_keep)) }
                Button(
                    onClick = { onIntent(ClusterSettingsIntent.ConfirmRemove) },
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = danger, contentColor = Pock8sTheme.colors.canvas),
                    modifier = Modifier
                        .focusBackAfter(busy)
                        .heightIn(min = Dimensions.MinTouchTarget)
                        .testTag(SettingsTags.CONFIRM_REMOVE),
                ) { UntrustedText(stringResource(Res.string.settings_remove_confirm, cluster.name), maxLength = 60) }
            }
        }
    }
}

@Composable
private fun noticeText(notice: SettingsNotice): String = when (notice) {
    SettingsNotice.Saved -> stringResource(Res.string.settings_notice_saved)
    SettingsNotice.Cancelled -> stringResource(Res.string.settings_notice_cancelled)
    is SettingsNotice.Refused -> notice.violations.firstOrNull()?.let { violationText(it) }
        ?: stringResource(Res.string.settings_notice_refused)
    is SettingsNotice.Failed -> failureText(notice.failure)
}

/** What is said at the field of the code; everything else is the name's. */
private val CODE_ERRORS = setOf(ClusterViolation.INVALID_CODE, ClusterViolation.CODE_OF_THE_DEMO)
