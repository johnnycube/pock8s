package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.InvalidPathException
import io.github.johnnycube.kubekmp.core.KubeClientClosedException
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeFenceRefusedException
import io.github.johnnycube.kubekmp.core.Sha256Fingerprint
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.core.UnauthenticatedReason
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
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

    suspend fun of(error: Throwable, subject: RequestSubject? = null, auth: AuthContext = AuthContext.None): KubeFailure {
        if (error is CancellationException) throw error
        return when (error) {
            is KubeFailureException -> error.failure
            is KubeException.Api -> api(error, subject)
            is KubeException.Unauthenticated -> unauthenticated(error, auth)
            is KubeException.Transport -> transport(error.failure, auth)
            is KubeException.Decode -> KubeFailure.Unexpected("The cluster sent a response that cannot be read")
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
        error.code == METHOD_NOT_ALLOWED && subject != null && subject.verb in READS -> KubeFailure.NotAllowed(
            subject.verb,
            if (subject.group.isEmpty()) subject.resource else "${subject.resource}.${subject.group}",
            error.status.message?.serverText(),
        )
        else -> KubeFailure.Server(error.code, error.status.message?.serverText())
    }

    private const val METHOD_NOT_ALLOWED = 405
    private val READS = setOf("get", "list", "watch")

    private fun unauthenticated(error: KubeException.Unauthenticated, auth: AuthContext): KubeFailure = when (error.reason) {
        // The credential source knows whether the login, the consent screen or the lock screen is needed.
        UnauthenticatedReason.LOGIN_REQUIRED ->
            auth.credentialFailure() ?: auth.identity?.let { KubeFailure.LoginRequired(it) } ?: KubeFailure.Unauthorized
        UnauthenticatedReason.CREDENTIALS_UNAVAILABLE -> auth.credentialFailure() ?: KubeFailure.VaultLocked
        // The API server's own 401 of a write, an exec or a port-forward, after which the source renewed the credentials:
        // kube-kmp did not send the request again with them (0.5.0), so nothing changed and confirming again sends it.
        // Never true for a read, which sends the renewed credentials itself.
        UnauthenticatedReason.REJECTED -> if (error.credentialsRenewed) KubeFailure.SignInRenewed else KubeFailure.Unauthorized
    }

    private suspend fun transport(failure: TransportFailure, auth: AuthContext): KubeFailure = when (failure) {
        // A handshake fails the same way when our own key does not sign, which says nothing about the server.
        TransportFailure.Tls -> auth.clientKeyFailure?.invoke() ?: KubeFailure.TlsUntrusted()
        is TransportFailure.CaChanged -> {
            val presented = presentedCa(failure.presentedSpkiSha256)
            val pinned = auth.pin ?: failure.pinnedSpkiSha256.firstOrNull()?.let { CaFingerprint(it.hex) }
            if (presented != null && pinned != null) KubeFailure.CaChanged(pinned, presented) else KubeFailure.TlsUntrusted(presented)
        }
        is TransportFailure.Timeout -> KubeFailure.Timeout
        TransportFailure.Unreachable -> KubeFailure.Unreachable()
        TransportFailure.ConnectionLost -> KubeFailure.Unreachable("connection lost")
        is TransportFailure.ResponseTooLarge -> KubeFailure.Unexpected("The response is larger than the app accepts")
        TransportFailure.RedirectRefused -> KubeFailure.Unexpected("The cluster answered with a redirect, which the app never follows")
        TransportFailure.InsecureTransportRefused -> KubeFailure.Unexpected("Credentials are never sent over http")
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
