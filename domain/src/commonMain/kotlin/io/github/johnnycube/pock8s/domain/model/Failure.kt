package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import kotlin.time.Duration

/**
 * Everything that can go wrong between the app and a cluster, in words the UI can act on.
 *
 * Each member maps to one distinct screen state or prompt, which is why "unreachable", "forbidden" and "login
 * required" are never folded into a generic error: the spec forbids an empty list standing in for any of them.
 * Adapters translate library exceptions into these; a `CancellationException` is never translated, it propagates.
 * Members carry no response bodies, headers or tokens, so a failure can be shown and logged safely.
 */
sealed interface KubeFailure {
    /**
     * The server rejected the credentials: a read after the one permitted refresh and retry; a write, an exec or a
     * port-forward, which are never sent twice, at once, when the credential source had nothing newer to offer.
     */
    data object Unauthorized : KubeFailure

    /**
     * The API server refused the credentials of a write, an exec or a port-forward with its own 401, and the credential
     * source renewed them (kube-kmp's `credentialsRenewed`, an OIDC sign-in for one). The request was sent once and not
     * again with the new credentials: nothing was changed, and confirming again sends it with them. Never for a read,
     * which sends the renewed credentials itself.
     */
    data object SignInRenewed : KubeFailure

    /**
     * The API server, or a proxy in front of it, turned the request away with 429 Too Many Requests: priority and
     * fairness rejects before the request runs, so the API server changed nothing. [retryAfterSeconds] is the server's
     * `Retry-After` from 1 to [MAX_RETRY_AFTER_SECONDS], when it sent one; null for none, for one that could not be read
     * and for a longer one, which says no more than "later". [write] is true for a write, an exec or a port-forward,
     * which is never sent again by itself after it (kube-kmp 0.5.0) and is told so ("changed nothing"); a read was tried
     * again by the client and failed every time, and changes nothing anyway. Admission that refuses with 429 is
     * [AdmissionDenied], not this.
     */
    data class TooManyRequests(val retryAfterSeconds: Long? = null, val write: Boolean = false) : KubeFailure {
        companion object {
            /** The longest wait a screen names: an hour. A longer `Retry-After` is told as "try again later". */
            const val MAX_RETRY_AFTER_SECONDS: Long = 3600
        }
    }

    /** The identity's session ended, for example `invalid_grant`. One re-login prompt, never a retry loop. */
    data class LoginRequired(val identity: IdentityId) : KubeFailure

    /** Credentials are needed and the vault is locked. The lock screen resolves it. */
    data object VaultLocked : KubeFailure

    /** The user cancelled the biometric or device credential prompt. */
    data object AuthenticationCancelled : KubeFailure

    /**
     * An interactive OIDC login did not finish. [stage] says where it stopped, so the login screen can say what happened
     * and what to do. [providerError] is the provider's OAuth error code (a fixed token such as `invalid_grant`, never
     * provider prose) when the provider refused. [limit] is the time the login had, where it ran out of it. A login that the
     * lock interrupted is [VaultLocked], not this.
     */
    data class LoginFailed(val stage: LoginStage, val providerError: String? = null, val limit: Duration? = null) : KubeFailure

    /**
     * The key of the cluster's client certificate signs only for a while after the user proved who they are, and that time
     * is over (decision 0001). Nothing is wrong with the server or the key: once the user passes the phone's prompt again
     * (`ConfirmIdentity`), the same request works. Never folded into [TlsUntrusted], though the handshake is what failed.
     */
    data object ClientKeyNeedsAuthentication : KubeFailure

    /**
     * The vault has no credential for the cluster, or its certificate's key is gone from the Keystore: after a reset of the
     * vault, above all. The cluster stays, and its credential can be added again (`RestoreCredential`).
     */
    data object CredentialMissing : KubeFailure

    /** The vault key is gone, typically because the screen lock was removed. Credentials must be imported again. */
    data object VaultKeyInvalidated : KubeFailure

    /**
     * The vault file is damaged, has a format this build does not know, or holds a content key the vault key does not open.
     * What it held is lost; the lock screen offers a reset.
     */
    data object VaultDamaged : KubeFailure

    /** The vault file could not be read or written just now. That says nothing about what it holds: try again, reset nothing. */
    data object VaultFileUnavailable : KubeFailure

    /**
     * Android's Keystore gave no answer, or one that proves no loss: a service that is down or busy, an error it did not
     * explain, or a key it withholds because the phone was last unlocked in a weak way (Android 12 to 14, face unlock on
     * many phones). The key works again once the phone is locked and unlocked with its PIN, pattern, password or a
     * fingerprint, so the screens say that first. A reset is offered only when it keeps failing across a lock of the phone.
     */
    data object KeystoreUnavailable : KubeFailure

    /**
     * The device keeps keys in software only, as an emulator does, and a release build refuses them. Nothing is lost, and neither
     * another try nor a reset gives the device secure hardware: the app cannot run there, and the screens offer neither.
     */
    data object SoftwareKeysOnly : KubeFailure

    /** The vault key needs a PIN, pattern or password, and the device has none. It says nothing about the vault. */
    data object NoScreenLock : KubeFailure

    /**
     * Android takes no more tries for now, or none before the phone itself was unlocked with its PIN, pattern or password.
     * It says nothing about the vault, so it never offers a reset: anyone can run into it with wrong fingers.
     */
    data object TooManyTries : KubeFailure

    /** Android's prompt ran out of time or could not be shown. It says nothing about the vault: ask again. */
    data object PromptClosed : KubeFailure

    /** A reset of the vault could not delete everything. Doing it again goes on where it stopped. */
    data object ResetIncomplete : KubeFailure

    /**
     * The server denied the request. Shown inline with verb, resource and namespace, plus the kubectl command an admin
     * checks it with. That command needs [subject], whom the request was made as; null when the server has not said.
     */
    data class Forbidden(val query: AccessQuery, val namespace: String?, val subject: AccessSubject? = null) : KubeFailure

    data class NotFound(val ref: ObjectRef?) : KubeFailure

    /**
     * No connection: no network, DNS, refused, reset. Normal on mobile and shown calmly with last known data.
     * [nothingSent] for a write, an exec or a port-forward whose connect failed, so that nothing of it left the device
     * (kube-kmp 0.5.0 reports only that as unreachable for them; a connection lost after the request may have left is an
     * unknown outcome instead): nothing was changed, and confirming again sends it.
     */
    data class Unreachable(val detail: String? = null, val nothingSent: Boolean = false) : KubeFailure

    data object Timeout : KubeFailure

    /**
     * [server] is on the local network and the platform blocks it until the user allows local network access (Android 17).
     * Never folded into [Unreachable]: a retry cannot succeed before the user acts, and the screen shows the explanation
     * and the one action that helps, which [permission] selects: the system dialog, or the app's settings once Android
     * no longer shows the dialog. Checked before connecting, so no request was sent.
     */
    data class LocalNetworkDenied(val server: ServerOrigin, val permission: LocalNetworkPermission) : KubeFailure

    /**
     * The certificate chain does not verify against the cluster's trust roots. [presented] is shown for comparison.
     * [notPinnedYet]: nothing was contacted, because the cluster has verified TLS and no CA pin yet, and only the trust
     * screen pins one. The user meets the server on its "First connection"; rows say "Not trusted yet".
     */
    data class TlsUntrusted(val presented: CaFingerprint? = null, val notPinnedYet: Boolean = false) : KubeFailure

    /** The CA differs from the pinned one. The connection stays blocked until the user confirms after re-authentication. */
    data class CaChanged(val pinned: CaFingerprint, val presented: CaFingerprint) : KubeFailure

    /**
     * The cluster uses an OIDC identity whose allow-list does not contain this server. A blocking consent screen
     * names [server] and [otherClusters], the number of clusters already using the identity.
     */
    data class ConsentRequired(val identity: IdentityId, val server: ServerOrigin, val otherClusters: Int) : KubeFailure

    /** The cluster's credential cannot be used in this version, for example a cloud login. */
    data class CredentialUnsupported(val reason: UnsupportedAuth) : KubeFailure

    /** Any other status from the API server. [message] is the server's `Status.message`, cut to [MAX_SERVER_TEXT]. */
    data class Server(val code: Int, val message: String?) : KubeFailure

    /**
     * The server does not offer [verb] for [resource]: it answered 405 Method Not Allowed, or discovery does not list the
     * verb, so the app did not ask. [resource] is the kind as the user picked it (`PodMetrics`) when the app knows it,
     * else the resource's qualified name (`pods.metrics.k8s.io`). A fact about the cluster, never about the connection:
     * shown in its own words, never as unreachable, and never retried by itself, because the same request gets the same
     * answer. [message] is the server's `Status.message`, already length-capped, when there was a request.
     */
    data class NotAllowed(val verb: String, val resource: String, val message: String? = null) : KubeFailure

    data class UnknownCluster(val id: ClusterId) : KubeFailure

    /** Discovery does not know the kind, for example a CRD that was removed. */
    data class UnknownKind(val input: String) : KubeFailure

    /** Several non-core kinds share the name. The app asks with [choices] (qualified names); it never guesses. */
    data class AmbiguousKind(val input: String, val choices: List<String>) : KubeFailure

    /** A domain rule refused the change, for example insecure TLS on a production cluster. */
    data class PolicyViolation(val violations: List<ClusterViolation>) : KubeFailure

    /** User input that is not a valid Kubernetes name, for example `ns Payments`. */
    data class InvalidName(val value: String) : KubeFailure

    /** The kubeconfig could not be read at all. Per-context problems are import issues, not failures. */
    data class InvalidKubeconfig(val reason: String) : KubeFailure

    /** The session was closed while a flow still observed it, for example by eviction. Retrying opens a new one. */
    data object SessionClosed : KubeFailure

    /**
     * The object a write was built from changed between the read and the send, so the write is not what the user
     * confirmed and was not sent: a CronJob or a ReplicaSet recreated under the same name, an undo's revision gone.
     */
    data class Changed(val ref: ObjectRef) : KubeFailure

    /**
     * The server refused a write with 409 Conflict: the object changed since it was read ([ConflictReason.Stale]), or a
     * server-side apply would change fields that other managers own ([ConflictReason.FieldManagers]). Nothing was
     * changed. Never retried by itself: the conflict view shows what differs and the user decides.
     */
    data class Conflict(val reason: ConflictReason) : KubeFailure

    /**
     * The server refused the object as invalid (422, or a server-side apply that does not fit the kind's schema), with
     * [causes] per field when it named them. Text from the cluster: drawn as untrusted text, and never in the action log.
     * [toString] counts the causes and prints none of their text, which can quote what the request carried.
     */
    data class Invalid(val causes: List<InvalidCause>) : KubeFailure {
        override fun toString(): String = "Invalid(${causes.size} causes)"
    }

    /**
     * The cluster's admission checks refused a write. [byWebhookOrPolicy]: a webhook or an admission policy, whose
     * message the API server starts with the words that name who refused, `admission webhook "<name>" denied the
     * request:` or `ValidatingAdmissionPolicy '<name>' with binding '<binding>' denied request:`, maybe after
     * `<resource> "<name>" is forbidden: `, with any 4xx; otherwise a 403 in other words than RBAC's own (Pod Security,
     * a quota, a limit range, a namespace being deleted, a proxy in front of the API server), told as the cluster's
     * refusal in neutral words. [code] is the status the refusal came with: never a missing permission, never an object
     * that changed, never a field-manager conflict, whatever the code and the causes say, so nothing offers to rebase
     * or to force over it. Told as one refusal with [message] whole, the prefix included: for a Secret that exists the
     * write channel has left only the prefix and a note that the rest is hidden. [causes] as the server listed them (no
     * field for such a Secret). Text from the cluster: drawn as untrusted text, never in the action log; [toString]
     * prints none of it. "Nothing was changed", as the screens say it, speaks for the object, which the cluster did not
     * store: a webhook may act on a system of its own before it refuses, and nothing the API server answers tells of
     * that. [byWebhookOrPolicy] has no default: whoever makes one says whose refusal it is.
     */
    data class AdmissionDenied(
        val code: Int,
        val message: String,
        val causes: List<InvalidCause> = emptyList(),
        val byWebhookOrPolicy: Boolean,
    ) : KubeFailure {
        override fun toString(): String =
            "AdmissionDenied($code, ${causes.size} causes${if (byWebhookOrPolicy) "" else ", by the cluster"})"
    }

    /**
     * What pock8s keeps on the phone, its database above all, could not be read or written (full, damaged, its file
     * gone), so the step a screen started did not finish. [saving] is true when the step was to change something stored,
     * false when it only read. Nothing of it reached a cluster. Neither the exception's text, which may quote a row, nor
     * its class, which R8 renames in the release, is kept.
     */
    data class LocalData(val saving: Boolean) : KubeFailure

    /**
     * Anything not covered above. [message] is a sentence for the user, fixed in the code: never a server's or an
     * exception's text, nor a class name, which R8 renames in the release. It must not contain secrets.
     */
    data class Unexpected(val message: String) : KubeFailure

    /** True for failures that keep the last known data on screen with a stale badge. */
    val isConnectivity: Boolean get() = this is Unreachable || this == Timeout

    /**
     * The screen that resolves this failure, for failures only the user can resolve; null when a retry may help. Cluster
     * screens open it once by themselves and offer it as their action afterwards, instead of a retry that would fail
     * the same way.
     */
    val resolution: FailureResolution?
        get() = when (this) {
            is LoginRequired, is ConsentRequired -> FailureResolution.LOGIN
            is TlsUntrusted, is CaChanged -> FailureResolution.SERVER_TRUST
            is LocalNetworkDenied -> FailureResolution.LOCAL_NETWORK
            ClientKeyNeedsAuthentication -> FailureResolution.CONFIRM_IDENTITY
            CredentialMissing -> FailureResolution.ADD_CREDENTIAL
            else -> null
        }
}

/** Why the server answered a write with 409 Conflict. */
sealed interface ConflictReason {
    /** The `resourceVersion` the write was based on is no longer the object's: someone changed it since. */
    data object Stale : ConflictReason

    /** A server-side apply would change [fields] that other managers own. */
    data class FieldManagers(val fields: List<FieldManagerConflict>) : ConflictReason

    /**
     * A server-side apply without a `resourceVersion` was refused with 409, and the answer names no owner pock8s can
     * read: nobody can say which fields `force` would take over, so it is not offered. It is not [Stale] either: such
     * an apply has no version to be stale against.
     */
    data object Unlisted : ConflictReason
}

/**
 * One field of a field-manager conflict, as the server names it: [field] in its own notation (`.spec.replicas`), the
 * [manager] that owns it, how it wrote it ([operation] `Apply` or `Update`, with its [apiVersion]) and through which
 * [subresource]. Text from the cluster. A null [field] or [manager] is one the server's cause did not name: an unknown
 * owner, never an empty name.
 */
data class FieldManagerConflict(
    val field: String?,
    val manager: String?,
    val operation: String? = null,
    val subresource: String? = null,
    val apiVersion: String? = null,
)

/**
 * One reason the server gave for refusing an object as invalid: the [field] when it named one, a [reason] and a
 * [message]. The message is the cluster's text and can quote what the request carried (an admission policy's
 * `messageExpression` may name a Secret's value), so [toString] leaves it out.
 */
data class InvalidCause(val field: String?, val reason: String?, val message: String?) {
    override fun toString(): String = "InvalidCause(field=$field, reason=$reason)"
}

/**
 * A [KubeFailure] travelling as an exception, for the few port calls whose contract is to throw (the access reviews)
 * and for adapters that fail before a call has a state to report in. The message is the failure's own text, which
 * never carries secrets.
 */
class KubeFailureException(val failure: KubeFailure) : Exception(failure.toString())

/** Where an interactive login stopped ([KubeFailure.LoginFailed]), in the order of the login. */
enum class LoginStage {
    /** The vault has no client secret for a login that needs one. Nothing was opened. */
    NO_CLIENT_SECRET,

    /** The identity provider could not be reached, or its discovery document is not valid. The browser did not open. */
    PROVIDER,

    /** Neither loopback port (8000, 18000) could be opened for the browser's redirect: another app holds both. */
    LISTENER,

    /** The browser did not hand the login back before the login's time ran out. */
    NO_REDIRECT,

    /**
     * The same through the app link ([RedirectStyle.APP_LINK]): the app was not opened by the link in time. Most likely
     * the provider does not allow the link as a redirect URI, or Android has not verified the link for the app.
     */
    NO_APP_LINK,

    /** The browser handed back an answer that does not belong to this login (issuer, replay, expiry, no code). */
    REDIRECT_REJECTED,

    /** The provider answered with an error instead of a code, other than the user cancelling. */
    PROVIDER_REFUSED,

    /** The browser finished, but the app was not opened again in time to finish the login. Nothing was exchanged. */
    NOT_RETURNED,

    /** The provider's token endpoint could not be reached or did not answer while the code was exchanged. */
    EXCHANGE_UNREACHABLE,

    /** The provider refused the code, for example because it expired before the app was back. */
    EXCHANGE_REFUSED,

    /** The provider's tokens failed a check against this login (ID token missing, issuer, audience, nonce, expiry). */
    TOKENS_REJECTED,
}

/**
 * The longest message of a server that a failure carries, in characters: the gateway and the write channel cut a longer
 * one (`serverText`), so an error answer of megabytes never reaches a screen.
 */
const val MAX_SERVER_TEXT: Int = 1024

/** This text of a server, cut to [MAX_SERVER_TEXT] with an ellipsis, never inside a surrogate pair. */
fun String.serverText(): String {
    if (length <= MAX_SERVER_TEXT) return this
    val end = MAX_SERVER_TEXT - 1
    return take(if (this[end - 1].isHighSurrogate()) end - 1 else end) + "\u2026"
}

/** What the user does about a [KubeFailure.resolution]. */
enum class FailureResolution {
    /** Log in to the cluster's OIDC identity, or allow this server for it. */
    LOGIN,

    /** Look at the CA the server presents: confirm it on first use, or accept a changed one. */
    SERVER_TRUST,

    /**
     * Allow local network access: the system dialog, or the app's settings once Android no longer shows it
     * (`RequestLocalNetworkAccess`). An action in place, not a screen: the failure's own text is the explanation, so
     * nothing opens by itself and the system dialog only follows the user's tap.
     */
    LOCAL_NETWORK,

    /**
     * Pass the phone's prompt again, so that the cluster's client key signs (`ConfirmIdentity`). It has a screen, which asks
     * at once, but only the user's tap opens it: a prompt never comes up by itself.
     */
    CONFIRM_IDENTITY,

    /** Give the cluster the credential the vault no longer has (`RestoreCredential`). */
    ADD_CREDENTIAL,
}

/**
 * Result of a one-shot call. Flows carry failures in their state types instead; this type is for suspend calls,
 * where a typed failure is part of the contract and an exception would hide it.
 */
sealed interface Outcome<out T> {
    data class Success<out T>(val value: T) : Outcome<T>

    data class Failure(val failure: KubeFailure) : Outcome<Nothing>

    fun getOrNull(): T? = (this as? Success)?.value

    fun failureOrNull(): KubeFailure? = (this as? Failure)?.failure
}

inline fun <T, R> Outcome<T>.map(transform: (T) -> R): Outcome<R> = when (this) {
    is Outcome.Success -> Outcome.Success(transform(value))
    is Outcome.Failure -> this
}

inline fun <T, R> Outcome<T>.flatMap(transform: (T) -> Outcome<R>): Outcome<R> = when (this) {
    is Outcome.Success -> transform(value)
    is Outcome.Failure -> this
}

fun KubeFailure.asOutcome(): Outcome<Nothing> = Outcome.Failure(this)
