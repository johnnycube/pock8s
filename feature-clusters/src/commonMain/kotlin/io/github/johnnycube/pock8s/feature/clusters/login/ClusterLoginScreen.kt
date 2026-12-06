package io.github.johnnycube.pock8s.feature.clusters.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ClusterIdentity
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterPage
import io.github.johnnycube.pock8s.feature.clusters.common.Columns
import io.github.johnnycube.pock8s.feature.clusters.common.IconLine
import io.github.johnnycube.pock8s.feature.clusters.common.LabelledValue
import io.github.johnnycube.pock8s.feature.clusters.common.PrimaryButton
import io.github.johnnycube.pock8s.feature.clusters.common.Section
import io.github.johnnycube.pock8s.feature.clusters.common.failureText
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.cluster_gone
import io.github.johnnycube.pock8s.feature.clusters.resources.login_activity
import io.github.johnnycube.pock8s.feature.clusters.resources.login_allow
import io.github.johnnycube.pock8s.feature.clusters.resources.login_cancel
import io.github.johnnycube.pock8s.feature.clusters.resources.login_consent_body
import io.github.johnnycube.pock8s.feature.clusters.resources.login_consent_shared
import io.github.johnnycube.pock8s.feature.clusters.resources.login_consent_shared_one
import io.github.johnnycube.pock8s.feature.clusters.resources.login_consent_title
import io.github.johnnycube.pock8s.feature.clusters.resources.login_deny
import io.github.johnnycube.pock8s.feature.clusters.resources.login_issuer
import io.github.johnnycube.pock8s.feature.clusters.resources.login_log_in
import io.github.johnnycube.pock8s.feature.clusters.resources.login_log_in_again
import io.github.johnnycube.pock8s.feature.clusters.resources.login_no_oidc
import io.github.johnnycube.pock8s.feature.clusters.resources.login_server
import io.github.johnnycube.pock8s.feature.clusters.resources.login_status_in
import io.github.johnnycube.pock8s.feature.clusters.resources.login_status_in_as
import io.github.johnnycube.pock8s.feature.clusters.resources.login_status_interrupted
import io.github.johnnycube.pock8s.feature.clusters.resources.login_status_rejected
import io.github.johnnycube.pock8s.feature.clusters.resources.login_status_required
import io.github.johnnycube.pock8s.feature.clusters.resources.login_title
import io.github.johnnycube.pock8s.feature.clusters.resources.login_waiting
import io.github.johnnycube.pock8s.ui.environment.EnvironmentTag
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

object LoginTags {
    const val ALLOW = "login-allow"
    const val DENY = "login-deny"
    const val LOG_IN = "login-log-in"
    const val CANCEL = "login-cancel"
    const val STATUS = "login-status"
    const val CONSENT = "login-consent"
}

/**
 * The identity of an OIDC cluster: consent for this server first, naming the identity provider, the account and the
 * server; then the login in the browser with a visible wait that can be cancelled; and the identity's state in words.
 */
@Composable
fun ClusterLoginScreen(state: ClusterLoginState, onIntent: (ClusterLoginIntent) -> Unit, modifier: Modifier = Modifier) {
    val activity = if (state.phase == LoginPhase.Waiting) stringResource(Res.string.login_activity) else null
    ClusterPage(
        stringResource(Res.string.login_title),
        onBack = { onIntent(ClusterLoginIntent.Back) },
        modifier = modifier,
        activity = activity,
    ) {
        val cluster = state.cluster
        val identity = state.identity
        when {
            !state.loaded -> return@ClusterPage
            cluster == null -> {
                Text(stringResource(Res.string.cluster_gone))
                return@ClusterPage
            }
            identity == null -> {
                Text(stringResource(Res.string.login_no_oidc))
                return@ClusterPage
            }
        }
        Columns(
            first = {
                Section(title = null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(cluster.code, style = Pock8sTheme.type.code)
                        UntrustedText(cluster.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        EnvironmentTag(cluster.environment)
                    }
                    LabelledValue(stringResource(Res.string.login_issuer), identity.identity.issuer, mono = true)
                    LabelledValue(stringResource(Res.string.login_server), identity.server.toString(), mono = true)
                    state.status?.let { StatusLine(it) }
                }
            },
            second = {
                if (state.needsConsent) Consent(identity, state.consentBusy, onIntent) else LoginActions(state, onIntent)
            },
        )
    }
}

@Composable
private fun Consent(identity: ClusterIdentity, busy: Boolean, onIntent: (ClusterLoginIntent) -> Unit) {
    val account = (identity.session as? IdentitySession.Active)?.account
    Section(stringResource(Res.string.login_consent_title), modifier = Modifier.testTag(LoginTags.CONSENT)) {
        val who = account?.let { "$it, ${identity.issuerHost}" } ?: identity.issuerHost
        UntrustedText(
            stringResource(Res.string.login_consent_body, who, identity.server.toString()),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 6,
            maxLength = 600,
        )
        when (identity.otherClusters) {
            0 -> Unit
            1 -> Text(
                stringResource(Res.string.login_consent_shared_one),
                style = MaterialTheme.typography.bodyMedium,
                color = Pock8sTheme.colors.textMuted,
            )
            else -> Text(
                stringResource(Res.string.login_consent_shared, identity.otherClusters),
                style = MaterialTheme.typography.bodyMedium,
                color = Pock8sTheme.colors.textMuted,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(
                stringResource(Res.string.login_allow),
                onClick = { onIntent(ClusterLoginIntent.AllowServer) },
                busy = busy,
                modifier = Modifier.testTag(LoginTags.ALLOW),
            )
            TextButton(
                onClick = { onIntent(ClusterLoginIntent.DenyServer) },
                modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(LoginTags.DENY),
            ) { Text(stringResource(Res.string.login_deny)) }
        }
    }
}

@Composable
private fun LoginActions(state: ClusterLoginState, onIntent: (ClusterLoginIntent) -> Unit) {
    Section(title = null) {
        when (state.phase) {
            LoginPhase.Waiting -> {
                // The page's activity bar shows the wait; the text says what to do meanwhile.
                Text(stringResource(Res.string.login_waiting), style = MaterialTheme.typography.bodyLarge)
                OutlinedButton(
                    onClick = { onIntent(ClusterLoginIntent.CancelLogin) },
                    modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(LoginTags.CANCEL),
                ) { Text(stringResource(Res.string.login_cancel)) }
            }
            LoginPhase.Idle -> {
                val loggedIn = state.status is IdentityStatus.LoggedIn
                val label = if (loggedIn) Res.string.login_log_in_again else Res.string.login_log_in
                if (loggedIn) {
                    OutlinedButton(
                        onClick = { onIntent(ClusterLoginIntent.Login) },
                        modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(LoginTags.LOG_IN),
                    ) { Text(stringResource(label)) }
                } else {
                    PrimaryButton(
                        stringResource(label),
                        onClick = { onIntent(ClusterLoginIntent.Login) },
                        modifier = Modifier.testTag(LoginTags.LOG_IN),
                    )
                }
            }
        }
    }
}

@Composable
internal fun StatusLine(status: IdentityStatus) {
    val colors = Pock8sTheme.colors
    Row(Modifier.testTag(LoginTags.STATUS)) {
        when (status) {
            is IdentityStatus.LoggedIn -> IconLine(Pock8sIcons.Key, colors.status(HealthState.HEALTHY)) {
                val text = status.account?.let { stringResource(
                    Res.string.login_status_in_as,
                    it,
                ) } ?: stringResource(Res.string.login_status_in)
                UntrustedText(text, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
            }
            IdentityStatus.LoginRequired -> IconLine(Pock8sIcons.Lock, colors.status(HealthState.WARNING)) {
                Text(stringResource(Res.string.login_status_required), style = MaterialTheme.typography.bodyLarge)
            }
            IdentityStatus.Interrupted -> IconLine(Pock8sIcons.Lock, colors.status(HealthState.WARNING)) {
                Text(stringResource(Res.string.login_status_interrupted), style = MaterialTheme.typography.bodyLarge)
            }
            is IdentityStatus.Rejected -> IconLine(Pock8sIcons.Blocked, colors.status(HealthState.FAILED)) {
                Text(
                    stringResource(Res.string.login_status_rejected) + ". " + failureText(status.failure),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}
