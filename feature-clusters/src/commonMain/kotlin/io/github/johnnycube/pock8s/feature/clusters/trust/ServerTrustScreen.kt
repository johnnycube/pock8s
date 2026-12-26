package io.github.johnnycube.pock8s.feature.clusters.trust

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.ServerCheck
import io.github.johnnycube.pock8s.domain.model.TrustVerdict
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.clusters.common.CheckedName
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterPage
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterSummary
import io.github.johnnycube.pock8s.feature.clusters.common.ClusterTags
import io.github.johnnycube.pock8s.feature.clusters.common.Columns
import io.github.johnnycube.pock8s.feature.clusters.common.FingerprintBlock
import io.github.johnnycube.pock8s.feature.clusters.common.IconLine
import io.github.johnnycube.pock8s.feature.clusters.common.LabelledValue
import io.github.johnnycube.pock8s.feature.clusters.common.NoticeCard
import io.github.johnnycube.pock8s.feature.clusters.common.NoticeTone
import io.github.johnnycube.pock8s.feature.clusters.common.PrimaryButton
import io.github.johnnycube.pock8s.feature.clusters.common.Section
import io.github.johnnycube.pock8s.feature.clusters.common.TlsKind
import io.github.johnnycube.pock8s.feature.clusters.common.failureText
import io.github.johnnycube.pock8s.feature.clusters.common.tlsText
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.cluster_gone
import io.github.johnnycube.pock8s.feature.clusters.resources.retry
import io.github.johnnycube.pock8s.feature.clusters.resources.settings_server
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_accept
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_accept_body
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_activity
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_ca_renewed
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_changed_body
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_changed_title
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_checking
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_fingerprint
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_first_body
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_first_title
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_matches
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_not_pinnable
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_notice_accepted
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_notice_cancelled
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_notice_failed
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_notice_pinned
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_notice_refused
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_pin
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_pinned
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_presented
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_title
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_version
import io.github.johnnycube.pock8s.feature.clusters.resources.trust_version_unknown
import io.github.johnnycube.pock8s.ui.environment.EnvironmentTag
import io.github.johnnycube.pock8s.ui.failure.FailureAction
import io.github.johnnycube.pock8s.ui.failure.failureAdvice
import io.github.johnnycube.pock8s.ui.failure.localNetworkText
import io.github.johnnycube.pock8s.ui.guard.ObscuredTouchGuard
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.focusBackAfter
import io.github.johnnycube.pock8s.ui.overlay.stepTitle
import io.github.johnnycube.pock8s.ui.text.NAME_LINES
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

object TrustTags {
    const val PIN = "trust-pin"
    const val ACCEPT = "trust-accept"
    const val RETRY = "trust-retry"
    const val GRANT = "trust-grant-local-network"
    const val VERDICT = "trust-verdict"
}

/**
 * Trust on first use, made visible: the CA fingerprint the server presents and its version, then a pin only on
 * confirmation. A changed CA is shown next to the pinned one and blocks the cluster until accepted with re-auth.
 */
@Composable
fun ServerTrustScreen(state: ServerTrustState, onIntent: (ServerTrustIntent) -> Unit, modifier: Modifier = Modifier) {
    val activity = if (state.phase is TrustPhase.Checking || state.busy) stringResource(Res.string.trust_activity) else null
    ClusterPage(
        stringResource(Res.string.trust_title),
        onBack = { onIntent(ServerTrustIntent.Back) },
        modifier = modifier,
        activity = activity,
        notice = state.notice?.let { notice ->
            {
                val tone = if (notice == TrustNotice.PINNED ||
                    notice == TrustNotice.CHANGE_ACCEPTED
                ) {
                    NoticeTone.INFO
                } else {
                    NoticeTone.WARNING
                }
                NoticeCard(noticeText(notice), tone, onDismiss = { onIntent(ServerTrustIntent.DismissNotice) })
            }
        },
        // The answer of the server, each time it was asked. The first comes to who opened the screen and is at its title.
        step = when (val phase = state.phase) {
            TrustPhase.Checking -> null
            is TrustPhase.Failed -> phase.failure
            is TrustPhase.Checked -> phase.check.verdict
        },
    ) {
        val cluster = state.cluster
        if (cluster == null) {
            if (state.phase !is TrustPhase.Checking) Text(stringResource(Res.string.cluster_gone))
            return@ClusterPage
        }
        Columns(
            first = { ClusterFacts(cluster, (state.phase as? TrustPhase.Checked)?.check) },
            second = {
                when (val phase = state.phase) {
                    TrustPhase.Checking -> {
                        Text(stringResource(Res.string.trust_checking), style = MaterialTheme.typography.bodyMedium)
                    }
                    is TrustPhase.Failed -> when (val failure = phase.failure) {
                        is KubeFailure.LocalNetworkDenied -> LocalNetworkFailure(failure, onIntent)
                        else -> {
                            IconLine(Pock8sIcons.Blocked, Pock8sTheme.colors.status(HealthState.FAILED)) {
                                // Nothing else is on this screen, so a server that does not answer also says what to check.
                                val unanswered = failure is KubeFailure.Unreachable || failure == KubeFailure.Timeout
                                Text(
                                    if (unanswered) failureAdvice(failure) else failureText(failure),
                                    Modifier.stepTitle(heading = false),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                            if (failure is KubeFailure.TlsUntrusted && cluster.tls == TlsKind.CUSTOM_CA) {
                                Text(stringResource(Res.string.trust_ca_renewed), style = MaterialTheme.typography.bodyMedium)
                            }
                            OutlinedButton(
                                onClick = { onIntent(ServerTrustIntent.Check) },
                                modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(TrustTags.RETRY),
                            ) { Text(stringResource(Res.string.retry)) }
                        }
                    }
                    is TrustPhase.Checked -> Verdict(phase.check, state.busy, onIntent)
                }
            },
        )
    }
}

/**
 * The first connection to a cluster on the LAN, on Android 17 without local network access: the explanation, then the
 * system dialog on the user's tap, or the app's settings once Android no longer shows it. Not a failure icon: nothing
 * is wrong with the server, the app has to ask first.
 */
@Composable
private fun LocalNetworkFailure(failure: KubeFailure.LocalNetworkDenied, onIntent: (ServerTrustIntent) -> Unit) {
    val state = if (failure.permission == LocalNetworkPermission.NOT_ASKED) HealthState.UNKNOWN else HealthState.WARNING
    IconLine(Pock8sIcons.Blocked, Pock8sTheme.colors.status(state)) {
        UntrustedText(
            localNetworkText(failure),
            Modifier.stepTitle(heading = false),
            style = MaterialTheme.typography.bodyLarge,
            allowLineBreaks = true,
            maxLines = Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
        )
    }
    FailureAction(
        failure,
        onRetry = { onIntent(ServerTrustIntent.Check) },
        onResolve = { onIntent(ServerTrustIntent.GrantLocalNetwork) },
        modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(TrustTags.GRANT),
    )
}

@Composable
private fun ClusterFacts(cluster: ClusterSummary, check: ServerCheck?) {
    Section(title = null) {
        val large = largeFont()
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(cluster.code, style = Pock8sTheme.type.code)
            if (!large) UntrustedText(cluster.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            EnvironmentTag(cluster.environment)
        }
        // Between the code and the environment large text left the name no room, and it was not drawn at all.
        if (large) UntrustedText(cluster.name, style = MaterialTheme.typography.titleMedium, maxLines = NAME_LINES)
        LabelledValue(stringResource(Res.string.settings_server), cluster.server, mono = true)
        Text(tlsText(cluster.tls), style = MaterialTheme.typography.bodyMedium)
        cluster.serverName?.let { CheckedName(it) }
        if (check != null) {
            LabelledValue(stringResource(Res.string.trust_version), check.serverVersion ?: stringResource(Res.string.trust_version_unknown))
        }
    }
}

@Composable
private fun Verdict(check: ServerCheck, busy: Boolean, onIntent: (ServerTrustIntent) -> Unit) {
    val colors = Pock8sTheme.colors
    val fingerprint = stringResource(Res.string.trust_fingerprint)
    Section(title = null, modifier = Modifier.testTag(TrustTags.VERDICT)) {
        when (check.verdict) {
            TrustVerdict.FIRST_USE -> {
                Text(
                    stringResource(Res.string.trust_first_title),
                    Modifier.stepTitle(),
                    style = MaterialTheme.typography.titleMedium,
                )
                check.presented?.let { FingerprintBlock(fingerprint, it) }
                Text(stringResource(Res.string.trust_first_body), style = MaterialTheme.typography.bodyMedium, color = colors.textMuted)
                ObscuredTouchGuard {
                    PrimaryButton(
                        stringResource(Res.string.trust_pin),
                        onClick = { onIntent(ServerTrustIntent.Pin) },
                        busy = busy,
                        modifier = Modifier.testTag(TrustTags.PIN),
                    )
                }
            }
            TrustVerdict.MATCHES_PIN -> {
                IconLine(Pock8sIcons.Lock, colors.status(HealthState.HEALTHY)) {
                    Text(
                        stringResource(Res.string.trust_matches),
                        Modifier.stepTitle(heading = false),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                check.pinned?.let { FingerprintBlock(fingerprint, it, tag = ClusterTags.FINGERPRINT_PINNED) }
            }
            TrustVerdict.CA_CHANGED -> {
                IconLine(Pock8sIcons.Blocked, colors.status(HealthState.FAILED)) {
                    Text(
                        stringResource(Res.string.trust_changed_title),
                        Modifier.stepTitle(),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Text(stringResource(Res.string.trust_changed_body), style = MaterialTheme.typography.bodyMedium)
                check.pinned?.let { FingerprintBlock(stringResource(Res.string.trust_pinned), it, tag = ClusterTags.FINGERPRINT_PINNED) }
                check.presented?.let { FingerprintBlock(stringResource(Res.string.trust_presented), it) }
                ObscuredTouchGuard {
                    OutlinedButton(
                        onClick = { onIntent(ServerTrustIntent.AcceptChange) },
                        enabled = !busy,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.status(HealthState.FAILED)),
                        modifier = Modifier.focusBackAfter(busy).heightIn(min = Dimensions.MinTouchTarget).testTag(TrustTags.ACCEPT),
                    ) { Text(stringResource(Res.string.trust_accept)) }
                }
                Text(stringResource(Res.string.trust_accept_body), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
            }
            TrustVerdict.NOT_PINNABLE -> IconLine(Pock8sIcons.Insecure, colors.status(HealthState.WARNING)) {
                Text(
                    stringResource(Res.string.trust_not_pinnable),
                    Modifier.stepTitle(heading = false),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun noticeText(notice: TrustNotice): String = stringResource(
    when (notice) {
        TrustNotice.PINNED -> Res.string.trust_notice_pinned
        TrustNotice.CHANGE_ACCEPTED -> Res.string.trust_notice_accepted
        TrustNotice.CANCELLED -> Res.string.trust_notice_cancelled
        TrustNotice.REFUSED -> Res.string.trust_notice_refused
        TrustNotice.FAILED -> Res.string.trust_notice_failed
    },
)
