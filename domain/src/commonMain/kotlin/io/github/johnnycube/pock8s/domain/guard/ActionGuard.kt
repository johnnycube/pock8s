package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.guard.Friction.TypedConfirmation.Expected
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.ExecRequests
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

    /** The user types [text]: the object name, the object count for a bulk action, or the container of a shell. */
    data class TypedConfirmation(val expected: Expected, val text: String, val showOwnedObjectCounts: Boolean) : Friction {
        enum class Expected {
            OBJECT_NAME,
            OBJECT_COUNT,

            /**
             * A shell on production or behind a window: the container's name (`api`), not the generated pod name
             * (`api-7d9c8f6b5-x2kqz`), which nobody types right on a phone. The
             * confirmation still names the pod, and the permit binds both.
             */
            CONTAINER_NAME,
        }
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
 * verb, the kind, the namespace, the names, the subresource, the hash of the body and the standard change; `WriteGate` redeems it
 * with [ActionGuard.redeem] right before it hands the port a [WriteTicket] for the request. A permit has no
 * `equals` beyond identity, so a copy is not a permit.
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
    internal val change: StandardChange?,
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
    /** Send [ticket] now: the port takes it and nothing else. */
    class Granted internal constructor(val ticket: WriteTicket) : Redemption {
        override fun toString(): String = "Granted($ticket)"
    }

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
        // A cluster behind a write window gets production friction too: every import starts behind one, whatever its
        // environment, until the user says otherwise (decision 0001, review M6).
        val production = cluster.isProduction || cluster.writePolicy == WritePolicy.WRITE_WINDOW
        val tier = RiskClassifier.classify(request, production, cluster.execIsAWrite)
        if (tier == RiskTier.T0_READ) return GuardDecision.Proceed(tier, Friction.None)
        // Without names there is nothing to type for a wide action, and nothing to bind a permit to.
        if (request.names.isEmpty() && (request.verb != ActionVerb.CREATE || tier == RiskTier.T3_DESTRUCTIVE_WIDE)) {
            return GuardDecision.Refused("A write must name the objects it touches")
        }
        // No object has a blank name or spaces around it. Typed for a wide delete, a blank name would be an empty field,
        // and one with spaces could never be typed: the typed text is trimmed.
        if (request.names.any { it.isBlank() || it.trim() != it }) return GuardDecision.Refused("A write must name the objects it touches")
        malformed(request)?.let { return GuardDecision.Refused(it) }
        if (cluster.writePolicy == WritePolicy.WRITE_WINDOW && !writeWindow.isOpen(cluster.id)) {
            return GuardDecision.RequiresWriteWindow
        }

        val friction = when (tier) {
            RiskTier.T0_READ -> Friction.None
            RiskTier.T1_REVERSIBLE -> if (production) Friction.ConfirmSheet(holdToConfirm = true) else Friction.UndoSnackbar
            RiskTier.T2_DESTRUCTIVE_SMALL -> when (request.verb) {
                ActionVerb.APPLY, ActionVerb.CREATE -> Friction.DiffConfirm
                else -> Friction.ConfirmSheet(holdToConfirm = production)
            }
            RiskTier.T3_DESTRUCTIVE_WIDE -> when {
                // [malformed] refused an exec without a valid container above, so the text is never blank.
                request.verb == ActionVerb.EXEC ->
                    Friction.TypedConfirmation(Expected.CONTAINER_NAME, execContainer(request).orEmpty(), production)
                request.names.size == 1 -> Friction.TypedConfirmation(Expected.OBJECT_NAME, request.names.single(), production)
                else -> Friction.TypedConfirmation(Expected.OBJECT_COUNT, request.names.size.toString(), production)
            }
        }
        val delay = if (request.verb == ActionVerb.DELETE) DELETE_CANCEL_DELAY else Duration.ZERO
        return GuardDecision.Proceed(tier, friction, delay)
    }

    /**
     * Issues a permit when [confirmation] answers the friction the guard asks for now. The guard decides again
     * here instead of trusting a decision the caller kept, so a stale or edited decision cannot weaken it.
     *
     * Internal: only the write use cases of the domain (`WriteGate`, `PreviewWrite`) confirm, and they load [cluster]
     * from the repository themselves, so a caller cannot pass a profile that is more open than the stored one.
     */
    internal suspend fun confirm(request: ActionRequest, cluster: ClusterProfile, confirmation: Confirmation): ConfirmOutcome {
        val decision = when (val decided = decide(request, cluster)) {
            GuardDecision.RequiresWriteWindow -> return ConfirmOutcome.RequiresWriteWindow
            is GuardDecision.Refused -> return ConfirmOutcome.Rejected(decided.reason)
            is GuardDecision.Proceed -> decided
        }
        // Exec and port-forward on a cluster where they do not count as writes are T0 and still need a permit: the port
        // that opens them takes a ticket like every other port that can change something.
        if (decision.tier == RiskTier.T0_READ && request.verb.isRead) return ConfirmOutcome.Rejected("Reads need no permit")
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
            change = request.change,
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
    internal suspend fun cancel(permit: GuardPermit) {
        mutex.withLock { outstanding.remove(permit) }
    }

    /**
     * Called by the write adapter right before it sends [request]. Consumes the permit whatever the outcome,
     * then checks again everything the confirmation relied on: binding, time, lock, window and risk.
     */
    internal suspend fun redeem(permit: GuardPermit, request: ActionRequest, cluster: ClusterProfile): Redemption {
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
        // Exec on a cluster where it counts as no write (T0) needs no window; everything else behind one does.
        val session = if (cluster.writePolicy == WritePolicy.WRITE_WINDOW && decision.tier != RiskTier.T0_READ) {
            val open = writeWindow.current(cluster.id)?.session
            if (open == null || open != permit.windowSession) return refused(Redemption.Reason.WINDOW_CLOSED)
            open
        } else {
            null
        }
        if (decision.tier != permit.tier || decision.friction != permit.friction) return refused(Redemption.Reason.RISK_CHANGED)
        // The ticket checks the lock and the window again when the port claims it: the send is later than this line.
        val ticket = WriteTicket(
            cluster.id, request, dryRun = false, expiresAt = timeSource.markNow() + TICKET_LIFETIME,
            window = writeWindow, lockEpoch = permit.lockEpoch, windowSession = session,
        )
        return Redemption.Granted(ticket)
    }

    /**
     * A ticket for a server-side dry run of [request], which validates and admits it but persists nothing: the preview
     * before a wide delete, the check before an apply. No confirmation, because nothing changes; but the cluster must be
     * writable right now, so a production cluster without an open window gets no dry run either. Null when the guard
     * would not let the request proceed, and for exec, port-forward and drain, which open sessions or evict pods and have
     * no server-side dry run: a ticket for them would be a real one.
     */
    internal fun dryRunTicket(request: ActionRequest, cluster: ClusterProfile): WriteTicket? {
        if (request.verb in NO_DRY_RUN) return null
        val decision = decide(request, cluster) as? GuardDecision.Proceed ?: return null
        if (decision.tier == RiskTier.T0_READ && request.verb.isRead) return null
        val gated = cluster.writePolicy == WritePolicy.WRITE_WINDOW && decision.tier != RiskTier.T0_READ
        val session = if (gated) writeWindow.current(cluster.id)?.session ?: return null else null
        return WriteTicket(
            cluster.id, request, dryRun = true, expiresAt = timeSource.markNow() + TICKET_LIFETIME,
            window = writeWindow, lockEpoch = writeWindow.lockEpoch, windowSession = session,
        )
    }

    /** How long the cancel delay of [permit] still runs. The gate waits this long before it redeems. */
    internal fun untilSendable(permit: GuardPermit): Duration = (-permit.sendableFrom.elapsedNow()).coerceAtLeast(Duration.ZERO)

    private fun refused(reason: Redemption.Reason) = Redemption.Refused(reason)

    /** A request whose parts contradict each other, so its tier would not say what it does. */
    private fun malformed(request: ActionRequest): String? = StandardActions.violation(request) ?: when {
        // The container is what a shell's typed confirmation asks for, so it must be one the server could name: never
        // blank, never with spaces, an RFC 1123 label like every container name.
        request.verb == ActionVerb.EXEC && execContainer(request) == null -> "An exec must name its container"
        request.subresource != null && (request.verb == ActionVerb.DELETE || request.verb == ActionVerb.CREATE) ->
            "A ${request.verb.name.lowercase()} names no subresource"
        request.subresource == SCALE_SUBRESOURCE && request.verb != ActionVerb.SCALE -> "Only a scale writes the scale subresource"
        request.verb == ActionVerb.SCALE && !scaleBodyMatches(request) -> "The scale must set exactly the replica count it names"
        else -> null
    }

    /**
     * The tier of a scale depends on [ActionRequest.replicas]; the server gets the body. They must agree: a merge patch
     * with one `replicas` field, set to that count. Without a body there is nothing to send, and the port says so.
     */
    private fun scaleBodyMatches(request: ActionRequest): Boolean {
        val body = request.body ?: return true
        if (request.patchType == PatchType.JSON) return false
        val counts = REPLICAS_FIELD.findAll(body).toList()
        return counts.size == 1 && counts.single().groupValues[1].toIntOrNull() == request.replicas
    }

    /** The container of an exec request as the gateway will read it, or null when there is none it would accept. */
    private fun execContainer(request: ActionRequest): String? =
        ExecRequests.target(request)?.takeIf { it.hasValidContainer }?.container

    private fun GuardPermit.binds(request: ActionRequest, cluster: ClusterProfile): Boolean =
        this.cluster == cluster.id &&
            verb == request.verb &&
            target == request.target &&
            namespace == request.namespace &&
            names == request.names &&
            subresource == request.subresource &&
            patchType == request.patchType &&
            bodyDigest == digest(request.body) &&
            change == request.change

    private fun Confirmation.answers(friction: Friction): Boolean = when (friction) {
        Friction.None, Friction.UndoSnackbar -> this == Confirmation.Implicit
        is Friction.ConfirmSheet -> this is Confirmation.Sheet && (held || !friction.holdToConfirm)
        Friction.DiffConfirm -> this == Confirmation.DiffAccepted
        is Friction.TypedConfirmation -> this is Confirmation.Typed && friction.text.isNotBlank() && text.trim() == friction.text
    }

    private fun digest(body: String?): String? = body?.let { text ->
        sha256.digest(text.encodeToByteArray()).joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    companion object {
        /** Every delete waits this long in a cancellable snackbar. */
        val DELETE_CANCEL_DELAY: Duration = 5.seconds

        /** Long enough to send right after the confirmation, too short to keep a permit around for later. */
        val DEFAULT_PERMIT_LIFETIME: Duration = 15.seconds

        /** A ticket goes to the port at once; this only bounds a ticket someone held on to. */
        val TICKET_LIFETIME: Duration = 15.seconds

        private val NO_DRY_RUN = setOf(ActionVerb.EXEC, ActionVerb.PORT_FORWARD, ActionVerb.DRAIN)
        private const val SCALE_SUBRESOURCE = "scale"

        /** A `"replicas"` key with a number. Any key of that name counts, so a second one in a nested object refuses. */
        private val REPLICAS_FIELD = Regex(""""replicas"\s*:\s*(-?\d+)""")
    }
}
