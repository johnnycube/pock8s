package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Outcome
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
    val schema: SchemaPort

    /**
     * Pod logs. The default fails every stream with a visible message until the gateway implements the port (backlog
     * M5-1, integration step); remove the default then, so no session can leave logs out.
     */
    val logs: LogPort get() = LogPort.Unavailable
}

/** A session as its owner sees it. Only `ClusterSessions` closes sessions. */
interface ManagedClusterSession : ClusterSession {
    /** Cancels the session's coroutine scope, closes the client and wipes credentials from memory. */
    fun close()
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
     * Returns the live session or opens one. Fails before any credential is used: `UnknownCluster`,
     * `CredentialUnsupported`, `VaultLocked`, `ConsentRequired`, or a probe failure while pinning the CA on first use.
     */
    suspend fun open(id: ClusterId): Outcome<ClusterSession>

    suspend fun dispose(id: ClusterId)

    /** On lock: closes everything, which also wipes credentials from memory. */
    suspend fun disposeAll()
}
