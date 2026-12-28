package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.AppSettings
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.ClusterSelection
import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.KubeconfigPreview
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ProbeResult
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.RowSize
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.VaultState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration

// App-scoped outbound ports. One instance each in AppGraph. Adapters implement them; tests use the hand-written
// fakes of `domain-testing`, never mocks. No port of v0.1 writes to a cluster.

/**
 * Stored cluster configurations. Database only: it never touches the vault, sessions or the network, so removal of
 * everything that belongs to a cluster is coordinated by the `RemoveCluster` use case, not hidden in here.
 */
interface ClusterRepository {
    /** Pinned first, then by name. Emits on every change. */
    fun observeAll(): Flow<List<ClusterConfig>>

    suspend fun find(id: ClusterId): ClusterConfig?

    /** Insert or update in place. Never delete-and-insert: that would cascade into the cluster's other rows. */
    suspend fun save(config: ClusterConfig)

    /** Removes the cluster row and its database rows (navigation state, caches). Not the vault entries. */
    suspend fun remove(id: ClusterId)

    /**
     * The identities the stored clusters name, read from the rows as they are and not from what [observeAll] makes of them:
     * a row this version reads as an unsupported login (a damaged one) still names its identity, and the sweep after the
     * unlock must keep that one.
     */
    suspend fun namedIdentities(): Set<IdentityId>

    /** The clusters whose rows name [identity], read from the column as [namedIdentities] reads it. */
    suspend fun clustersNaming(identity: IdentityId): Set<ClusterId>
}

/**
 * The last summary Home got from each cluster, as numbers and a time (see [LastKnownSummary] for what is left out and
 * why). Rows go with their cluster when it is removed.
 */
interface ClusterSummaryStore {
    fun observeAll(): Flow<Map<ClusterId, LastKnownSummary>>

    /** Replaces the cluster's row. A cluster that was removed in the meantime is ignored. */
    suspend fun save(cluster: ClusterId, summary: LastKnownSummary)
}

/** OIDC identity settings without tokens. */
interface IdentityRepository {
    fun observeAll(): Flow<List<OidcIdentity>>

    suspend fun find(id: IdentityId): OidcIdentity?

    suspend fun save(identity: OidcIdentity)

    suspend fun remove(id: IdentityId)
}

/**
 * Per-identity server allow-list (consent per new server). Kept apart from the identity row so the decision is explicit
 * in every code path that sends a token.
 */
interface IdentityConsentStore {
    suspend fun allowed(identity: IdentityId): Set<ServerBinding>

    /** Adds or replaces the binding for the same origin. */
    suspend fun allow(identity: IdentityId, binding: ServerBinding)

    /** Removes the binding for [origin], whatever CA it was pinned to. */
    suspend fun revoke(identity: IdentityId, origin: ServerOrigin)

    suspend fun removeAll(identity: IdentityId)
}

/**
 * Persisted navigation state: active cluster, last namespace and kind per cluster, recents, favourites and list
 * preferences. Kept out of the cluster row so saving a cluster never resets where the user was.
 */
interface NavigationStateStore {
    fun selection(): Flow<ClusterSelection>

    suspend fun saveSelection(selection: ClusterSelection)

    fun clusterState(cluster: ClusterId): Flow<ClusterNavState>

    suspend fun saveClusterState(cluster: ClusterId, state: ClusterNavState)

    /** Most recent first. Values are namespace names or `GroupKind.toString()` forms. */
    fun recents(cluster: ClusterId, type: HistoryType): Flow<List<String>>

    suspend fun touchRecent(cluster: ClusterId, type: HistoryType, value: String)

    fun favourites(cluster: ClusterId, type: HistoryType): Flow<List<String>>

    suspend fun setFavourite(cluster: ClusterId, type: HistoryType, value: String, favourite: Boolean)

    fun listPrefs(cluster: ClusterId, kind: GroupKind): Flow<ListPrefs>

    suspend fun saveListPrefs(cluster: ClusterId, kind: GroupKind, prefs: ListPrefs)
}

/**
 * The app's own settings on this device: theme, lock timeout and the size of rows and keys. Stored on the device, never
 * in the vault, because the first two are needed while the app is locked: the lock screen is drawn in the theme, and the
 * lock reads its timeout when the app goes to the background. [settings] holds the stored values from construction, so
 * none waits for storage.
 * Only `ChangeLockTimeout` may call [setLockTimeout]: a longer timeout needs re-authentication.
 *
 * A setter stores first and changes [settings] only once the value is stored, so the app never runs on a value that
 * the next process would not see. A value that cannot be stored fails with `Unexpected` and changes nothing.
 */
interface AppSettingsStore {
    val settings: StateFlow<AppSettings>

    suspend fun setTheme(theme: ThemeChoice): Outcome<Unit>

    suspend fun setLockTimeout(timeout: LockTimeout): Outcome<Unit>

    suspend fun setRowSize(size: RowSize): Outcome<Unit>
}

/**
 * The only place credentials are stored. Values are encrypted with a Keystore key that needs user authentication;
 * decrypted values stay in memory inside cluster sessions and are wiped on lock.
 */
interface CredentialVault {
    val state: StateFlow<VaultState>

    /**
     * Shows the biometric or device credential prompt. Fails with `AuthenticationCancelled`; with `VaultKeyInvalidated` or
     * `VaultDamaged` when what is stored is lost; with `KeystoreUnavailable`, `VaultFileUnavailable` or `Unexpected` when
     * it may work the next time. `SoftwareKeysOnly` is a device without secure hardware, where no try works. It deletes
     * nothing, whatever the failure.
     */
    suspend fun unlock(): Outcome<Unit>

    /** Wipes decrypted material from memory. Idempotent. */
    suspend fun lock()

    /** Fails with `VaultLocked` while locked. Replaces an existing entry. */
    suspend fun put(ref: VaultRef, secret: VaultSecret): Outcome<Unit>

    /**
     * Fails with `VaultLocked` while locked, `NotFound` for an unknown ref, `VaultDamaged` for a damaged file and
     * `VaultFileUnavailable` when the file gave no answer now.
     */
    suspend fun get(ref: VaultRef): Outcome<VaultSecret>

    /**
     * Whether [ref] has a credential that can be used, now or after an authentication: false for an entry that is not there
     * or cannot be read, and for a client certificate whose key is gone from the Keystore. Fails as [get] does, and with
     * `KeystoreUnavailable` when nothing certain is known of the key.
     */
    suspend fun holds(ref: VaultRef): Outcome<Boolean>

    /** Works while locked: deleting needs no key. Idempotent. */
    suspend fun delete(ref: VaultRef)

    /** The entries there are, by name; nothing is decrypted, so it works while locked. Empty when the file cannot be read. */
    suspend fun refs(): Set<VaultRef>

    /**
     * Starts over: locks, and deletes the vault key, the file and every client key the vault holds, without reading any
     * of them, so it works on a damaged file and a lost key. Stored credentials are gone; the next [unlock] makes an empty
     * vault. Only `ResetVault` calls it.
     */
    suspend fun reset()
}

/**
 * The encrypted local database as a whole: the clusters, their identities and consents, the user's descriptors, the action
 * and security logs and the document cache (spec, "Persistence"). The repositories read and write its rows; this opens it
 * and puts it aside. One instance, in AppGraph.
 */
interface LocalDatabase {
    val state: StateFlow<DatabaseState>

    /**
     * How many times [open] opened it in this process, counted before [state] says [DatabaseState.Open]. It tells a reset's
     * new database from the old one, also to a reader that missed the states between them.
     */
    val openings: StateFlow<Int>

    /**
     * True while a cluster list lost with its key was not told to the user yet; kept across processes until
     * [acknowledgeLoss]. Set before [state] says [DatabaseState.Open].
     */
    val listLost: StateFlow<Boolean>

    /**
     * Whether this process moved a database aside for a lost key and started an empty one. Then the vault's entries look left
     * behind, though they are only without the list that named them, and the sweep after an unlock must not run
     * (`SweepAfterUnlock`).
     */
    val replacedInThisProcess: Boolean

    /**
     * Opens it, unless it is open: unwraps or makes its key and reads its schema. A failure becomes [DatabaseState.Failed]
     * and is never thrown; it deletes nothing that could still be read. Not cancellable.
     */
    suspend fun open()

    /** The user was told of the lost list. */
    suspend fun acknowledgeLoss()

    /**
     * Closes it, moves its file aside, in place of an older one moved aside before, so at most one is kept, and forgets its
     * key; the next [open] makes a new key and an empty database. Throws when the file or the key stays. Only
     * `ResetLocalData` calls it.
     */
    suspend fun moveAside()

    /** The phone was locked, or its screen went off: a Keystore that withheld the key may give it now ([DatabaseState.Failed]). */
    fun deviceLocked()
}

/**
 * Parses a kubeconfig into a preview. Never reads file references, never opens a network connection, never keeps
 * the text after returning. YAML parsing lives in the adapter (`data-kube`), not in the domain.
 */
interface KubeconfigReader {
    /** Fails with `InvalidKubeconfig` when the text is not a kubeconfig at all. */
    suspend fun read(source: KubeconfigSource): Outcome<KubeconfigPreview>
}

/**
 * Connects without credentials to learn the server's CA for trust on first use. Verifies the chain against the
 * endpoint's trust roots first: a chain that does not verify fails with `TlsUntrusted` and is never pinned.
 */
interface ConnectionProbe {
    suspend fun probe(endpoint: Endpoint): Outcome<ProbeResult>
}

/**
 * Shows an authorization URL in the system browser (Custom Tabs on Android). A port because only the app can start an
 * activity, while the login flow lives in the gateway. The URL carries the login's state and PKCE challenge: open it,
 * never store it, log it or put it into saved state. Returns once the browser was launched, not when the login ends.
 */
fun interface LoginBrowser {
    /** Fails when no browser can show the page; the login is then abandoned. */
    suspend fun open(authorizationUrl: String): Outcome<Unit>

    /**
     * Suspends until the user is back in the app after [open], or returns at once if the user has not left it yet as
     * far as the platform says (Android reports leaving 0.7 s after the last activity stopped; the network is still
     * open then, so a fast redirect may be exchanged at once). The gateway calls it when the browser has handed the
     * login back and before it exchanges the code: Android blocks the network of an app behind the browser a few
     * seconds after it left (loopback stays open, so the redirect arrives), and the exchange could not reach the
     * provider. Returns at once where the app does not leave the foreground for the browser.
     */
    suspend fun awaitReturn() {}
}

/**
 * OIDC login with PKCE in the system browser. The adapter stores tokens in the vault itself.
 *
 * [login] suspends while the user is in the browser and until the user is back in the app, within the limit it is
 * given, so call it from a scope that survives a configuration change. The code is exchanged only once the user is
 * back in the app, or has not left it yet, and the vault is unlocked, because the tokens go straight into it.
 * Failures: `AuthenticationCancelled` when the user cancels at the provider, `LoginFailed` with the stage where the
 * login stopped, `VaultLocked` when the vault stayed locked, and `Unexpected` with a short reason for everything else.
 */
interface OidcLogin {
    fun session(identity: IdentityId): Flow<IdentitySession>

    /**
     * Logs [identity] in, with the browser sent back to the [redirect] of the cluster the login started from. [limit] is the
     * time from the start to the code exchange (`PendingLogins`); past it nothing is exchanged.
     */
    suspend fun login(identity: OidcIdentity, redirect: RedirectStyle, limit: Duration): Outcome<Unit>

    /** Revokes the refresh token where the provider supports RFC 7009, then deletes the tokens. */
    suspend fun logout(identity: IdentityId): Outcome<Unit>
}

/**
 * The OIDC refreshes of the process, as the app lock sees them. A provider that rotates refresh tokens
 * spends the old one when it answers a refresh, so a refresh that cannot store the new one into the vault loses the
 * login. The lock therefore stops new refreshes at once and lets those already sent store their tokens, for a bounded
 * time (`LockApp.REFRESH_WAIT`), before it locks the vault. Implemented by the gateway in `data-kube`.
 */
interface TokenRefreshes {
    /**
     * From now until [resume]: no refresh goes to a provider, no stored token is read, and an interactive login holds its
     * code. Refreshes already sent go on and store what they get. Returns at once.
     */
    fun stop()

    /**
     * Returns when every refresh sent before [stop] has stored its tokens or ended without any; at once when none is in
     * flight. Cancelling it abandons them: they may still finish, but no later call waits for them.
     */
    suspend fun awaitInFlight()

    /** Stops waiting for the refreshes in flight: a running [awaitInFlight] returns now, and no later call waits for them. */
    fun abandon()

    /** After the unlock: refreshes may start again. */
    fun resume()
}

/**
 * Local append-only log of security-relevant lifecycle events. Exportable by the user, never uploaded. Settings
 * changes go to the guard's `SecurityAuditLog`; re-authentication is the guard's `ReauthProofVerifier`.
 */
fun interface SecurityLog {
    suspend fun record(event: SecurityEvent)
}

/** Random identifiers for clusters and identities. A port so tests get stable ids. */
fun interface IdGenerator {
    fun newId(): String
}

/** Bytes from the platform's cryptographically secure generator, for keys that live in memory only. */
fun interface SecureRandomBytes {
    fun next(count: Int): ByteArray
}
