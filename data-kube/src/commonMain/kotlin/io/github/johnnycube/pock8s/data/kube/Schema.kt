package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.RawGet
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SchemaUnavailable
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.port.SchemaPort
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Reads a whole object against its kind's schema, for the edit port; see [KubeSchemaPort.read]. */
internal fun interface SchemaReader {
    suspend fun read(kind: GroupKind, obj: JsonObject): SchemaReading?

    companion object {
        val None: SchemaReader = SchemaReader { _, _ -> null }
    }
}

/**
 * Field descriptions from the server's OpenAPI v3 documents, one document per group version, read when a field is
 * asked for and not before.
 *
 * `/openapi/v3` lists each group version with a URL that carries a content hash. A document is stored under that hash,
 * so it is downloaded again only when the server's schema changed; an unchanged one comes from the store, and within a
 * session from memory, already parsed. The list itself is small and is trusted for [INDEX_MAX_AGE], so a CRD whose
 * schema was just changed shows its new descriptions a minute later at most, and reading several fields in a row asks
 * the server nothing.
 *
 * The kind is described in the version discovery prefers, which is the version the session shows its objects in.
 *
 * Without a connection the last stored document answers, whatever its hash: a description of the schema as it was is
 * worth more beside a stale object than none.
 */
internal class KubeSchemaPort(
    private val holder: ClientHolder,
    private val discovery: DiscoveryPort,
    private val cache: ApiDocumentCache,
    private val cluster: ClusterId,
    private val auth: AuthContext,
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    /** Where documents are parsed: megabytes of JSON must not hold up the caller's thread. */
    private val parsing: CoroutineContext,
) : SchemaPort, SchemaReader {
    private class Index(val paths: Map<String, String>?, val readAt: ComparableTimeMark)

    private val mutex = Mutex()
    private var index: Index? = null

    /** When a document whose URL carries no hash was downloaded, by group version. */
    private val fetchedAt = HashMap<String, ComparableTimeMark>()

    /** Parsed documents by group version, least recently used first. */
    private val documents = LinkedHashMap<String, OpenApiDocument>()

    override suspend fun field(kind: GroupKind, path: FieldPath): Outcome<FieldLookup> {
        val gvk = when (val resolved = version(kind)) {
            is Outcome.Failure -> return resolved
            is Outcome.Success -> resolved.value
        }
        // One at a time: a second question for the same document waits for the first instead of downloading it twice.
        return mutex.withLock { outcomeOf(null, auth) { lookup(gvk, path) } }
    }

    /**
     * The schema's reading of a whole object of [kind] (an edit's advice and list keys), or null when there is no schema
     * to read it with or it could not be had: the reading is advice, and an edit goes on without it.
     */
    override suspend fun read(kind: GroupKind, obj: JsonObject): SchemaReading? {
        val gvk = version(kind).getOrNull() ?: return null
        val document = mutex.withLock {
            outcomeOf(null, auth) {
                try {
                    document(documentKey(gvk))
                } catch (_: Unavailable) {
                    null
                }
            }
        }.getOrNull() ?: return null
        return withContext(parsing) { document.read(gvk, obj) }
    }

    private suspend fun version(kind: GroupKind): Outcome<GroupVersionKind> =
        when (val ready = discovery.catalog().first { it !is DiscoveryState.Loading }) {
            is DiscoveryState.Ready -> ready.catalog.find(kind)?.let { Outcome.Success(it.gvk) }
                ?: Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
            is DiscoveryState.Failed -> Outcome.Failure(ready.failure)
            DiscoveryState.Loading -> Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
        }

    private suspend fun lookup(gvk: GroupVersionKind, path: FieldPath): FieldLookup {
        val document = try {
            document(documentKey(gvk))
        } catch (unavailable: Unavailable) {
            return FieldLookup.Unavailable(unavailable.reason ?: SchemaUnavailable.NotPublished(gvk))
        }
        return document.lookup(gvk, path)
    }

    /** Why there is no document; a null [reason] stands for "nothing published for this group version". */
    private class Unavailable(val reason: SchemaUnavailable?) : Exception()

    private suspend fun document(key: String): OpenApiDocument {
        val paths = try {
            index()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            // Offline or a server in trouble: the schema as it last was, when there is one.
            if (error is Unavailable || !KubeFailures.of(error, null, auth).isConnectivity) throw error
            return documents[key] ?: stored(key, hash = null) ?: throw error
        }
        val url = paths?.get(key) ?: throw Unavailable(if (paths == null) SchemaUnavailable.NoOpenApiV3 else null)
        val hash = url.substringAfter("hash=", "").substringBefore('&').takeIf { it.isNotEmpty() }
        // The server names the URL, and only the document of this group version is read and stored under it.
        if (url.substringBefore('?') != documentPath(key)) throw Unavailable(null)
        val kept = documents[key]?.takeIf { document ->
            // A server that lists no hash gets the same trust as its list: a minute.
            val fresh = fetchedAt[key]?.let { it.elapsedNow() < INDEX_MAX_AGE } == true
            if (hash != null) document.hash == hash else document.hash == null && fresh
        }
        kept?.let { return it.also { document -> keep(key, document) } }
        return (if (hash != null) stored(key, hash) else null) ?: fetched(key, hash)
    }

    /** The paths of `/openapi/v3`, or null when the server has none. */
    private suspend fun index(): Map<String, String>? {
        index?.takeIf { it.readAt.elapsedNow() < INDEX_MAX_AGE }?.let { return it.paths }
        val response = try {
            holder.get().getRaw(RawGet.of(listOf("openapi", "v3")))
        } catch (error: KubeException.Api) {
            when {
                error.isForbidden -> throw Unavailable(SchemaUnavailable.Forbidden(INDEX_PATH))
                error.isNotFound -> return null.also { index = Index(null, timeSource.markNow()) }
                else -> throw error
            }
        }
        val paths = KubeDiscoveryPort.parse(response.body).obj("paths").orEmpty()
            .mapNotNull { (path, entry) -> entry.asObjectOrNull()?.string("serverRelativeURL")?.let { path to it } }
            .toMap()
        index = Index(paths, timeSource.markNow())
        return paths
    }

    /** The stored document, when it is the one of [hash]; with a null [hash], whatever is stored. */
    private suspend fun stored(key: String, hash: String?): OpenApiDocument? {
        val stored = cache.get(cluster, documentPath(key))?.takeIf { hash == null || it.etag == hash } ?: return null
        return try {
            parsed(key, stored.body, stored.etag)
        } catch (_: KubeException.Decode) {
            // A store may hold anything; a document that cannot be read is fetched again.
            null
        }
    }

    private suspend fun fetched(key: String, hash: String?): OpenApiDocument {
        val path = documentPath(key)
        val response = try {
            holder.get().getRaw(RawGet.of(path.removePrefix("/").split('/'), hash?.let { listOf("hash" to it) }.orEmpty()))
        } catch (error: KubeException.Api) {
            when {
                error.isForbidden -> throw Unavailable(SchemaUnavailable.Forbidden(path))
                error.isNotFound -> throw Unavailable(null)
                else -> throw error
            }
        }
        if (response.body.size > MAX_DOCUMENT_BYTES) {
            throw Unavailable(SchemaUnavailable.TooLarge(path, response.body.size.toLong(), MAX_DOCUMENT_BYTES.toLong()))
        }
        val document = parsed(key, response.body, hash)
        if (hash == null) fetchedAt[key] = timeSource.markNow()
        // Stored once it could be read, and only its schemas: a third of the bytes, and nothing but schemas on disk.
        OpenApiDocument.schemasOnly(response.body)?.let { cache.put(cluster, path, hash, it) }
        return document
    }

    private suspend fun parsed(key: String, body: ByteArray, hash: String?): OpenApiDocument =
        withContext(parsing) { OpenApiDocument.parse(body, hash) }.also { keep(key, it) }

    /** Documents are large; keep the ones of the kinds the user is looking at. */
    private fun keep(key: String, document: OpenApiDocument) {
        documents.remove(key)
        documents[key] = document
        while (documents.size > KEPT_DOCUMENTS) documents.remove(documents.keys.first())
    }

    private fun documentPath(key: String): String = "$INDEX_PATH/$key"

    private fun documentKey(gvk: GroupVersionKind): String =
        if (gvk.groupKind.isCore) "api/${gvk.version}" else "apis/${gvk.group}/${gvk.version}"

    companion object {
        const val INDEX_PATH = "/openapi/v3"

        /** How long the list of documents is believed without asking again. */
        val INDEX_MAX_AGE: Duration = 60.seconds

        /**
         * The largest document that is read: the store's limit per entry (`SqlHttpCache.MAX_ENTRY_BYTES`). The core
         * group of a large cluster is under 2 MiB; a group version beyond this would cost more memory to parse than one
         * description is worth.
         */
        const val MAX_DOCUMENT_BYTES: Int = 8 * 1024 * 1024

        /** A detail and the object it was opened from; each parsed document holds a few megabytes of heap. */
        const val KEPT_DOCUMENTS = 2
    }
}
