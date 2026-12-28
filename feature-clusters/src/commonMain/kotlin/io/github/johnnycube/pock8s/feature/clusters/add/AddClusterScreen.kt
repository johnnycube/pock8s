package io.github.johnnycube.pock8s.feature.clusters.add

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ImportRejection
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterPage
import io.github.johnnycube.pock8s.feature.clusters.common.IconLine
import io.github.johnnycube.pock8s.feature.clusters.common.NoticeCard
import io.github.johnnycube.pock8s.feature.clusters.common.NoticeTone
import io.github.johnnycube.pock8s.feature.clusters.common.PrimaryButton
import io.github.johnnycube.pock8s.feature.clusters.common.Section
import io.github.johnnycube.pock8s.feature.clusters.common.failureText
import io.github.johnnycube.pock8s.feature.clusters.common.violationText
import io.github.johnnycube.pock8s.feature.clusters.common.wideLayout
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.add_activity_adding
import io.github.johnnycube.pock8s.feature.clusters.resources.add_activity_importing
import io.github.johnnycube.pock8s.feature.clusters.resources.add_activity_reading
import io.github.johnnycube.pock8s.feature.clusters.resources.add_body
import io.github.johnnycube.pock8s.feature.clusters.resources.add_demo_body
import io.github.johnnycube.pock8s.feature.clusters.resources.add_demo_title
import io.github.johnnycube.pock8s.feature.clusters.resources.add_title
import io.github.johnnycube.pock8s.feature.clusters.resources.done_check_server
import io.github.johnnycube.pock8s.feature.clusters.resources.done_check_server_body
import io.github.johnnycube.pock8s.feature.clusters.resources.done_dropped
import io.github.johnnycube.pock8s.feature.clusters.resources.done_dropped_one
import io.github.johnnycube.pock8s.feature.clusters.resources.done_finish
import io.github.johnnycube.pock8s.feature.clusters.resources.done_log_in
import io.github.johnnycube.pock8s.feature.clusters.resources.done_not_added
import io.github.johnnycube.pock8s.feature.clusters.resources.done_summary
import io.github.johnnycube.pock8s.feature.clusters.resources.done_summary_one
import io.github.johnnycube.pock8s.feature.clusters.resources.done_title
import io.github.johnnycube.pock8s.feature.clusters.resources.insecure
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_issuer_differs
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_title
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_camera_denied
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_camera_settings
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_camera_unavailable
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_credential_still_there
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_file_busy
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_file_interrupted
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_file_timed_out
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_no_contexts
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_no_matching_context
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_not_kubeconfig
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_not_text
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_open_settings
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_rejected
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_review_lost
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_scan_not_kubeconfig
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_scan_too_large
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_source_unavailable
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_too_large
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_unreadable
import io.github.johnnycube.pock8s.feature.clusters.resources.paste_title
import io.github.johnnycube.pock8s.feature.clusters.resources.rejection_blocked
import io.github.johnnycube.pock8s.feature.clusters.resources.rejection_client_secret
import io.github.johnnycube.pock8s.feature.clusters.resources.rejection_client_secret_lost
import io.github.johnnycube.pock8s.feature.clusters.resources.rejection_failed
import io.github.johnnycube.pock8s.feature.clusters.resources.rejection_invalid
import io.github.johnnycube.pock8s.feature.clusters.resources.rejection_opt_in
import io.github.johnnycube.pock8s.feature.clusters.resources.rejection_unknown
import io.github.johnnycube.pock8s.feature.clusters.resources.review_title
import io.github.johnnycube.pock8s.feature.clusters.resources.source_file
import io.github.johnnycube.pock8s.feature.clusters.resources.source_file_body
import io.github.johnnycube.pock8s.feature.clusters.resources.source_manual
import io.github.johnnycube.pock8s.feature.clusters.resources.source_manual_body
import io.github.johnnycube.pock8s.feature.clusters.resources.source_paste
import io.github.johnnycube.pock8s.feature.clusters.resources.source_paste_body
import io.github.johnnycube.pock8s.feature.clusters.resources.source_qr
import io.github.johnnycube.pock8s.feature.clusters.resources.source_qr_body
import io.github.johnnycube.pock8s.ui.context.TryDemo
import io.github.johnnycube.pock8s.ui.environment.EnvironmentTag
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.overlay.stepTitle
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

object AddTags {
    const val ROOT = "add-root"
    const val PASTE_FIELD = "add-paste-field"
    const val PASTE_SUBMIT = "add-paste-submit"
    const val MANUAL_SUBMIT = "add-manual-submit"
    const val HOMELAB_ACK = "add-homelab-ack"
    const val IMPORT = "add-import"
    const val FINISH = "add-finish"
    const val SCANNED = "add-scanned"

    fun source(kind: SourceKind): String = "add-source-${kind.name.lowercase()}"

    fun manual(field: ManualField): String = "add-manual-${field.name.lowercase()}"

    fun secret(field: SecretField): String = "add-secret-${field.name.lowercase()}"

    fun select(context: String): String = "add-select-$context"

    fun optIn(context: String): String = "add-optin-$context"

    fun share(context: String): String = "add-share-$context"

    fun sameLogin(context: String): String = "add-same-login-$context"

    fun name(context: String): String = "add-name-$context"

    fun code(context: String): String = "add-code-$context"

    fun row(context: String): String = "add-row-$context"

    fun server(context: String): String = "add-server-$context"

    fun trust(code: String): String = "add-trust-$code"

    fun login(code: String): String = "add-login-$code"
}

/**
 * The add-cluster flow, stateless. Nothing secret is drawn: the paste field and the secret fields of the form are
 * masked, the review shows servers, credential kinds and findings but never a token or key.
 */
@Composable
fun AddClusterScreen(state: AddClusterState, onIntent: (AddClusterIntent) -> Unit, modifier: Modifier = Modifier) {
    val title = when (state.step) {
        AddStep.CHOOSE -> Res.string.add_title
        AddStep.PASTE -> Res.string.paste_title
        AddStep.MANUAL -> Res.string.manual_title
        AddStep.REVIEW -> Res.string.review_title
        AddStep.DONE -> Res.string.done_title
    }
    val activity = when {
        !state.busy -> null
        state.step == AddStep.MANUAL -> stringResource(Res.string.add_activity_adding)
        state.step == AddStep.REVIEW -> stringResource(Res.string.add_activity_importing)
        else -> stringResource(Res.string.add_activity_reading)
    }
    ClusterPage(
        stringResource(title),
        onBack = { onIntent(AddClusterIntent.Back) },
        modifier = modifier.testTag(AddTags.ROOT),
        activity = activity,
        notice = state.notice?.let { notice -> { Notice(notice, onIntent) } },
        step = state.step,
        said = state.review?.takeIf { state.step == AddStep.REVIEW }?.let { reviewSummary(it) },
    ) {
        when (state.step) {
            AddStep.CHOOSE -> ChooseSource(state, onIntent)
            AddStep.PASTE -> PasteStep(state.paste, state.typed, state.busy, onIntent)
            AddStep.MANUAL -> ManualStep(state.manual, state.typed, state.manualErrors, state.busy, onIntent)
            AddStep.REVIEW -> state.review?.let {
                ReviewStep(it, state.typed, scanned = state.source == SourceKind.QR, state.busy, onIntent)
            }
            AddStep.DONE -> DoneStep(state.result, state.dropped, onIntent)
        }
    }
}

@Composable
private fun Notice(notice: AddNotice, onIntent: (AddClusterIntent) -> Unit) {
    // After Android stopped asking for the camera, only the app's settings can allow it.
    val settings = notice == AddNotice.CameraSettings
    NoticeCard(
        noticeText(notice),
        noticeTone(notice),
        onDismiss = { onIntent(AddClusterIntent.DismissNotice) },
        actionLabel = if (settings) stringResource(Res.string.notice_open_settings) else null,
        onAction = if (settings) ({ onIntent(AddClusterIntent.OpenCameraSettings) }) else null,
    )
}

@Composable
private fun ChooseSource(state: AddClusterState, onIntent: (AddClusterIntent) -> Unit) {
    Text(stringResource(Res.string.add_body), style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
    val sources = listOf(
        Source(SourceKind.FILE, Pock8sIcons.Namespace, Res.string.source_file, Res.string.source_file_body),
        Source(SourceKind.PASTE, Pock8sIcons.Kind, Res.string.source_paste, Res.string.source_paste_body),
        Source(SourceKind.QR, Pock8sIcons.QrCode, Res.string.source_qr, Res.string.source_qr_body),
        Source(SourceKind.MANUAL, Pock8sIcons.Sliders, Res.string.source_manual, Res.string.source_manual_body),
    )
    val perRow = if (wideLayout()) 2 else 1
    sources.chunked(perRow).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { source ->
                SourceCard(
                    source,
                    enabled = !state.busy,
                    Modifier.weight(1f),
                ) { onIntent(AddClusterIntent.Choose(source.kind)) }
            }
        }
    }
    if (state.demoOffered) {
        Section(stringResource(Res.string.add_demo_title)) {
            Text(
                stringResource(Res.string.add_demo_body),
                style = MaterialTheme.typography.bodyMedium,
                color = Pock8sTheme.colors.textMuted,
            )
            TryDemo(state.demoFailed, { onIntent(AddClusterIntent.TryDemo) }, enabled = !state.busy)
        }
    }
}

private class Source(
    val kind: SourceKind,
    val icon: ImageVector,
    val title: StringResource,
    val body: StringResource,
)

@Composable
private fun SourceCard(source: Source, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = Pock8sTheme.colors
    Surface(
        color = colors.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .heightIn(min = 72.dp)
            .testTag(AddTags.source(source.kind))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(source.icon, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(source.title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(source.body),
                    Modifier.spokenInRow(stringResource(source.body)),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
            Icon(Pock8sIcons.ChevronRight, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun DoneStep(result: List<ResultRow>, dropped: Int, onIntent: (AddClusterIntent) -> Unit) {
    val imported = result.filterIsInstance<ResultRow.Imported>()
    val rejected = result.filterIsInstance<ResultRow.Rejected>()
    val summary = if (imported.size ==
        1
    ) {
        stringResource(Res.string.done_summary_one)
    } else {
        stringResource(Res.string.done_summary, imported.size)
    }
    Text(
        summary,
        Modifier.spokenInRow(summary).stepTitle(),
        style = MaterialTheme.typography.titleMedium,
    )
    if (dropped > 0) {
        val text = if (dropped == 1) stringResource(Res.string.done_dropped_one) else stringResource(Res.string.done_dropped, dropped)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
    }
    imported.forEach { row -> ImportedCard(row, onIntent) }
    if (rejected.isNotEmpty()) {
        Section(stringResource(Res.string.done_not_added)) {
            rejected.forEach { row ->
                IconLine(Pock8sIcons.Blocked, Pock8sTheme.colors.status(HealthState.FAILED)) {
                    Column {
                        UntrustedText(row.contextName, style = MaterialTheme.typography.bodyLarge)
                        Text(rejectionText(row.rejection), style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
                    }
                }
            }
        }
    }
    PrimaryButton(
        stringResource(Res.string.done_finish),
        onClick = { onIntent(AddClusterIntent.Finish) },
        modifier = Modifier.testTag(AddTags.FINISH),
    )
}

@Composable
private fun ImportedCard(row: ResultRow.Imported, onIntent: (AddClusterIntent) -> Unit) {
    val colors = Pock8sTheme.colors
    Section(title = null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(row.code, style = Pock8sTheme.type.code)
            Column(Modifier.weight(1f)) {
                UntrustedText(row.name, style = MaterialTheme.typography.titleMedium)
                UntrustedText(row.server, style = Pock8sTheme.type.monoSmall, color = colors.textMuted)
            }
            EnvironmentTag(row.environment)
        }
        if (row.insecure) {
            IconLine(Pock8sIcons.Insecure, colors.status(HealthState.WARNING)) {
                Text(stringResource(Res.string.insecure), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (row.needsTrust) {
            Text(stringResource(Res.string.done_check_server_body), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (row.needsTrust) {
                OutlinedButton(
                    onClick = { onIntent(AddClusterIntent.OpenTrust(row.id)) },
                    modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(AddTags.trust(row.code)),
                ) { Text(stringResource(Res.string.done_check_server)) }
            }
            if (row.needsLogin) {
                OutlinedButton(
                    onClick = { onIntent(AddClusterIntent.OpenLogin(row.id)) },
                    modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(AddTags.login(row.code)),
                ) { Text(stringResource(Res.string.done_log_in)) }
            }
        }
    }
}

@Composable
internal fun LabelledCheckbox(checked: Boolean, onChange: (Boolean) -> Unit, text: String, tag: String, enabled: Boolean = true) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Dimensions.MinTouchTarget)
            .testTag(tag)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) Pock8sTheme.colors.text else Pock8sTheme.colors.textMuted,
            modifier = Modifier.padding(start = 12.dp).spokenInRow(text),
        )
    }
}

@Composable
internal fun noticeText(notice: AddNotice): String = when (notice) {
    AddNotice.TooLarge -> stringResource(Res.string.notice_too_large)
    AddNotice.NotText -> stringResource(Res.string.notice_not_text)
    AddNotice.Unreadable -> stringResource(Res.string.notice_unreadable)
    AddNotice.FileTimedOut -> stringResource(Res.string.notice_file_timed_out)
    AddNotice.FileBusy -> stringResource(Res.string.notice_file_busy)
    AddNotice.FileInterrupted -> stringResource(Res.string.notice_file_interrupted)
    AddNotice.CameraDenied -> stringResource(Res.string.notice_camera_denied)
    AddNotice.CameraSettings -> stringResource(Res.string.notice_camera_settings)
    AddNotice.ScanTooLarge -> stringResource(Res.string.notice_scan_too_large)
    AddNotice.ScanNotKubeconfig -> stringResource(Res.string.notice_scan_not_kubeconfig)
    AddNotice.CameraUnavailable -> stringResource(Res.string.notice_camera_unavailable)
    AddNotice.SourceUnavailable -> stringResource(Res.string.notice_source_unavailable)
    AddNotice.NotKubeconfig -> stringResource(Res.string.notice_not_kubeconfig)
    AddNotice.NoContexts -> stringResource(Res.string.notice_no_contexts)
    AddNotice.ReviewLost -> stringResource(Res.string.notice_review_lost)
    AddNotice.NoMatchingContext -> stringResource(Res.string.notice_no_matching_context)
    AddNotice.CredentialStillThere -> stringResource(Res.string.notice_credential_still_there)
    is AddNotice.Rejected -> stringResource(Res.string.notice_rejected) + " " + rejectionText(notice.rejection)
    is AddNotice.Failed -> failureText(notice.failure)
}

internal fun noticeTone(notice: AddNotice): NoticeTone = when (notice) {
    AddNotice.ReviewLost, AddNotice.FileInterrupted, AddNotice.CredentialStillThere -> NoticeTone.INFO
    else -> NoticeTone.WARNING
}

@Composable
internal fun rejectionText(rejection: ImportRejection): String = when (rejection) {
    is ImportRejection.Blocked -> stringResource(Res.string.rejection_blocked)
    is ImportRejection.OptInMissing -> stringResource(Res.string.rejection_opt_in)
    is ImportRejection.Invalid -> rejection.violations.firstOrNull()?.let { violationText(it) }
        ?: stringResource(Res.string.rejection_invalid)
    ImportRejection.ClientSecretDiffers -> stringResource(Res.string.rejection_client_secret)
    ImportRejection.ClientSecretLost -> stringResource(Res.string.rejection_client_secret_lost)
    is ImportRejection.IssuerDiffers -> stringResource(Res.string.issue_issuer_differs, rejection.stored)
    ImportRejection.UnknownContext -> stringResource(Res.string.rejection_unknown)
    is ImportRejection.Failed -> stringResource(Res.string.rejection_failed) + " " + failureText(rejection.failure)
}
