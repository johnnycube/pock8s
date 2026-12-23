package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SessionRevisions
import io.github.johnnycube.pock8s.domain.rbac.AccessCache
import io.github.johnnycube.pock8s.domain.rbac.AccessReviewPort
import kotlinx.coroutines.flow.StateFlow

/**
 * One live connection context to a cluster: the cluster-scoped ports of its `ClusterGraph`. Use cases stay
 * app-scoped and reach a cluster through a session, so ViewModels can follow the active cluster with `flatMapLatest`
 * (decision 0001) and nothing app-scoped holds a cluster's client.
 */
interface ClusterSession {
    val clusterId: ClusterId
    val discovery: DiscoveryPort
    val resources: ResourcePort
    val events: EventPort
    val access: AccessReviewPort

    /**
     * The permission answers of this session, cached over [access]. It lives and dies with the session, so an answer
     * never outlives the credential it was given to. Use cases ask this, not [access], so one rules review per
     * namespace serves the kind picker, the action checks and My Access.
     */
    val accessCache: AccessCache
    val schema: SchemaPort
    val logs: LogPort
    val summary: SummaryPort

    /** Object names for the search across clusters (M7-2). A session without it has none to give. */
    val names: NameIndexPort get() = NameIndexPort.Unavailable

    /**
     * The read side of the YAML edit: opens an object for editing, checks an edited text and renders a merged one. Sends
     * no write. Until the gateway implements it (M4-1 step A2) a session answers that editing is not available.
     */
    val edits: EditPort get() = EditPort.Unavailable

    /**
     * The read side of applying a manifest (M4-8): reads a manifest's text into documents, prepares one for its dry run and
     * leaves a conflict's fields to their owners. Sends no write. Until the gateway implements it (step A2) a session
     * answers that applying a manifest is not available.
     */
    val manifests: ManifestPort get() = ManifestPort.Unavailable

    /**
     * The one unmasked read (M4-12): a Secret's value, on a live grant of the app's reveal authority. Features reach it
     * through `RevealSecretValue` only. A session without it answers that showing values is not available.
     */
    val secretValues: SecretValuePort get() = SecretValuePort.Unavailable

    /**
     * Helm's storage Secrets (M7-5): the revisions by their labels, and one release's Secret by one GET for the decoder.
     * A session without it answers that reading Helm releases is not available.
     */
    val helm: HelmStoragePort get() = HelmStoragePort.Unavailable

    /**
     * metrics-server's API (M7-3): node and pod usage, read while a screen that shows it is on display. A session without it
     * answers that reading metrics is not available.
     */
    val metrics: MetricsPort get() = MetricsPort.Unavailable

    /**
     * Prometheus through the API server's proxy of a Service (M7-4), read only while a chart is on display and only when
     * the cluster's opt-in is on. A session without it answers that reading Prometheus is not available.
     */
    val prometheus: PrometheusPort get() = PrometheusPort.Unavailable

    /** Changes objects. Takes only tickets of the guard; features reach it through `WriteGate`. */
    val writes: WritePort

    /** Opens shells in containers. Takes only tickets of the guard; features reach it through `OpenExecSession`. */
    val exec: ExecPort

    /** Forwards local ports to pods. Takes only tickets of the guard; features reach it through `StartPortForward`. */
    val portForward: PortForwardPort
}

/** A session as its owner sees it. Only `ClusterSessions` closes sessions. */
interface ManagedClusterSession : ClusterSession {
    /** Cancels the session's coroutine scope, closes the client and wipes credentials from memory. */
    fun close()
}

/**
 * The network connections of the whole app, pooled across sessions: an idle connection stays open after its session
 * closed, so the next session of the cluster can reuse it. A lock must not leave one behind (security review, App lock
 * 4): a connection that presented a client certificate is authenticated as long as it is open. [closeAll] retires every
 * pooled connection, to clusters and to identity providers: each closes as soon as its last call ends, and the TLS state
 * behind it is dropped; the next request opens a new one. It returns without waiting for the sockets. Implemented by the
 * gateway in `data-kube`.
 */
fun interface ConnectionPool {
    suspend fun closeAll()
}

/**
 * Creates the `ClusterGraph` of one cluster. Implemented by the app shell with Metro's graph extension factory.
 * The domain has already checked config, vault, consent and pin when this is called.
 */
fun interface ClusterSessionFactory {
    suspend fun create(config: ClusterConfig): ManagedClusterSession
}

/**
 * Up to [io.github.johnnycube.pock8s.domain.model.SessionPolicy.maxLive] live sessions, least recently used evicted,
 * idle ones closed after the idle timeout (decision 0001). The domain implementation is `DefaultClusterSessions`.
 */
interface ClusterSessions {
    /** Live sessions, most recently used first. */
    val live: StateFlow<List<ClusterSession>>

    /** The most recently opened session: in v0.1 that is the active cluster's. */
    val current: StateFlow<ClusterSession?>

    /**
     * Moves for a cluster whenever its session has to be opened again: [renew], [disposeAll] and [resume]. Observers of
     * a cluster (`flowIn`) open again on every move, so a screen recovers from a lock, a login, a consent or a new CA
     * pin by itself.
     */
    val revisions: StateFlow<SessionRevisions>

    /**
     * Returns the live session or opens one. Fails before any credential is used: `UnknownCluster`,
     * `CredentialUnsupported`, `VaultLocked` (also between [disposeAll] and [resume]), `ConsentRequired`,
     * `LocalNetworkDenied`, or `TlsUntrusted(notPinnedYet = true)` for a cluster with verified TLS and no CA pin yet. It
     * never pins a CA (owner decision, 22 December 2026): only the trust screen does, and a cluster screen that meets
     * this failure opens it ("First connection").
     */
    suspend fun open(id: ClusterId): Outcome<ClusterSession>

    /**
     * Reads the cluster once without making it a live session, for Home (spec, "Home across clusters"). [block] runs
     * against the cluster's live session when there is one, and otherwise against a session of its own that passed the
     * same gate as [open] and is closed when [block] returns.
     *
     * A glance takes none of the live slots and does not count as use: it evicts nothing, it does not reorder [live] and
     * it does not keep an idle session alive. It never waits for another cluster, whatever that cluster's server does.
     * A lock, a renewal and a removal close its session like any other, and between a lock and the next unlock it
     * fails with `VaultLocked` before anything is read. Fails like [open]; what [block] throws passes through.
     *
     * Like [open], a glance never pins a CA: a cluster with verified TLS and no CA pin yet fails with
     * `TlsUntrusted(notPinnedYet = true)` before anything connects.
     */
    suspend fun <T> glance(id: ClusterId, block: suspend (ClusterSession) -> T): Outcome<T>

    /** Closes the session of [id] without telling observers to open again: eviction and removal. */
    suspend fun dispose(id: ClusterId)

    /**
     * Closes the sessions of [ids] and moves their revisions: what the gate decided or the credentials the session
     * holds changed (a login, a consent, a new or accepted CA pin, changed connection settings), so observers open a
     * new session through the gate. [resolved] when the renewal resolved a failure of those clusters (a login, a
     * consent, a new or accepted CA pin), not for changed connection settings: it moves [SessionRevisions.resolutions].
     */
    suspend fun renew(ids: Collection<ClusterId>, resolved: Boolean = false)

    /**
     * On lock: closes everything, which also wipes credentials from memory, and refuses [open] with `VaultLocked` until
     * [resume], so nothing reopens a session between closing them and locking the vault.
     */
    suspend fun disposeAll()

    /** After unlock: sessions open again, and every observer opens its own. */
    suspend fun resume()
}
