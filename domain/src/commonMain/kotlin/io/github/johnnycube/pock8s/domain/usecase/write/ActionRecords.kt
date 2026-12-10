package io.github.johnnycube.pock8s.domain.usecase.write

import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteResult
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
 * outcome (review M-A). It sits above the gateway's worst case for one attempt, so only a hang reaches it: up to 40 s
 * for discovery and the client, a credential refresh (10 s connect within a 60 s request) and the request itself (60 s,
 * connect included), 160 s in all.
 *
 * Not above the client's retries: its retry policy makes up to three attempts and waits up to 30 s for a 429's
 * Retry-After or after a failed connect. A slow run of those ends here as [UnknownReason.NO_ANSWER], which is honest:
 * an earlier attempt may have been applied.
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
        try {
            send()
        } catch (cancellation: CancellationException) {
            currentCoroutineContext().ensureActive()
            WriteResult.Unknown(UnknownReason.SESSION_CLOSED)
        } catch (error: Exception) {
            WriteResult.Unknown(UnknownReason.SENDER_ERROR)
        }
    } ?: WriteResult.Unknown(UnknownReason.NO_ANSWER)

/**
 * One action on its way to the log: everything but the time and the outcome, fixed when it was confirmed. Every line it
 * writes carries [attempt], so the STARTED line and the outcome line of one send read as one action.
 */
internal class ActionRecord(
    private val config: ClusterConfig,
    private val request: ActionRequest,
    private val tier: RiskTier,
    private val dryRun: Boolean,
    private val attempt: String,
) {
    /** Filled in once the session is open; the credential's kind until then. */
    var identity: String? = credentialKind(config.auth)

    fun entry(clock: Clock, outcome: ActionOutcome, detail: String? = null): ActionLogEntry = ActionLogEntry(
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
        detail = detail,
    )

    /** Who the server says the user is. The session caches the answer, so this costs one review per session at most. */
    suspend fun identify(session: ClusterSession) {
        withTimeoutOrNull(IDENTITY_TIMEOUT) { session.access.subject() }?.let { identity = it.username }
    }

    fun entry(clock: Clock, result: WriteResult): ActionLogEntry = when (result) {
        is WriteResult.Accepted -> entry(clock, if (result.pending) ActionOutcome.PENDING else ActionOutcome.SUCCEEDED)
        is WriteResult.Failed -> entry(clock, ActionOutcome.FAILED, result.detail ?: detailOf(result.failure))
        is WriteResult.Unknown -> entry(clock, ActionOutcome.UNKNOWN, result.reason.name)
        WriteResult.TicketRefused -> entry(clock, ActionOutcome.REFUSED, "TICKET_REFUSED")
        WriteResult.Lapsed -> entry(clock, ActionOutcome.REFUSED, "LAPSED")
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
         * A fixed word per failure, and the status for a server answer. The server's message stays out: it can quote the
         * object it refused, and the log must never hold what a request carried.
         */
        fun detailOf(failure: KubeFailure): String = when (failure) {
            is KubeFailure.Server -> "SERVER_${failure.code}"
            is KubeFailure.Forbidden -> "FORBIDDEN"
            is KubeFailure.NotFound -> "NOT_FOUND"
            is KubeFailure.Unreachable -> "UNREACHABLE"
            else -> failure::class.simpleName?.let(::screaming) ?: "FAILED"
        }

        /** `VaultLocked` gives `VAULT_LOCKED`. */
        private fun screaming(name: String): String = name.replace(Regex("(?<=[a-z0-9])(?=[A-Z])"), "_").uppercase()
    }
}
