package io.github.johnnycube.pock8s.ui.failure

import androidx.compose.runtime.Composable
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.failure_auth_cancelled
import io.github.johnnycube.pock8s.ui.resources.failure_ca_changed
import io.github.johnnycube.pock8s.ui.resources.failure_consent
import io.github.johnnycube.pock8s.ui.resources.failure_credential_unsupported
import io.github.johnnycube.pock8s.ui.resources.failure_forbidden
import io.github.johnnycube.pock8s.ui.resources.failure_login_required
import io.github.johnnycube.pock8s.ui.resources.failure_not_found
import io.github.johnnycube.pock8s.ui.resources.failure_server
import io.github.johnnycube.pock8s.ui.resources.failure_session_closed
import io.github.johnnycube.pock8s.ui.resources.failure_timeout
import io.github.johnnycube.pock8s.ui.resources.failure_tls
import io.github.johnnycube.pock8s.ui.resources.failure_unauthorized
import io.github.johnnycube.pock8s.ui.resources.failure_unexpected
import io.github.johnnycube.pock8s.ui.resources.failure_unknown_cluster
import io.github.johnnycube.pock8s.ui.resources.failure_unknown_kind
import io.github.johnnycube.pock8s.ui.resources.failure_unreachable
import io.github.johnnycube.pock8s.ui.resources.failure_vault_locked
import org.jetbrains.compose.resources.stringResource

/**
 * One sentence per failure, the same on every screen. Server-supplied parts (the message of [KubeFailure.Server], kind
 * names typed by the user) are included as they are, so the result must be drawn with `UntrustedText`.
 */
@Composable
fun failureText(failure: KubeFailure): String = when (failure) {
    KubeFailure.Unauthorized -> stringResource(Res.string.failure_unauthorized)
    is KubeFailure.LoginRequired -> stringResource(Res.string.failure_login_required)
    KubeFailure.VaultLocked, KubeFailure.VaultKeyInvalidated -> stringResource(Res.string.failure_vault_locked)
    KubeFailure.AuthenticationCancelled -> stringResource(Res.string.failure_auth_cancelled)
    is KubeFailure.Forbidden -> stringResource(Res.string.failure_forbidden, failure.missingPermission())
    is KubeFailure.NotFound -> stringResource(Res.string.failure_not_found)
    is KubeFailure.Unreachable -> stringResource(Res.string.failure_unreachable)
    KubeFailure.Timeout -> stringResource(Res.string.failure_timeout)
    is KubeFailure.TlsUntrusted -> stringResource(Res.string.failure_tls)
    is KubeFailure.CaChanged -> stringResource(Res.string.failure_ca_changed)
    is KubeFailure.ConsentRequired -> stringResource(Res.string.failure_consent)
    is KubeFailure.CredentialUnsupported -> stringResource(Res.string.failure_credential_unsupported)
    is KubeFailure.Server -> stringResource(Res.string.failure_server, failure.code, failure.message.orEmpty())
    is KubeFailure.UnknownCluster -> stringResource(Res.string.failure_unknown_cluster)
    is KubeFailure.UnknownKind -> stringResource(Res.string.failure_unknown_kind, failure.input)
    KubeFailure.SessionClosed -> stringResource(Res.string.failure_session_closed)
    is KubeFailure.AmbiguousKind, is KubeFailure.PolicyViolation, is KubeFailure.InvalidName, is KubeFailure.InvalidKubeconfig,
    is KubeFailure.Unexpected,
    -> stringResource(Res.string.failure_unexpected, failure.toString())
}

/**
 * What RBAC denied, as `list on pods in namespace shop`. Forbidden states and disabled actions show it, because the
 * product rule is that nothing forbidden is hidden without saying what is missing.
 */
fun KubeFailure.Forbidden.missingPermission(): String = query.describe() + (namespace?.let { " in namespace $it" } ?: "")

/** The `kubectl auth can-i` command that confirms the denial, offered with a copy button. */
fun KubeFailure.Forbidden.kubectl(): String = query.asKubectl(namespace)
