package io.github.johnnycube.pock8s.ui.failure

import androidx.compose.runtime.Composable
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.ui.access.permissionText
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.failure_admission_denied
import io.github.johnnycube.pock8s.ui.resources.failure_ambiguous_kind
import io.github.johnnycube.pock8s.ui.resources.failure_auth_cancelled
import io.github.johnnycube.pock8s.ui.resources.failure_ca_changed
import io.github.johnnycube.pock8s.ui.resources.failure_changed
import io.github.johnnycube.pock8s.ui.resources.failure_client_key
import io.github.johnnycube.pock8s.ui.resources.failure_cluster_refused
import io.github.johnnycube.pock8s.ui.resources.failure_conflict_managers
import io.github.johnnycube.pock8s.ui.resources.failure_conflict_stale
import io.github.johnnycube.pock8s.ui.resources.failure_conflict_unlisted
import io.github.johnnycube.pock8s.ui.resources.failure_consent
import io.github.johnnycube.pock8s.ui.resources.failure_credential_missing
import io.github.johnnycube.pock8s.ui.resources.failure_credential_unsupported
import io.github.johnnycube.pock8s.ui.resources.failure_forbidden
import io.github.johnnycube.pock8s.ui.resources.failure_invalid
import io.github.johnnycube.pock8s.ui.resources.failure_invalid_kubeconfig
import io.github.johnnycube.pock8s.ui.resources.failure_invalid_name
import io.github.johnnycube.pock8s.ui.resources.failure_keystore
import io.github.johnnycube.pock8s.ui.resources.failure_local_network
import io.github.johnnycube.pock8s.ui.resources.failure_local_network_blocked
import io.github.johnnycube.pock8s.ui.resources.failure_local_network_denied
import io.github.johnnycube.pock8s.ui.resources.failure_local_reading
import io.github.johnnycube.pock8s.ui.resources.failure_local_saving
import io.github.johnnycube.pock8s.ui.resources.failure_login_failed
import io.github.johnnycube.pock8s.ui.resources.failure_login_needs_tls
import io.github.johnnycube.pock8s.ui.resources.failure_login_required
import io.github.johnnycube.pock8s.ui.resources.failure_no_screen_lock
import io.github.johnnycube.pock8s.ui.resources.failure_not_allowed_get
import io.github.johnnycube.pock8s.ui.resources.failure_not_allowed_list
import io.github.johnnycube.pock8s.ui.resources.failure_not_allowed_watch
import io.github.johnnycube.pock8s.ui.resources.failure_not_found
import io.github.johnnycube.pock8s.ui.resources.failure_not_sent_unreachable
import io.github.johnnycube.pock8s.ui.resources.failure_not_trusted_yet
import io.github.johnnycube.pock8s.ui.resources.failure_policy_violation
import io.github.johnnycube.pock8s.ui.resources.failure_prompt_closed
import io.github.johnnycube.pock8s.ui.resources.failure_reset_incomplete
import io.github.johnnycube.pock8s.ui.resources.failure_server
import io.github.johnnycube.pock8s.ui.resources.failure_server_no_words
import io.github.johnnycube.pock8s.ui.resources.failure_session_closed
import io.github.johnnycube.pock8s.ui.resources.failure_sign_in_renewed
import io.github.johnnycube.pock8s.ui.resources.failure_software_keys
import io.github.johnnycube.pock8s.ui.resources.failure_timeout
import io.github.johnnycube.pock8s.ui.resources.failure_timeout_advice
import io.github.johnnycube.pock8s.ui.resources.failure_tls
import io.github.johnnycube.pock8s.ui.resources.failure_too_many_requests
import io.github.johnnycube.pock8s.ui.resources.failure_too_many_requests_wait
import io.github.johnnycube.pock8s.ui.resources.failure_too_many_requests_write
import io.github.johnnycube.pock8s.ui.resources.failure_too_many_requests_write_wait
import io.github.johnnycube.pock8s.ui.resources.failure_too_many_tries
import io.github.johnnycube.pock8s.ui.resources.failure_unauthorized
import io.github.johnnycube.pock8s.ui.resources.failure_unauthorized_advice
import io.github.johnnycube.pock8s.ui.resources.failure_unknown_cluster
import io.github.johnnycube.pock8s.ui.resources.failure_unknown_kind
import io.github.johnnycube.pock8s.ui.resources.failure_unreachable
import io.github.johnnycube.pock8s.ui.resources.failure_unreachable_advice
import io.github.johnnycube.pock8s.ui.resources.failure_vault_damaged
import io.github.johnnycube.pock8s.ui.resources.failure_vault_file
import io.github.johnnycube.pock8s.ui.resources.failure_vault_locked
import org.jetbrains.compose.resources.stringResource

/**
 * One sentence per failure, the same on every screen. Server-supplied parts (the message of [KubeFailure.Server], kind
 * names typed by the user) are included as they are, so the result must be drawn with `UntrustedText`.
 */
@Composable
fun failureText(failure: KubeFailure): String = when (failure) {
    KubeFailure.Unauthorized -> stringResource(Res.string.failure_unauthorized)
    KubeFailure.SignInRenewed -> stringResource(Res.string.failure_sign_in_renewed)
    is KubeFailure.TooManyRequests -> tooManyRequestsText(failure)
    is KubeFailure.LoginRequired -> stringResource(Res.string.failure_login_required)
    is KubeFailure.LoginFailed -> stringResource(Res.string.failure_login_failed)
    KubeFailure.VaultLocked, KubeFailure.VaultKeyInvalidated -> stringResource(Res.string.failure_vault_locked)
    KubeFailure.VaultDamaged -> stringResource(Res.string.failure_vault_damaged)
    KubeFailure.VaultFileUnavailable -> stringResource(Res.string.failure_vault_file)
    KubeFailure.KeystoreUnavailable -> stringResource(Res.string.failure_keystore)
    KubeFailure.ClientKeyNeedsAuthentication -> stringResource(Res.string.failure_client_key)
    KubeFailure.CredentialMissing -> stringResource(Res.string.failure_credential_missing)
    KubeFailure.SoftwareKeysOnly -> stringResource(Res.string.failure_software_keys)
    KubeFailure.NoScreenLock -> stringResource(Res.string.failure_no_screen_lock)
    KubeFailure.TooManyTries -> stringResource(Res.string.failure_too_many_tries)
    KubeFailure.PromptClosed -> stringResource(Res.string.failure_prompt_closed)
    KubeFailure.ResetIncomplete -> stringResource(Res.string.failure_reset_incomplete)
    KubeFailure.AuthenticationCancelled -> stringResource(Res.string.failure_auth_cancelled)
    is KubeFailure.Forbidden -> stringResource(Res.string.failure_forbidden, failure.missingPermission())
    is KubeFailure.NotFound -> stringResource(Res.string.failure_not_found)
    is KubeFailure.Unreachable ->
        stringResource(if (failure.nothingSent) Res.string.failure_not_sent_unreachable else Res.string.failure_unreachable)
    KubeFailure.Timeout -> stringResource(Res.string.failure_timeout)
    is KubeFailure.LocalNetworkDenied -> localNetworkText(failure)
    is KubeFailure.TlsUntrusted -> stringResource(if (failure.notPinnedYet) Res.string.failure_not_trusted_yet else Res.string.failure_tls)
    is KubeFailure.CaChanged -> stringResource(Res.string.failure_ca_changed)
    is KubeFailure.ConsentRequired -> stringResource(Res.string.failure_consent)
    is KubeFailure.CredentialUnsupported -> stringResource(Res.string.failure_credential_unsupported)
    is KubeFailure.Server -> serverText(failure)
    is KubeFailure.NotAllowed -> notAllowedText(failure)
    is KubeFailure.UnknownCluster -> stringResource(Res.string.failure_unknown_cluster)
    is KubeFailure.UnknownKind -> stringResource(Res.string.failure_unknown_kind, failure.input)
    KubeFailure.SessionClosed -> stringResource(Res.string.failure_session_closed)
    is KubeFailure.Changed -> stringResource(Res.string.failure_changed, failure.ref.label)
    is KubeFailure.Conflict -> when (failure.reason) {
        ConflictReason.Stale -> stringResource(Res.string.failure_conflict_stale)
        is ConflictReason.FieldManagers -> stringResource(Res.string.failure_conflict_managers)
        ConflictReason.Unlisted -> stringResource(Res.string.failure_conflict_unlisted)
    }
    is KubeFailure.Invalid -> stringResource(Res.string.failure_invalid)
    // The server's words name the webhook or the policy that refused; a screen lists the causes below it.
    is KubeFailure.AdmissionDenied -> if (failure.byWebhookOrPolicy) {
        stringResource(Res.string.failure_admission_denied, failure.code, failure.message)
    } else {
        stringResource(Res.string.failure_cluster_refused, failure.code, failure.message)
    }
    is KubeFailure.AmbiguousKind -> stringResource(Res.string.failure_ambiguous_kind, failure.input, failure.choices.joinToString(", "))
    is KubeFailure.PolicyViolation -> stringResource(
        if (ClusterViolation.LOGIN_NEEDS_VERIFIED_TLS in failure.violations) {
            Res.string.failure_login_needs_tls
        } else {
            Res.string.failure_policy_violation
        },
    )
    is KubeFailure.InvalidName -> stringResource(Res.string.failure_invalid_name, failure.value)
    is KubeFailure.InvalidKubeconfig -> stringResource(Res.string.failure_invalid_kubeconfig, failure.reason)
    is KubeFailure.LocalData -> stringResource(if (failure.saving) Res.string.failure_local_saving else Res.string.failure_local_reading)
    // A fixed sentence of the code (`KubeFailure.Unexpected`), never the failure's fields as `toString` prints them.
    is KubeFailure.Unexpected -> sentence(failure.message)
}

/**
 * [failureText] where the failure stands for a whole screen: the failures of the connection and refused credentials also
 * say what to do. Not inside another sentence, and not for a write that was not sent, which says what to do already.
 */
@Composable
fun failureAdvice(failure: KubeFailure): String = when {
    failure is KubeFailure.Unreachable && !failure.nothingSent -> stringResource(Res.string.failure_unreachable_advice)
    failure == KubeFailure.Timeout -> stringResource(Res.string.failure_timeout_advice)
    failure == KubeFailure.Unauthorized -> stringResource(Res.string.failure_unauthorized_advice)
    else -> failureText(failure)
}

/**
 * A 429 with the server's wait when it named one up to an hour (the gateway keeps no other), else "later". A write's
 * says the API server changed nothing; a read's does not, as a read changes nothing anyway.
 */
@Composable
fun tooManyRequestsText(failure: KubeFailure.TooManyRequests): String {
    val wait = failure.retryAfterSeconds?.takeIf { it in 1..KubeFailure.TooManyRequests.MAX_RETRY_AFTER_SECONDS }
    return when {
        wait != null && failure.write -> stringResource(Res.string.failure_too_many_requests_write_wait, wait)
        wait != null -> stringResource(Res.string.failure_too_many_requests_wait, wait)
        failure.write -> stringResource(Res.string.failure_too_many_requests_write)
        else -> stringResource(Res.string.failure_too_many_requests)
    }
}

/**
 * Whether [failureText] of this failure says by itself that nothing was changed, so a notice that would say it before
 * does not say it twice.
 */
fun KubeFailure.saysNothingChanged(): Boolean = when (this) {
    is KubeFailure.Unreachable -> nothingSent
    KubeFailure.SignInRenewed -> true
    is KubeFailure.TooManyRequests -> write
    is KubeFailure.AdmissionDenied -> true
    is KubeFailure.LocalData -> saving
    else -> false
}

/** Whether [failureText] of this failure carries words of the server or of a file: a screen never announces those. */
fun KubeFailure.saysTheServersWords(): Boolean = when (this) {
    is KubeFailure.Server, is KubeFailure.AdmissionDenied, is KubeFailure.NotAllowed, is KubeFailure.Forbidden,
    is KubeFailure.AmbiguousKind, is KubeFailure.UnknownKind, is KubeFailure.InvalidName, is KubeFailure.InvalidKubeconfig,
    is KubeFailure.Changed, is KubeFailure.LocalNetworkDenied,
    -> true
    KubeFailure.Unauthorized, KubeFailure.SignInRenewed, is KubeFailure.TooManyRequests, is KubeFailure.LoginRequired,
    KubeFailure.VaultLocked, KubeFailure.AuthenticationCancelled, is KubeFailure.LoginFailed, KubeFailure.ClientKeyNeedsAuthentication,
    KubeFailure.CredentialMissing, KubeFailure.VaultKeyInvalidated, KubeFailure.VaultDamaged, KubeFailure.VaultFileUnavailable,
    KubeFailure.KeystoreUnavailable, KubeFailure.SoftwareKeysOnly, KubeFailure.NoScreenLock, KubeFailure.TooManyTries,
    KubeFailure.PromptClosed,
    KubeFailure.ResetIncomplete, is KubeFailure.NotFound, is KubeFailure.Unreachable, KubeFailure.Timeout, is KubeFailure.TlsUntrusted,
    is KubeFailure.CaChanged, is KubeFailure.ConsentRequired, is KubeFailure.CredentialUnsupported, is KubeFailure.UnknownCluster,
    is KubeFailure.PolicyViolation, KubeFailure.SessionClosed, is KubeFailure.Conflict, is KubeFailure.Invalid,
    is KubeFailure.LocalData, is KubeFailure.Unexpected,
    -> false
}

/**
 * The explanation the app shows before it asks for local network access, and after the user denied it: why it asks
 * (homelab clusters live on the LAN), which host needs it, and, once Android no longer shows its dialog, where the user
 * can still allow it. The host comes from the cluster's configuration, so the text goes through `UntrustedText`.
 */
@Composable
fun localNetworkText(failure: KubeFailure.LocalNetworkDenied): String = stringResource(
    when (failure.permission) {
        LocalNetworkPermission.DENIED -> Res.string.failure_local_network_denied
        LocalNetworkPermission.DENIED_PERMANENTLY -> Res.string.failure_local_network_blocked
        else -> Res.string.failure_local_network
    },
    failure.server.host,
)

/**
 * What the server denied, as `list on pods in namespace shop`. Forbidden states show it, because the product rule is
 * that nothing forbidden is hidden without saying what is missing.
 */
@Composable
fun KubeFailure.Forbidden.missingPermission(): String = permissionText(query, namespace)

/**
 * The `kubectl auth can-i` command an admin checks the denial with, offered with a copy button. Null when the subject
 * is not known or a word of the cluster is not plain (`KubectlCommand`): the screen then shows the permission alone.
 */
fun KubeFailure.Forbidden.kubectl(): String? = query.asKubectl(namespace, subject)

/** A verb the server does not offer, in plain words: never a word about the connection, which is fine. */
@Composable
private fun notAllowedText(failure: KubeFailure.NotAllowed): String = when (failure.verb) {
    "watch" -> stringResource(Res.string.failure_not_allowed_watch, failure.resource)
    "list" -> stringResource(Res.string.failure_not_allowed_list, failure.resource)
    "get" -> stringResource(Res.string.failure_not_allowed_get, failure.resource)
    else -> stringResource(Res.string.failure_server, METHOD_NOT_ALLOWED, failure.message ?: "${failure.verb} ${failure.resource}")
}

private const val METHOD_NOT_ALLOWED = 405

/** [text] as a sentence: a capital letter first and a full stop at the end, unless it ends in one already. */
internal fun sentence(text: String): String {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return trimmed
    val capital = trimmed.replaceFirstChar { it.uppercaseChar() }
    return if (capital.last() in ".!?") capital else "$capital."
}

/** A server that gives no reason gets a sentence that ends there, and not one that ends in a colon. */
@Composable
private fun serverText(failure: KubeFailure.Server): String {
    val said = failure.message.orEmpty()
    if (said.isBlank()) return stringResource(Res.string.failure_server_no_words, failure.code)
    return stringResource(Res.string.failure_server, failure.code, said)
}
