package io.github.johnnycube.pock8s.feature.clusters.add

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.johnnycube.pock8s.feature.clusters.KubeconfigLimits
import io.github.johnnycube.pock8s.feature.clusters.common.PrimaryButton
import io.github.johnnycube.pock8s.feature.clusters.common.SecretFormField
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_too_large
import io.github.johnnycube.pock8s.feature.clusters.resources.paste_empty
import io.github.johnnycube.pock8s.feature.clusters.resources.paste_hint
import io.github.johnnycube.pock8s.feature.clusters.resources.paste_hint_one
import io.github.johnnycube.pock8s.feature.clusters.resources.paste_label
import io.github.johnnycube.pock8s.feature.clusters.resources.paste_review
import io.github.johnnycube.pock8s.feature.clusters.resources.source_paste_body
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/** The paste field: masked like a password, with only its size shown, so a kubeconfig on screen never shows a token. */
@Composable
internal fun PasteStep(paste: PasteState, typed: Int, busy: Boolean, onIntent: (AddClusterIntent) -> Unit) {
    Text(stringResource(Res.string.source_paste_body), style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
    SecretFormField(
        value = paste.text.value,
        typed = typed,
        onChange = { text, edit -> onIntent(AddClusterIntent.Paste(text, edit)) },
        label = stringResource(Res.string.paste_label),
        tag = AddTags.PASTE_FIELD,
        enabled = !busy,
        singleLine = false,
        error = if (paste.tooLarge) stringResource(Res.string.notice_too_large) else null,
        limit = KubeconfigLimits.MAX_CHARS,
        refused = paste.tooLarge,
        hint = when {
            paste.text.isEmpty -> stringResource(Res.string.paste_empty)
            paste.lines == 1 -> stringResource(Res.string.paste_hint_one, paste.text.value.length)
            else -> stringResource(Res.string.paste_hint, paste.lines, paste.text.value.length)
        },
    )
    PrimaryButton(
        stringResource(Res.string.paste_review),
        onClick = { onIntent(AddClusterIntent.SubmitPaste) },
        enabled = !paste.text.isBlank && !paste.tooLarge,
        busy = busy,
        modifier = Modifier.testTag(AddTags.PASTE_SUBMIT),
    )
}
