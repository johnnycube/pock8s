package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.resources.generated.Res
import io.github.johnnycube.pock8s.feature.resources.generated.action_copy_kubectl
import io.github.johnnycube.pock8s.feature.resources.generated.action_copy_name
import io.github.johnnycube.pock8s.feature.resources.generated.action_delete
import io.github.johnnycube.pock8s.feature.resources.generated.action_edit
import io.github.johnnycube.pock8s.feature.resources.generated.action_events
import io.github.johnnycube.pock8s.feature.resources.generated.action_logs
import io.github.johnnycube.pock8s.feature.resources.generated.action_missing_permission
import io.github.johnnycube.pock8s.feature.resources.generated.action_not_in_release
import io.github.johnnycube.pock8s.feature.resources.generated.action_restart
import io.github.johnnycube.pock8s.feature.resources.generated.action_scale
import io.github.johnnycube.pock8s.feature.resources.generated.action_yaml
import io.github.johnnycube.pock8s.feature.resources.generated.copy_command
import io.github.johnnycube.pock8s.feature.resources.generated.details
import io.github.johnnycube.pock8s.feature.resources.generated.logs_missing_permission
import io.github.johnnycube.pock8s.feature.resources.generated.sheet_title
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.status.StatusBadge
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal const val ACTION_SHEET_TAG = "action-sheet"

/**
 * The sheet of one object (research "Row interaction", action sheet): header, read verbs, copy, then the write verbs
 * disabled because v0.1 is read-only, delete last and set apart. A forbidden action stays visible and names the
 * missing permission; nothing is hidden. Drawn inside the screen instead of a platform popup, so it is part of the
 * screen's state, its tests and its screenshots. On phones it rises from the bottom; on wider windows it is a card of
 * at most 480dp, as the spec's sheets are.
 */
@Composable
internal fun ActionSheet(sheet: ActionSheetModel, layout: LayoutClass, onIntent: (ListIntent) -> Unit) {
    val copy = rememberCopyText()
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
                    .clickable { onIntent(ListIntent.Read(key, ReadAction.DETAILS)) }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    UntrustedText(ref.label, style = Pock8sTheme.type.mono)
                    UntrustedText(
                        listOfNotNull(ref.namespace, sheet.cluster).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = Pock8sTheme.colors.textMuted,
                    )
                }
                StatusBadge(sheet.row.health, reason = sheet.row.reason, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            SheetItem(Res.string.details) { onIntent(ListIntent.Read(key, ReadAction.DETAILS)) }
            if (sheet.drill) SheetItem(drillWords(ref.kind).first) { onIntent(ListIntent.Read(key, ReadAction.DRILL)) }
            sheet.logs?.let { logs -> LogsItem(logs, copy) { onIntent(ListIntent.Read(key, ReadAction.LOGS)) } }
            SheetItem(Res.string.action_yaml) { onIntent(ListIntent.Read(key, ReadAction.YAML)) }
            SheetItem(Res.string.action_events) { onIntent(ListIntent.Read(key, ReadAction.EVENTS)) }
            SheetItem(Res.string.action_copy_name) {
                copy(ref.name)
                onIntent(ListIntent.NameCopied)
            }
            SheetItem(Res.string.action_copy_kubectl) {
                copy(kubectlGet(ref.kind.toString(), ref.name, ref.namespace))
                onIntent(ListIntent.DismissActions)
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            sheet.writes.filter { it.verb != WriteVerb.DELETE }.forEach { WriteItem(it, copy) }
            sheet.writes.filter { it.verb == WriteVerb.DELETE }.forEach {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                WriteItem(it, copy)
            }
        }
    }
}

/** `kubectl get pod api-1 -n shop`: a copyable command for people who continue in a terminal. */
internal fun kubectlGet(kind: String, name: String, namespace: String?): String =
    "kubectl get ${kind.lowercase()} $name" + (namespace?.let { " -n $it" } ?: "")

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

/** Logs: a read like Details, or, when RBAC denies it, visible and disabled with the missing permission. */
@Composable
private fun LogsItem(logs: LogsActionModel, copy: (String) -> Unit, onClick: () -> Unit) {
    if (logs.enabled) return SheetItem(Res.string.action_logs, onClick)
    val missing = stringResource(Res.string.logs_missing_permission, logs.missingPermission.orEmpty())
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = false, role = Role.Button) {}
            .semantics(mergeDescendants = true) { stateDescription = missing }
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(Res.string.action_logs),
                style = MaterialTheme.typography.bodyLarge,
                color = Pock8sTheme.colors.text.copy(alpha = 0.38f),
            )
            UntrustedText(
                missing,
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        logs.kubectl?.let { command -> TextButton(onClick = { copy(command) }) { Text(stringResource(Res.string.copy_command)) } }
    }
}

private fun WriteVerb.label(): StringResource = when (this) {
    WriteVerb.RESTART -> Res.string.action_restart
    WriteVerb.SCALE -> Res.string.action_scale
    WriteVerb.EDIT -> Res.string.action_edit
    WriteVerb.DELETE -> Res.string.action_delete
}

/** A disabled write: visible, greyed, with the reason as text and as the spoken state. */
@Composable
private fun WriteItem(action: WriteActionModel, copy: (String) -> Unit) {
    val notInRelease = stringResource(Res.string.action_not_in_release)
    val missing = action.missingPermission?.let { stringResource(Res.string.action_missing_permission, it) }
    val reason = listOfNotNull(notInRelease, missing).joinToString(". ")
    val disabledColor = Pock8sTheme.colors.text.copy(alpha = 0.38f)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = false, role = Role.Button) {}
            .semantics(mergeDescendants = true) { stateDescription = reason }
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(action.verb.label()),
                style = MaterialTheme.typography.bodyLarge,
                color = if (action.verb == WriteVerb.DELETE) {
                    Pock8sTheme.colors.status(HealthState.FAILED).copy(alpha = 0.5f)
                } else {
                    disabledColor
                },
            )
            Text(notInRelease, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
            missing?.let {
                UntrustedText(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        action.kubectl?.let { command ->
            TextButton(onClick = { copy(command) }) { Text(stringResource(Res.string.copy_command)) }
        }
    }
}
