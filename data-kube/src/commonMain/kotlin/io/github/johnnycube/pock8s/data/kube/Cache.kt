package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.model.ClusterId

/** A cached API document: the server's bytes, unparsed, with the version marker they were stored under. */
class ApiDocument(val etag: String?, val body: ByteArray)

/**
 * Where discovery and OpenAPI documents survive the session, so the kind picker opens with the last known catalog and a
 * schema is fetched once per server version.
 *
 * Defined here rather than in the domain, because only this adapter speaks in API paths, and `data-kube` may not see
 * `data-db`: the app shell adapts the database's allow-listed HTTP cache (`SqlHttpCache`) to it. Paths are absolute and
 * without query, for example `/apis` or `/openapi/v3/apis/apps/v1`; the store decides what it accepts and may drop
 * anything, because every entry can be fetched again.
 */
interface ApiDocumentCache {
    suspend fun get(cluster: ClusterId, path: String): ApiDocument?

    suspend fun put(cluster: ClusterId, path: String, etag: String?, body: ByteArray)

    /** Keeps nothing. For tests and for platforms without a store. */
    object None : ApiDocumentCache {
        override suspend fun get(cluster: ClusterId, path: String): ApiDocument? = null

        override suspend fun put(cluster: ClusterId, path: String, etag: String?, body: ByteArray) = Unit
    }
}
