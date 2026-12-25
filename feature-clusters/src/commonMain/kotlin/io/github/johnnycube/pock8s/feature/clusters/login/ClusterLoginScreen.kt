package io.github.johnnycube.pock8s.feature.clusters.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ClusterIdentity
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.LoginStage
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.session.PendingLogins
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
import io.github.johnnycube.pock8s.feature.clusters.resources.login_local_network
import io.github.johnnycube.pock8s.feature.clusters.resources.login_log_in
import io.github.johnnycube.pock8s.feature.clusters.resources.login_log_in_again
import io.github.johnnycube.pock8s.feature.clusters.resources.login_lost_under_session
import io.github.johnnycube.pock8s.feature.clusters.resources.login_no_oidc
import io.github.johnnycube.pock8s.feature.clusters.resources.login_relogin_failed
import io.github.johnnycube.pock8s.feature.clusters.resources.login_server
import io.github.johnnycube.pock8s.feature.clusters.resources.login_stage_exchange_refused
import io.github.johnnycube.pock8s.feature.clusters.resources.login_stage_exchange_unreachable
import io.github.johnnycube.pock8s.feature.clusters.resources.login_stage_listener
import io.github.johnnycube.pock8s.feature.clusters.resources.login_stage_no_app_link
import io.github.johnnycube.pock8s.feature.clusters.resources.login_stage_no_client_secret
import io.github.johnnycube.pock8s.feature.clusters.resources.login_stage_no_redirect
import io.github.johnnycube.pock8s.feature.clusters.resources.login_stage_not_returned
import io.github.johnnycube.pock8s.feature.clusters.resources.login_stage_provider
import io.github.johnnycube.pock8s.feature.clusters.resources.login_stage_provider_refused
import io.github.johnnycube.pock8s.feature.clusters.resources.login_stage_redirect_rejected
import io.github.johnnycube.pock8s.feature.clusters.resources.login_stage_tokens_rejected
import io.github.johnnycube.pock8s.feature.clusters.resources.login_status_failed
import io.github.johnnycube.pock8s.feature.clusters.resources.login_status_in
import io.github.johnnycube.pock8s.feature.clusters.resources.login_status_in_as
import io.github.johnnycube.pock8s.feature.clusters.resources.login_status_interrupted
import io.github.johnnycube.pock8s.feature.clusters.resources.login_status_lost
import io.github.johnnycube.pock8s.feature.clusters.resources.login_status_rejected
import io.github.johnnycube.pock8s.feature.clusters.resources.login_status_required
import io.github.johnnycube.pock8s.feature.clusters.resources.login_title
import io.github.johnnycube.pock8s.feature.clusters.resources.login_waiting
import io.github.johnnycube.pock8s.feature.clusters.resources.login_waiting_app_link
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.environment.EnvironmentTag
import io.github.johnnycube.pock8s.ui.failure.FailureAction
import io.github.johnnycube.pock8s.ui.failure.localNetworkText
import io.github.johnnycube.pock8s.ui.guard.ObscuredTouchGuard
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
    const val RELOGIN_FAILED = "login-relogin-failed"
    const val LOST_UNDER_SESSION = "login-lost-under-session"
    const val CONSENT = "login-consent"
    const val SHARED = "login-shared"
    const val GRANT = "login-grant-local-network"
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
                    if (!state.needsConsent) SharedLogin(identity.otherClusters)
                    state.status?.let { StatusLine(it) }
                    state.reloginFailure?.let { ReloginFailedLine(it) }
                    if (state.lostUnderSession) LostUnderSessionLine()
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
        SharedLogin(identity.otherClusters)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ObscuredTouchGuard(Modifier.weight(1f, fill = false)) {
                PrimaryButton(
                    stringResource(Res.string.login_allow),
                    onClick = { onIntent(ClusterLoginIntent.AllowServer) },
                    busy = busy,
                    modifier = Modifier.testTag(LoginTags.ALLOW),
                )
            }
            TextAction(
                onClick = { onIntent(ClusterLoginIntent.DenyServer) },
                modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(LoginTags.DENY),
            ) { Text(stringResource(Res.string.login_deny)) }
        }
    }
}

/** Logging in, or out, here does so for these clusters too, so it is said also without a consent to give. */
@Composable
private fun SharedLogin(otherClusters: Int) {
    if (otherClusters == 0) return
    Text(
        if (otherClusters == 1) {
            stringResource(Res.string.login_consent_shared_one)
        } else {
            stringResource(Res.string.login_consent_shared, otherClusters)
        },
        style = MaterialTheme.typography.bodyMedium,
        color = Pock8sTheme.colors.textMuted,
        modifier = Modifier.testTag(LoginTags.SHARED),
    )
}

/** The provider is on the LAN, on Android 17 without local network access: why, then the dialog or the settings on the tap. */
@Composable
private fun ProviderOnLocalNetwork(failure: KubeFailure.LocalNetworkDenied, busy: Boolean, onIntent: (ClusterLoginIntent) -> Unit) {
    val asked = failure.permission != LocalNetworkPermission.NOT_ASKED
    IconLine(Pock8sIcons.Blocked, Pock8sTheme.colors.status(if (asked) HealthState.WARNING else HealthState.UNKNOWN)) {
        UntrustedText(
            if (asked) localNetworkText(failure) else stringResource(Res.string.login_local_network, failure.server.host),
            style = MaterialTheme.typography.bodyLarge,
            allowLineBreaks = true,
            maxLines = Int.MAX_VALUE,
        )
    }
    FailureAction(
        failure,
        onRetry = { onIntent(ClusterLoginIntent.Login) },
        onResolve = { if (!busy) onIntent(ClusterLoginIntent.GrantLocalNetwork) },
        modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(LoginTags.GRANT),
    )
}

@Composable
private fun LoginActions(state: ClusterLoginState, onIntent: (ClusterLoginIntent) -> Unit) {
    Section(title = null) {
        when (state.phase) {
            LoginPhase.Waiting -> {
                // The page's activity bar shows the wait; the text says what to do meanwhile.
                val appLink = state.identity?.redirect == RedirectStyle.APP_LINK
                val waiting = if (appLink) Res.string.login_waiting_app_link else Res.string.login_waiting
                Text(stringResource(waiting), style = MaterialTheme.typography.bodyLarge)
                OutlinedButton(
                    onClick = { onIntent(ClusterLoginIntent.CancelLogin) },
                    modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(LoginTags.CANCEL),
                ) { Text(stringResource(Res.string.login_cancel)) }
            }
            LoginPhase.Idle -> {
                state.localNetwork?.let { ProviderOnLocalNetwork(it, state.networkBusy, onIntent) }
                val loggedIn = state.status is IdentityStatus.LoggedIn
                val label = if (loggedIn) Res.string.login_log_in_again else Res.string.login_log_in
                // Grant access is the filled button then; the login stays for a permission given in Android's settings.
                if (loggedIn || state.localNetwork != null) {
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
                val text = status.account?.let {
                    stringResource(
                        Res.string.login_status_in_as,
                        it,
                    )
                } ?: stringResource(Res.string.login_status_in)
                UntrustedText(text, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
            }
            IdentityStatus.LoginRequired -> IconLine(Pock8sIcons.Lock, colors.status(HealthState.WARNING)) {
                Text(stringResource(Res.string.login_status_required), style = MaterialTheme.typography.bodyLarge)
            }
            IdentityStatus.Interrupted -> IconLine(Pock8sIcons.Lock, colors.status(HealthState.WARNING)) {
                Text(stringResource(Res.string.login_status_interrupted), style = MaterialTheme.typography.bodyLarge)
            }
            IdentityStatus.Lost -> IconLine(Pock8sIcons.Info, colors.status(HealthState.WARNING)) {
                Text(stringResource(Res.string.login_status_lost), style = MaterialTheme.typography.bodyLarge)
            }
            is IdentityStatus.Rejected -> IconLine(Pock8sIcons.Blocked, colors.status(HealthState.FAILED)) {
                val failure = status.failure
                // A failed login names its stage; the provider's error code in it is provider text.
                if (failure is KubeFailure.LoginFailed) {
                    UntrustedText(
                        stringResource(Res.string.login_status_failed) + ". " + loginStageText(failure),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = Int.MAX_VALUE,
                        maxLength = STAGE_TEXT_MAX_LENGTH,
                        breakAtSpacesOnly = true,
                    )
                } else {
                    Text(
                        stringResource(Res.string.login_status_rejected) + ". " + failureText(failure),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }
    }
}

/** A new login failed while the older session still works: said under the session, with the stage and what to do. */
@Composable
internal fun ReloginFailedLine(failure: KubeFailure) {
    val reason = if (failure is KubeFailure.LoginFailed) loginStageText(failure) else failureText(failure)
    Row(Modifier.testTag(LoginTags.RELOGIN_FAILED)) {
        IconLine(Pock8sIcons.Info, Pock8sTheme.colors.status(HealthState.WARNING)) {
            // The provider's error code in the stage text is provider text.
            UntrustedText(
                stringResource(Res.string.login_relogin_failed, reason),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = Int.MAX_VALUE,
                maxLength = STAGE_TEXT_MAX_LENGTH,
                breakAtSpacesOnly = true,
            )
        }
    }
}

/** A login lost with the process while a session is active: the session stays the status, this says what happened. */
@Composable
internal fun LostUnderSessionLine() {
    Row(Modifier.testTag(LoginTags.LOST_UNDER_SESSION)) {
        IconLine(Pock8sIcons.Info, Pock8sTheme.colors.status(HealthState.WARNING)) {
            Text(stringResource(Res.string.login_lost_under_session), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/**
 * Room for the app's own stage texts, the longest with what to do next; the only provider text in them is the OAuth error
 * code, which the library already cuts to 64 characters.
 */
private const val STAGE_TEXT_MAX_LENGTH = 600

/** Where the login stopped and what the user does next. */
@Composable
internal fun loginStageText(failure: KubeFailure.LoginFailed): String {
    val error = failure.providerError ?: "error"
    val minutes = (failure.limit ?: PendingLogins.LONGEST).inWholeMinutes.toInt()
    return when (failure.stage) {
        LoginStage.NO_CLIENT_SECRET -> stringResource(Res.string.login_stage_no_client_secret)
        LoginStage.PROVIDER -> stringResource(Res.string.login_stage_provider)
        LoginStage.LISTENER -> stringResource(Res.string.login_stage_listener)
        LoginStage.NO_REDIRECT -> stringResource(Res.string.login_stage_no_redirect, minutes)
        LoginStage.NO_APP_LINK -> stringResource(Res.string.login_stage_no_app_link, minutes)
        LoginStage.REDIRECT_REJECTED -> stringResource(Res.string.login_stage_redirect_rejected)
        LoginStage.PROVIDER_REFUSED -> stringResource(Res.string.login_stage_provider_refused, error)
        LoginStage.NOT_RETURNED -> stringResource(Res.string.login_stage_not_returned, minutes)
        LoginStage.EXCHANGE_UNREACHABLE -> stringResource(Res.string.login_stage_exchange_unreachable)
        LoginStage.EXCHANGE_REFUSED -> stringResource(Res.string.login_stage_exchange_refused, error)
        LoginStage.TOKENS_REJECTED -> stringResource(Res.string.login_stage_tokens_rejected)
    }
}
