package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.resources.generated.Res
import io.github.johnnycube.pock8s.feature.resources.generated.action_copy_kubectl
import io.github.johnnycube.pock8s.feature.resources.generated.action_copy_name
import io.github.johnnycube.pock8s.feature.resources.generated.action_delete
import io.github.johnnycube.pock8s.feature.resources.generated.action_edit
import io.github.johnnycube.pock8s.feature.resources.generated.action_events
import io.github.johnnycube.pock8s.feature.resources.generated.action_missing_permission
import io.github.johnnycube.pock8s.feature.resources.generated.action_not_in_release
import io.github.johnnycube.pock8s.feature.resources.generated.action_restart
import io.github.johnnycube.pock8s.feature.resources.generated.action_scale
import io.github.johnnycube.pock8s.feature.resources.generated.action_yaml
import io.github.johnnycube.pock8s.feature.resources.generated.copy_command
import io.github.johnnycube.pock8s.feature.resources.generated.details
import io.github.johnnycube.pock8s.feature.resources.generated.sheet_close
import io.github.johnnycube.pock8s.feature.resources.kit.HealthBadge
import io.github.johnnycube.pock8s.feature.resources.kit.LayoutClass
import io.github.johnnycube.pock8s.feature.resources.kit.UntrustedText
import io.github.johnnycube.pock8s.feature.resources.kit.rememberCopyText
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
internal fun BoxScope.ActionSheet(sheet: ActionSheetModel, layout: LayoutClass, onIntent: (ListIntent) -> Unit) {
    val copy = rememberCopyText()
    val key = sheet.row.key
    val ref = sheet.row.ref
    Box(
        Modifier
            .matchParentSize()
            .background(Color.Black.copy(alpha = 0.32f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                onIntent(ListIntent.DismissActions)
            }
            .onPreviewKeyEvent { event ->
                if (event.key == Key.Escape) {
                    onIntent(ListIntent.DismissActions)
                    true
                } else {
                    false
                }
            },
    )
    val compact = layout == LayoutClass.COMPACT
    Surface(
        modifier = Modifier
            .align(if (compact) Alignment.BottomCenter else Alignment.Center)
            .then(if (compact) Modifier.fillMaxWidth() else Modifier.widthIn(max = 480.dp).fillMaxWidth())
            .heightIn(max = 640.dp)
            .testTag(ACTION_SHEET_TAG),
        shape = if (compact) RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp) else RoundedCornerShape(28.dp),
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onIntent(ListIntent.Read(key, ReadAction.DETAILS)) }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    UntrustedText(ref.label, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace))
                    UntrustedText(
                        listOfNotNull(ref.namespace, sheet.cluster).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HealthBadge(sheet.row.health, sheet.row.reason, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            SheetItem(Res.string.details) { onIntent(ListIntent.Read(key, ReadAction.DETAILS)) }
            if (sheet.drill) SheetItem(drillWords(ref.kind).first) { onIntent(ListIntent.Read(key, ReadAction.DRILL)) }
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
            TextButton(onClick = { onIntent(ListIntent.DismissActions) }, modifier = Modifier.align(Alignment.End).padding(end = 12.dp)) {
                Text(stringResource(Res.string.sheet_close))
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
    val disabledColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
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
                color = if (action.verb == WriteVerb.DELETE) MaterialTheme.colorScheme.error.copy(alpha = 0.5f) else disabledColor,
            )
            Text(notInRelease, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            missing?.let {
                UntrustedText(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                )
            }
        }
        action.kubectl?.let { command ->
            TextButton(onClick = { copy(command) }) { Text(stringResource(Res.string.copy_command)) }
        }
    }
}
