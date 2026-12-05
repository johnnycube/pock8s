package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.RawGet
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FieldSchema
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.SchemaPort
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

/**
 * Field descriptions from the server's OpenAPI v3 documents, one document per group version.
 *
 * `/openapi/v3` lists each group version with a URL that carries a content hash. The hash is stored as the cached
 * document's version, so a document is fetched again only when the server's schema changed, and an unchanged one comes
 * from the store without a request. A server without OpenAPI v3 (before 1.27 it was opt-in) has no schema: `null`.
 */
internal class KubeSchemaPort(
    private val holder: ClientHolder,
    private val cache: ApiDocumentCache,
    private val cluster: ClusterId,
    private val auth: AuthContext,
) : SchemaPort {
    private val mutex = Mutex()
    private var paths: Map<String, String>? = null
    private val parsed = LinkedHashMap<String, JsonObject>()

    override suspend fun schema(gvk: GroupVersionKind): Outcome<FieldSchema?> = mutex.withLock {
        outcomeOf(RequestSubject("get", "", "openapi", null), auth) {
            val key = if (gvk.groupKind.isCore) "api/${gvk.version}" else "apis/${gvk.group}/${gvk.version}"
            val url = index()?.get(key) ?: return@outcomeOf null
            val document = document(key, url) ?: return@outcomeOf null
            OpenApiSchemas.find(document, gvk)
        }
    }

    /** The paths of `/openapi/v3`, or null when the server has none. */
    private suspend fun index(): Map<String, String>? {
        paths?.let { return it }
        val response = try {
            holder.get().getRaw(RawGet.of(listOf("openapi", "v3")))
        } catch (error: KubeException.Api) {
            if (error.isNotFound) return null else throw error
        }
        val listed = KubeDiscoveryPort.parse(response.body).obj("paths") ?: return null
        return listed.mapNotNull { (path, entry) -> entry.asObjectOrNull()?.string("serverRelativeURL")?.let { path to it } }.toMap()
            .also { paths = it }
    }

    private suspend fun document(key: String, url: String): JsonObject? {
        parsed[key]?.let { return it }
        val path = url.substringBefore('?')
        val hash = url.substringAfter("hash=", "").substringBefore('&').takeIf { it.isNotEmpty() }
        val stored = cache.get(cluster, path)?.takeIf { hash != null && it.etag == hash }
        val body = stored?.body ?: run {
            val query = hash?.let { listOf("hash" to it) }.orEmpty()
            val response = try {
                holder.get().getRaw(RawGet.of(path.removePrefix("/").split('/'), query))
            } catch (error: KubeException.Api) {
                if (error.isNotFound) return null else throw error
            }
            cache.put(cluster, path, hash, response.body)
            response.body
        }
        val document = KubeDiscoveryPort.parse(body)
        // Documents are large; keep the few the user is looking at.
        if (parsed.size >= KEPT_DOCUMENTS) parsed.remove(parsed.keys.first())
        parsed[key] = document
        return document
    }

    private companion object {
        const val KEPT_DOCUMENTS = 4
    }
}

/** Reduces an OpenAPI v3 document to the [FieldSchema] of one kind. */
internal object OpenApiSchemas {
    /** Deep enough for every field a detail view shows; recursive types (CRD validation schemas) stop here. */
    private const val MAX_DEPTH = 12
    private const val REF_PREFIX = "#/components/schemas/"

    fun find(document: JsonObject, gvk: GroupVersionKind): FieldSchema? {
        val schemas = document.obj("components")?.obj("schemas") ?: return null
        val match = schemas.values.firstNotNullOfOrNull { element ->
            val schema = element.asObjectOrNull() ?: return@firstNotNullOfOrNull null
            val kinds = schema.array("x-kubernetes-group-version-kind").orEmpty().mapNotNull { it.asObjectOrNull() }
            schema.takeIf {
                kinds.any { kind ->
                    kind.string("group").orEmpty() == gvk.group && kind.string("version") == gvk.version && kind.string("kind") == gvk.kind
                }
            }
        } ?: return null
        return convert(match, schemas, depth = 0, visiting = emptySet())
    }

    private fun convert(schema: JsonObject, schemas: JsonObject, depth: Int, visiting: Set<String>): FieldSchema {
        val ref = reference(schema)
        val description = schema.string("description")
        if (ref != null) {
            val target = schemas.obj(ref)
            if (target == null || ref in visiting || depth >= MAX_DEPTH) return FieldSchema(description = description)
            val resolved = convert(target, schemas, depth, visiting + ref)
            return if (description != null) resolved.copy(description = description) else resolved
        }
        if (depth >= MAX_DEPTH) return FieldSchema(type = schema.string("type"), description = description)
        return FieldSchema(
            type = schema.string("type"),
            description = description,
            properties = schema.obj("properties")?.mapNotNull { (name, value) ->
                value.asObjectOrNull()?.let { name to convert(it, schemas, depth + 1, visiting) }
            }?.toMap().orEmpty(),
            items = schema.obj("items")?.let { convert(it, schemas, depth + 1, visiting) },
            required = schema.stringList("required").toSet(),
        )
    }

    /** `$ref`, or the single `$ref` of an `allOf`, which is how v3 attaches a description to a referenced type. */
    private fun reference(schema: JsonObject): String? {
        val direct = schema.string("\$ref") ?: schema.array("allOf")?.singleOrNull()?.asObjectOrNull()?.string("\$ref")
        return direct?.takeIf { it.startsWith(REF_PREFIX) }?.removePrefix(REF_PREFIX)
    }
}
