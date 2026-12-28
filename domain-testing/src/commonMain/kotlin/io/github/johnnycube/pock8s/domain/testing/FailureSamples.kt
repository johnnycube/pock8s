package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.LoginStage
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.model.UnsupportedAuth
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery

/**
 * At least one of every member of [KubeFailure], for tests that hold a rule for all of them: a sentence of its own on the
 * screen, a fixed word in the action log. [covers] is an exhaustive `when`, so a new member does not compile here until it
 * has a sample.
 */
object FailureSamples {
    private val origin = ServerOrigin(ServerScheme.HTTPS, "kube.example.com", 6443)

    val all: List<KubeFailure> = listOf(
        KubeFailure.Unauthorized,
        KubeFailure.SignInRenewed,
        KubeFailure.TooManyRequests(retryAfterSeconds = 5, write = true),
        KubeFailure.LoginRequired(IdentityId("i1")),
        KubeFailure.VaultLocked,
        KubeFailure.AuthenticationCancelled,
        KubeFailure.LoginFailed(LoginStage.PROVIDER),
        KubeFailure.VaultKeyInvalidated,
        KubeFailure.VaultDamaged,
        KubeFailure.VaultFileUnavailable,
        KubeFailure.KeystoreUnavailable,
        KubeFailure.ClientKeyNeedsAuthentication,
        KubeFailure.CredentialMissing,
        KubeFailure.SoftwareKeysOnly,
        KubeFailure.NoScreenLock,
        KubeFailure.TooManyTries,
        KubeFailure.PromptClosed,
        KubeFailure.ResetIncomplete,
        KubeFailure.Forbidden(AccessQuery("list", "", "pods"), "shop"),
        KubeFailure.NotFound(null),
        KubeFailure.Unreachable(),
        KubeFailure.Timeout,
        KubeFailure.LocalNetworkDenied(origin, LocalNetworkPermission.DENIED),
        KubeFailure.TlsUntrusted(),
        KubeFailure.CaChanged(CaFingerprint("ab".repeat(32)), CaFingerprint("cd".repeat(32))),
        KubeFailure.ConsentRequired(IdentityId("i1"), origin, otherClusters = 1),
        KubeFailure.CredentialUnsupported(UnsupportedAuth.BasicAuth),
        KubeFailure.Server(500, "etcdserver: request timed out"),
        KubeFailure.NotAllowed("watch", "PodMetrics"),
        KubeFailure.UnknownCluster(ClusterId("gone")),
        KubeFailure.UnknownKind("widgets"),
        KubeFailure.AmbiguousKind("widget", listOf("widgets.a.example.com", "widgets.b.example.com")),
        KubeFailure.PolicyViolation(listOf(ClusterViolation.BLANK_NAME)),
        KubeFailure.PolicyViolation(listOf(ClusterViolation.LOGIN_NEEDS_VERIFIED_TLS)),
        KubeFailure.InvalidName("Payments"),
        KubeFailure.InvalidKubeconfig("the text holds no kubeconfig"),
        KubeFailure.SessionClosed,
        KubeFailure.Changed(ObjectRef(GroupKind.POD, "shop", "api-1")),
        KubeFailure.Conflict(ConflictReason.Stale),
        KubeFailure.Invalid(emptyList()),
        KubeFailure.AdmissionDenied(403, "denied the request: no", byWebhookOrPolicy = true),
        KubeFailure.LocalData(saving = true),
        KubeFailure.LocalData(saving = false),
        KubeFailure.Unexpected("The connection to the cluster could not be set up"),
    )

    /** Exhaustive on purpose: a member added to [KubeFailure] stops this from compiling until [all] has one. */
    fun covers(failure: KubeFailure): Boolean = when (failure) {
        KubeFailure.Unauthorized, KubeFailure.SignInRenewed, is KubeFailure.TooManyRequests, is KubeFailure.LoginRequired,
        KubeFailure.VaultLocked, KubeFailure.AuthenticationCancelled, is KubeFailure.LoginFailed, KubeFailure.VaultKeyInvalidated,
        KubeFailure.VaultDamaged, KubeFailure.VaultFileUnavailable, KubeFailure.KeystoreUnavailable, KubeFailure.NoScreenLock,
        KubeFailure.TooManyTries, KubeFailure.PromptClosed, KubeFailure.ResetIncomplete, is KubeFailure.Forbidden,
        is KubeFailure.NotFound, is KubeFailure.Unreachable, KubeFailure.Timeout, is KubeFailure.LocalNetworkDenied,
        is KubeFailure.TlsUntrusted, is KubeFailure.CaChanged, is KubeFailure.ConsentRequired, is KubeFailure.CredentialUnsupported,
        is KubeFailure.Server, is KubeFailure.UnknownCluster, is KubeFailure.UnknownKind, is KubeFailure.AmbiguousKind,
        is KubeFailure.PolicyViolation, is KubeFailure.InvalidName, is KubeFailure.InvalidKubeconfig, KubeFailure.SessionClosed,
        is KubeFailure.Changed, is KubeFailure.Conflict, is KubeFailure.Invalid, is KubeFailure.AdmissionDenied,
        is KubeFailure.LocalData, is KubeFailure.Unexpected, is KubeFailure.NotAllowed,
        KubeFailure.ClientKeyNeedsAuthentication, KubeFailure.CredentialMissing, KubeFailure.SoftwareKeysOnly,
        -> true
    }
}
