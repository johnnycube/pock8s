package io.github.johnnycube.pock8s.data.db

import io.github.johnnycube.pock8s.domain.model.ClusterId
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Which responses may be written to disk: discovery and OpenAPI documents only (security review, finding 14).
 *
 * Any object GET can return Secret data, and Secret contents never reach the disk, so the rule is an allow-list of
 * path shapes, not a deny-list of kinds. The `http_cache.path` CHECK states the same rule, so a caller that skips this
 * object still cannot store an object. Paths come without query string.
 */
object HttpCachePolicy {
    private val allowedCharacters = Regex("^[A-Za-z0-9./_-]+$")

    fun isCacheable(path: String): Boolean {
        if (!allowedCharacters.matches(path) || ".." in path || "//" in path) return false
        val segments = path.removePrefix("/").split('/')
        if (!path.startsWith("/") || segments.any { it.isEmpty() }) return false
        return when (segments[0]) {
            "api" -> segments.size <= 2
            "apis" -> segments.size <= 3
            "openapi" -> (segments.size == 2 && segments[1] in setOf("v2", "v3")) || (segments.size > 2 && segments[1] == "v3")
            else -> false
        }
    }
}

/** A cached document. The body is the server's bytes, unparsed. */
class CachedDocument(val etag: String?, val body: ByteArray, val storedAt: Instant)

/**
 * Discovery and OpenAPI cache per cluster with ETags, for the gateway adapter's discovery and schema lookups.
 *
 * Bodies are BLOBs (architecture review, finding 17) with a cap per entry and in total; beyond the total cap the least
 * recently used entries are evicted, so one cluster with many CRDs cannot grow the file without bound. Everything here
 * is safe to lose. Rows go with their cluster through the foreign key.
 */
class SqlHttpCache(
    private val database: Pock8sDatabase,
    private val context: CoroutineContext,
    private val clock: Clock,
    private val maxEntryBytes: Int = MAX_ENTRY_BYTES,
    private val maxTotalBytes: Long = MAX_TOTAL_BYTES,
) {
    private val queries = database.httpCacheQueries

    suspend fun get(cluster: ClusterId, path: String): CachedDocument? = withContext(context) {
        if (!HttpCachePolicy.isCacheable(path)) return@withContext null
        database.transactionWithResult {
            val row = queries.selectEntry(cluster.value, path).executeAsOneOrNull() ?: return@transactionWithResult null
            queries.touch(queries.nextUseSeq().executeAsOne(), cluster.value, path)
            CachedDocument(row.etag, row.body, Codecs.instant(row.stored_at))
        }
    }

    /** False when the path may not be cached, the body is too large or the cluster is unknown; nothing is stored then. */
    suspend fun put(cluster: ClusterId, path: String, etag: String?, body: ByteArray): Boolean = withContext(context) {
        if (!HttpCachePolicy.isCacheable(path) || body.size > maxEntryBytes) return@withContext false
        database.transactionWithResult {
            if (!database.navigationQueries.clusterExists(cluster.value).executeAsOne()) return@transactionWithResult false
            val seq = queries.nextUseSeq().executeAsOne()
            queries.upsert(cluster.value, path, etag, body, body.size.toLong(), Codecs.nanos(clock.now()), seq)
            evictBeyondCap()
            true
        }
    }

    suspend fun clear(cluster: ClusterId): Unit = withContext(context) {
        queries.deleteForCluster(cluster.value)
    }

    suspend fun totalBytes(): Long = withContext(context) { queries.totalSize().executeAsOne() }

    private fun evictBeyondCap() {
        var kept = 0L
        queries.selectSizesByRecency().executeAsList().forEach { row ->
            kept += row.size
            if (kept > maxTotalBytes) queries.deleteEntry(row.cluster_id, row.path)
        }
    }

    companion object {
        /** The largest OpenAPI v3 documents of a big cluster are a few MiB; the schema allows 8 MiB per entry. */
        const val MAX_ENTRY_BYTES: Int = 8 * 1024 * 1024

        const val MAX_TOTAL_BYTES: Long = 64L * 1024 * 1024
    }
}
