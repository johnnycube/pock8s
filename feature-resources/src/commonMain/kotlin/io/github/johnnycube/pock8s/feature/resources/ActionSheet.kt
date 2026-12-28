package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.resources.generated.Res
import io.github.johnnycube.pock8s.feature.resources.generated.action_apply_here
import io.github.johnnycube.pock8s.feature.resources.generated.action_checking
import io.github.johnnycube.pock8s.feature.resources.generated.action_copy_kubectl
import io.github.johnnycube.pock8s.feature.resources.generated.action_copy_kubectl_unsafe
import io.github.johnnycube.pock8s.feature.resources.generated.action_copy_name
import io.github.johnnycube.pock8s.feature.resources.generated.action_edit
import io.github.johnnycube.pock8s.feature.resources.generated.action_events
import io.github.johnnycube.pock8s.feature.resources.generated.action_logs
import io.github.johnnycube.pock8s.feature.resources.generated.action_missing_permission
import io.github.johnnycube.pock8s.feature.resources.generated.action_yaml
import io.github.johnnycube.pock8s.feature.resources.generated.apply_not_in_demo
import io.github.johnnycube.pock8s.feature.resources.generated.details
import io.github.johnnycube.pock8s.feature.resources.generated.details_hint
import io.github.johnnycube.pock8s.feature.resources.generated.logs_missing_permission
import io.github.johnnycube.pock8s.feature.resources.generated.sheet_title
import io.github.johnnycube.pock8s.ui.access.CopyCheckLabel
import io.github.johnnycube.pock8s.ui.access.missingPermissionText
import io.github.johnnycube.pock8s.ui.action.standardActionTitle
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.chips.RowAction
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText
import io.github.johnnycube.pock8s.ui.guard.ObscuredTouchGuard
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.speech.sentences
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.status.StatusBadge
import io.github.johnnycube.pock8s.ui.text.NAME_LINES
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal const val ACTION_SHEET_TAG = "action-sheet"

/**
 * The sheet of one object (research "Row interaction", action sheet): header, read verbs, copy, then the write verbs
 * (spec, "The standard actions"), delete last and set apart. A forbidden action stays visible and names the
 * missing permission; nothing is hidden. Drawn inside the screen instead of a platform popup, so it is part of the
 * screen's state, its tests and its screenshots. On phones it rises from the bottom; on wider windows it is a card of
 * at most 480dp, as the spec's sheets are.
 */
@Composable
internal fun ActionSheet(sheet: ActionSheetModel, layout: LayoutClass, onIntent: (ListIntent) -> Unit) {
    val copy = rememberCopyText()
    // The demo cluster has no admin to ask and nothing kubectl could reach.
    val copyCheck = copy.takeUnless { sheet.demo }
    val key = sheet.row.key
    val ref = sheet.row.ref
    // Sheets rise from the thumb on phones and small tablets; a row's actions are a centred dialog on wide windows,
    // because a popover under the breadcrumb would sit far from the row it belongs to.
    val placement = when (layout) {
        LayoutClass.COMPACT -> OverlayPlacement.BOTTOM_SHEET
        LayoutClass.MEDIUM -> OverlayPlacement.ANCHORED_SHEET
        LayoutClass.EXPANDED -> OverlayPlacement.DIALOG
    }
    Overlay(
        title = stringResource(Res.string.sheet_title),
        placement = placement,
        onDismiss = { onIntent(ListIntent.DismissActions) },
        modifier = Modifier
            .testTag(ACTION_SHEET_TAG)
            .onPreviewKeyEvent { event ->
                if (event.key == Key.Escape) {
                    onIntent(ListIntent.DismissActions)
                    true
                } else {
                    false
                }
            },
        heightFraction = 0.85f,
    ) {
        ActivityBar(sheet.checking, checkingAccessDescription())
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = stringResource(Res.string.details_hint), role = Role.Button) {
                        onIntent(ListIntent.Read(key, ReadAction.DETAILS))
                    }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Beside the status, large text broke the name within its words although it fits on a line of its own.
                val stacked = largeFont()
                val status = @Composable {
                    sheet.row.health?.let { StatusBadge(it, reason = sheet.row.reason, style = MaterialTheme.typography.bodySmall) }
                }
                Column(Modifier.weight(1f)) {
                    UntrustedText(ref.label, style = Pock8sTheme.type.mono, maxLines = if (stacked) NAME_LINES else 1)
                    UntrustedText(
                        listOfNotNull(ref.namespace, sheet.cluster).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = Pock8sTheme.colors.textMuted,
                    )
                    if (stacked) status()
                }
                if (!stacked) status()
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = Pock8sTheme.colors.line)
            SheetItem(Res.string.details) { onIntent(ListIntent.Read(key, ReadAction.DETAILS)) }
            if (sheet.drill) SheetItem(drillWords(ref.kind).first) { onIntent(ListIntent.Read(key, ReadAction.DRILL)) }
            sheet.logs?.let { logs -> LogsItem(logs, copyCheck) { onIntent(ListIntent.Read(key, ReadAction.LOGS)) } }
            SheetItem(Res.string.action_yaml) { onIntent(ListIntent.Read(key, ReadAction.YAML)) }
            SheetItem(Res.string.action_events) { onIntent(ListIntent.Read(key, ReadAction.EVENTS)) }
            // Opens the apply screen in this namespace; the apply itself goes through its own review.
            if (sheet.applyHereEnabled) {
                SheetItem(Res.string.action_apply_here) { onIntent(ListIntent.ApplyHere(key)) }
            } else if (sheet.applyHere) {
                UnavailableItem(Res.string.action_apply_here, Res.string.apply_not_in_demo)
            }
            SheetItem(Res.string.action_copy_name) {
                // The shell says of a refused copy that it was; the sheet closes either way.
                onIntent(if (copy(ref.name)) ListIntent.NameCopied else ListIntent.DismissActions)
            }
            // Offered only when every word of it is plain: the name and the namespace are the cluster's text.
            // Otherwise the item keeps its place, disabled, and says why (nothing is hidden silently).
            val command = sheet.kubectl
            if (command == null) {
                UnavailableItem(Res.string.action_copy_kubectl, Res.string.action_copy_kubectl_unsafe)
            } else {
                SheetItem(Res.string.action_copy_kubectl) {
                    copy(command)
                    onIntent(ListIntent.DismissActions)
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = Pock8sTheme.colors.line)
            val act = { action: StandardAction? -> onIntent(ListIntent.Act(key, action)) }
            // Off production a reversible action goes out with its tap, without a sheet after it.
            ObscuredTouchGuard(reasonPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp)) {
                Column {
                    sheet.writes.filter { it.action != StandardAction.DELETE }.forEach { WriteItem(it, copyCheck, act) }
                    sheet.writes.filter { it.action == StandardAction.DELETE }.forEach {
                        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = Pock8sTheme.colors.line)
                        WriteItem(it, copyCheck, act)
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetItem(label: StringResource, onClick: () -> Unit) {
    Text(
        stringResource(label),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** An item that keeps its place, disabled, with the [reason] under its name: a command that is unsafe to paste, Apply in the demo. */
@Composable
private fun UnavailableItem(label: StringResource, reason: StringResource) {
    val why = stringResource(reason)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = false, role = Role.Button) {}
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Text(
            stringResource(label),
            style = MaterialTheme.typography.bodyLarge,
            color = Pock8sTheme.colors.textMuted,
        )
        Text(why, Modifier.spokenInRow(why), style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
    }
}

/** Logs: a read like Details, or, when it is known to be denied, visible and disabled with the missing permission. */
@Composable
private fun LogsItem(logs: LogsActionModel, copy: ((String) -> Boolean)?, onClick: () -> Unit) {
    val permission = logs.missing ?: return SheetItem(Res.string.action_logs, onClick)
    val missing = stringResource(Res.string.logs_missing_permission, missingPermissionText(permission))
    val label = stringResource(Res.string.action_logs)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = false, role = Role.Button) {}
            // The reason is drawn under the name and read after it.
            .semantics(mergeDescendants = true) {}
            .padding(start = 20.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = Pock8sTheme.colors.textMuted,
            )
            // Never cut: this line is what the user sends to an admin.
            WholeUntrustedText(missing, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
            if (largeFont()) CopyCheck(permission, label, copy)
        }
        if (!largeFont()) CopyCheck(permission, label, copy)
    }
}

/** Beside the line it copies the check of, and in large text under it: beside it, the line would break within its words. None without [copy]. */
@Composable
private fun CopyCheck(missing: MissingPermission?, of: String, copy: ((String) -> Boolean)?) {
    if (copy == null) return
    missing?.kubectl()?.let { command -> RowAction(onClick = { copy(command) }) { CopyCheckLabel(short = true, of = of) } }
}

/**
 * A write: a standard action or the YAML edit the cluster allows, or, visible in muted ink with the reason as text below,
 * one it denies. Delete is in the colour of failure.
 */
@Composable
private fun WriteItem(action: WriteActionModel, copy: ((String) -> Boolean)?, onAct: (StandardAction?) -> Unit) {
    val standard = action.action
    val label = if (standard == null) stringResource(Res.string.action_edit) else standardActionTitle(standard)
    val missing = action.missing?.let { stringResource(Res.string.action_missing_permission, missingPermissionText(it)) }
    val checking = if (!action.checked) stringResource(Res.string.action_checking) else null
    val enabled = action.enabled
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.Button) { onAct(standard) }
            .semantics(mergeDescendants = true) {}
            .padding(start = 20.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                // Its name first, then what holds it back; a denied one has the reason drawn under it.
                Modifier.spokenAs(checking?.let { sentences(listOf(label, it)).removeSuffix(".") }),
                style = MaterialTheme.typography.bodyLarge,
                // Muted, not faint: its name is what the reason under it is about.
                color = when {
                    !enabled -> Pock8sTheme.colors.textMuted
                    standard == StandardAction.DELETE -> Pock8sTheme.colors.status(HealthState.FAILED)
                    else -> Pock8sTheme.colors.text
                },
            )
            missing?.let {
                WholeUntrustedText(it, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
            }
            if (largeFont()) CopyCheck(action.missing, label, copy)
        }
        if (!largeFont()) CopyCheck(action.missing, label, copy)
    }
}
