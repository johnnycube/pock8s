package io.github.johnnycube.pock8s.domain.usecase.write

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ActionLogStore
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * How long a send may take before the gate gives up on it. The send runs without interruption (review H2); without a
 * bound a port that never answers would keep the write on "Sending" for good and leave a STARTED line without an
 * outcome (review M-A). It sits above the gateway's worst case for one attempt of a write that reads nothing first: up
 * to 40 s for discovery and the client, a credential refresh (10 s connect within a 60 s request) and the request itself
 * (60 s, connect included), 160 s in all.
 *
 * A write that reads its object first adds up to 60 s per read: 220 s for the apply of a manifest's new object, whose
 * existence read is one such GET (M4-8). Only a cluster that uses up nearly every one of these limits gets there, and
 * the send then ends as [UnknownReason.NO_ANSWER] like a hang, at worst where only the read was out and nothing was sent.
 *
 * Since kube-kmp 0.5.0 a write has no retries left to cover: the client sends it once, never again after a 429 or a 401,
 * and tries it again only after a failed connect (within the 10 s connect of the first attempt and a backoff of at most
 * 5 s), which the ticket's check refuses at once. So the bound covers the whole send of every write but the apply of a
 * new object, and stays 180 s: a shorter one would call a slow answer "unknown" that the one request still gets in time,
 * and nothing is left that a longer one would wait for.
 */
internal val SEND_TIMEOUT: Duration = 180.seconds

/**
 * [send], or [UnknownReason.NO_ANSWER] once [SEND_TIMEOUT] passed: the request may have reached the cluster, so it is
 * not a failure (review F1). Whatever escapes the port becomes an outcome too, so a STARTED line always gets its
 * second line (review M2): a cancellation that is not ours (the gate runs without interruption, so it comes from a
 * client the session closed) is [UnknownReason.SESSION_CLOSED], any other exception [UnknownReason.SENDER_ERROR]. Our
 * own cancellation, the timeout's included, still ends the call.
 */
internal suspend fun boundedSend(send: suspend () -> WriteResult): WriteResult =
    withTimeoutOrNull(SEND_TIMEOUT) {
        // detekt: ensureActive() throws the caller's cancellation again, before anything else.
        @Suppress("SuspendFunSwallowedCancellation")
        try {
            send()
        } catch (@Suppress("SwallowedException") cancellation: CancellationException) {
            currentCoroutineContext().ensureActive()
            WriteResult.Unknown(UnknownReason.SESSION_CLOSED)
        } catch (@Suppress("SwallowedException") error: Exception) {
            // detekt: an exception's text may quote the request, so the log gets the reason alone.
            WriteResult.Unknown(UnknownReason.SENDER_ERROR)
        }
    } ?: WriteResult.Unknown(UnknownReason.NO_ANSWER)

/**
 * Writes [entry] and says whether the log took it. The log is on the phone's storage, which can be full or damaged; an
 * exception from it would end the app in the middle of a write, and take the cluster's answer with it.
 */
// detekt: ensureActive() throws the caller's cancellation again, before anything else.
@Suppress("SuspendFunSwallowedCancellation")
internal suspend fun ActionLogStore.tryAppend(entry: ActionLogEntry): Boolean = try {
    append(entry)
    true
} catch (_: Exception) {
    currentCoroutineContext().ensureActive()
    false
}

/**
 * What the action log keeps of an edit or an apply besides its hash: how many values it changes and the version it
 * was based on; null for an apply that creates its object (M4-8), logged as `rv=new`.
 */
internal class EditFacts(val changedValues: Int, val baseResourceVersion: String?)

/**
 * One action on its way to the log: everything but the time and the outcome, fixed when it was confirmed. Every line it
 * writes carries [attempt], so the STARTED line and the outcome line of one send read as one action.
 *
 * An edit or an apply adds what an admin needs to find the request in the server's audit log:
 * [bodyDigest], the SHA-256 of the exact body (not for a Secret), the number of changed values and the `resourceVersion` before and after
 * ([edit]), and `force`. Never the body, the diff or the paths: they can hold confidential values, and the export leaves
 * the device.
 */
internal class ActionRecord(
    private val config: ClusterConfig,
    private val request: ActionRequest,
    private val tier: RiskTier,
    private val dryRun: Boolean,
    private val attempt: String,
    private val bodyDigest: String? = null,
    private val edit: EditFacts? = null,
    /** A built-in pack's action names its pack, descriptor and action ([ActionLogEntry.origin]); null for the rest. */
    private val origin: String? = null,
) {
    /** Filled in once the session is open; the credential's kind until then. */
    var identity: String? = credentialKind(config.auth)

    fun entry(clock: Clock, outcome: ActionOutcome, detail: String? = null, resultVersion: String? = null): ActionLogEntry = ActionLogEntry(
        at = clock.now(),
        attempt = attempt,
        cluster = config.id,
        clusterCode = config.profile.code,
        clusterName = config.name,
        environment = config.profile.environment,
        identity = identity,
        verb = request.verb,
        target = request.target,
        namespace = request.namespace,
        names = request.names,
        subresource = request.subresource,
        tier = tier,
        dryRun = dryRun,
        outcome = outcome,
        detail = (listOfNotNull(detail) + editDetail(resultVersion)).joinToString(" ").ifEmpty { null },
        origin = origin,
    )

    private fun editDetail(resultVersion: String?): List<String> = listOfNotNull(
        // Never of a Secret: a plain hash of a short value is an offline guessing oracle (review L3, stricter than decided).
        bodyDigest?.takeIf { request.target != GroupKind.SECRET }?.let { "sha256=$it" },
        edit?.let { "fields=${it.changedValues}" },
        edit?.let { facts -> "rv=${facts.baseResourceVersion?.let(::version) ?: NEW}" + (resultVersion?.let { "→${version(it)}" } ?: "") },
        "force".takeIf { request.force },
    )

    /** Who the server says the user is. The session caches the answer, so this costs one review per session at most. */
    suspend fun identify(session: ClusterSession) {
        withTimeoutOrNull(IDENTITY_TIMEOUT) { session.access.subject() }?.let { identity = it.username }
    }

    fun entry(clock: Clock, result: WriteResult): ActionLogEntry = when (result) {
        is WriteResult.Accepted ->
            entry(
                clock,
                if (result.pending) ActionOutcome.PENDING else ActionOutcome.SUCCEEDED,
                resultVersion = result.answer?.resourceVersion,
            )
        is WriteResult.Failed -> entry(clock, ActionOutcome.FAILED, result.detail ?: detailOf(result.failure))
        is WriteResult.Unknown -> entry(clock, ActionOutcome.UNKNOWN, result.reason.name)
        WriteResult.TicketRefused -> entry(clock, ActionOutcome.REFUSED, "TICKET_REFUSED")
        WriteResult.Lapsed -> entry(clock, ActionOutcome.REFUSED, "LAPSED")
        WriteResult.LapsedAfterAttempt -> entry(clock, ActionOutcome.REFUSED, "LAPSED_AFTER_ATTEMPT")
        WriteResult.ServerChanged -> entry(clock, ActionOutcome.REFUSED, "SERVER_CHANGED")
        is WriteResult.Unsupported -> entry(clock, ActionOutcome.FAILED, "UNSUPPORTED")
    }

    fun refused(clock: Clock, reason: Redemption.Reason): ActionLogEntry = entry(clock, ActionOutcome.REFUSED, reason.name)

    companion object {
        private val IDENTITY_TIMEOUT = 3.seconds

        private fun credentialKind(auth: AuthRef): String = when (auth) {
            is AuthRef.Token -> "token"
            is AuthRef.ClientCertificate -> "client certificate"
            is AuthRef.Oidc -> "oidc ${auth.identity.value}"
            AuthRef.Anonymous -> "anonymous"
            is AuthRef.Unsupported -> "unsupported"
        }

        /**
         * A fixed word per failure, and the status for a server answer. Written out, not taken from the class name, which R8
         * renames in the release; the words are the ones debug builds wrote from the names. The server's message stays out:
         * it can quote the object it refused, and the log must never hold what a request carried.
         */
        fun detailOf(failure: KubeFailure): String = when (failure) {
            is KubeFailure.Server -> "SERVER_${failure.code}"
            is KubeFailure.NotAllowed -> "NOT_ALLOWED"
            is KubeFailure.Conflict -> when (failure.reason) {
                ConflictReason.Stale -> "CONFLICT_STALE"
                is ConflictReason.FieldManagers -> "CONFLICT_FIELD_MANAGERS"
                ConflictReason.Unlisted -> "CONFLICT_UNLISTED"
            }
            is KubeFailure.Forbidden -> "FORBIDDEN"
            is KubeFailure.AdmissionDenied ->
                if (failure.byWebhookOrPolicy) "ADMISSION_DENIED_${failure.code}" else "REFUSED_${failure.code}"
            is KubeFailure.NotFound -> "NOT_FOUND"
            is KubeFailure.Unreachable -> "UNREACHABLE"
            KubeFailure.Unauthorized -> "UNAUTHORIZED"
            KubeFailure.SignInRenewed -> "SIGN_IN_RENEWED"
            is KubeFailure.TooManyRequests -> "TOO_MANY_REQUESTS"
            is KubeFailure.LoginRequired -> "LOGIN_REQUIRED"
            KubeFailure.VaultLocked -> "VAULT_LOCKED"
            KubeFailure.AuthenticationCancelled -> "AUTHENTICATION_CANCELLED"
            is KubeFailure.LoginFailed -> "LOGIN_FAILED"
            KubeFailure.VaultKeyInvalidated -> "VAULT_KEY_INVALIDATED"
            KubeFailure.VaultDamaged -> "VAULT_DAMAGED"
            KubeFailure.VaultFileUnavailable -> "VAULT_FILE_UNAVAILABLE"
            KubeFailure.KeystoreUnavailable -> "KEYSTORE_UNAVAILABLE"
            KubeFailure.ClientKeyNeedsAuthentication -> "CLIENT_KEY_NEEDS_AUTHENTICATION"
            KubeFailure.CredentialMissing -> "CREDENTIAL_MISSING"
            KubeFailure.NoScreenLock -> "NO_SCREEN_LOCK"
            KubeFailure.TooManyTries -> "TOO_MANY_TRIES"
            KubeFailure.PromptClosed -> "PROMPT_CLOSED"
            KubeFailure.ResetIncomplete -> "RESET_INCOMPLETE"
            KubeFailure.Timeout -> "TIMEOUT"
            is KubeFailure.LocalNetworkDenied -> "LOCAL_NETWORK_DENIED"
            is KubeFailure.TlsUntrusted -> "TLS_UNTRUSTED"
            is KubeFailure.CaChanged -> "CA_CHANGED"
            is KubeFailure.ConsentRequired -> "CONSENT_REQUIRED"
            is KubeFailure.CredentialUnsupported -> "CREDENTIAL_UNSUPPORTED"
            is KubeFailure.UnknownCluster -> "UNKNOWN_CLUSTER"
            is KubeFailure.UnknownKind -> "UNKNOWN_KIND"
            is KubeFailure.AmbiguousKind -> "AMBIGUOUS_KIND"
            is KubeFailure.PolicyViolation -> "POLICY_VIOLATION"
            is KubeFailure.InvalidName -> "INVALID_NAME"
            is KubeFailure.InvalidKubeconfig -> "INVALID_KUBECONFIG"
            KubeFailure.SessionClosed -> "SESSION_CLOSED"
            is KubeFailure.Changed -> "CHANGED"
            is KubeFailure.Invalid -> "INVALID"
            is KubeFailure.LocalData -> "LOCAL_DATA"
            is KubeFailure.Unexpected -> "UNEXPECTED"
        }

        /**
         * A `resourceVersion` as the log keeps it: the server's is an opaque string, so only its letters and digits, and
         * not more than [VERSION_LENGTH] of them, reach the log and its export.
         */
        private fun version(text: String): String = text.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.take(VERSION_LENGTH)

        private const val VERSION_LENGTH = 32

        /** The version an apply that creates its object was based on: none. */
        private const val NEW = "new"
    }
}
