package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.CredentialProblem
import io.github.johnnycube.kubekmp.core.InvalidPathException
import io.github.johnnycube.kubekmp.core.KubeClientClosedException
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeFenceRefusedException
import io.github.johnnycube.kubekmp.core.Sha256Fingerprint
import io.github.johnnycube.kubekmp.core.TlsProblem
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.core.UnauthenticatedReason
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.serverText
import kotlin.coroutines.cancellation.CancellationException
import io.github.johnnycube.pock8s.data.kube.writes.RequestSubject as ChannelRequestSubject

/**
 * The domain's exception for a [KubeFailure], under the name this module has always used: thrown by
 * [io.github.johnnycube.pock8s.domain.rbac.AccessReviewPort], whose contract is to throw, and by the session's lazy
 * client when a credential cannot be loaded. It lives in the domain so `AccessCache` can keep the reason of a failed
 * review.
 */
typealias KubeFailureException = io.github.johnnycube.pock8s.domain.model.KubeFailureException

/**
 * What a request was about, for the mapping below. The write channel names its requests in the same words, so the type
 * is the channel's, shared by every port of the gateway.
 */
internal typealias RequestSubject = ChannelRequestSubject

/**
 * Who a session speaks as and what it trusts, for the failures that depend on it: an OIDC identity turns "login
 * required" into a prompt for that identity, and a CA change is reported against the pin the cluster has.
 */
internal data class AuthContext(
    val identity: IdentityId? = null,
    val pin: CaFingerprint? = null,
    /** The failure the credential source recorded when it could not produce credentials, for example a locked vault. */
    val credentialFailure: () -> KubeFailure? = { null },
    /**
     * Asks the client certificate's key whether it signs, and says why not (`ClientKeyManager.failure`); null when it does
     * and for a session without one. It asks the Keystore, so it takes a moment: only a failed handshake calls it. It
     * suspends, so that no caller of [KubeFailures.of] waits for the Keystore on its own thread, often the main one.
     */
    val clientKeyFailure: (suspend () -> KubeFailure?)? = null,
    /** Whether the session was closed: only then is a fault without a type of its own the close's doing. */
    val sessionClosed: () -> Boolean = { false },
) {
    companion object {
        val None: AuthContext = AuthContext()
    }
}

/**
 * The one place where library failures become domain failures. Every port goes through it, so "forbidden",
 * "unreachable", "CA changed" and "login required" are told apart the same way on every screen, and nothing from a
 * response body except the server's capped `Status.message` reaches the UI.
 */
internal object KubeFailures {
    /** A read kube-kmp's fence refused; the write channel has its own word for a write (`LIBRARY_REFUSED`). */
    val FENCE_REFUSED: KubeFailure = KubeFailure.Unexpected(
        "kube-kmp refused to send the request, a fault of the library; nothing was sent",
    )

    /** The identity provider gave no new token; the session is not over, so a later request may get one. */
    val LOGIN_NOT_RENEWED: KubeFailure = KubeFailure.Unreachable("The login cannot be renewed right now")

    private val NEVER_OVER_HTTP: KubeFailure = KubeFailure.Unexpected("Credentials are never sent over http")

    /** kube-kmp sends no such token; nothing left the device, and only another token helps. */
    private val MALFORMED_TOKEN: KubeFailure = KubeFailure.Unexpected(
        "The cluster's token was not sent: it is empty or holds a character that no token has, such as a line break",
    )

    /** An answer with more values or a deeper nesting than kube-kmp reads: nothing of it arrives, not even a part. */
    val OVER_LIMIT: KubeFailure = KubeFailure.Unexpected("The cluster's answer holds more than the app reads")

    /** An answer with more bytes than the client or the call takes; it is not read to its end. */
    val TOO_LARGE: KubeFailure = KubeFailure.Unexpected("The response is larger than the app accepts")

    /** Whether [failure] is an answer past a limit of the app: the cluster was reached, and the same request brings the same answer. */
    fun isPastLimit(failure: KubeFailure): Boolean = failure == OVER_LIMIT || failure == TOO_LARGE

    suspend fun of(error: Throwable, subject: RequestSubject? = null, auth: AuthContext = AuthContext.None): KubeFailure {
        if (error is CancellationException) throw error
        return when (error) {
            is KubeFailureException -> error.failure
            is KubeException.Api -> api(error, subject)
            is KubeException.Unauthenticated -> unauthenticated(error, auth)
            is KubeException.Transport -> transport(error.failure, auth)
            is KubeException.Decode ->
                if (error.overLimit) OVER_LIMIT else KubeFailure.Unexpected("The cluster sent a response that cannot be read")
            is InvalidPathException -> KubeFailure.InvalidName(error.reason)
            // kube-kmp's run-time fence refused a request: a fault of the library, not the session's end.
            is KubeFenceRefusedException -> FENCE_REFUSED
            // A call on a closed client: the session was disposed while a flow or call was still running.
            is KubeClientClosedException -> KubeFailure.SessionClosed
            // An engine closed under the call says it untyped. In a session that is open it is a fault of the app or the
            // library, which must not pass for a close (Phases would end the watch for it).
            is IllegalStateException if auth.sessionClosed() -> KubeFailure.SessionClosed
            // A fixed text: the exception's class is renamed by R8 in the release, and its message may quote what was sent.
            else -> KubeFailure.Unexpected("The request failed in a way pock8s does not know")
        }
    }

    private fun api(error: KubeException.Api, subject: RequestSubject?): KubeFailure = when {
        error.isUnauthorized -> KubeFailure.Unauthorized
        error.isForbidden && subject != null -> KubeFailure.Forbidden(subject.query, subject.namespace)
        error.isNotFound -> KubeFailure.NotFound(subject?.ref)
        error.isServerTimeout -> KubeFailure.Timeout
        // Priority and fairness turns a request away before it runs. A write meets it once: kube-kmp no longer waits and
        // sends it again (0.5.0). A webhook's 429 never gets here: the write channel tells it as admission's refusal.
        // The wait is named only when it is a number from 1 to an hour; else the screen says "later" (B1 review).
        error.isTooManyRequests -> KubeFailure.TooManyRequests(
            error.retryAfterSeconds?.takeIf { it in 1..KubeFailure.TooManyRequests.MAX_RETRY_AFTER_SECONDS },
        )
        // The server does not offer the read for the resource (a watch of metrics.k8s.io, a list of TokenReviews): a fact
        // about the cluster, told apart from any trouble with the connection and never tried again by itself. A 405 of a
        // write, or of a request without a subject, keeps the server's words and its audit code (review F7).
        error.isMethodNotAllowed && subject != null && subject.verb in READS -> KubeFailure.NotAllowed(
            subject.verb,
            if (subject.group.isEmpty()) subject.resource else "${subject.resource}.${subject.group}",
            error.status.message?.serverText(),
        )
        else -> KubeFailure.Server(error.code, error.status.message?.serverText())
    }

    private val READS = setOf("get", "list", "watch")

    private fun unauthenticated(error: KubeException.Unauthenticated, auth: AuthContext): KubeFailure = when (error.reason) {
        // The credential source knows whether the login, the consent screen or the lock screen is needed.
        UnauthenticatedReason.LOGIN_REQUIRED ->
            auth.credentialFailure() ?: auth.identity?.let { KubeFailure.LoginRequired(it) } ?: KubeFailure.Unauthorized
        // The token itself is said first: its source handed it out and recorded no failure.
        UnauthenticatedReason.CREDENTIALS_UNAVAILABLE -> if (error.problem == CredentialProblem.MALFORMED_TOKEN) {
            MALFORMED_TOKEN
        } else {
            auth.credentialFailure()
                ?: (error.cause as? KubeFailureException)?.failure
                ?: unavailable(error.problem)
                // Nothing recorded for a login: another request of the session got its token since, so the vault is not
                // locked and the next attempt may get one too.
                ?: if (auth.identity != null) LOGIN_NOT_RENEWED else KubeFailure.VaultLocked
        }
        // The API server's own 401 of a write, an exec or a port-forward, after which the source renewed the credentials:
        // kube-kmp did not send the request again with them (0.5.0), so nothing changed and confirming again sends it.
        // Never true for a read, which sends the renewed credentials itself.
        UnauthenticatedReason.REJECTED -> if (error.credentialsRenewed) KubeFailure.SignInRenewed else KubeFailure.Unauthorized
    }

    /**
     * What a credential source that has nothing to send now says is wrong, for the problems that say it by themselves; null for
     * the others, which the source's own record or cause has to explain.
     */
    fun unavailable(problem: CredentialProblem): KubeFailure? = when (problem) {
        CredentialProblem.STORE_LOCKED -> KubeFailure.VaultLocked
        CredentialProblem.PROVIDER_UNREACHABLE -> LOGIN_NOT_RENEWED
        CredentialProblem.NOT_HTTPS -> NEVER_OVER_HTTP
        CredentialProblem.CA_NOT_VERIFIED -> KubeFailure.PolicyViolation(listOf(ClusterViolation.LOGIN_NEEDS_VERIFIED_TLS))
        CredentialProblem.MALFORMED_TOKEN -> MALFORMED_TOKEN
        // A source reports these as a login that is needed, never as nothing to send.
        CredentialProblem.NO_SESSION, CredentialProblem.SESSION_EXPIRED, CredentialProblem.REAUTHENTICATION_REQUIRED,
        CredentialProblem.ID_TOKEN_REJECTED, CredentialProblem.SERVER_NOT_CONFIRMED, CredentialProblem.CA_CHANGED,
        CredentialProblem.UNSPECIFIED,
        -> null
    }

    private suspend fun transport(failure: TransportFailure, auth: AuthContext): KubeFailure = when (failure) {
        // A handshake fails without a reason also when our own key does not sign, which says nothing about the server. With a
        // reason it is the server's certificate that was refused, and the key is not asked.
        is TransportFailure.Tls ->
            (if (failure.reason == TlsProblem.UNKNOWN) auth.clientKeyFailure?.invoke() else null) ?: KubeFailure.TlsUntrusted()
        is TransportFailure.CaChanged -> {
            val presented = presentedCa(failure.presentedSpkiSha256)
            val pinned = auth.pin ?: failure.pinnedSpkiSha256.firstOrNull()?.let { CaFingerprint(it.hex) }
            if (presented != null && pinned != null) KubeFailure.CaChanged(pinned, presented) else KubeFailure.TlsUntrusted(presented)
        }
        is TransportFailure.Timeout -> KubeFailure.Timeout
        TransportFailure.Unreachable -> KubeFailure.Unreachable()
        TransportFailure.ConnectionLost -> KubeFailure.Unreachable("connection lost")
        is TransportFailure.ResponseTooLarge -> TOO_LARGE
        TransportFailure.RedirectRefused -> KubeFailure.Unexpected("The cluster answered with a redirect, which the app never follows")
        TransportFailure.InsecureTransportRefused -> NEVER_OVER_HTTP
        is TransportFailure.Protocol -> KubeFailure.Unexpected("The cluster broke the protocol")
    }

    /**
     * The CA to pin or to compare with: the trust anchor at the end of the verified chain. Pinning the anchor survives
     * the rotation of an intermediate, and for a kubeconfig CA it is that CA itself.
     */
    fun presentedCa(presented: List<Sha256Fingerprint>): CaFingerprint? = presented.lastOrNull()?.let { CaFingerprint(it.hex) }
}

/** Runs a one-shot call and returns its result as an [Outcome]. Cancellation propagates. */
internal suspend fun <T> outcomeOf(subject: RequestSubject?, auth: AuthContext, block: suspend () -> T): Outcome<T> = try {
    Outcome.Success(block())
} catch (cancellation: CancellationException) {
    throw cancellation
} catch (error: Exception) {
    Outcome.Failure(KubeFailures.of(error, subject, auth))
}
