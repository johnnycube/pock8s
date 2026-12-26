package io.github.johnnycube.pock8s.feature.clusters.credential

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.clusters.KubeconfigLimits
import io.github.johnnycube.pock8s.feature.clusters.add.AddNotice
import io.github.johnnycube.pock8s.feature.clusters.add.MAX_SECRET
import io.github.johnnycube.pock8s.feature.clusters.add.noticeText
import io.github.johnnycube.pock8s.feature.clusters.add.noticeTone
import io.github.johnnycube.pock8s.feature.clusters.common.AuthKind
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterPage
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterSummary
import io.github.johnnycube.pock8s.feature.clusters.common.Columns
import io.github.johnnycube.pock8s.feature.clusters.common.LabelledValue
import io.github.johnnycube.pock8s.feature.clusters.common.NoticeCard
import io.github.johnnycube.pock8s.feature.clusters.common.PrimaryButton
import io.github.johnnycube.pock8s.feature.clusters.common.SecretFormField
import io.github.johnnycube.pock8s.feature.clusters.common.Section
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.auth_client_certificate
import io.github.johnnycube.pock8s.feature.clusters.resources.auth_token
import io.github.johnnycube.pock8s.feature.clusters.resources.cluster_gone
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_body
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_choose
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_choose_one
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_from_kubeconfig
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_from_kubeconfig_body
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_kind
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_not_needed
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_open_file
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_reading
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_save_token
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_scan
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_server
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_title
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_token
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_token_title
import io.github.johnnycube.pock8s.feature.clusters.resources.credential_use_kubeconfig
import io.github.johnnycube.pock8s.feature.clusters.resources.error_secret_too_large
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_open_settings
import io.github.johnnycube.pock8s.feature.clusters.resources.notice_too_large
import io.github.johnnycube.pock8s.feature.clusters.resources.paste_empty
import io.github.johnnycube.pock8s.feature.clusters.resources.paste_hint
import io.github.johnnycube.pock8s.feature.clusters.resources.paste_hint_one
import io.github.johnnycube.pock8s.feature.clusters.resources.paste_label
import io.github.johnnycube.pock8s.ui.environment.EnvironmentTag
import io.github.johnnycube.pock8s.ui.keys.focusBackAfter
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

object CredentialTags {
    const val OPEN_FILE = "credential-open-file"
    const val SCAN = "credential-scan"
    const val PASTE = "credential-paste"
    const val USE = "credential-use"
    const val TOKEN = "credential-token"
    const val SAVE_TOKEN = "credential-save-token"

    fun context(name: String): String = "credential-context-$name"
}

/** The cluster a screen of this package is about: its code, name, environment and server. */
@Composable
internal fun ClusterHead(cluster: ClusterSummary) {
    Section(title = null) {
        // It wraps: in one row the name was squeezed out at a large font, and it is what the user confirms for.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(cluster.code, style = Pock8sTheme.type.code)
            UntrustedText(cluster.name, style = MaterialTheme.typography.titleMedium)
            EnvironmentTag(cluster.environment)
        }
        LabelledValue(stringResource(Res.string.credential_server), cluster.server, mono = true)
        val kind = when (cluster.auth) {
            AuthKind.TOKEN -> Res.string.auth_token
            AuthKind.CLIENT_CERTIFICATE -> Res.string.auth_client_certificate
            else -> null
        }
        if (kind != null) LabelledValue(stringResource(Res.string.credential_kind), stringResource(kind))
    }
}

/** The way back for a cluster without its credential: a kubeconfig that names the same server, or the token itself. */
@Composable
fun ClusterCredentialScreen(state: ClusterCredentialState, onIntent: (ClusterCredentialIntent) -> Unit, modifier: Modifier = Modifier) {
    ClusterPage(
        stringResource(Res.string.credential_title),
        onBack = { onIntent(ClusterCredentialIntent.Back) },
        modifier = modifier,
        activity = if (state.busy) stringResource(Res.string.credential_reading) else null,
    ) {
        val cluster = state.cluster
        when {
            !state.loaded -> return@ClusterPage
            cluster == null -> {
                Text(stringResource(Res.string.cluster_gone))
                return@ClusterPage
            }
            !state.applies -> {
                Text(stringResource(Res.string.credential_not_needed))
                return@ClusterPage
            }
        }
        state.notice?.let { notice ->
            val settings = notice == AddNotice.CameraSettings
            NoticeCard(
                noticeText(notice),
                noticeTone(notice),
                onDismiss = { onIntent(ClusterCredentialIntent.DismissNotice) },
                actionLabel = if (settings) stringResource(Res.string.notice_open_settings) else null,
                onAction = if (settings) ({ onIntent(ClusterCredentialIntent.OpenCameraSettings) }) else null,
            )
        }
        Columns(
            first = {
                Text(stringResource(Res.string.credential_body), style = MaterialTheme.typography.bodyLarge)
                ClusterHead(cluster)
            },
            second = {
                if (state.contexts.isEmpty()) FromKubeconfig(state, onIntent) else ChooseContext(state, onIntent)
                if (cluster.auth == AuthKind.TOKEN) Token(state, onIntent)
            },
        )
    }
}

@Composable
private fun FromKubeconfig(state: ClusterCredentialState, onIntent: (ClusterCredentialIntent) -> Unit) {
    Section(stringResource(Res.string.credential_from_kubeconfig)) {
        Text(
            stringResource(Res.string.credential_from_kubeconfig_body),
            style = MaterialTheme.typography.bodyMedium,
            color = Pock8sTheme.colors.textMuted,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { onIntent(ClusterCredentialIntent.OpenFile) },
                enabled = !state.busy,
                modifier = Modifier
                    .focusBackAfter(state.busy)
                    .heightIn(min = Dimensions.MinTouchTarget)
                    .testTag(CredentialTags.OPEN_FILE),
            ) { Text(stringResource(Res.string.credential_open_file)) }
            OutlinedButton(
                onClick = { onIntent(ClusterCredentialIntent.ScanQr) },
                enabled = !state.busy,
                modifier = Modifier.focusBackAfter(state.busy).heightIn(min = Dimensions.MinTouchTarget).testTag(CredentialTags.SCAN),
            ) { Text(stringResource(Res.string.credential_scan)) }
        }
        val paste = state.paste
        SecretFormField(
            value = paste.text.value,
            typed = state.typed,
            onChange = { text, edit -> onIntent(ClusterCredentialIntent.Paste(text, edit)) },
            label = stringResource(Res.string.paste_label),
            tag = CredentialTags.PASTE,
            enabled = !state.busy,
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
            stringResource(Res.string.credential_use_kubeconfig),
            onClick = { onIntent(ClusterCredentialIntent.SubmitPaste) },
            enabled = !paste.text.isBlank && !paste.tooLarge,
            busy = state.busy,
            modifier = Modifier.testTag(CredentialTags.USE),
        )
    }
}

/** The names come from the file, so they are drawn as untrusted text. */
@Composable
private fun ChooseContext(state: ClusterCredentialState, onIntent: (ClusterCredentialIntent) -> Unit) {
    Section(stringResource(Res.string.credential_from_kubeconfig)) {
        val question = if (state.contexts.size == 1) Res.string.credential_choose_one else Res.string.credential_choose
        Text(stringResource(question), style = MaterialTheme.typography.bodyLarge)
        state.contexts.forEach { name ->
            OutlinedButton(
                onClick = { onIntent(ClusterCredentialIntent.ChooseContext(name)) },
                enabled = !state.busy,
                modifier = Modifier
                    .focusBackAfter(state.busy)
                    .fillMaxWidth()
                    .heightIn(min = Dimensions.MinTouchTarget)
                    .testTag(CredentialTags.context(name)),
            ) { UntrustedText(name) }
        }
    }
}

@Composable
private fun Token(state: ClusterCredentialState, onIntent: (ClusterCredentialIntent) -> Unit) {
    Section(stringResource(Res.string.credential_token_title)) {
        SecretFormField(
            value = state.token.value,
            typed = state.typed,
            onChange = { text, edit -> onIntent(ClusterCredentialIntent.EditToken(text, edit)) },
            label = stringResource(Res.string.credential_token),
            tag = CredentialTags.TOKEN,
            enabled = !state.busy,
            error = if (state.tokenTooLarge) stringResource(Res.string.error_secret_too_large) else null,
            limit = MAX_SECRET,
            refused = state.tokenTooLarge,
        )
        PrimaryButton(
            stringResource(Res.string.credential_save_token),
            onClick = { onIntent(ClusterCredentialIntent.SubmitToken) },
            enabled = !state.token.isBlank,
            busy = state.busy,
            modifier = Modifier.testTag(CredentialTags.SAVE_TOKEN),
        )
    }
}
