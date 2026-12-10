package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import kotlin.time.Instant

/** What a port that changes a cluster answers to one ticket. */
sealed interface WriteResult {
    /**
     * The server accepted the request. [pending] when it is still being carried out, for example a delete that waits
     * for finalizers: the object is marked for deletion, not gone.
     */
    data class Accepted(val pending: Boolean = false) : WriteResult

    /**
     * Not applied: the request did not go out, or the server refused it. [detail] names the failure for the action log
     * when [failure] cannot, as a fixed word: an exec into a container that does not run is `CONTAINER_NOT_RUNNING`.
     */
    data class Failed(val failure: KubeFailure, val detail: String? = null) : WriteResult

    /**
     * The request went out, or may have, and no answer came back: the server may have applied it or not. Neither a
     * success nor a failure, and no plain retry, because a second delete or create can do the thing twice. The user
     * checks the object first.
     */
    data class Unknown(val reason: UnknownReason) : WriteResult

    /**
     * The port did not take the ticket: it was used before, had lapsed already when the port took it, another guard
     * issued it, or it is for another cluster; or the request kube-kmp was about to send was not the one the channel
     * rendered from it (a mismatch, a fault of the channel or the library). Nothing was sent.
     */
    data object TicketRefused : WriteResult

    /**
     * The port took the ticket, and it lapsed before the request went out: the app locked or went to the background,
     * the write window closed, or the confirmation ran out while the port read what it needs or the client waited (a
     * `Retry-After`, a credential refresh). The channel or kube-kmp's last check asked it right before the request and
     * stopped it. Nothing was sent; confirming again starts over.
     */
    data object Lapsed : WriteResult

    /**
     * The write would have gone to another server than the one the user confirmed (M4-5 step A2): the client the gateway
     * gave the write channel is not one of the confirmed server, address, TLS server name and trust. Nothing was sent;
     * confirming again reads the cluster as it is stored now.
     */
    data object ServerChanged : WriteResult

    /** The port cannot send this verb, for example exec on the write port: it is a session and has its own. Nothing was sent. */
    data class Unsupported(val verb: ActionVerb) : WriteResult
}

/** Why a write's outcome is [WriteResult.Unknown]. The action log keeps the name as the reason. */
enum class UnknownReason {
    /** The gate's own bound on a send ran out; the port never answered. */
    NO_ANSWER,

    /** The response stalled after the request was sent. */
    READ_TIMEOUT,

    /** The whole request took longer than the client allows; it may have been sent. */
    REQUEST_TIMEOUT,

    /** The API server answered that it did not finish in time; it may still finish. */
    SERVER_TIMEOUT,

    /**
     * The API server or a proxy in front of it answered with a server error (500, 502, 503 and the like) after it may
     * have stored the change, for example etcd's "request timed out" or "leader changed".
     */
    SERVER_ERROR,

    /** An answer came back but could not be read. Only a success carries a body to read, so it was likely applied. */
    UNREADABLE_ANSWER,

    /** The connection broke while the answer was read. */
    CONNECTION_LOST,

    /** The session closed while the request was out, on lock, removal or eviction. */
    SESSION_CLOSED,

    /** The port failed in a way it does not name; whether the request went out is not known. */
    SENDER_ERROR,
}

/** How one confirmed action ended, as the action log records it. */
enum class ActionOutcome {
    /**
     * The guard granted the request and it is being sent. A second line with the same attempt follows with the outcome;
     * a STARTED line without one means the app stopped while the request was out: it may have reached the cluster.
     */
    STARTED,

    /** The server accepted the write, or the dry run. */
    SUCCEEDED,

    /** The server accepted it and is still carrying it out, for example a delete that waits for finalizers. */
    PENDING,

    /** Not applied: the server refused it, or it never went out (no connection, the session could not open). */
    FAILED,

    /**
     * Sent, or maybe sent, and no answer came back: the cluster may have applied it or not. Check the object before
     * trying again.
     */
    UNKNOWN,

    /** The user cancelled in the snackbar, or the screen went away, before the request went out. Nothing was sent. */
    CANCELLED,

    /** The guard refused at send time: the write window closed, the app locked, the object's risk changed. Nothing was sent. */
    REFUSED,
}

/**
 * One line of the local action log (spec, "Production guard rails"): time, cluster, identity, verb, object and result.
 *
 * The cluster's code, name and environment are copied at the time of the action, so the line still says where it went
 * after the cluster was renamed or removed. No request body is ever kept: an apply of a Secret carries its values.
 */
data class ActionLogEntry(
    val at: Instant,
    /** One id per confirmed action: the STARTED line and the outcome line of a sent write share it. */
    val attempt: String,
    val cluster: ClusterId,
    val clusterCode: String,
    val clusterName: String,
    val environment: Environment,
    /** Who the server says the user is, or the kind of credential when the server cannot say. Text from the cluster. */
    val identity: String?,
    val verb: ActionVerb,
    val target: GroupKind,
    val namespace: String?,
    val names: List<String>,
    val subresource: String?,
    val tier: RiskTier,
    val dryRun: Boolean,
    val outcome: ActionOutcome,
    /** Why it failed or was refused: a fixed word and an HTTP status, never a body, a header or a token. */
    val detail: String? = null,
)

/**
 * One revision of a Deployment's rollout history: a ReplicaSet the Deployment controls, with the revision number its
 * controller wrote on it (`deployment.kubernetes.io/revision`), as `kubectl rollout history` lists them. Text from the
 * cluster.
 */
data class RolloutRevision(
    val revision: Long,
    val replicaSet: String,
    val createdAt: Instant?,
    /** The images of the pod template's containers, in order. */
    val images: List<String>,
    /** `kubernetes.io/change-cause`, when someone set it. */
    val changeCause: String?,
    /** The revision the Deployment runs now; undo to it changes nothing and is not offered. */
    val current: Boolean,
)
