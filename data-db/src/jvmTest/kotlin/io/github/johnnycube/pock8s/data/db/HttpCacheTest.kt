package io.github.johnnycube.pock8s.data.db

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HttpCacheTest {
    private val db = TestDatabase(EmptyCoroutineContext)
    private val time = TestTime()
    private val clusters = SqlClusterRepository(db.database, EmptyCoroutineContext)
    private val lab = ClusterId("lab")

    private fun cache(maxEntry: Int = SqlHttpCache.MAX_ENTRY_BYTES, maxTotal: Long = SqlHttpCache.MAX_TOTAL_BYTES) =
        SqlHttpCache(db.database, EmptyCoroutineContext, time, maxEntry, maxTotal)

    private val discovery = listOf(
        "/api",
        "/apis",
        "/api/v1",
        "/apis/apps",
        "/apis/apps/v1",
        "/apis/cert-manager.io/v1",
        "/openapi/v2",
        "/openapi/v3",
        "/openapi/v3/api/v1",
        "/openapi/v3/apis/apps/v1",
    )

    /** Every GET of an object or a list returns object data, which can be a Secret. */
    private val objects = listOf(
        "/api/v1/secrets",
        "/api/v1/namespaces/default/secrets/db",
        "/api/v1/namespaces/default/configmaps",
        "/api/v1/nodes/node-1",
        "/apis/apps/v1/deployments",
        "/apis/apps/v1/namespaces/shop/deployments/api",
        "/apis/example.com/v1/namespaces/shop/widgets/blue",
        "/api/v1/namespaces/default/pods/api/log",
        "/apis/apps/v1/../../api/v1/secrets",
        "/api//v1/secrets",
        "/api/v1?watch=true",
        "/openapi/v3/apis/apps/v1?hash=abc",
        "/version",
        "/healthz",
        "api",
        "",
    )

    @Test
    fun `only discovery and OpenAPI paths are cacheable`() {
        discovery.forEach { assertTrue(HttpCachePolicy.isCacheable(it), it) }
        objects.forEach { assertFalse(HttpCachePolicy.isCacheable(it), it) }
    }

    @Test
    fun `object GETs can never be cached, not even by writing the table directly`() = runTest {
        clusters.save(Fixtures.cluster())
        objects.forEach { path -> assertFalse(cache().put(lab, path, "\"1\"", byteArrayOf(1)), path) }
        objects.forEach { path ->
            val sql = "INSERT INTO http_cache (cluster_id, path, body, size, stored_at, used_seq) VALUES ('lab', '$path', x'01', 1, 0, 1)"
            db.assertRejected(sql)
        }
        assertEquals(0, db.rows("http_cache"))
        discovery.forEach { path ->
            db.exec("INSERT INTO http_cache (cluster_id, path, body, size, stored_at, used_seq) VALUES ('lab', '$path', x'01', 1, 0, 1)")
        }
        assertEquals(discovery.size.toLong(), db.rows("http_cache"))
    }

    @Test
    fun `a document is stored as bytes with its etag and replaced in place`() = runTest {
        clusters.save(Fixtures.cluster())
        val cache = cache()
        val body = byteArrayOf(0, 1, 2, -1, -128)
        assertTrue(cache.put(lab, "/apis/apps/v1", "\"v1\"", body))
        val stored = assertNotNull(cache.get(lab, "/apis/apps/v1"))
        assertEquals("\"v1\"", stored.etag)
        assertContentEquals(body, stored.body)
        assertEquals(Fixtures.Now, stored.storedAt)

        assertTrue(cache.put(lab, "/apis/apps/v1", "\"v2\"", byteArrayOf(7)))
        assertEquals("\"v2\"", cache.get(lab, "/apis/apps/v1")?.etag)
        assertEquals(1, db.rows("http_cache"))
        assertNull(cache.get(lab, "/api/v1"))
        assertNull(cache.get(lab, "/api/v1/secrets"))
    }

    @Test
    fun `entries above the size cap are refused and the least recently used are evicted beyond the total`() = runTest {
        clusters.save(Fixtures.cluster())
        val cache = cache(maxEntry = 100, maxTotal = 250)
        assertFalse(cache.put(lab, "/api", null, ByteArray(101)))
        assertTrue(cache.put(lab, "/api", null, ByteArray(100)))
        assertTrue(cache.put(lab, "/apis", null, ByteArray(100)))
        assertNotNull(cache.get(lab, "/api"))
        assertTrue(cache.put(lab, "/api/v1", null, ByteArray(100)))

        assertNotNull(cache.get(lab, "/api"))
        assertNull(cache.get(lab, "/apis"))
        assertNotNull(cache.get(lab, "/api/v1"))
        assertEquals(200, cache.totalBytes())
    }

    @Test
    fun `nothing is cached for an unknown cluster and clearing removes a cluster's documents`() = runTest {
        assertFalse(cache().put(lab, "/api", null, byteArrayOf(1)))
        clusters.save(Fixtures.cluster())
        clusters.save(Fixtures.cluster(id = "other"))
        cache().put(lab, "/api", null, byteArrayOf(1))
        cache().put(ClusterId("other"), "/api", null, byteArrayOf(1))
        cache().clear(lab)
        assertNull(cache().get(lab, "/api"))
        assertNotNull(cache().get(ClusterId("other"), "/api"))
    }
}
