package io.github.johnnycube.pock8s.domain.usecase.write

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ConfirmOutcome
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.GuardPermit
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ActionLogStore
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.IdGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Duration

/** Where one write stands. The last value of the flow is one of the terminal states. */
sealed interface WriteProgress {
    /**
     * Confirmed. The request goes out after [sendsIn] (five seconds for a delete, else at once); cancelling the
     * collection before then cancels it, and nothing is sent. The delete snackbar counts down from here.
     */
    data class Confirmed(val tier: RiskTier, val sendsIn: Duration) : WriteProgress

    /**
     * About to go out: the cancel delay is over. A cancel while this is delivered still stops it; once the collector took
     * it, the gate redeems the permit and sends in one step that a cancel does not interrupt.
     */
    data object Sending : WriteProgress

    /** Terminal: the port's answer. Also a failure before the send, such as a session that could not open. */
    data class Finished(val result: WriteResult) : WriteProgress

    /** Terminal: the cluster is read-only right now. Open a write window and confirm again. Nothing was sent. */
    data object RequiresWriteWindow : WriteProgress

    /** Terminal: the confirmation does not answer the friction the guard asks for now. Nothing was sent. */
    data class Rejected(val reason: String) : WriteProgress

    /** Terminal: the guard refused at send time, for example because the window closed. Nothing was sent. */
    data class Refused(val reason: Redemption.Reason) : WriteProgress
}

/**
 * Hands a granted ticket to the port that carries it out. The default sends one request through the session's
 * [io.github.johnnycube.pock8s.domain.port.WritePort]; `OpenExecSession` passes one that opens an exec session with the
 * ticket (M5-3), and port-forward will do the same (M5-4). A sender gets nothing but the ticket to act with, and every
 * port that changes a cluster takes one. Internal: no code outside the domain chooses how a ticket is sent.
 */
internal fun interface WriteSender {
    suspend fun send(session: ClusterSession, ticket: WriteTicket): WriteResult

    companion object {
        val Request: WriteSender = WriteSender { session, ticket -> session.writes.send(ticket) }
    }
}

/**
 * The one way a write reaches a cluster (spec, "Production guard rails"; backlog M4-4). Every write passes it: the
 * YAML apply (M4-1), the standard actions (M4-2), descriptor actions, exec and port-forward (M5).
 *
 * 1. Loads the cluster from the repository, for the action log. The caller names the cluster, never its profile.
 * 2. Asks [ActionGuard] for a permit: the guard loads the profile from its own repository, the graph's, so a gate built
 *    on another one decides nothing. The cluster must be writable now (a production cluster only inside its write
 *    window) and [Confirmation] must answer the friction of the request's tier.
 * 3. Waits the cancel delay (every delete waits five seconds). Cancelling the collection in this time cancels the write.
 * 4. Checks that the cluster is still there and reports [WriteProgress.Sending]; a cancel up to here cancels the write.
 * 5. Redeems the permit, which checks the window, the lock and the risk once more and gets the [WriteTicket] the port
 *    takes, writes a [ActionOutcome.STARTED] line, sends and writes the outcome line, all in one step that a cancel does
 *    not interrupt and that does not wait for the collector. The ticket checks the lock and the window again when the
 *    port claims it, so a lock that lands during the step still stops the request. A send that has not answered after
 *    [SEND_TIMEOUT] ends as [WriteResult.Unknown], so the step always ends.
 *
 * Every confirmed action is logged: sent, failed, cancelled or refused. A request the guard did not confirm is not an
 * action and is not logged. A sent one has two lines with the same attempt id, so a STARTED line without its outcome
 * says the app stopped while the request was out, or that the phone could not store the outcome: it may have reached the
 * cluster. When the phone cannot store the STARTED line, nothing is sent ([KubeFailure.LocalData]).
 */
@Inject
class WriteGate private constructor(
    private val clusters: ClusterRepository,
    private val sessions: ClusterSessions,
    private val guard: ActionGuard,
    private val log: ActionLogStore,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    /**
     * The write of [request]. [cancelFor] asks for more time to cancel than the guard gives, for a person who set longer
     * times to act on the phone; it never shortens the wait and adds none where there is none ([ActionGuard.confirm]).
     */
    operator fun invoke(
        cluster: ClusterId,
        request: ActionRequest,
        confirmation: Confirmation,
        cancelFor: Duration = Duration.ZERO,
    ): Flow<WriteProgress> = send(cluster, request, confirmation, WriteSender.Request, edit = null, cancelFor = cancelFor)

    /** An edit's save (`ApplyEdit`): the request as previewed, logged with the edit's facts. */
    internal fun sendEdit(cluster: ClusterId, request: ActionRequest, confirmation: Confirmation, edit: EditFacts): Flow<WriteProgress> =
        send(cluster, request, confirmation, WriteSender.Request, edit)

    /**
     * A built-in pack's action (`RunDescriptorAction`): the request as previewed, its log lines naming [origin], the
     * pack's descriptor and action (0.5 step A4b). Internal: no code outside the domain names an origin.
     */
    internal fun sendFrom(
        cluster: ClusterId,
        request: ActionRequest,
        confirmation: Confirmation,
        origin: String,
        cancelFor: Duration = Duration.ZERO,
    ): Flow<WriteProgress> = send(cluster, request, confirmation, WriteSender.Request, edit = null, origin = origin, cancelFor = cancelFor)

    /**
     * Whether this gate confirms with [guard], by identity: for the app's graph test, which asks it of the graph's one
     * guard, the guard the write channel sends for (M4-5, spec 8.2).
     */
    fun confirmsWith(guard: ActionGuard): Boolean = this.guard === guard

    internal fun send(cluster: ClusterId, request: ActionRequest, confirmation: Confirmation, sender: WriteSender): Flow<WriteProgress> =
        send(cluster, request, confirmation, sender, edit = null)

    private fun send(
        cluster: ClusterId,
        request: ActionRequest,
        confirmation: Confirmation,
        sender: WriteSender,
        edit: EditFacts?,
        origin: String? = null,
        cancelFor: Duration = Duration.ZERO,
    ): Flow<WriteProgress> = flow {
        val config = clusters.find(cluster)
        if (config == null) {
            emit(WriteProgress.Finished(WriteResult.Failed(KubeFailure.UnknownCluster(cluster))))
            return@flow
        }
        val permit = when (val confirmed = guard.confirm(request, cluster, confirmation, cancelFor)) {
            is ConfirmOutcome.Permitted -> confirmed.permit
            ConfirmOutcome.RequiresWriteWindow -> return@flow emit(WriteProgress.RequiresWriteWindow)
            is ConfirmOutcome.Rejected -> return@flow emit(WriteProgress.Rejected(confirmed.reason))
        }
        val record = ActionRecord(
            config,
            request,
            permit.tier,
            dryRun = false,
            attempt = ids.newId(),
            bodyDigest = guard.bodyDigest(request),
            edit = edit,
            origin = origin,
        )
        // Set once the outcome is settled or the request is on its way: from then on a cancel changes nothing.
        var settled = false
        // detekt: the cancellation goes on, but the log gets its row first.
        @Suppress("SuspendFunSwallowedCancellation")
        try {
            emit(WriteProgress.Confirmed(permit.tier, guard.untilSendable(permit)))
            val session = when (val opened = sessions.open(cluster)) {
                is Outcome.Success -> opened.value
                is Outcome.Failure -> {
                    settled = true
                    return@flow finishUnsent(permit, record, WriteResult.Failed(opened.failure))
                }
            }
            record.identify(session)
            waitUntilSendable(permit)
            val fresh = clusters.find(cluster)
            if (fresh == null) {
                settled = true
                return@flow finishUnsent(permit, record, WriteResult.Failed(KubeFailure.UnknownCluster(cluster)))
            }
            // The last point where a cancel stops the write. Nothing may suspend on the collector between the redeem and
            // the send (review H2): a collector that waits here would let the write go out after a lock.
            emit(WriteProgress.Sending)
            settled = true
            val outcome = withContext(NonCancellable) {
                when (val redeemed = guard.redeem(permit, request, cluster)) {
                    is Redemption.Refused -> {
                        log.tryAppend(record.refused(clock, redeemed.reason))
                        WriteProgress.Refused(redeemed.reason)
                    }
                    is Redemption.Granted -> {
                        // A write nobody could find in the log is not sent; an answer that came is shown, logged or not.
                        val result = if (log.tryAppend(record.entry(clock, ActionOutcome.STARTED))) {
                            boundedSend { sender.send(session, redeemed.ticket) }
                        } else {
                            WriteResult.Failed(KubeFailure.LocalData(saving = true))
                        }
                        log.tryAppend(record.entry(clock, result))
                        WriteProgress.Finished(result)
                    }
                }
            }
            emit(outcome)
        } catch (cancelled: CancellationException) {
            if (!settled) {
                withContext(NonCancellable) {
                    guard.cancel(permit)
                    log.tryAppend(record.entry(clock, ActionOutcome.CANCELLED))
                }
            }
            throw cancelled
        }
    }

    private suspend fun FlowCollector<WriteProgress>.finishUnsent(
        permit: GuardPermit,
        record: ActionRecord,
        result: WriteResult.Failed,
    ) {
        withContext(NonCancellable) {
            guard.cancel(permit)
            log.tryAppend(record.entry(clock, result))
        }
        emit(WriteProgress.Finished(result))
    }

    /** The delay can end a little before the guard's clock agrees, which counts deep sleep; ask the guard again. */
    private suspend fun waitUntilSendable(permit: GuardPermit) {
        while (true) {
            val left = guard.untilSendable(permit)
            if (left <= Duration.ZERO) return
            delay(left)
        }
    }

    companion object {
        /**
         * A gate for `domain-testing`'s `TestWriteAuthority` only. The constructor is private as defence in depth; a gate
         * on another repository would still get nothing the guard's own repository does not allow.
         */
        @SecondWriteAuthority
        fun forTests(
            clusters: ClusterRepository,
            sessions: ClusterSessions,
            guard: ActionGuard,
            log: ActionLogStore,
            clock: Clock,
            ids: IdGenerator,
        ): WriteGate = WriteGate(clusters, sessions, guard, log, clock, ids)
    }
}
