package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import io.github.johnnycube.pock8s.domain.guard.SecurityAuditLog
import io.github.johnnycube.pock8s.domain.guard.SecuritySettingChange
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant

/** One line of the local security log, for the activity screen and the user's export. */
data class SecurityLogEntry(
    val seq: Long,
    val at: Instant,
    val source: Source,
    /** A `SecurityEventKind` name for lifecycle events, a change name such as `ENVIRONMENT` for settings changes. */
    val kind: String,
    val cluster: ClusterId?,
    val detail: String,
) {
    enum class Source { LIFECYCLE, SETTINGS }
}

/**
 * Both security logs of the domain in one append-only table (contracts, "Reconciliation with the guard"): lifecycle
 * events from [SecurityLog] and settings changes from the guard's [SecurityAuditLog], so the user reads one timeline.
 *
 * The schema refuses updates. The oldest rows beyond [retention] are trimmed on write, which bounds the file without a
 * background job; the log is local and never uploaded. Details are built from fingerprints, URLs and enum names
 * only, never from a credential.
 */
class SqlSecurityLog(
    database: Pock8sDatabase,
    private val context: CoroutineContext,
    private val clock: Clock,
    private val retention: Int = RETENTION,
) : SecurityLog, SecurityAuditLog {
    private val queries = database.securityLogQueries

    override suspend fun record(event: SecurityEvent): Unit =
        insert(event.at, SecurityLogEntry.Source.LIFECYCLE, event.kind.name, event.cluster, event.detail)

    override suspend fun record(cluster: ClusterId, change: SecuritySettingChange): Unit =
        insert(clock.now(), SecurityLogEntry.Source.SETTINGS, kindOf(change), cluster, describe(change))

    /** Newest first. */
    fun newest(limit: Int): Flow<List<SecurityLogEntry>> = queries.selectNewest(limit.toLong()).asFlow().mapToList(context).map { rows ->
        rows.map { row ->
            SecurityLogEntry(
                seq = row.seq,
                at = Codecs.instant(row.at),
                source = Codecs.enumOr(row.source, SecurityLogEntry.Source.LIFECYCLE),
                kind = row.kind,
                cluster = row.cluster_id?.let(::ClusterId),
                detail = row.detail,
            )
        }
    }

    private suspend fun insert(at: Instant, source: SecurityLogEntry.Source, kind: String, cluster: ClusterId?, detail: String) =
        withContext(context) {
            queries.transaction {
                queries.insert(Codecs.nanos(at), source.name, kind, cluster?.value, detail)
                queries.trim(retention.toLong())
            }
        }

    private fun kindOf(change: SecuritySettingChange): String = when (change) {
        is SecuritySettingChange.EnvironmentChange -> "ENVIRONMENT"
        is SecuritySettingChange.WritePolicyChange -> "WRITE_POLICY"
        is SecuritySettingChange.InsecureTlsChange -> "INSECURE_TLS"
        is SecuritySettingChange.ServerChange -> "SERVER"
        is SecuritySettingChange.CaChange -> "CA"
        is SecuritySettingChange.PinChange -> "PIN"
        is SecuritySettingChange.ServerNameChange -> "SERVER_NAME"
        is SecuritySettingChange.ExecPolicyChange -> "EXEC_POLICY"
    }

    private fun describe(change: SecuritySettingChange): String = when (change) {
        is SecuritySettingChange.EnvironmentChange -> "${change.from} -> ${change.to}"
        is SecuritySettingChange.WritePolicyChange -> "${change.from} -> ${change.to}"
        is SecuritySettingChange.InsecureTlsChange -> if (change.enabled) "enabled" else "disabled"
        is SecuritySettingChange.ServerChange -> "${change.from} -> ${change.to}"
        is SecuritySettingChange.CaChange -> "${change.from ?: NONE} -> ${change.to ?: NONE}"
        is SecuritySettingChange.PinChange -> "${change.from ?: NONE} -> ${change.to ?: NONE}"
        is SecuritySettingChange.ServerNameChange -> "${change.from ?: NONE} -> ${change.to ?: NONE}"
        is SecuritySettingChange.ExecPolicyChange -> if (change.countsAsWrite) "exec counts as write" else "exec counts as read"
    }

    companion object {
        /** Years of normal use; a bound so a loop of events cannot fill the disk. */
        const val RETENTION: Int = 5_000

        private const val NONE = "none"
    }
}
