package io.github.johnnycube.pock8s.domain.usecase.write

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.DryRunReceipt
import io.github.johnnycube.pock8s.domain.guard.GuardDecision
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ActionLogStore
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.IdGenerator
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/**
 * A server-side dry run of a write (`dryRun=All`): the server validates and admits it, runs the admission webhooks
 * that declare no side effects, and persists nothing. The preview before a wide delete and the check before an apply
 * use it.
 *
 * It needs no confirmation, because nothing changes, but it is still a request with a write verb: the cluster must be
 * writable now, so a production cluster outside its write window gets no dry run either. Exec, port-forward and drain
 * have no dry run. The dry run goes to the action log, marked as one, in one line: it changes nothing, so there is no
 * STARTED line before it. Answers [WriteProgress.Finished], [WriteProgress.RequiresWriteWindow] or
 * [WriteProgress.Rejected].
 */
@Inject
class PreviewWrite private constructor(
    private val clusters: ClusterRepository,
    private val sessions: ClusterSessions,
    private val guard: ActionGuard,
    private val log: ActionLogStore,
    private val clock: Clock,
    private val ids: IdGenerator,
) {
    suspend operator fun invoke(cluster: ClusterId, request: ActionRequest): WriteProgress = dryRun(cluster, request).progress

    /** A dry run's outcome, and for an accepted one of an edit or an apply the guard's receipt of it. */
    internal class DryRun(val progress: WriteProgress, val receipt: DryRunReceipt? = null)

    /**
     * The dry run, and the guard's [DryRunReceipt] when the server accepted one of an edit or an apply: what the edit's
     * confirmation needs (M4-1). Internal: only the domain's edit use cases ask for it. A built-in pack's action
     * names its [origin] for the log line (0.5 step A4b).
     */
    internal suspend fun dryRun(cluster: ClusterId, request: ActionRequest, origin: String? = null): DryRun {
        val config =
            clusters.find(cluster) ?: return DryRun(WriteProgress.Finished(WriteResult.Failed(KubeFailure.UnknownCluster(cluster))))
        val decision =
            guard.decide(request, cluster) ?: return DryRun(WriteProgress.Finished(WriteResult.Failed(KubeFailure.UnknownCluster(cluster))))
        val tier = when (decision) {
            GuardDecision.RequiresWriteWindow -> return DryRun(WriteProgress.RequiresWriteWindow)
            is GuardDecision.Refused -> return DryRun(WriteProgress.Rejected(decision.reason))
            is GuardDecision.Proceed -> decision.tier
        }
        val ticket = guard.dryRunTicket(request, cluster) ?: return DryRun(WriteProgress.Rejected("${request.verb} has no dry run"))
        val record = ActionRecord(
            config,
            request,
            tier,
            dryRun = true,
            attempt = ids.newId(),
            bodyDigest = guard.bodyDigest(request),
            origin = origin,
        )
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> {
                val failed = WriteResult.Failed(opened.failure)
                withContext(NonCancellable) { log.tryAppend(record.entry(clock, failed)) }
                return DryRun(WriteProgress.Finished(failed))
            }
        }
        record.identify(session)
        val result = withContext(NonCancellable) {
            boundedSend { session.writes.send(ticket) }.also { log.tryAppend(record.entry(clock, it)) }
        }
        val receipt = if (result is WriteResult.Accepted) guard.dryRunReceipt(ticket) else null
        return DryRun(WriteProgress.Finished(result), receipt)
    }

    companion object {
        /**
         * A dry run for `domain-testing`'s `TestWriteAuthority` only. The constructor is private as defence in depth; a
         * dry run on another repository would still get nothing the guard's own repository does not allow.
         */
        @SecondWriteAuthority
        fun forTests(
            clusters: ClusterRepository,
            sessions: ClusterSessions,
            guard: ActionGuard,
            log: ActionLogStore,
            clock: Clock,
            ids: IdGenerator,
        ): PreviewWrite = PreviewWrite(clusters, sessions, guard, log, clock, ids)
    }
}
