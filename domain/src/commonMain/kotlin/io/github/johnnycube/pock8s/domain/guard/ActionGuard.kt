package io.github.johnnycube.pock8s.domain.guard

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.guard.Friction.TypedConfirmation.Expected
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.PortForwardLimits
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.time.LONGEST_ASKED
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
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

    /**
     * A sheet that names cluster, namespace, object and consequence, with outcome labels. [typed] is the text the sheet
     * asks for in place of the hold, where the cluster's settings say so ([ActionGuard.typedInstead]); the guard's own
     * decisions never carry one, and take either answer to a hold.
     */
    data class ConfirmSheet(val holdToConfirm: Boolean, val typed: TypedConfirmation? = null) : Friction

    /**
     * The diff against the live object is the confirmation, held for a second on production or behind a write window as
     * a T2 sheet is. For an edit or an apply the diff is that of an accepted dry run ([DryRunReceipt]). [typed] is as in
     * [ConfirmSheet].
     */
    data class DiffConfirm(val holdToConfirm: Boolean, val typed: TypedConfirmation? = null) : Friction

    /**
     * The user types [text]: the object name, the object count for a bulk action, the container of a shell, or the pod's
     * port of a port-forward. [showOwnedObjectCounts] marks a delete, which takes owned objects along; no screen counts
     * them yet, the confirmation says it in words.
     */
    data class TypedConfirmation(val expected: Expected, val text: String, val showOwnedObjectCounts: Boolean) : Friction {
        enum class Expected {
            OBJECT_NAME,
            OBJECT_COUNT,

            /**
             * A shell on production or behind a window: the container's name (`api`), not the generated pod name
             * (`api-7d9c8f6b5-x2kqz`), which nobody types right on a phone. The confirmation still names the pod, and
             * the permit binds both.
             */
            CONTAINER_NAME,

            /**
             * A port-forward on production or behind a window: the pod's port (`8080`), short and what the forward is
             * about, where the pod's generated name would be long to type on a phone.
             */
            PORT,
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

/**
 * Marks the constructors of every [Confirmation]: only the design system's confirmation sheet makes one, from the
 * button the user held, the name the user typed or the diff the user accepted. A feature passes a confirmation on and
 * never makes one; one that built a held confirmation itself would skip the hold.
 *
 * The marker is internal: no source outside `domain` can name it, so `@OptIn` of it does not compile there, and the
 * build raises a suppressed visibility error to an error. Only a compiler flag opts in: `ui-kit`'s build file, for its
 * main code, and the root build file, for every test compilation. `checkCompileClasspaths` refuses the flag in any other
 * main compilation, `WriteGateArchitectureTest` keeps it to those two build-file lines and refuses a suppression of the
 * opt-in error, which the compiler would accept, and the `checkConfirmationFence` canary compiles the forgeries in a
 * feature module and their twins in `ui-kit`.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "Makes a confirmation. Only ui-kit's confirmation sheet does: a feature passes on the one the sheet made.",
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CONSTRUCTOR)
internal annotation class ConfirmationMaker

/**
 * What the user did in answer to a [Friction]. Must match the friction the guard asks for, nothing weaker.
 *
 * Every kind is a final class whose constructor needs [ConfirmationMaker], and none is a data class or an object: a data
 * class's `copy` would make a held sheet from one that was not, without the constructor, and an object is made by naming
 * it. The interface is sealed, so no other module adds a kind. Two confirmations of the same kind and contents are equal.
 */
sealed interface Confirmation {
    /** No sheet was shown, for [Friction.UndoSnackbar]. */
    class Implicit @ConfirmationMaker constructor() : Confirmation {
        override fun equals(other: Any?): Boolean = other is Implicit

        override fun hashCode(): Int = IMPLICIT_HASH

        override fun toString(): String = "Implicit"
    }

    class Sheet @ConfirmationMaker constructor(val held: Boolean) : Confirmation {
        override fun equals(other: Any?): Boolean = other is Sheet && other.held == held

        override fun hashCode(): Int = held.hashCode()

        override fun toString(): String = "Sheet(held=$held)"
    }

    /**
     * The user accepted the diff of exactly the body in the request, by holding the button when [held]. An edit or an
     * apply needs the [receipt] of the dry run whose diff was shown; the guard checks it is its own and binds the request.
     */
    class DiffAccepted @ConfirmationMaker constructor(
        override val receipt: DryRunReceipt? = null,
        val held: Boolean = false,
    ) : Confirmation {
        override fun equals(other: Any?): Boolean = other is DiffAccepted && other.receipt === receipt && other.held == held

        override fun hashCode(): Int = DIFF_ACCEPTED_HASH + 31 * held.hashCode() + 961 * (receipt?.hashCode() ?: 0)

        override fun toString(): String = "DiffAccepted(held=$held${if (receipt == null) "" else ", $receipt"})"
    }

    /** The text the user typed; at T3 an edit or an apply also carries the [receipt] of the dry run the user saw. */
    class Typed @ConfirmationMaker constructor(val text: String, override val receipt: DryRunReceipt? = null) : Confirmation {
        override fun equals(other: Any?): Boolean = other is Typed && other.text == text && other.receipt === receipt

        override fun hashCode(): Int = text.hashCode() + 31 * (receipt?.hashCode() ?: 0)

        override fun toString(): String = "Typed(text=$text${if (receipt == null) "" else ", $receipt"})"
    }

    /** The dry run this confirmation answers for; only an edit or an apply needs one. */
    val receipt: DryRunReceipt? get() = null

    private companion object {
        const val IMPLICIT_HASH = 1
        const val DIFF_ACCEPTED_HASH = 2
    }
}

/**
 * The right to send one write, once, soon.
 *
 * Only [ActionGuard.confirm] creates permits, and only after the confirmation matched the friction. The
 * constructor is private and the factory internal, so no feature or adapter can make one, also not through a type
 * alias. A permit is bound to the cluster, the
 * verb, the kind, the namespace, the names, the subresource, the hash of the body, the standard change and `force`; `WriteGate` redeems it
 * with [ActionGuard.redeem] right before it hands the port a [WriteTicket] for the request. A permit has no
 * `equals` beyond identity, so a copy is not a permit.
 */
class GuardPermit private constructor(
    val cluster: ClusterId,
    val verb: ActionVerb,
    val target: GroupKind,
    val namespace: String?,
    val names: List<String>,
    val subresource: String?,
    internal val patchType: PatchType?,
    internal val bodyDigest: String?,
    internal val change: StandardChange?,
    internal val force: Boolean,
    internal val expectedUid: String?,
    val tier: RiskTier,
    internal val friction: Friction,
    internal val sendableFrom: ComparableTimeMark,
    internal val expiresAt: ComparableTimeMark,
    internal val lockEpoch: Long,
    internal val windowSession: Long?,
    /** The confirmed cluster's server, as the guard read it at the confirmation; redeeming compares it with the stored one. */
    internal val server: ConfirmedServer,
    /** When the user confirmed: a port-forward's maximum duration counts from here. */
    internal val confirmedAt: ComparableTimeMark,
) {
    override fun toString(): String = "GuardPermit($verb $target ${namespace ?: "-"}/${names.joinToString()} on ${cluster.value}, $tier)"

    internal companion object {
        fun issue(
            cluster: ClusterId,
            verb: ActionVerb,
            target: GroupKind,
            namespace: String?,
            names: List<String>,
            subresource: String?,
            patchType: PatchType?,
            bodyDigest: String?,
            change: StandardChange?,
            force: Boolean,
            expectedUid: String?,
            tier: RiskTier,
            friction: Friction,
            sendableFrom: ComparableTimeMark,
            expiresAt: ComparableTimeMark,
            lockEpoch: Long,
            windowSession: Long?,
            server: ConfirmedServer,
            confirmedAt: ComparableTimeMark,
        ): GuardPermit = GuardPermit(
            cluster, verb, target, namespace, names, subresource, patchType, bodyDigest, change, force, expectedUid, tier, friction,
            sendableFrom, expiresAt, lockEpoch, windowSession, server, confirmedAt,
        )
    }
}

/**
 * When a preview whose send has no receipt was made (a descriptor's patch, scale or delete): the guard's lock epoch and
 * the time on its clock. The send is refused once the app locked or went to the background since, or the mark is older
 * than a receipt may be ([ActionGuard.previewHolds]). Only the guard makes one.
 */
class PreviewMark internal constructor(
    internal val lockEpoch: Long,
    internal val at: ComparableTimeMark,
    internal val authority: ActionGuard,
) {
    override fun toString(): String = "PreviewMark"
}

sealed interface ConfirmOutcome {
    data class Permitted(val permit: GuardPermit) : ConfirmOutcome

    data object RequiresWriteWindow : ConfirmOutcome

    data class Rejected(val reason: String) : ConfirmOutcome
}

sealed interface Redemption {
    /** Send [ticket] now: the port takes it and nothing else. */
    class Granted private constructor(val ticket: WriteTicket) : Redemption {
        override fun toString(): String = "Granted($ticket)"

        internal companion object {
            fun issue(ticket: WriteTicket): Granted = Granted(ticket)
        }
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
 *
 * The app's one write authority: its graph builds one guard on its one [WriteWindow] and its one [ClusterRepository],
 * and gives the same instance to the ports that change a cluster. Every ticket names the guard that minted it, and those
 * ports refuse a ticket of any other ([WriteTicket.claim]); that identity is the guarantee. The guard reads every input
 * of a ticket itself: [confirm], [redeem] and [dryRunTicket] take a cluster's id and load its profile from [clusters],
 * so a caller with a repository of its own (a second gate, a breach) cannot lower the friction or skip the window.
 * Only [decide], a preview that mints nothing, takes the profile from the caller.
 *
 * A write gets the strictest friction of every registration of its server: the guard decides on the cluster's own
 * profile made as strict as the strictest profile among the registrations whose server is the same parsed address
 * ([strictestProfile]): production if one of them is, behind a write window if one of them is, a shell counting as a
 * write if it does on one of them. So a registration marked lab next to a production one of the same API server is no
 * weaker way to write: only the server is bound by the write channel, not the credentials. The window asked for is the
 * one of the registration the user writes through.
 *
 * The private constructor is defence in depth: a type alias
 * cannot reach it, Metro's generated factory can, behind an error-level deprecation no module may suppress
 * (`WriteGateArchitectureTest`). Tests get their guards from `domain-testing`'s `TestWriteAuthority` ([forTests]).
 */
@SingleIn(AppScope::class)
@Inject
class ActionGuard private constructor(
    internal val writeWindow: WriteWindow,
    internal val clusters: ClusterRepository,
    private val sha256: Sha256,
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    private val permitLifetime: Duration = DEFAULT_PERMIT_LIFETIME,
) {
    private val mutex = Mutex()
    private val outstanding = mutableSetOf<GuardPermit>()

    fun decide(request: ActionRequest, cluster: ClusterProfile): GuardDecision {
        // A cluster behind a write window gets production friction too: every import starts behind one, whatever its
        // environment, until the user says otherwise (decision 0001).
        val production = cluster.isProduction || cluster.writePolicy == WritePolicy.WRITE_WINDOW
        val tier = RiskClassifier.classify(request, production, cluster.execIsAWrite)
        if (tier == RiskTier.T0_READ) return GuardDecision.Proceed(tier, Friction.None)
        // A create is confirmed on its dry run's receipt, which binds the name: one without a name (`generateName`)
        // could be planned but never confirmed, so it is refused here, with its reason.
        if (request.names.isEmpty() && request.verb == ActionVerb.CREATE) return GuardDecision.Refused(CREATE_NEEDS_A_NAME)
        // Without names there is nothing to type for a wide action, and nothing to bind a permit to.
        if (request.names.isEmpty()) return GuardDecision.Refused("A write must name the objects it touches")
        // No object has a blank name or spaces around it. Typed for a wide delete, a blank name would be an empty field,
        // and one with spaces could never be typed: the typed text is trimmed.
        if (request.names.any { it.isBlank() || it.trim() != it }) return GuardDecision.Refused("A write must name the objects it touches")
        malformed(request)?.let { return GuardDecision.Refused(it) }
        if (behindWindow(request, cluster) && !writeWindow.isOpen(cluster.id)) return GuardDecision.RequiresWriteWindow

        val friction = when (tier) {
            RiskTier.T0_READ -> Friction.None
            RiskTier.T1_REVERSIBLE -> if (production) Friction.ConfirmSheet(holdToConfirm = true) else Friction.UndoSnackbar
            RiskTier.T2_DESTRUCTIVE_SMALL -> when (request.verb) {
                ActionVerb.APPLY, ActionVerb.CREATE, ActionVerb.UPDATE -> Friction.DiffConfirm(holdToConfirm = production)
                else -> Friction.ConfirmSheet(holdToConfirm = production)
            }
            RiskTier.T3_DESTRUCTIVE_WIDE -> typedFor(request, production)
        }
        val delay = if (request.verb == ActionVerb.DELETE) DELETE_CANCEL_DELAY else Duration.ZERO
        return GuardDecision.Proceed(tier, friction, delay)
    }

    /** The text that stands for [request], read from the request alone: what T3 asks for, and what may be typed for a hold. */
    private fun typedFor(request: ActionRequest, production: Boolean): Friction.TypedConfirmation = when {
        // [malformed] refused an exec without a valid container, so the text is never blank.
        request.verb == ActionVerb.EXEC ->
            Friction.TypedConfirmation(Expected.CONTAINER_NAME, execContainer(request).orEmpty(), production)
        // The pod's port. A request whose body names no port falls back to the pod's name.
        request.verb == ActionVerb.PORT_FORWARD && forwardedPort(request) != null ->
            Friction.TypedConfirmation(Expected.PORT, forwardedPort(request).toString(), production)
        request.names.size == 1 -> Friction.TypedConfirmation(Expected.OBJECT_NAME, request.names.single(), production)
        else -> Friction.TypedConfirmation(Expected.OBJECT_COUNT, request.names.size.toString(), production)
    }

    /**
     * [friction] with the text the sheet asks for in place of its hold; one without a hold is returned as it is. It only
     * picks which of the two answers the sheet asks for, both of which [confirm] takes: the guard does not know the
     * cluster's setting, so nothing that goes wrong with it can weaken a confirmation (decision 0006).
     */
    internal fun typedInstead(request: ActionRequest, friction: Friction): Friction = when {
        friction is Friction.ConfirmSheet && friction.holdToConfirm -> friction.copy(typed = typedFor(request, production = true))
        friction is Friction.DiffConfirm && friction.holdToConfirm -> friction.copy(typed = typedFor(request, production = true))
        else -> friction
    }

    /**
     * [decide] for [clusterId] as the guard decides when it confirms: on the strictest profile of the registrations of
     * its server. Null when the guard's repository does not know the cluster. Plans and previews ask this, so the
     * friction they show is the one [confirm] asks for.
     */
    suspend fun decide(request: ActionRequest, clusterId: ClusterId): GuardDecision? =
        clusters.find(clusterId)?.let { decide(request, strictestProfile(it)) }

    /**
     * Issues a permit when [confirmation] answers the friction the guard asks for now. The guard decides again
     * here instead of trusting a decision the caller kept, so a stale or edited decision cannot weaken it.
     *
     * Internal: only the write use cases of the domain (`WriteGate`, `PreviewWrite`) confirm. The guard loads the
     * profile of [clusterId] from its own repository, so no caller can pass one more open than the stored one.
     *
     * [cancelFor] asks for a longer wait before the send, for a person who set longer times to act on the phone. It never
     * makes the guard's own wait shorter, gives none to a write that does not wait, and ends at [LONGEST_CANCEL_DELAY].
     */
    internal suspend fun confirm(
        request: ActionRequest,
        clusterId: ClusterId,
        confirmation: Confirmation,
        cancelFor: Duration = Duration.ZERO,
    ): ConfirmOutcome {
        val config = clusters.find(clusterId) ?: return ConfirmOutcome.Rejected("Unknown cluster")
        val cluster = strictestProfile(config)
        val decision = when (val decided = decide(request, cluster)) {
            GuardDecision.RequiresWriteWindow -> return ConfirmOutcome.RequiresWriteWindow
            is GuardDecision.Refused -> return ConfirmOutcome.Rejected(decided.reason)
            is GuardDecision.Proceed -> decided
        }
        // Exec and port-forward on a cluster where they do not count as writes are T0 and still need a permit: the port
        // that opens them takes a ticket like every other port that can change something.
        if (decision.tier == RiskTier.T0_READ && request.verb.isRead) return ConfirmOutcome.Rejected("Reads need no permit")
        if (!confirmation.answers(decision.friction, request)) {
            return ConfirmOutcome.Rejected("The confirmation does not match ${decision.friction}")
        }
        // An edit, an apply or a create is confirmed on the diff of an accepted dry run of exactly these bytes, on this
        // cluster and server, at most ten minutes ago, with no lock or trip to the background since.
        if (request.verb in RECEIPT_VERBS) {
            val receipt = confirmation.receipt
            val holds = receipt != null &&
                receipt.issuedBy(this) &&
                receipt.binds(request, cluster.id, ConfirmedServer.of(config.endpoint), digest(request.body)) &&
                receipt.holds(writeWindow.lockEpoch, RECEIPT_LIFETIME)
            if (!holds) return ConfirmOutcome.Rejected(DRY_RUN_AGAIN)
        }
        val now = timeSource.markNow()
        val cancelDelay = decision.cancelDelay.let { own ->
            if (own == Duration.ZERO) own else cancelFor.coerceIn(own, maxOf(own, LONGEST_CANCEL_DELAY))
        }
        val permit = GuardPermit.issue(
            cluster = cluster.id,
            verb = request.verb,
            target = request.target,
            namespace = request.namespace,
            names = request.names,
            subresource = request.subresource,
            patchType = request.patchType,
            bodyDigest = digest(request.body),
            change = request.change,
            force = request.force,
            expectedUid = request.expectedUid,
            tier = decision.tier,
            friction = decision.friction,
            sendableFrom = now + cancelDelay,
            expiresAt = now + cancelDelay + permitLifetime,
            lockEpoch = writeWindow.lockEpoch,
            windowSession = writeWindow.current(cluster.id)?.session,
            server = ConfirmedServer.of(config.endpoint),
            confirmedAt = now,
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
     * then checks again everything the confirmation relied on: binding, time, lock, window and risk, on the profile
     * of [clusterId] as the guard's repository holds it now.
     */
    internal suspend fun redeem(permit: GuardPermit, request: ActionRequest, clusterId: ClusterId): Redemption {
        val known = mutex.withLock { outstanding.remove(permit) }
        if (!known) return refused(Redemption.Reason.UNKNOWN_OR_USED)
        val config = clusters.find(clusterId) ?: return refused(Redemption.Reason.RISK_CHANGED)
        val cluster = strictestProfile(config)
        if (permit.lockEpoch != writeWindow.lockEpoch) return refused(Redemption.Reason.CANCELLED)
        if (permit.expiresAt.hasPassedNow()) return refused(Redemption.Reason.EXPIRED)
        if (permit.sendableFrom.hasNotPassedNow()) return refused(Redemption.Reason.NOT_YET_SENDABLE)
        if (!permit.binds(request, cluster)) return refused(Redemption.Reason.MISMATCH)
        // The server or its TLS server name was edited since the confirmation: what the user confirmed is another cluster.
        if (ConfirmedServer.of(config.endpoint) != permit.server) return refused(Redemption.Reason.RISK_CHANGED)

        val decision = when (val decided = decide(request, cluster)) {
            GuardDecision.RequiresWriteWindow -> return refused(Redemption.Reason.WINDOW_CLOSED)
            is GuardDecision.Refused -> return refused(Redemption.Reason.RISK_CHANGED)
            is GuardDecision.Proceed -> decided
        }
        // Exec on a cluster where it counts as no write (T0) needs no window; everything else behind one does.
        val session = if (behindWindow(request, cluster) && decision.tier != RiskTier.T0_READ) {
            val open = writeWindow.current(cluster.id)?.session
            if (open == null || open != permit.windowSession) return refused(Redemption.Reason.WINDOW_CLOSED)
            open
        } else {
            null
        }
        if (decision.tier != permit.tier || decision.friction != permit.friction) return refused(Redemption.Reason.RISK_CHANGED)
        // The ticket checks the lock and the window again when the port claims it: the send is later than this line.
        val ticket = mint(cluster.id, request, dryRun = false, permit.lockEpoch, session, permit.server, permit.confirmedAt)
        return Redemption.Granted.issue(ticket)
    }

    /**
     * A ticket for a server-side dry run of [request], which validates and admits it but persists nothing: the preview
     * before a wide delete, the check before an apply. No confirmation, because nothing changes; but the cluster must be
     * writable right now, so a production cluster without an open window gets no dry run either. Null when the guard
     * would not let the request proceed, and for exec, port-forward and drain, which open sessions or evict pods and have
     * no server-side dry run: a ticket for them would be a real one. The profile comes from the guard's repository.
     */
    internal suspend fun dryRunTicket(request: ActionRequest, clusterId: ClusterId): WriteTicket? {
        if (request.verb in NO_DRY_RUN) return null
        val config = clusters.find(clusterId) ?: return null
        val cluster = strictestProfile(config)
        val decision = decide(request, cluster) as? GuardDecision.Proceed ?: return null
        if (decision.tier == RiskTier.T0_READ && request.verb.isRead) return null
        val gated = behindWindow(request, cluster) && decision.tier != RiskTier.T0_READ
        val session = if (gated) writeWindow.current(cluster.id)?.session ?: return null else null
        return mint(
            cluster.id,
            request,
            dryRun = true,
            writeWindow.lockEpoch,
            session,
            ConfirmedServer.of(config.endpoint),
            timeSource.markNow(),
        )
    }

    /**
     * A receipt for the accepted dry run of [ticket] ([DryRunReceipt]): only for a dry-run ticket this guard minted for an
     * [ActionVerb.UPDATE], [ActionVerb.APPLY] or [ActionVerb.CREATE] of one object, whose request the port took, while the lock epoch it was minted in still
     * holds. Null otherwise. Internal: only `PreviewWrite` asks, after the server accepted the dry run.
     */
    internal fun dryRunReceipt(ticket: WriteTicket): DryRunReceipt? {
        if (!ticket.issuedBy(this) || !ticket.dryRun) return null
        val request = ticket.handedOutRequest ?: return null
        if (request.verb !in RECEIPT_VERBS || request.names.size != 1) return null
        if (ticket.confirmedEpoch != writeWindow.lockEpoch) return null
        val digest = digest(request.body) ?: return null
        return with(DryRunReceipt) {
            issueReceipt(ticket.cluster, request, digest, ticket.server, ticket.confirmedEpoch, timeSource.markNow())
        }
    }

    /**
     * The SHA-256 of an edit's or an apply's body in hex, as the permit and the receipt bind it: what the action log
     * keeps of it. Null for every other verb.
     */
    internal fun bodyDigest(request: ActionRequest): String? = if (request.verb in WHOLE_OBJECT_VERBS) digest(request.body) else null

    /** When a preview without a receipt was made: this guard's lock epoch and clock now. */
    internal fun previewMark(): PreviewMark = PreviewMark(writeWindow.lockEpoch, timeSource.markNow(), authority = this)

    /**
     * Whether a preview marked by [mark] still confirms its send, as a receipt would: made by this guard, no lock or trip
     * to the background since, at most [RECEIPT_LIFETIME] ago.
     */
    internal fun previewHolds(mark: PreviewMark): Boolean =
        mark.authority === this && mark.lockEpoch == writeWindow.lockEpoch && mark.at.elapsedNow() <= RECEIPT_LIFETIME

    /** Whether this guard reads its profiles from [repository]; for the app's graph test. */
    fun readsProfilesFrom(repository: ClusterRepository): Boolean = clusters === repository

    /** Whether this guard checks [window], the one its tickets are bound to; for the app's graph test. */
    fun checksWindow(window: WriteWindow): Boolean = writeWindow === window

    /**
     * [config]'s own profile, as strict as the strictest of every registration in the guard's repository whose server
     * is the same parsed address: the highest environment, a write window if one of them has it, a shell or a
     * port-forward counting as a write if it does on one of them. Its id, name and code stay [config]'s, so the window
     * is the one of the registration the user writes through. A server that does not parse is the same as no other.
     */
    internal suspend fun strictestProfile(config: ClusterConfig): ClusterProfile {
        val server = ConfirmedServer.of(config.endpoint)
        return clusters.observeAll().first()
            .filter { it.id != config.id && ConfirmedServer.of(it.endpoint).sameServer(server) }
            .fold(config.profile) { strictest, other -> strictest.asStrictAs(other.profile) }
    }

    private fun ClusterProfile.asStrictAs(other: ClusterProfile): ClusterProfile = copy(
        environment = maxOf(environment, other.environment, compareBy { it.strictness }),
        writePolicy = maxOf(writePolicy, other.writePolicy, compareBy { it.strictness }),
        execCountsAsWrite = execCountsAsWrite || other.execIsAWrite,
    )

    /**
     * Whether [request] needs an open write window on [cluster]: every write behind [WritePolicy.WRITE_WINDOW], and a
     * shell or a port-forward on production whatever the write setting says. `OPEN` relaxes the other writes of a
     * production cluster, not these two: each opens a way into the cluster that lasts, where the other writes are one
     * change the user confirmed.
     */
    private fun behindWindow(request: ActionRequest, cluster: ClusterProfile): Boolean =
        cluster.writePolicy == WritePolicy.WRITE_WINDOW || (cluster.isProduction && request.verb in ALWAYS_WINDOWED_ON_PRODUCTION)

    /**
     * Every ticket this guard makes: issued by this guard, on its window, for [TICKET_LIFETIME], to the [server] it read
     * from its own repository; a port-forward of it ends at the latest [PortForwardLimits.maxDuration] after [confirmedAt].
     */
    private fun mint(
        cluster: ClusterId,
        request: ActionRequest,
        dryRun: Boolean,
        lockEpoch: Long,
        windowSession: Long?,
        server: ConfirmedServer,
        confirmedAt: ComparableTimeMark,
    ): WriteTicket = with(WriteTicket) {
        issueTicket(
            cluster,
            request,
            dryRun,
            timeSource.markNow() + TICKET_LIFETIME,
            lockEpoch,
            windowSession,
            server,
            confirmedAt + PortForwardLimits.maxDuration,
        )
    }

    /** How long the cancel delay of [permit] still runs. The gate waits this long before it redeems. */
    internal fun untilSendable(permit: GuardPermit): Duration = (-permit.sendableFrom.elapsedNow()).coerceAtLeast(Duration.ZERO)

    private fun refused(reason: Redemption.Reason) = Redemption.Refused(reason)

    /** The pod's port a port-forward request names in its body, or null when the body is not one `PortForwardRequests` wrote. */
    private fun forwardedPort(request: ActionRequest): Int? = PortForwardRequests.target(request)?.podPort

    /** A request whose parts contradict each other, so its tier would not say what it does. */
    private fun malformed(request: ActionRequest): String? = StandardActions.violation(request) ?: editViolation(request) ?: when {
        // The container is what a shell's typed confirmation asks for, so it must be one the server could name: never
        // blank, never with spaces, an RFC 1123 label like every container name.
        request.verb == ActionVerb.EXEC && execContainer(request) == null -> "An exec must name its container"
        grantsRights(request) -> GRANTS_RIGHTS
        controlsTheCluster(request) -> CONTROLS_THE_CLUSTER
        writesASecret(request) -> WRITES_A_SECRET
        request.expectedUid != null && (request.change != null || request.verb !in UID_BOUND_CALLS) ->
            "Only a declared patch, scale or delete of one object is bound to its uid"
        request.subresource != null && (request.verb == ActionVerb.DELETE || request.verb == ActionVerb.CREATE) ->
            "A ${request.verb.name.lowercase()} names no subresource"
        request.subresource == SCALE_SUBRESOURCE && request.verb != ActionVerb.SCALE -> "Only a scale writes the scale subresource"
        request.verb == ActionVerb.SCALE && !scaleBodyMatches(request) -> "The scale must set exactly the replica count it names"
        else -> null
    }

    /**
     * A declared call (a descriptor's patch, scale, create or delete: no standard change) of a kind that grants rights or
     * hands out credentials ([RiskClassifier.grantKinds]). No pack writes one, and a hostile or broken descriptor that
     * tried is stopped here as well as in the parser and the domain. A standard delete of a Role carries the facts
     * `PrepareAction` read and is not one; an edit or an apply is tiered as such.
     */
    private fun grantsRights(request: ActionRequest): Boolean =
        request.target in RiskClassifier.grantKinds && request.change == null && request.verb in DECLARED_CALLS

    /**
     * A declared call of a Secret: no descriptor reads a Secret's values or writes one (the parser refuses such a match
     * or target), so one that reaches the guard is a fault or an attack. The app's Secret edits are updates and
     * applies, its standard actions carry their change.
     */
    private fun writesASecret(request: ActionRequest): Boolean =
        request.target == GroupKind.SECRET && request.change == null && request.verb in DECLARED_CALLS

    /** A declared call of a kind that changes how the cluster works for everyone ([RiskClassifier.controlsTheCluster]). */
    private fun controlsTheCluster(request: ActionRequest): Boolean =
        RiskClassifier.controlsTheCluster(request.target) && request.change == null && request.verb in DECLARED_CALLS

    /**
     * An edit or an apply writes one whole object from its body, nothing else; `force` belongs to an apply alone. A
     * request that carries more would be tiered and confirmed for something other than what it sends.
     */
    private fun editViolation(request: ActionRequest): String? = when {
        request.force && request.verb != ActionVerb.APPLY -> "Only a server-side apply takes over fields"
        request.verb !in WHOLE_OBJECT_VERBS -> null
        request.names.size != 1 -> "An ${request.verb.name.lowercase()} names one object"
        request.body.isNullOrEmpty() -> "An ${request.verb.name.lowercase()} carries the object it writes"
        request.subresource != null || request.patchType != null -> "An ${request.verb.name.lowercase()} writes the object, not a patch"
        else -> null
    }

    /**
     * The tier of a scale depends on [ActionRequest.replicas]; the server gets the body. They must agree: a merge or
     * strategic patch of the scale subresource that sets the count and nothing else, byte for byte, so a body that hides
     * more than the count is never confirmed as a scale. Without a body there is nothing to send, and the port says so.
     */
    private fun scaleBodyMatches(request: ActionRequest): Boolean {
        val body = request.body ?: return true
        return request.replicas != null &&
            request.subresource == SCALE_SUBRESOURCE &&
            (request.patchType == PatchType.MERGE || request.patchType == PatchType.STRATEGIC) &&
            body == """{"spec":{"replicas":${request.replicas}}}"""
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
            change == request.change &&
            force == request.force &&
            expectedUid == request.expectedUid

    /**
     * Whether this is what [friction] asks for. A hold is also answered by the text of [request], typed: the guard reads the
     * text from the request itself, never from the friction a sheet was drawn with.
     */
    private fun Confirmation.answers(friction: Friction, request: ActionRequest): Boolean = when (friction) {
        Friction.None, Friction.UndoSnackbar -> this is Confirmation.Implicit
        is Friction.ConfirmSheet -> if (friction.holdToConfirm) {
            (this is Confirmation.Sheet && held) || types(typedFor(request, production = true))
        } else {
            this is Confirmation.Sheet
        }
        is Friction.DiffConfirm -> if (friction.holdToConfirm) {
            (this is Confirmation.DiffAccepted && held) || types(typedFor(request, production = true))
        } else {
            this is Confirmation.DiffAccepted
        }
        is Friction.TypedConfirmation -> types(friction)
    }

    private fun Confirmation.types(asked: Friction.TypedConfirmation): Boolean =
        this is Confirmation.Typed && asked.text.isNotBlank() && text.trim() == asked.text

    private fun digest(body: String?): String? = body?.let { text ->
        sha256.digest(text.encodeToByteArray()).joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    companion object {
        /** What needs a write window on production even when the cluster's write setting is `OPEN`. */
        private val ALWAYS_WINDOWED_ON_PRODUCTION: Set<ActionVerb> = setOf(ActionVerb.EXEC, ActionVerb.PORT_FORWARD)

        /** Every delete waits this long in a cancellable snackbar. */
        val DELETE_CANCEL_DELAY: Duration = 5.seconds

        /** The longest wait a person's own setting can ask for. */
        val LONGEST_CANCEL_DELAY: Duration = LONGEST_ASKED

        /** Long enough to send right after the confirmation, too short to keep a permit around for later. */
        val DEFAULT_PERMIT_LIFETIME: Duration = 15.seconds

        /** A ticket goes to the port at once; this only bounds a ticket someone held on to. */
        val TICKET_LIFETIME: Duration = 15.seconds

        private val NO_DRY_RUN = setOf(ActionVerb.EXEC, ActionVerb.PORT_FORWARD, ActionVerb.DRAIN)

        /**
         * The verbs confirmed on the diff of an accepted dry run ([DryRunReceipt]): every verb whose friction at T2 is
         * [Friction.DiffConfirm], so a diff accepted without a receipt confirms none of them. `CREATE` is one of them,
         * although no screen sends one yet.
         */
        private val RECEIPT_VERBS = setOf(ActionVerb.UPDATE, ActionVerb.APPLY, ActionVerb.CREATE)

        /** The verbs that write one whole object from its body and nothing else: an edit and an apply. */
        private val WHOLE_OBJECT_VERBS = setOf(ActionVerb.UPDATE, ActionVerb.APPLY)

        /** How long a dry run confirms its diff: long enough to read it, too short to confirm a stale preview. */
        val RECEIPT_LIFETIME: Duration = 10.minutes

        /** The declared calls of an existing object, which the domain binds to its uid ([ActionRequest.expectedUid]). */
        private val UID_BOUND_CALLS = setOf(ActionVerb.PATCH, ActionVerb.SCALE, ActionVerb.DELETE)

        /** The verbs a descriptor's call is sent as ([ActionRequest.minimumTier] is its engine's floor). */
        private val DECLARED_CALLS = setOf(ActionVerb.PATCH, ActionVerb.SCALE, ActionVerb.CREATE, ActionVerb.DELETE)

        /** Why a declared call of a kind that grants rights is refused ([grantsRights]). */
        const val GRANTS_RIGHTS: String = "A declared call never writes a kind that grants rights or holds credentials"

        /** Why a declared call of a Secret is refused ([writesASecret]). */
        const val WRITES_A_SECRET: String = "A declared call never writes a Secret"

        /** Why a declared call of a webhook, an APIService, a CRD or a CSR is refused ([controlsTheCluster]). */
        const val CONTROLS_THE_CLUSTER: String = "A declared call never writes a kind that changes how the cluster works"

        /** Why an edit or an apply was not confirmed: no receipt, or one that does not hold for it. */
        const val DRY_RUN_AGAIN: String = "Dry run again: the preview is missing, for other bytes, too old, or from before a lock"

        /**
         * Why a create without a name is refused: it is confirmed on the receipt of its dry run, which binds the
         * object's name, and one that only has `generateName` has none to bind.
         */
        const val CREATE_NEEDS_A_NAME: String = "A create must name the object it creates"
        private const val SCALE_SUBRESOURCE = "scale"

        /** A guard of its own on [writeWindow] and [clusters], for `domain-testing`'s `TestWriteAuthority` only. */
        @SecondWriteAuthority
        fun forTests(
            writeWindow: WriteWindow,
            clusters: ClusterRepository,
            sha256: Sha256,
            timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
            permitLifetime: Duration = DEFAULT_PERMIT_LIFETIME,
        ): ActionGuard = ActionGuard(writeWindow, clusters, sha256, timeSource, permitLifetime).also { it.builtForTests = true }
    }

    /**
     * Set by [forTests] alone: the graph's guard never mints through [ticketForTests], whoever opted in, and the write
     * channel's test entry builds a channel only on a guard built so.
     */
    var builtForTests = false
        private set

    /**
     * A ticket for [request] straight from this guard, without a permit, a window or a confirmation: the shape of a
     * forged ticket, bound to this guard. For `domain-testing`'s `TestWriteAuthority` only, whose tests show that a
     * port of another guard refuses it.
     */
    @SecondWriteAuthority
    suspend fun ticketForTests(cluster: ClusterId, request: ActionRequest, dryRun: Boolean = false): WriteTicket {
        check(builtForTests) { "Only a guard built for tests mints without a permit." }
        val server = clusters.find(cluster)?.endpoint?.let(ConfirmedServer::of) ?: ConfirmedServer.NOWHERE
        return mint(cluster, request, dryRun, writeWindow.lockEpoch, null, server, timeSource.markNow())
    }
}
