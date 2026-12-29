package io.github.johnnycube.pock8s.feature.clusters.common

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.InsecureOptIn
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode
import io.github.johnnycube.pock8s.domain.model.UnsupportedAuth
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.clusters.add.OptInBlock
import io.github.johnnycube.pock8s.feature.clusters.login.loginStageText
import io.github.johnnycube.pock8s.feature.clusters.resources.Res
import io.github.johnnycube.pock8s.feature.clusters.resources.auth_anonymous
import io.github.johnnycube.pock8s.feature.clusters.resources.auth_basic
import io.github.johnnycube.pock8s.feature.clusters.resources.auth_client_certificate
import io.github.johnnycube.pock8s.feature.clusters.resources.auth_cloud
import io.github.johnnycube.pock8s.feature.clusters.resources.auth_exec
import io.github.johnnycube.pock8s.feature.clusters.resources.auth_oidc
import io.github.johnnycube.pock8s.feature.clusters.resources.auth_oidc_short
import io.github.johnnycube.pock8s.feature.clusters.resources.auth_provider
import io.github.johnnycube.pock8s.feature.clusters.resources.auth_token
import io.github.johnnycube.pock8s.feature.clusters.resources.auth_unsupported
import io.github.johnnycube.pock8s.feature.clusters.resources.back
import io.github.johnnycube.pock8s.feature.clusters.resources.cluster_gone
import io.github.johnnycube.pock8s.feature.clusters.resources.dismiss
import io.github.johnnycube.pock8s.feature.clusters.resources.error_code_demo
import io.github.johnnycube.pock8s.feature.clusters.resources.error_name_demo
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_ca_changed
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_cancelled
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_client_key
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_consent_required
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_credential_missing
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_keystore
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_local_reading
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_local_saving
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_login_required
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_server
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_timeout
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_tls_untrusted
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_unauthorized
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_unexpected
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_unreachable
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_vault_damaged
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_vault_file
import io.github.johnnycube.pock8s.feature.clusters.resources.failure_vault_locked
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_auth_unsupported
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_cloud_parameter
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_credentials_http
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_duplicate_name
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_embedded_tokens
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_file_reference
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_impersonation
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_invalid_ca
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_invalid_credential
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_invalid_server
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_invalid_server_name
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_issuer_differs
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_issuer_not_https
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_login_needs_tls
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_loopback
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_missing_entry
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_namespace_dropped
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_plain_http
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_proxy
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_skip_verify
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_skip_verify_with_ca
import io.github.johnnycube.pock8s.feature.clusters.resources.issue_skipped_entry
import io.github.johnnycube.pock8s.feature.clusters.resources.manual_environment
import io.github.johnnycube.pock8s.feature.clusters.resources.optin_blocked_credentials
import io.github.johnnycube.pock8s.feature.clusters.resources.optin_blocked_login
import io.github.johnnycube.pock8s.feature.clusters.resources.optin_blocked_production
import io.github.johnnycube.pock8s.feature.clusters.resources.optin_plain_http
import io.github.johnnycube.pock8s.feature.clusters.resources.optin_skip_verify
import io.github.johnnycube.pock8s.feature.clusters.resources.tls_checked_name
import io.github.johnnycube.pock8s.feature.clusters.resources.tls_custom
import io.github.johnnycube.pock8s.feature.clusters.resources.tls_http
import io.github.johnnycube.pock8s.feature.clusters.resources.tls_skip
import io.github.johnnycube.pock8s.feature.clusters.resources.tls_system
import io.github.johnnycube.pock8s.feature.clusters.resources.violation_blank_name
import io.github.johnnycube.pock8s.feature.clusters.resources.violation_credentials_http
import io.github.johnnycube.pock8s.feature.clusters.resources.violation_duplicate_name
import io.github.johnnycube.pock8s.feature.clusters.resources.violation_invalid_code
import io.github.johnnycube.pock8s.feature.clusters.resources.violation_invalid_namespace
import io.github.johnnycube.pock8s.feature.clusters.resources.violation_login_needs_tls
import io.github.johnnycube.pock8s.feature.clusters.resources.violation_production_insecure
import io.github.johnnycube.pock8s.feature.clusters.resources.violation_scheme_mismatch
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.activity.ButtonProgress
import io.github.johnnycube.pock8s.ui.activity.keptWhileBusy
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.chips.ToggleChip
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.environment.environmentName
import io.github.johnnycube.pock8s.ui.failure.localNetworkText
import io.github.johnnycube.pock8s.ui.failure.tooManyRequestsText
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.focusBackAfter
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.ActionBesideOrBelow
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.overlay.FocusOnStep
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/** Widest a page's content grows: wider windows get a second column, not longer lines. */
private val PageMaxWidth: Dp = 1040.dp

/** True when the window is wide enough for two columns of form or detail. */
@Composable
fun wideLayout(): Boolean = LocalLayoutClass.current == LayoutClass.EXPANDED

/**
 * A cluster screen: a back arrow and a heading, then [content] in a scrolling column. The content is capped at prose
 * width on compact and medium windows; on expanded windows it may use [Columns] for two side by side.
 *
 * [activity] names what the page waits for ("Contacting the server"), or is null when it waits for nothing: the shared
 * activity bar under the heading then says so, after the activity delay and without moving the content.
 *
 * [notice] stands under the heading and does not scroll away with the content: the button it answers is often at the
 * page's end. It takes at most half of the height, and scrolls by itself where large text needs more.
 *
 * A page with steps names the one it shows in [step], null while it waits for the next: the focus and a screen reader go to
 * the title of each new one, and the reader says [said] after it ([FocusOnStep]).
 */
@Composable
fun ClusterPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    activity: String? = null,
    notice: (@Composable () -> Unit)? = null,
    step: Any? = null,
    said: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val maxWidth = if (wideLayout()) PageMaxWidth else Dimensions.ProseMaxWidth
    // The last fields of a page stay reachable while the keyboard is open.
    Column(modifier.fillMaxSize().aboveKeyboard()) {
        FocusOnStep(step, said)
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(Dimensions.MinTouchTarget).testTag(ClusterTags.BACK)) {
                Icon(Pock8sIcons.Back, contentDescription = stringResource(Res.string.back))
            }
            key(step) { Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.screenTitle()) }
        }
        ActivityBar(activity != null, activity)
        if (notice != null) {
            Box(
                Modifier.fillMaxWidth().atMostHalfTheHeight().verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(Modifier.widthIn(max = maxWidth).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 8.dp)) {
                    notice()
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(
                    max = maxWidth,
                ).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = listEndRoom(least = 32.dp)),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content,
            )
        }
    }
}

/** Half of what is left of the page: the rest stays for the content the notice speaks of. */
private fun Modifier.atMostHalfTheHeight(): Modifier = layout { measurable, constraints ->
    val height = if (constraints.hasBoundedHeight) constraints.maxHeight / 2 else constraints.maxHeight
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = height))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** Two columns on expanded windows, one after the other otherwise. */
@Composable
fun Columns(first: @Composable ColumnScope.() -> Unit, second: @Composable ColumnScope.() -> Unit) {
    if (wideLayout()) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp), content = first)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp), content = second)
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            first()
            second()
        }
    }
}

/** A titled group with a hairline border. [heading] is the title's own modifier, for a page that opens at this group. */
@Composable
fun Section(
    title: String?,
    modifier: Modifier = Modifier,
    heading: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Pock8sTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .border(1.dp, colors.line, RoundedCornerShape(12.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (title != null) Text(title, style = MaterialTheme.typography.titleSmall, modifier = heading.semantics { heading() })
        content()
    }
}

enum class NoticeTone { INFO, WARNING, DANGER }

/**
 * A message with an icon that is not colour alone, announced by screen readers when it appears. [actionLabel] and
 * [onAction] add the one thing to do about it, under the text; Dismiss stands beside the text while the text keeps
 * room for about sixteen characters, and under it otherwise.
 */
@Composable
fun NoticeCard(
    text: String,
    tone: NoticeTone,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = Pock8sTheme.colors
    val (icon, tint) = when (tone) {
        NoticeTone.INFO -> Pock8sIcons.Activity to colors.textMuted
        NoticeTone.WARNING -> Pock8sIcons.Insecure to colors.status(HealthState.WARNING)
        NoticeTone.DANGER -> Pock8sIcons.Blocked to colors.status(HealthState.FAILED)
    }
    Surface(
        color = colors.raised,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().testTag(ClusterTags.NOTICE).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp.scaledLikeText()))
            val message = @Composable {
                Column {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyMedium,
                        // What follows it, such as Dismiss, is read on after it.
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp).spokenInRow(text),
                    )
                    if (actionLabel != null && onAction != null) {
                        // The label starts under the text: a text button pads its label by the text's own inset.
                        TextAction(
                            onClick = onAction,
                            modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(ClusterTags.NOTICE_ACTION),
                        ) { Text(actionLabel) }
                    }
                }
            }
            if (onDismiss == null) {
                Box(Modifier.weight(1f)) { message() }
            } else {
                // Dismiss goes under the text at a large font on a phone, where beside it the text broke after every syllable.
                ActionBesideOrBelow(
                    action = {
                        TextAction(onClick = onDismiss, modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget)) {
                            Text(stringResource(Res.string.dismiss))
                        }
                    },
                    modifier = Modifier.weight(1f),
                    gap = 0.dp,
                    text = message,
                )
            }
        }
    }
}

/**
 * The page's main action, in the accent colour. While [busy] it takes no taps and, after the activity delay, shows a
 * small spinner in place of its label at the same size and colour: the request it started is still running.
 */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false) {
    Button(
        onClick = onClick,
        enabled = enabled && !busy,
        colors = ButtonDefaults.buttonColors(containerColor = Pock8sTheme.colors.accent, contentColor = Pock8sTheme.colors.onAccent)
            .keptWhileBusy(busy),
        modifier = modifier.focusBackAfter(busy).heightIn(min = Dimensions.MinTouchTarget).focusReturnsHere(),
    ) {
        ButtonProgress(busy) { Text(text) }
    }
}

/** A label above a value; the value is untrusted text from a file or a server. */
@Composable
fun LabelledValue(label: String, value: String, modifier: Modifier = Modifier, mono: Boolean = false, color: Color = Color.Unspecified) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.textMuted)
        UntrustedText(
            value,
            style = if (mono) Pock8sTheme.type.mono else MaterialTheme.typography.bodyLarge,
            color = color,
            maxLines = 3,
        )
    }
}

/**
 * The name from the kubeconfig's `tls-server-name`, which the certificate has to carry in place of the server's host. Shown
 * whole wherever trust in the server is decided: it says whose certificate is accepted.
 */
@Composable
fun CheckedName(serverName: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            stringResource(Res.string.tls_checked_name),
            style = MaterialTheme.typography.labelMedium,
            color = Pock8sTheme.colors.textMuted,
        )
        WholeUntrustedText(serverName, style = Pock8sTheme.type.mono, softBreakAfter = ".")
    }
}

/**
 * A SHA-256 fingerprint in four lines of four groups, so two can be compared by eye group by group. Monospace, never
 * truncated: a fingerprint that is cut off cannot be compared. Where a line of four groups does not fit (large text on a
 * narrow phone) it wraps between groups, never inside one: a group is four characters without a space, so the line
 * breaks only at the spaces between groups, and the lines stand further apart than a line and its wrap.
 */
@Composable
fun FingerprintBlock(label: String, fingerprint: CaFingerprint, modifier: Modifier = Modifier, tag: String = ClusterTags.FINGERPRINT) {
    val lines = fingerprint.display.split(' ').chunked(4).map { it.joinToString(" ") }
    Column(modifier.testTag(tag), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.textMuted)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            lines.forEach { line -> Text(line, style = Pock8sTheme.type.mono) }
        }
    }
}

/**
 * One environment per chip, each with its swatch and name, never colour alone. [named] where no text or heading before the
 * chips says what they choose: a screen reader then hears it of the group.
 */
@Composable
fun EnvironmentChoice(
    selected: Environment,
    onSelect: (Environment) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    named: Boolean = false,
) {
    val name = stringResource(Res.string.manual_environment)
    FlowRow(
        modifier.selectableGroup().semantics { if (named) contentDescription = name },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Environment.entries.forEach { environment ->
            ToggleChip(
                selected = environment == selected,
                onClick = { onSelect(environment) },
                enabled = enabled,
                label = { Text(environmentName(environment)) },
                leadingIcon = { EnvironmentSwatch(environment, size = 10.dp.scaledLikeText(), named = false) },
                modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(ClusterTags.environment(environment)),
                role = Role.RadioButton,
            )
        }
    }
}

/** A row of exclusive choices as chips. */
@Composable
fun <T> ChoiceChips(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: (T) -> Boolean = { true },
    tag: (T) -> String,
) {
    FlowRow(
        modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { option ->
            ToggleChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                enabled = enabled(option),
                label = { Text(label(option)) },
                modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(tag(option)),
                role = Role.RadioButton,
            )
        }
    }
}

/** An icon and a line of text, for findings and statuses; the icon shape says what kind it is. */
@Composable
fun IconLine(icon: ImageVector, tint: Color, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.padding(top = 2.dp).size(16.dp.scaledLikeText()))
        Box(Modifier.weight(1f)) { content() }
    }
}

object ClusterTags {
    const val BACK = "clusters-back"
    const val NOTICE = "clusters-notice"
    const val NOTICE_ACTION = "clusters-notice-action"
    const val FINGERPRINT = "clusters-fingerprint"
    const val FINGERPRINT_PINNED = "clusters-fingerprint-pinned"

    fun environment(environment: Environment): String = "clusters-environment-${environment.name.lowercase()}"
}

@Composable
fun failureText(failure: KubeFailure): String = when (failure) {
    is KubeFailure.Unreachable -> stringResource(Res.string.failure_unreachable)
    KubeFailure.Timeout -> stringResource(Res.string.failure_timeout)
    is KubeFailure.LocalNetworkDenied -> localNetworkText(failure)
    is KubeFailure.TlsUntrusted -> stringResource(Res.string.failure_tls_untrusted)
    is KubeFailure.CaChanged -> stringResource(Res.string.failure_ca_changed)
    KubeFailure.VaultLocked, KubeFailure.VaultKeyInvalidated -> stringResource(Res.string.failure_vault_locked)
    KubeFailure.VaultDamaged -> stringResource(Res.string.failure_vault_damaged)
    KubeFailure.VaultFileUnavailable -> stringResource(Res.string.failure_vault_file)
    KubeFailure.KeystoreUnavailable -> stringResource(Res.string.failure_keystore)
    KubeFailure.ClientKeyNeedsAuthentication -> stringResource(Res.string.failure_client_key)
    KubeFailure.CredentialMissing -> stringResource(Res.string.failure_credential_missing)
    KubeFailure.Unauthorized -> stringResource(Res.string.failure_unauthorized)
    KubeFailure.AuthenticationCancelled -> stringResource(Res.string.failure_cancelled)
    is KubeFailure.Server -> stringResource(Res.string.failure_server, failure.code)
    // The shared words: busy, with the server's wait when it named one.
    is KubeFailure.TooManyRequests -> tooManyRequestsText(failure)
    is KubeFailure.LoginRequired -> stringResource(Res.string.failure_login_required)
    is KubeFailure.LoginFailed -> loginStageText(failure)
    is KubeFailure.ConsentRequired -> stringResource(Res.string.failure_consent_required)
    is KubeFailure.UnknownCluster -> stringResource(Res.string.cluster_gone)
    is KubeFailure.LocalData -> stringResource(if (failure.saving) Res.string.failure_local_saving else Res.string.failure_local_reading)
    is KubeFailure.PolicyViolation -> failure.violations.firstOrNull()?.let { violationText(it) }
        ?: stringResource(Res.string.failure_unexpected)
    else -> stringResource(Res.string.failure_unexpected)
}

@Composable
fun violationText(violation: ClusterViolation): String = stringResource(
    when (violation) {
        ClusterViolation.BLANK_NAME -> Res.string.violation_blank_name
        ClusterViolation.DUPLICATE_NAME -> Res.string.violation_duplicate_name
        ClusterViolation.INVALID_CODE -> Res.string.violation_invalid_code
        ClusterViolation.INVALID_DEFAULT_NAMESPACE -> Res.string.violation_invalid_namespace
        // The words of the import review and of the form for a cluster typed in by hand.
        ClusterViolation.NAME_OF_THE_DEMO -> Res.string.error_name_demo
        ClusterViolation.CODE_OF_THE_DEMO -> Res.string.error_code_demo
        ClusterViolation.PRODUCTION_INSECURE_TLS -> Res.string.violation_production_insecure
        ClusterViolation.CREDENTIALS_OVER_PLAIN_HTTP -> Res.string.violation_credentials_http
        ClusterViolation.LOGIN_NEEDS_VERIFIED_TLS -> Res.string.violation_login_needs_tls
        ClusterViolation.SCHEME_MISMATCH -> Res.string.violation_scheme_mismatch
    },
)

/** A finding of the import, in words. Values from the file (field names, hosts) are passed through as arguments only. */
@Composable
fun issueText(issue: ImportIssue): String = when (issue) {
    is ImportIssue.FileReference -> stringResource(Res.string.issue_file_reference, issue.field)
    ImportIssue.ProxyUrl -> stringResource(Res.string.issue_proxy)
    ImportIssue.InsecureSkipVerify -> stringResource(Res.string.issue_skip_verify)
    ImportIssue.PlainHttp -> stringResource(Res.string.issue_plain_http)
    ImportIssue.SkipVerifyWithCa -> stringResource(Res.string.issue_skip_verify_with_ca)
    is ImportIssue.InvalidServerUrl -> stringResource(Res.string.issue_invalid_server, issue.reason)
    ImportIssue.IssuerNotHttps -> stringResource(Res.string.issue_issuer_not_https)
    is ImportIssue.MissingEntry -> stringResource(Res.string.issue_missing_entry, issue.name)
    is ImportIssue.DuplicateName -> stringResource(Res.string.issue_duplicate_name, issue.name)
    is ImportIssue.AuthUnsupported -> stringResource(Res.string.issue_auth_unsupported, unsupportedText(issue.reason))
    ImportIssue.CredentialsOverPlainHttp -> stringResource(Res.string.issue_credentials_http)
    ImportIssue.LoginNeedsVerifiedTls -> stringResource(Res.string.issue_login_needs_tls)
    is ImportIssue.LoginIssuerDiffers -> stringResource(Res.string.issue_issuer_differs, issue.stored)
    ImportIssue.EmbeddedOidcTokens -> stringResource(Res.string.issue_embedded_tokens)
    ImportIssue.InvalidCaData -> stringResource(Res.string.issue_invalid_ca)
    ImportIssue.InvalidTlsServerName -> stringResource(Res.string.issue_invalid_server_name)
    is ImportIssue.InvalidCredential -> stringResource(Res.string.issue_invalid_credential, issue.reason)
    is ImportIssue.LoopbackServer -> stringResource(Res.string.issue_loopback, issue.host)
    ImportIssue.ImpersonationIgnored -> stringResource(Res.string.issue_impersonation)
    ImportIssue.NamespaceDropped -> stringResource(Res.string.issue_namespace_dropped)
    is ImportIssue.CloudParameterDropped -> stringResource(Res.string.issue_cloud_parameter, issue.field)
    is ImportIssue.SkippedEntry -> stringResource(Res.string.issue_skipped_entry, issue.location)
}

@Composable
fun unsupportedText(reason: UnsupportedAuth): String = when (reason) {
    is UnsupportedAuth.CloudLogin -> stringResource(Res.string.auth_cloud, reason.provider.name)
    is UnsupportedAuth.ExecPlugin -> stringResource(Res.string.auth_exec, reason.command)
    is UnsupportedAuth.AuthProvider -> stringResource(Res.string.auth_provider, reason.name)
    UnsupportedAuth.BasicAuth -> stringResource(Res.string.auth_basic)
}

@Composable
fun authPreviewText(auth: AuthPreview): String = when (auth) {
    AuthPreview.Token -> stringResource(Res.string.auth_token)
    AuthPreview.ClientCertificate -> stringResource(Res.string.auth_client_certificate)
    is AuthPreview.Oidc -> stringResource(Res.string.auth_oidc, auth.issuerHost)
    is AuthPreview.Cloud -> stringResource(Res.string.auth_cloud, auth.provider.name)
    is AuthPreview.UnsupportedExec -> stringResource(Res.string.auth_exec, auth.command)
    is AuthPreview.UnsupportedAuthProvider -> stringResource(Res.string.auth_provider, auth.name)
    AuthPreview.BasicAuth -> stringResource(Res.string.auth_basic)
    AuthPreview.Anonymous -> stringResource(Res.string.auth_anonymous)
}

@Composable
fun authKindText(auth: AuthKind): String = stringResource(
    when (auth) {
        AuthKind.TOKEN -> Res.string.auth_token
        AuthKind.CLIENT_CERTIFICATE -> Res.string.auth_client_certificate
        AuthKind.OIDC -> Res.string.auth_oidc_short
        AuthKind.ANONYMOUS -> Res.string.auth_anonymous
        AuthKind.UNSUPPORTED -> Res.string.auth_unsupported
    },
)

@Composable
fun tlsText(tls: TlsKind): String = stringResource(
    when (tls) {
        TlsKind.SYSTEM_ROOTS -> Res.string.tls_system
        TlsKind.CUSTOM_CA -> Res.string.tls_custom
        TlsKind.SKIP_VERIFY -> Res.string.tls_skip
        TlsKind.PLAIN_HTTP -> Res.string.tls_http
    },
)

@Composable
fun tlsPreviewText(mode: TlsPreviewMode): String = tlsText(
    when (mode) {
        TlsPreviewMode.SYSTEM_ROOTS -> TlsKind.SYSTEM_ROOTS
        TlsPreviewMode.CUSTOM_CA -> TlsKind.CUSTOM_CA
        TlsPreviewMode.INSECURE_SKIP_VERIFY -> TlsKind.SKIP_VERIFY
        TlsPreviewMode.PLAIN_HTTP -> TlsKind.PLAIN_HTTP
    },
)

@Composable
fun optInText(optIn: InsecureOptIn): String = stringResource(
    when (optIn) {
        InsecureOptIn.INSECURE_SKIP_VERIFY -> Res.string.optin_skip_verify
        InsecureOptIn.PLAIN_HTTP -> Res.string.optin_plain_http
    },
)

@Composable
fun optInBlockText(block: OptInBlock): String = stringResource(
    when (block) {
        OptInBlock.PRODUCTION -> Res.string.optin_blocked_production
        OptInBlock.CREDENTIALS -> Res.string.optin_blocked_credentials
        OptInBlock.LOGIN -> Res.string.optin_blocked_login
    },
)
