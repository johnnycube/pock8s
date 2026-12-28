package io.github.johnnycube.pock8s.feature.clusters.add

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.IssueSeverity
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.clusters.common.CheckedName
import io.github.johnnycube.pock8s.feature.clusters.common.Columns
import io.github.johnnycube.pock8s.feature.clusters.common.EnvironmentChoice
import io.github.johnnycube.pock8s.feature.clusters.common.FormField
import io.github.johnnycube.pock8s.feature.clusters.common.IconLine
import io.github.johnnycube.pock8s.feature.clusters.common.PrimaryButton
import io.github.johnnycube.pock8s.feature.clusters.common.Section
import io.github.johnnycube.pock8s.feature.clusters.common.authPreviewText
import io.github.johnnycube.pock8s.feature.clusters.common.issueText
import io.github.johnnycube.pock8s.feature.clusters.common.optInBlockText
import io.github.johnnycube.pock8s.feature.clusters.common.optInText
import io.github.johnnycube.pock8s.feature.clusters.common.tlsPreviewText
import io.github.johnnycube.pock8s.feature.clusters.common.wideLayout
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.error_code_demo
import io.github.johnnycube.pock8s.feature.clusters.resources.error_name_demo
import io.github.johnnycube.pock8s.feature.clusters.resources.homelab_warning
import io.github.johnnycube.pock8s.feature.clusters.resources.review_blocked
import io.github.johnnycube.pock8s.feature.clusters.resources.review_choice_blank_name
import io.github.johnnycube.pock8s.feature.clusters.resources.review_choice_code
import io.github.johnnycube.pock8s.feature.clusters.resources.review_choice_duplicate
import io.github.johnnycube.pock8s.feature.clusters.resources.review_choice_opt_in
import io.github.johnnycube.pock8s.feature.clusters.resources.review_code
import io.github.johnnycube.pock8s.feature.clusters.resources.review_context
import io.github.johnnycube.pock8s.feature.clusters.resources.review_dropped
import io.github.johnnycube.pock8s.feature.clusters.resources.review_file_notes
import io.github.johnnycube.pock8s.feature.clusters.resources.review_import
import io.github.johnnycube.pock8s.feature.clusters.resources.review_import_one
import io.github.johnnycube.pock8s.feature.clusters.resources.review_kept
import io.github.johnnycube.pock8s.feature.clusters.resources.review_name
import io.github.johnnycube.pock8s.feature.clusters.resources.review_namespace
import io.github.johnnycube.pock8s.feature.clusters.resources.review_nothing
import io.github.johnnycube.pock8s.feature.clusters.resources.review_same_login
import io.github.johnnycube.pock8s.feature.clusters.resources.review_same_login_stored
import io.github.johnnycube.pock8s.feature.clusters.resources.review_scanned
import io.github.johnnycube.pock8s.feature.clusters.resources.review_select
import io.github.johnnycube.pock8s.feature.clusters.resources.review_share
import io.github.johnnycube.pock8s.feature.clusters.resources.review_share_body
import io.github.johnnycube.pock8s.feature.clusters.resources.review_summary
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * The import review: what the file holds, context by context, with server, credential kind, TLS and every finding,
 * a choice, name, code and environment per context, and in plain words what is added and what is dropped. Values
 * from the file are untrusted text; secrets are never shown, only their kind.
 */
@Composable
internal fun ReviewStep(review: ReviewState, typed: Int, scanned: Boolean, busy: Boolean, onIntent: (AddClusterIntent) -> Unit) {
    // After a scan, the one thing to do next comes first: the code on the other screen is the credential.
    if (scanned) ScannedLine()
    Text(reviewSummary(review), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(Res.string.review_kept), style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
    Text(stringResource(Res.string.review_dropped), style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
    if (review.fileNotes.isNotEmpty()) {
        Section(stringResource(Res.string.review_file_notes)) { review.fileNotes.forEach { IssueLine(it) } }
    }
    review.rows.forEach { row -> ReviewCard(row, typed, busy, onIntent) }
    val label = when (review.importCount) {
        0 -> stringResource(Res.string.review_nothing)
        1 -> stringResource(Res.string.review_import_one)
        else -> stringResource(Res.string.review_import, review.importCount)
    }
    PrimaryButton(
        label,
        onClick = { onIntent(AddClusterIntent.Import) },
        enabled = review.canImport,
        busy = busy,
        modifier = Modifier.testTag(AddTags.IMPORT),
    )
}

/** How many of the file's contexts are to be added; also said when the review opens. */
@Composable
internal fun reviewSummary(review: ReviewState): String =
    stringResource(Res.string.review_summary, review.importCount, review.rows.size)

@Composable
private fun ReviewCard(row: ReviewRow, typed: Int, busy: Boolean, onIntent: (AddClusterIntent) -> Unit) {
    val context = row.contextName
    Section(title = null, modifier = Modifier.testTag(AddTags.row(context))) {
        Text(stringResource(Res.string.review_context), style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.textMuted)
        UntrustedText(context, style = MaterialTheme.typography.titleMedium)
        Columns(
            first = { ContextFacts(row) },
            second = {
                if (row.importable) Choices(row, typed, busy, onIntent) else BlockedFacts(row)
            },
        )
    }
}

@Composable
private fun ContextFacts(row: ReviewRow) {
    val muted = Pock8sTheme.colors.textMuted
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Whole and wrapped, never shortened: for a scanned kubeconfig this line is the only check of where its credentials
        // go, and an ellipsis hides the end of a host (a look-alike of a known name). Where it wraps, a line may end after a
        // dot of the host.
        WholeUntrustedText(
            row.server,
            Modifier.testTag(AddTags.server(row.contextName)),
            style = Pock8sTheme.type.mono,
            softBreakAfter = ".",
        )
        Text(authPreviewText(row.auth), style = MaterialTheme.typography.bodyMedium)
        Text(tlsPreviewText(row.tls), style = MaterialTheme.typography.bodyMedium, color = muted)
        row.serverName?.let { CheckedName(it) }
        row.namespace?.let {
            Text(
                stringResource(Res.string.review_namespace, it),
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
        }
        row.notes.forEach { IssueLine(it) }
    }
}

@Composable
private fun BlockedFacts(row: ReviewRow) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        IconLine(Pock8sIcons.Blocked, Pock8sTheme.colors.status(HealthState.FAILED)) {
            Text(stringResource(Res.string.review_blocked), style = MaterialTheme.typography.titleSmall)
        }
        row.blockers.forEach { IssueLine(it) }
    }
}

@Composable
private fun Choices(row: ReviewRow, typed: Int, busy: Boolean, onIntent: (AddClusterIntent) -> Unit) {
    val context = row.contextName
    val choice = row.choice
    row.requiredOptIns.forEach { optIn ->
        val block = row.optInBlock(optIn)
        IconLine(Pock8sIcons.Insecure, Pock8sTheme.colors.status(HealthState.WARNING)) {
            Text(stringResource(Res.string.homelab_warning), style = MaterialTheme.typography.bodySmall)
        }
        LabelledCheckbox(
            checked = optIn in choice.optIns,
            onChange = { onIntent(AddClusterIntent.SetOptIn(context, optIn, it)) },
            text = optInText(optIn),
            tag = AddTags.optIn(context),
            enabled = !busy && block == null,
        )
        block?.let { Text(optInBlockText(it), style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted) }
        // Unrecognised names are suggested as production. The choice that unblocks the opt-in sits right here, not
        // only behind "Add this context", which the opt-in itself would tick.
        if (block == OptInBlock.PRODUCTION && !choice.selected) {
            EnvironmentChoice(choice.environment, { onIntent(AddClusterIntent.SetEnvironment(context, it)) }, enabled = !busy, named = true)
        }
    }
    LabelledCheckbox(
        checked = choice.selected,
        onChange = { onIntent(AddClusterIntent.Select(context, it)) },
        text = stringResource(Res.string.review_select),
        tag = AddTags.select(context),
        enabled = !busy,
    )
    if (!choice.selected) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FormField(
            choice.name,
            typed,
            { text, edit -> onIntent(AddClusterIntent.Rename(context, text, edit)) },
            stringResource(Res.string.review_name),
            AddTags.name(context),
            modifier = Modifier.weight(1f),
            error = when {
                ChoiceError.BLANK_NAME in row.errors -> stringResource(Res.string.review_choice_blank_name)
                // Before the duplicate: a cluster called demo may be there, and removing it would not free the name.
                ChoiceError.DEMO_NAME in row.errors -> stringResource(Res.string.error_name_demo)
                ChoiceError.DUPLICATE_NAME in row.errors -> stringResource(Res.string.review_choice_duplicate)
                else -> null
            },
            enabled = !busy,
            clean = ManualField.NAME::clean,
        )
        FormField(
            choice.code,
            typed,
            { text, edit -> onIntent(AddClusterIntent.Recode(context, text, edit)) },
            stringResource(Res.string.review_code),
            AddTags.code(context),
            modifier = Modifier.width(if (wideLayout()) 120.dp else 96.dp),
            error = when {
                ChoiceError.INVALID_CODE in row.errors -> stringResource(Res.string.review_choice_code)
                ChoiceError.DEMO_CODE in row.errors -> stringResource(Res.string.error_code_demo)
                else -> null
            },
            enabled = !busy,
            clean = ManualField.CODE::clean,
            mono = true,
            capitalization = KeyboardCapitalization.Characters,
        )
    }
    EnvironmentChoice(choice.environment, { onIntent(AddClusterIntent.SetEnvironment(context, it)) }, enabled = !busy, named = true)
    if (ChoiceError.OPT_IN_MISSING in row.errors) {
        Text(
            stringResource(Res.string.review_choice_opt_in),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    row.identityReuse?.let { reuse ->
        // Said, not asked: contexts with the same settings use one login. The choice is only when this server gets it.
        val users = (reuse.clustersUsingIdentity + reuse.sharedWithContexts).distinct().joinToString(", ")
        UntrustedText(
            if (users.isEmpty()) {
                stringResource(Res.string.review_same_login_stored)
            } else {
                stringResource(Res.string.review_same_login, users)
            },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 6,
            maxLength = 600,
            modifier = Modifier.testTag(AddTags.sameLogin(context)),
        )
        LabelledCheckbox(
            checked = choice.share,
            onChange = { onIntent(AddClusterIntent.Share(context, it)) },
            text = stringResource(Res.string.review_share),
            tag = AddTags.share(context),
            enabled = !busy,
        )
        Text(stringResource(Res.string.review_share_body), style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
    }
}

@Composable
private fun IssueLine(issue: ImportIssue) {
    val colors = Pock8sTheme.colors
    val (icon, tint) = when (issue.severity) {
        IssueSeverity.BLOCKING -> Pock8sIcons.Blocked to colors.status(HealthState.FAILED)
        IssueSeverity.NEEDS_OPT_IN -> Pock8sIcons.Insecure to colors.status(HealthState.WARNING)
        IssueSeverity.INFO -> Pock8sIcons.Activity to colors.textMuted
    }
    IconLine(icon, tint) {
        UntrustedText(
            issueText(issue),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 6,
            allowLineBreaks = false,
        )
    }
}

/** "Scanned. Close the QR code now.", in a frame, as poctos shows it above its contexts. */
@Composable
private fun ScannedLine() {
    val colors = Pock8sTheme.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.raised,
        contentColor = colors.text,
        border = BorderStroke(1.dp, colors.outline),
        modifier = Modifier.fillMaxWidth().testTag(AddTags.SCANNED),
    ) {
        Row(
            Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Pock8sIcons.QrCode, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(20.dp))
            Text(stringResource(Res.string.review_scanned), style = MaterialTheme.typography.titleSmall)
        }
    }
}
