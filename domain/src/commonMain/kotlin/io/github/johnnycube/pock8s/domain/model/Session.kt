package io.github.johnnycube.pock8s.domain.model

import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * How many cluster sessions stay alive (decision 0001: LRU with idle timeout). Three covers switching back and forth
 * between a few clusters without reconnecting, and bounds memory and open watches on a phone. The most recently
 * used session is never idled out: it is the one on screen.
 */
data class SessionPolicy(val maxLive: Int = 3, val idleTimeout: Duration = 5.minutes) {
    companion object {
        val Default: SessionPolicy = SessionPolicy()
    }
}

/** Recency of live sessions, most recent first. Pure, so the eviction rules are tested without coroutines. */
data class SessionLru(val entries: List<Entry> = emptyList()) {
    data class Entry(val id: ClusterId, val lastUsed: ComparableTimeMark)

    val ids: List<ClusterId> get() = entries.map { it.id }

    fun touch(id: ClusterId, now: ComparableTimeMark): SessionLru = SessionLru(listOf(Entry(id, now)) + entries.filter { it.id != id })

    fun remove(id: ClusterId): SessionLru = SessionLru(entries.filter { it.id != id })

    /** Sessions to close: everything beyond [SessionPolicy.maxLive], and idle ones except the most recent. */
    fun evictions(policy: SessionPolicy, now: ComparableTimeMark): List<ClusterId> = entries.withIndex()
        .filter { (index, entry) -> index >= policy.maxLive || (index > 0 && now - entry.lastUsed >= policy.idleTimeout) }
        .map { it.value.id }
}

/**
 * Counters that move whenever the sessions of a cluster must be opened again: [all] on every lock and unlock, [clusters]
 * when one cluster is renewed (a login, a consent, a new or accepted CA pin, changed connection settings). Observers
 * open again whenever [of] their cluster changes, which is how screens recover from those without a retry.
 *
 * [resolutions] moves with [clusters] only for a renewal that resolved a failure of the cluster: a login, a consent, a
 * new or accepted CA pin. Neither a lock, an unlock nor changed connection settings move it.
 */
data class SessionRevisions(
    val all: Long = 0,
    val clusters: Map<ClusterId, Long> = emptyMap(),
    val resolutions: Map<ClusterId, Long> = emptyMap(),
) {
    /** Both counters only grow, so their sum changes whenever either of them moves. */
    fun of(id: ClusterId): Long = all + (clusters[id] ?: 0)

    /** How often a login, a consent or a pin resolved a failure of [id]; only grows. */
    fun resolutionsOf(id: ClusterId): Long = resolutions[id] ?: 0

    fun renewed(ids: Collection<ClusterId>, resolved: Boolean = false): SessionRevisions = copy(
        clusters = clusters + ids.associateWith { (clusters[it] ?: 0) + 1 },
        resolutions = if (resolved) resolutions + ids.associateWith { (resolutions[it] ?: 0) + 1 } else resolutions,
    )

    fun renewedAll(): SessionRevisions = copy(all = all + 1)
}

sealed interface VaultState {
    data object Locked : VaultState

    data object Unlocked : VaultState
}

/** Session of one OIDC identity, as the login adapter tracks it. */
sealed interface IdentitySession {
    data object LoggedOut : IdentitySession

    /**
     * [account] is the `email` claim of the ID token, else its `sub`, for the consent and login screens. Display only:
     * nothing is authorised by it.
     */
    data class Active(val expiresAt: Instant?, val account: String? = null) : IdentitySession

    /** Refresh failed for good. One prompt, no retry loop. */
    data object LoginRequired : IdentitySession
}

/** What an unauthenticated probe learned. Nothing secret was sent to get it. */
data class ProbeResult(
    /** CA SPKI fingerprint for trust on first use. Null for plain http. */
    val caFingerprint: CaFingerprint?,
    /** `gitVersion` from `/version` when the server allows anonymous access to it. */
    val serverVersion: String? = null,
)

/**
 * Lifecycle events of the security log, the app lock's timeout, which belongs to no cluster, and a cluster's login
 * redirect, which needs no re-authentication. Changes of the guarded cluster settings (environment, policy, server,
 * CA, pin) are not here: they go through `AuthorizeSecuritySettings`, which writes them to `SecurityAuditLog` with
 * before and after. One adapter stores both ports in the same append-only table.
 */
enum class SecurityEventKind {
    CLUSTER_IMPORTED,
    CLUSTER_REMOVED,
    INSECURE_TLS_ACCEPTED,
    CA_PINNED,
    SERVER_CONSENT_GRANTED,
    IDENTITY_REMOVED,

    /**
     * Clusters whose logins had the same settings now use one login, after an update from 0.4.0 or older (`JoinSameLogins`).
     * All of them were logged out. The detail names the issuer, the clusters that moved and those whose login they use now.
     */
    LOGINS_JOINED,

    /**
     * A cluster got a credential again after the vault had lost it (`RestoreCredential`). The detail names its kind and
     * the context it came from, or that it was entered by hand.
     */
    CREDENTIAL_ADDED,

    /** The app lock's background timeout changed; the detail holds before and after. */
    LOCK_TIMEOUT_CHANGED,

    /** Where a cluster's OIDC login returns changed (loopback or app link); the detail holds before and after. */
    LOGIN_REDIRECT_CHANGED,

    /**
     * A Secret's values were shown after a fresh verification (M4-12): one line per reveal, written before its
     * first value is shown. The detail names the Secret (`<namespace>/<name>`): no key, which can say what a value is,
     * no value and no hash of one.
     */
    SECRET_VALUES_SHOWN,

    /**
     * A descriptor file was imported and stored as not trusted (M6-4): it changes nothing until [DESCRIPTOR_TRUSTED]. The
     * detail holds the file's SHA-256 and its descriptors' names and kinds, never its text.
     */
    DESCRIPTOR_IMPORTED,

    /** The user confirmed an imported descriptor file in its trust prompt; from now on it applies. Same detail. */
    DESCRIPTOR_TRUSTED,

    /** An imported descriptor file was removed, trusted or not, also when a newer import replaced it. Same detail. */
    DESCRIPTOR_REMOVED,
}

/** One line of the local append-only security log. [detail] never contains secrets. */
data class SecurityEvent(
    val at: Instant,
    val kind: SecurityEventKind,
    val cluster: ClusterId? = null,
    val detail: String = "",
)
