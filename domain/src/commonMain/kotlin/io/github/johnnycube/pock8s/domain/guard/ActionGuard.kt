package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** SHA-256 of some bytes. A port, because the domain has no crypto of its own and the platforms have good ones. */
fun interface Sha256 {
    fun digest(input: ByteArray): ByteArray
}

/** What the UI must do before it may ask for a permit. */
sealed interface Friction {
    /** Reads only. */
    data object None : Friction

    /** Run at once and offer undo where an inverse action exists. */
    data object UndoSnackbar : Friction

    /** A sheet that names cluster, namespace, object and consequence, with outcome labels. */
    data class ConfirmSheet(val holdToConfirm: Boolean) : Friction

    /** The diff against the live object is the confirmation. */
    data object DiffConfirm : Friction

    /** The user types [text]: the object name, or the object count for a bulk action. */
    data class TypedConfirmation(val expected: Expected, val text: String, val showOwnedObjectCounts: Boolean) : Friction {
        enum class Expected { OBJECT_NAME, OBJECT_COUNT }
    }
}

sealed interface GuardDecision {
    /** [cancelDelay] is how long a cancellable snackbar waits before the request may go out. */
    data class Proceed(val tier: RiskTier, val friction: Friction, val cancelDelay: Duration = Duration.ZERO) : GuardDecision

    /** The cluster is read-only right now. Re-authentication opens a write window, then decide again. */
    data object RequiresWriteWindow : GuardDecision

    /** The request cannot be confirmed as it stands, for example a write that names no object. */
    data class Refused(val reason: String) : GuardDecision
}

/** What the user did in answer to a [Friction]. Must match the friction the guard asks for, nothing weaker. */
sealed interface Confirmation {
    /** No sheet was shown, for [Friction.UndoSnackbar]. */
    data object Implicit : Confirmation

    data class Sheet(val held: Boolean) : Confirmation

    /** The user accepted the diff of exactly the body in the request. */
    data object DiffAccepted : Confirmation

    data class Typed(val text: String) : Confirmation
}

/**
 * The right to send one write, once, soon.
 *
 * Only [ActionGuard.confirm] creates permits, and only after the confirmation matched the friction. The
 * constructor is internal, so no feature or adapter can make one. A permit is bound to the cluster, the
 * verb, the kind, the namespace, the names, the subresource and the hash of the body; the write adapter
 * redeems it with [ActionGuard.redeem] right before it sends the request. A permit has no `equals`
 * beyond identity, so a copy is not a permit.
 */
class GuardPermit internal constructor(
    val cluster: ClusterId,
    val verb: ActionVerb,
    val target: GroupKind,
    val namespace: String?,
    val names: List<String>,
    val subresource: String?,
    internal val patchType: PatchType?,
    internal val bodyDigest: String?,
    val tier: RiskTier,
    internal val friction: Friction,
    internal val sendableFrom: ComparableTimeMark,
    internal val expiresAt: ComparableTimeMark,
    internal val lockEpoch: Long,
    internal val windowSession: Long?,
) {
    override fun toString(): String = "GuardPermit($verb $target ${namespace ?: "-"}/${names.joinToString()} on ${cluster.value}, $tier)"
}

sealed interface ConfirmOutcome {
    data class Permitted(val permit: GuardPermit) : ConfirmOutcome

    data object RequiresWriteWindow : ConfirmOutcome

    data class Rejected(val reason: String) : ConfirmOutcome
}

sealed interface Redemption {
    data object Granted : Redemption

    data class Refused(val reason: Reason) : Redemption

    enum class Reason {
        /** Never issued, already redeemed or cancelled. Redeeming burns a permit even when it fails. */
        UNKNOWN_OR_USED,

        /** The cancel delay of a delete is still running. */
        NOT_YET_SENDABLE,
        EXPIRED,

        /** The app locked or went to the background after the confirmation. */
        CANCELLED,

        /** The request is not the one that was confirmed. */
        MISMATCH,

        /** The write window closed, or is a different window than the one the permit was confirmed in. */
        WINDOW_CLOSED,

        /** The object or the cluster changed so that the confirmation no longer matches the risk. */
        RISK_CHANGED,
    }
}

/**
 * Decides whether an action may run on a cluster, with how much friction, and issues the permits that
 * writes need. No code path sends a write without a permit, so no code path can bypass the guard.
 *
 * Durations run on [timeSource], a monotonic clock. Outstanding permits are guarded by a [Mutex].
 */
class ActionGuard(
    private val writeWindow: WriteWindow,
    private val sha256: Sha256,
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    private val permitLifetime: Duration = DEFAULT_PERMIT_LIFETIME,
) {
    private val mutex = Mutex()
    private val outstanding = mutableSetOf<GuardPermit>()

    fun decide(request: ActionRequest, cluster: ClusterProfile): GuardDecision {
        val tier = RiskClassifier.classify(request, cluster.isProduction)
        if (tier == RiskTier.T0_READ) return GuardDecision.Proceed(tier, Friction.None)
        // Without names there is nothing to type for a wide action, and nothing to bind a permit to.
        if (request.names.isEmpty() && (request.verb != ActionVerb.CREATE || tier == RiskTier.T3_DESTRUCTIVE_WIDE)) {
            return GuardDecision.Refused("A write must name the objects it touches")
        }
        if (cluster.writePolicy == WritePolicy.WRITE_WINDOW && !writeWindow.isOpen(cluster.id)) {
            return GuardDecision.RequiresWriteWindow
        }

        val production = cluster.isProduction
        val friction = when (tier) {
            RiskTier.T0_READ -> Friction.None
            RiskTier.T1_REVERSIBLE -> if (production) Friction.ConfirmSheet(holdToConfirm = true) else Friction.UndoSnackbar
            RiskTier.T2_DESTRUCTIVE_SMALL -> when (request.verb) {
                ActionVerb.APPLY, ActionVerb.CREATE -> Friction.DiffConfirm
                else -> Friction.ConfirmSheet(holdToConfirm = production)
            }
            RiskTier.T3_DESTRUCTIVE_WIDE ->
                if (request.names.size == 1) {
                    Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, request.names.single(), production)
                } else {
                    Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_COUNT, request.names.size.toString(), production)
                }
        }
        val delay = if (request.verb == ActionVerb.DELETE) DELETE_CANCEL_DELAY else Duration.ZERO
        return GuardDecision.Proceed(tier, friction, delay)
    }

    /**
     * Issues a permit when [confirmation] answers the friction the guard asks for now. The guard decides again
     * here instead of trusting a decision the caller kept, so a stale or edited decision cannot weaken it.
     */
    suspend fun confirm(request: ActionRequest, cluster: ClusterProfile, confirmation: Confirmation): ConfirmOutcome {
        val decision = when (val decided = decide(request, cluster)) {
            GuardDecision.RequiresWriteWindow -> return ConfirmOutcome.RequiresWriteWindow
            is GuardDecision.Refused -> return ConfirmOutcome.Rejected(decided.reason)
            is GuardDecision.Proceed -> decided
        }
        if (decision.tier == RiskTier.T0_READ) return ConfirmOutcome.Rejected("Reads need no permit")
        if (!confirmation.answers(decision.friction)) {
            return ConfirmOutcome.Rejected("The confirmation does not match ${decision.friction}")
        }
        val now = timeSource.markNow()
        val permit = GuardPermit(
            cluster = cluster.id,
            verb = request.verb,
            target = request.target,
            namespace = request.namespace,
            names = request.names,
            subresource = request.subresource,
            patchType = request.patchType,
            bodyDigest = digest(request.body),
            tier = decision.tier,
            friction = decision.friction,
            sendableFrom = now + decision.cancelDelay,
            expiresAt = now + decision.cancelDelay + permitLifetime,
            lockEpoch = writeWindow.lockEpoch,
            windowSession = writeWindow.current(cluster.id)?.session,
        )
        mutex.withLock {
            outstanding.removeAll { it.expiresAt.hasPassedNow() }
            outstanding += permit
        }
        return ConfirmOutcome.Permitted(permit)
    }

    /** The user cancelled in the snackbar, or the screen went away. */
    suspend fun cancel(permit: GuardPermit) {
        mutex.withLock { outstanding.remove(permit) }
    }

    /**
     * Called by the write adapter right before it sends [request]. Consumes the permit whatever the outcome,
     * then checks again everything the confirmation relied on: binding, time, lock, window and risk.
     */
    suspend fun redeem(permit: GuardPermit, request: ActionRequest, cluster: ClusterProfile): Redemption {
        val known = mutex.withLock { outstanding.remove(permit) }
        if (!known) return refused(Redemption.Reason.UNKNOWN_OR_USED)
        if (permit.lockEpoch != writeWindow.lockEpoch) return refused(Redemption.Reason.CANCELLED)
        if (permit.expiresAt.hasPassedNow()) return refused(Redemption.Reason.EXPIRED)
        if (permit.sendableFrom.hasNotPassedNow()) return refused(Redemption.Reason.NOT_YET_SENDABLE)
        if (!permit.binds(request, cluster)) return refused(Redemption.Reason.MISMATCH)

        val decision = when (val decided = decide(request, cluster)) {
            GuardDecision.RequiresWriteWindow -> return refused(Redemption.Reason.WINDOW_CLOSED)
            is GuardDecision.Refused -> return refused(Redemption.Reason.RISK_CHANGED)
            is GuardDecision.Proceed -> decided
        }
        if (cluster.writePolicy == WritePolicy.WRITE_WINDOW && writeWindow.current(cluster.id)?.session != permit.windowSession) {
            return refused(Redemption.Reason.WINDOW_CLOSED)
        }
        if (decision.tier != permit.tier || decision.friction != permit.friction) return refused(Redemption.Reason.RISK_CHANGED)
        return Redemption.Granted
    }

    private fun refused(reason: Redemption.Reason) = Redemption.Refused(reason)

    private fun GuardPermit.binds(request: ActionRequest, cluster: ClusterProfile): Boolean =
        this.cluster == cluster.id &&
            verb == request.verb &&
            target == request.target &&
            namespace == request.namespace &&
            names == request.names &&
            subresource == request.subresource &&
            patchType == request.patchType &&
            bodyDigest == digest(request.body)

    private fun Confirmation.answers(friction: Friction): Boolean = when (friction) {
        Friction.None, Friction.UndoSnackbar -> this == Confirmation.Implicit
        is Friction.ConfirmSheet -> this is Confirmation.Sheet && (held || !friction.holdToConfirm)
        Friction.DiffConfirm -> this == Confirmation.DiffAccepted
        is Friction.TypedConfirmation -> this is Confirmation.Typed && text.trim() == friction.text
    }

    private fun digest(body: String?): String? = body?.let { text ->
        sha256.digest(text.encodeToByteArray()).joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    companion object {
        /** Every delete waits this long in a cancellable snackbar. */
        val DELETE_CANCEL_DELAY: Duration = 5.seconds

        /** Long enough to send right after the confirmation, too short to keep a permit around for later. */
        val DEFAULT_PERMIT_LIFETIME: Duration = 15.seconds
    }
}
