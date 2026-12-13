package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.edit_discard
import io.github.johnnycube.pock8s.feature.detail.generated.edit_discard_body
import io.github.johnnycube.pock8s.feature.detail.generated.edit_discard_title
import io.github.johnnycube.pock8s.feature.detail.generated.edit_keep_editing
import org.jetbrains.compose.resources.stringResource

/**
 * The one question before a draft that is held in memory only is lost: the edit's and the manifest's. Each screen's
 * ViewModel decides when to ask; the dialog is the same, so both ask in the same words and a dismiss keeps the draft.
 */
@Composable
internal fun DiscardDraftDialog(onDiscard: () -> Unit, onKeepEditing: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        title = { Text(stringResource(Res.string.edit_discard_title)) },
        text = { Text(stringResource(Res.string.edit_discard_body)) },
        confirmButton = { TextButton(onClick = onDiscard) { Text(stringResource(Res.string.edit_discard)) } },
        dismissButton = { TextButton(onClick = onKeepEditing) { Text(stringResource(Res.string.edit_keep_editing)) } },
    )
}
