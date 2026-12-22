package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOne
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ActionLogEntry
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.port.ActionLogStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * The action log on the append-only `action_log` table. The schema refuses updates; the oldest rows beyond [RETENTION]
 * are trimmed on write, like the security log, so a loop of actions cannot fill the disk. The schema refuses to delete
 * any of the newest [RETENTION] rows, so the limit is fixed here rather than a parameter.
 */
class SqlActionLog(
    database: Pock8sDatabase,
    private val context: CoroutineContext,
) : ActionLogStore {
    private val queries = database.actionLogQueries

    override suspend fun append(entry: ActionLogEntry): Unit = withContext(context) {
        queries.transaction {
            queries.insert(
                at = Codecs.nanos(entry.at),
                attempt = entry.attempt,
                cluster_id = entry.cluster.value,
                cluster_code = entry.clusterCode,
                cluster_name = entry.clusterName,
                environment = entry.environment.name,
                identity = entry.identity,
                verb = entry.verb.name,
                target_group = entry.target.group,
                target_kind = entry.target.kind,
                namespace = entry.namespace,
                names = entry.names.joinToString(NAME_SEPARATOR),
                subresource = entry.subresource,
                tier = entry.tier.name,
                dry_run = Codecs.bool(entry.dryRun),
                outcome = entry.outcome.name,
                detail = entry.detail,
                origin = entry.origin,
            )
            queries.trim(RETENTION.toLong())
        }
    }

    override suspend fun all(): List<ActionLogEntry> = withContext(context) { queries.selectAll().executeAsList().map(::entry) }

    override fun observeCount(): Flow<Long> = queries.count().asFlow().mapToOne(context)

    /** Unknown values read as the strictest ones: an odd row never looks safer than what happened. */
    private fun entry(row: Action_log): ActionLogEntry = ActionLogEntry(
        at = Codecs.instant(row.at),
        attempt = row.attempt,
        cluster = ClusterId(row.cluster_id),
        clusterCode = row.cluster_code,
        clusterName = row.cluster_name,
        environment = Codecs.enumOr(row.environment, Environment.PRODUCTION),
        identity = row.identity,
        verb = Codecs.enumOr(row.verb, ActionVerb.DELETE),
        target = GroupKind(row.target_group, row.target_kind),
        namespace = row.namespace,
        names = row.names.split(NAME_SEPARATOR).filter { it.isNotEmpty() },
        subresource = row.subresource,
        tier = Codecs.enumOr(row.tier, RiskTier.T3_DESTRUCTIVE_WIDE),
        dryRun = Codecs.bool(row.dry_run),
        outcome = Codecs.enumOr(row.outcome, ActionOutcome.FAILED),
        detail = row.detail,
        origin = row.origin,
    )

    companion object {
        /** Years of normal use, the same bound as the security log. The trigger `action_log_keeps_recent` repeats it. */
        const val RETENTION: Int = 5_000

        private const val NAME_SEPARATOR = " "
    }
}
