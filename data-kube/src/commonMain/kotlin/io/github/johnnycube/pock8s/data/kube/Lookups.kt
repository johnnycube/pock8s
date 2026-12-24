package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.RawGet
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.NotLookedUp
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RelationLimits
import io.github.johnnycube.pock8s.domain.model.ResourceType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The reads of one relation lookup ([KubeResourcePort.lookup]), within the caps again, whatever the caller asked: the
 * domain plans the same, and this is the gate in front of the cluster. Targets come with the scope of their kind already
 * resolved (no namespace for a cluster-scoped kind). They are taken in order, once each; a name or namespace that is not
 * a Kubernetes name is never sent ([unnamed]); one read per kind and namespace, at most [RelationLimits.MAX_READS], for
 * at most [RelationLimits.MAX_TARGETS] targets. The rest are [over].
 */
internal class Lookups private constructor(
    val reads: Map<Read, List<ObjectRef>>,
    val unnamed: List<ObjectRef>,
    val over: List<ObjectRef>,
) {
    data class Read(val kind: GroupKind, val namespace: String?)

    companion object {
        fun plan(targets: List<ObjectRef>): Lookups {
            val reads = LinkedHashMap<Read, MutableList<ObjectRef>>()
            val unnamed = ArrayList<ObjectRef>()
            val over = ArrayList<ObjectRef>()
            var taken = 0
            for (target in targets.distinct()) {
                val read = Read(target.kind, target.namespace)
                when {
                    !named(target) -> unnamed += target
                    taken < RelationLimits.MAX_TARGETS && (read in reads || reads.size < RelationLimits.MAX_READS) -> {
                        reads.getOrPut(read) { ArrayList() } += target
                        taken++
                    }
                    else -> over += target
                }
            }
            return Lookups(reads, unnamed, over)
        }

        /** No comma, `=` or `/`: a name stands in a field selector and a path as itself and nothing more. */
        private fun named(target: ObjectRef): Boolean =
            OBJECT_NAME.matches(target.name) && target.namespace.let { it == null || NAMESPACE.matches(it) }

        private val OBJECT_NAME = Regex("^[A-Za-z0-9]([A-Za-z0-9._:-]{0,251}[A-Za-z0-9])?$")
        private val NAMESPACE = Regex("^[a-z0-9]([-a-z0-9]{0,61}[a-z0-9])?$")
    }
}

/**
 * One read of a lookup, and the session's short memory of them. A read is a GET of the collection as a Table with
 * `includeObject=None`: its rows carry their cells and no object, so not even a Secret's annotations (where `kubectl
 * apply` keeps the last applied values) are decoded; the names come from the name column. Only a Table is taken: the
 * request accepts nothing else, and an answer that does not begin as the API server writes a Table (`{"kind":"Table"`)
 * is not parsed. An answer larger than
 * [RelationLimits.MAX_READ_BYTES] is not parsed either and its targets are [NotLookedUp.SIZE]; the transport still reads
 * it up to its own limit, as kube-kmp has no limit per request for a list.
 *
 * Answers are kept for [TTL] per kind, namespace and names, at most [ENTRIES] of them, so a detail opened again (back
 * from a relation's target) does not read again at once. An answer that misses a name is kept for [MISSING_TTL] only: the
 * object may be created any moment, and the detail asks again then. A failure to reach the cluster is not kept.
 */
internal class LookupReads(private val holder: ClientHolder, private val auth: AuthContext, private val clock: Clock) {
    private data class Key(val kind: GroupKind, val namespace: String?, val names: Set<String>)

    private class Kept(val at: Instant, val answers: Map<String, LookupAnswer>) {
        val ttl = if (LookupAnswer.NotFound in answers.values) MISSING_TTL else TTL
    }

    private val mutex = Mutex()
    private val kept = LinkedHashMap<Key, Kept>()

    suspend fun read(type: ResourceType, namespace: String?, refs: List<ObjectRef>): Map<ObjectRef, LookupAnswer> {
        val names = refs.mapTo(LinkedHashSet()) { it.name }
        val key = Key(type.groupKind, namespace, names)
        val now = clock.now()
        val remembered = mutex.withLock { kept[key]?.takeIf { now - it.at < it.ttl } }
        val answers = remembered?.answers ?: fetch(type, namespace, names).also { fresh ->
            if (fresh.values.none { it is LookupAnswer.Failed }) {
                mutex.withLock {
                    kept.remove(key)
                    kept[key] = Kept(now, fresh)
                    while (kept.size > ENTRIES) kept.remove(kept.keys.first())
                }
            }
        }
        return refs.associateWith { answers.getValue(it.name) }
    }

    private suspend fun fetch(type: ResourceType, namespace: String?, names: Set<String>): Map<String, LookupAnswer> {
        val query = buildList {
            add("includeObject" to "None")
            val one = names.singleOrNull()
            if (one != null) add("fieldSelector" to "metadata.name=$one") else add("limit" to RelationLimits.PAGE.toString())
        }
        val subject = RequestSubject("list", type.group, type.plural, namespace)
        val outcome = outcomeOf(subject, auth) { holder.get().getRaw(RawGet.of(segments(type, namespace), query, TABLE)) }
        val response = when (outcome) {
            is Outcome.Failure -> {
                val answer =
                    (outcome.failure as? KubeFailure.Forbidden)?.let(LookupAnswer::Forbidden) ?: LookupAnswer.Failed(outcome.failure)
                return names.associateWith { answer }
            }
            is Outcome.Success -> outcome.value
        }
        if (response.body.size > RelationLimits.MAX_READ_BYTES) return names.associateWith { LookupAnswer.NotLooked(NotLookedUp.SIZE) }
        // Never parsed unless it begins as the API server writes a Table (it sends `application/json` for one too): a plain
        // list, which the request does not accept, would carry every object in full.
        val text = response.text()
        if (!TABLE_START.containsMatchIn(text)) return names.associateWith { NO_TABLE }
        val table = try {
            rowsOf(text)
        } catch (error: KubeException.Decode) {
            if (error.overLimit) return names.associateWith { LookupAnswer.NotLooked(NotLookedUp.SIZE) }
            null
        } ?: return names.associateWith { NO_TABLE }
        return names.associateWith {
            when {
                it in table.names -> LookupAnswer.Found
                // A page that ended before the namespace did says nothing about the names it did not hold.
                table.whole -> LookupAnswer.NotFound
                else -> LookupAnswer.NotLooked(NotLookedUp.PAGE)
            }
        }
    }

    private class Names(val names: Set<String>, val whole: Boolean)

    /**
     * The names of a Table's rows from its name column; null when the answer is no Table or has no such column. Throws
     * [KubeException.Decode] when it is no JSON object or past the limits.
     */
    private fun rowsOf(text: String): Names? {
        val raw = KubeObject.parse(text).raw
        if ((raw["kind"] as? JsonPrimitive)?.content != "Table") return null
        val columns = (raw["columnDefinitions"] as? JsonArray).orEmpty().map { (it as? JsonObject)?.get("name") as? JsonPrimitive }
        val column = columns.indexOfFirst { it?.content == "Name" }.takeIf { it >= 0 } ?: return null
        val names = (raw["rows"] as? JsonArray).orEmpty().mapNotNullTo(HashSet()) { row ->
            (((row as? JsonObject)?.get("cells") as? JsonArray)?.getOrNull(column) as? JsonPrimitive)?.takeIf { it.isString }?.content
        }
        val token = ((raw["metadata"] as? JsonObject)?.get("continue") as? JsonPrimitive)?.content
        return Names(names, whole = token.isNullOrEmpty())
    }

    companion object {
        /** Only a Table; a server that cannot render one answers 406, which is a failure of the read. */
        const val TABLE: String = "application/json;as=Table;v=v1;g=meta.k8s.io"

        /** The start of a Table as the API server writes one: its kind first. Anything else is not parsed. */
        private val TABLE_START = Regex("""^\s*\{\s*"kind"\s*:\s*"Table"""")
        val TTL = 30.seconds

        /** Shorter than the least time between two lookups of one detail, so its next one reads. */
        val MISSING_TTL = 2.seconds
        const val ENTRIES: Int = 64
        private val NO_TABLE = LookupAnswer.Failed(KubeFailure.Unexpected("The cluster answered a lookup with something else than a table"))

        /** The collection's path: names, namespaces and the discovery's group, version and plural, as kube-kmp checks them. */
        fun segments(type: ResourceType, namespace: String?): List<String> {
            val api = if (type.group.isEmpty()) listOf("api", type.gvk.version) else listOf("apis", type.group, type.gvk.version)
            val scope = if (type.namespaced && namespace != null) listOf("namespaces", namespace) else emptyList()
            return api + scope + type.plural
        }
    }
}
