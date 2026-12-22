package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import io.github.johnnycube.pock8s.domain.descriptor.DescribedKind
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.descriptor.StoredDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.TrustWrite
import io.github.johnnycube.pock8s.domain.descriptor.UserDescriptorStore
import io.github.johnnycube.pock8s.domain.descriptor.replacedBy
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant

/**
 * [UserDescriptorStore] on `user_descriptor` (M6-4). A file's bytes never change once stored (a trigger refuses it), so
 * a trust holds for the bytes that were reviewed. The trust, the removal of the files it replaces and their lines in
 * `security_log` (the same database) are one transaction; so are an import or a removal and its line.
 */
class SqlUserDescriptorStore(private val database: Pock8sDatabase, private val context: CoroutineContext) : UserDescriptorStore {
    private val queries = database.userDescriptorQueries

    override fun observe(): Flow<List<StoredDescriptor>> = queries.selectAll().asFlow().mapToList(context).map { rows ->
        rows.map(::stored)
    }

    override suspend fun all(): List<StoredDescriptor> = withContext(context) { queries.selectAll().executeAsList().map(::stored) }

    override suspend fun find(id: Long): StoredDescriptor? = withContext(context) {
        queries.selectById(id).executeAsOneOrNull()?.let(::stored)
    }

    override suspend fun addPending(
        sha256: String,
        text: String,
        bytes: Int,
        describes: List<DescribedKind>,
        at: Instant,
        logged: (StoredDescriptor) -> SecurityEvent,
    ): StoredDescriptor = withContext(context) {
        database.transactionWithResult {
            queries.selectBySha(sha256).executeAsOneOrNull()?.let { return@transactionWithResult stored(it) }
            queries.insertPending(sha256, text, bytes.toLong(), encode(describes), Codecs.nanos(at))
            stored(queries.selectBySha(sha256).executeAsOne()).also { log(logged(it)) }
        }
    }

    override suspend fun trust(
        id: Long,
        sha256: String,
        at: Instant,
        expected: Set<Long>,
        logged: (replaced: List<StoredDescriptor>) -> List<SecurityEvent>,
    ): TrustWrite = withContext(context) {
        database.transactionWithResult {
            val row = queries.selectById(id).executeAsOneOrNull()?.let(::stored)
            if (row == null || row.sha256 != sha256 ||
                row.trust != DescriptorTrust.PENDING
            ) {
                return@transactionWithResult TrustWrite.NotPending
            }
            // Inside the transaction: a trust of another file of one of these kinds that ended meanwhile is seen here.
            val replaced = replacedBy(row, queries.selectAll().executeAsList().map(::stored))
            if (replaced.mapTo(HashSet()) { it.id } != expected) return@transactionWithResult TrustWrite.Changed
            replaced.forEach { queries.deleteById(it.id) }
            queries.trust(Codecs.nanos(at), id, sha256)
            logged(replaced).forEach(::log)
            TrustWrite.Done(replaced)
        }
    }

    override suspend fun remove(id: Long, logged: (StoredDescriptor) -> SecurityEvent): StoredDescriptor? = withContext(context) {
        database.transactionWithResult {
            val row = queries.selectById(id).executeAsOneOrNull()?.let(::stored) ?: return@transactionWithResult null
            queries.deleteById(id)
            log(logged(row))
            row
        }
    }

    /** A security-log line in the caller's transaction: it is kept with the change or not at all. */
    private fun log(event: SecurityEvent) {
        val log = database.securityLogQueries
        log.insert(Codecs.nanos(event.at), SecurityLogEntry.Source.LIFECYCLE.name, event.kind.name, event.cluster?.value, event.detail)
        log.trim(SqlSecurityLog.RETENTION.toLong())
    }

    private fun stored(row: User_descriptor) = StoredDescriptor(
        id = row.id,
        sha256 = row.sha256,
        text = row.text,
        bytes = row.bytes.toInt(),
        importedAt = Codecs.instant(row.imported_at),
        // Only an exact TRUSTED counts as trusted: anything else in the column loads nothing.
        trust = if (row.trust == DescriptorTrust.TRUSTED.name) DescriptorTrust.TRUSTED else DescriptorTrust.PENDING,
        describes = decode(row.describes),
        trustedAt = row.trusted_at?.let(Codecs::instant),
    )

    internal companion object {
        private const val FIELDS = 3

        /** One line per descriptor, `name<TAB>group<TAB>kind`: names, groups and kinds hold no tab or line break. */
        fun encode(
            describes: List<DescribedKind>,
        ): String = describes.joinToString("\n") { "${it.name}\t${it.kind.group}\t${it.kind.kind}" }

        fun decode(text: String): List<DescribedKind> = text.lineSequence().mapNotNull { line ->
            line.split('\t').takeIf { it.size == FIELDS }?.let { (name, group, kind) -> DescribedKind(name, GroupKind(group, kind)) }
        }.toList()
    }
}
