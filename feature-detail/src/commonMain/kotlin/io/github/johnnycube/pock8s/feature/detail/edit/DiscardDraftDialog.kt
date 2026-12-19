package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.edit_discard
import io.github.johnnycube.pock8s.feature.detail.generated.edit_discard_body
import io.github.johnnycube.pock8s.feature.detail.generated.edit_discard_title
import io.github.johnnycube.pock8s.feature.detail.generated.edit_keep_editing
import io.github.johnnycube.pock8s.ui.chips.TextAction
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
        // The draft is lost: filled red, as every confirmation of a loss, so it never passes for its neighbour.
        confirmButton = {
            Button(
                onClick = onDiscard,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) { Text(stringResource(Res.string.edit_discard)) }
        },
        dismissButton = { TextAction(onClick = onKeepEditing) { Text(stringResource(Res.string.edit_keep_editing)) } },
    )
}
