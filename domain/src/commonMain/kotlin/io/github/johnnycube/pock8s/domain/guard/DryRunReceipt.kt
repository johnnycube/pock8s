package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration

/**
 * Proof that the server accepted a dry run of exactly one request a moment ago: the diff the user accepts is the diff
 * of the bytes the permit binds, and that a dry run and a diff precede every edit holds in the guard, not only on the
 * screen.
 *
 * [ActionGuard] alone makes receipts, after an accepted dry run of an [ActionVerb.UPDATE], [ActionVerb.APPLY] or
 * [ActionVerb.CREATE] of one object on a ticket it minted. A receipt carries the guard that issued it, and the guard accepts only its own, by identity
 * ([issuedBy]), as the write channel accepts only its tickets. It binds the cluster and the server the guard read, the
 * verb, the object, [force], the floor and the SHA-256 of the body, the lock epoch and the time of issue on the guard's
 * clock, which counts deep sleep. The private constructor and the factory internal to `domain` are defence in depth:
 * no other code makes one, also not through a type alias (`CapabilityFenceTest`).
 *
 * A receipt is no permit: it sends nothing. It goes to the confirmation sheet, which hands it back inside the user's
 * [Confirmation], and the guard checks it there.
 */
class DryRunReceipt private constructor(
    val cluster: ClusterId,
    val verb: ActionVerb,
    val target: GroupKind,
    val namespace: String?,
    val name: String,
    val force: Boolean,
    internal val minimumTier: RiskTier,
    /** The SHA-256 of the body the dry run sent, in hex. Internal: of a Secret's body it would be a guessing oracle. */
    internal val bodyDigest: String,
    private val server: ConfirmedServer,
    private val lockEpoch: Long,
    private val issuedAt: ComparableTimeMark,
    private val authority: ActionGuard,
) {
    /** Whether [guard] issued this receipt, by identity. */
    fun issuedBy(guard: ActionGuard): Boolean = authority === guard

    /** Whether this receipt is for [request] on [cluster] at [server], with [digest] as the SHA-256 of its body. */
    internal fun binds(request: ActionRequest, cluster: ClusterId, server: ConfirmedServer, digest: String?): Boolean =
        this.cluster == cluster &&
            this.server == server &&
            verb == request.verb &&
            target == request.target &&
            namespace == request.namespace &&
            listOf(name) == request.names &&
            force == request.force &&
            minimumTier == request.minimumTier &&
            request.subresource == null &&
            request.patchType == null &&
            request.change == null &&
            bodyDigest == digest

    /** Whether the app has not locked or gone to the background since the dry run, and it is at most [maxAge] old. */
    internal fun holds(lockEpoch: Long, maxAge: Duration): Boolean =
        this.lockEpoch == lockEpoch && issuedAt.elapsedNow() <= maxAge

    override fun toString(): String = "DryRunReceipt($verb $target ${namespace ?: "-"}/$name on ${cluster.value})"

    internal companion object {
        /**
         * A receipt issued by the receiver, the guard that mints it: the issuer is no parameter a caller could fill in.
         * Only [ActionGuard] calls this (`WriteGateArchitectureTest`).
         */
        fun ActionGuard.issueReceipt(
            cluster: ClusterId,
            request: ActionRequest,
            bodyDigest: String,
            server: ConfirmedServer,
            lockEpoch: Long,
            issuedAt: ComparableTimeMark,
        ): DryRunReceipt = DryRunReceipt(
            cluster, request.verb, request.target, request.namespace, request.names.single(), request.force, request.minimumTier,
            bodyDigest, server, lockEpoch, issuedAt, authority = this,
        )
    }
}
