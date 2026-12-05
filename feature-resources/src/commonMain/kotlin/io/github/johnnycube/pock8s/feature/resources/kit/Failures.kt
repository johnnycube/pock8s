// Stand-in until the design system lands in ui-kit: moves to ui-kit (one wording for every KubeFailure).
package io.github.johnnycube.pock8s.feature.resources.kit

import androidx.compose.runtime.Composable
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.feature.resources.generated.Res
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_auth_cancelled
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_ca_changed
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_consent
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_credential_unsupported
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_forbidden
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_login_required
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_not_found
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_server
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_session_closed
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_timeout
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_tls
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_unauthorized
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_unexpected
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_unknown_cluster
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_unknown_kind
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_unreachable
import io.github.johnnycube.pock8s.feature.resources.generated.kit_failure_vault_locked
import org.jetbrains.compose.resources.stringResource

/**
 * A sentence for a failure. Server-supplied parts ([KubeFailure.Server.message], names) are returned as they are and
 * must be rendered with [UntrustedText].
 */
@Composable
internal fun failureText(failure: KubeFailure): String = when (failure) {
    KubeFailure.Unauthorized -> stringResource(Res.string.kit_failure_unauthorized)
    is KubeFailure.LoginRequired -> stringResource(Res.string.kit_failure_login_required)
    KubeFailure.VaultLocked, KubeFailure.VaultKeyInvalidated -> stringResource(Res.string.kit_failure_vault_locked)
    KubeFailure.AuthenticationCancelled -> stringResource(Res.string.kit_failure_auth_cancelled)
    is KubeFailure.Forbidden -> stringResource(Res.string.kit_failure_forbidden, failure.missingPermission())
    is KubeFailure.NotFound -> stringResource(Res.string.kit_failure_not_found)
    is KubeFailure.Unreachable -> stringResource(Res.string.kit_failure_unreachable)
    KubeFailure.Timeout -> stringResource(Res.string.kit_failure_timeout)
    is KubeFailure.TlsUntrusted -> stringResource(Res.string.kit_failure_tls)
    is KubeFailure.CaChanged -> stringResource(Res.string.kit_failure_ca_changed)
    is KubeFailure.ConsentRequired -> stringResource(Res.string.kit_failure_consent)
    is KubeFailure.CredentialUnsupported -> stringResource(Res.string.kit_failure_credential_unsupported)
    is KubeFailure.Server -> stringResource(Res.string.kit_failure_server, failure.code, failure.message.orEmpty())
    is KubeFailure.UnknownCluster -> stringResource(Res.string.kit_failure_unknown_cluster)
    is KubeFailure.UnknownKind -> stringResource(Res.string.kit_failure_unknown_kind, failure.input)
    KubeFailure.SessionClosed -> stringResource(Res.string.kit_failure_session_closed)
    is KubeFailure.AmbiguousKind, is KubeFailure.PolicyViolation, is KubeFailure.InvalidName, is KubeFailure.InvalidKubeconfig,
    is KubeFailure.Unexpected,
    -> stringResource(Res.string.kit_failure_unexpected, failure.toString())
}

/** `needs list on pods in namespace shop`: what RBAC denied, for the Forbidden states and disabled actions. */
internal fun KubeFailure.Forbidden.missingPermission(): String =
    query.describe() + (namespace?.let { " in namespace $it" } ?: "")

/** The command a user can run to confirm the denial. */
internal fun KubeFailure.Forbidden.kubectl(): String = query.asKubectl(namespace)
