package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.FieldsLeft
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListKeys
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestProblem.Kind
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PreparedManifest
import io.github.johnnycube.pock8s.domain.model.SealFactory
import io.github.johnnycube.pock8s.domain.model.SealedValues
import io.github.johnnycube.pock8s.domain.model.ServerFieldsRemoved
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.port.ManifestPort
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.CoroutineContext
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The read side of applying a manifest (M4-8 design, sections 3 and 4; step A2). It reads a pasted or opened text into
 * its objects and checks each against the cluster's discovery, prepares one object for its dry run, and takes fields out
 * of the text for "Leave those fields to their owners" and "Remove the server's fields". It sends no write.
 *
 * - The text is bounded before the reader sees it (512 KiB, 100 objects, the library's depth and alias bounds), and
 *   each body by its size before it is written (1 MiB), so an alias repeated many times cannot blow up.
 * - Problems name a line, a column and a field, never a value; failures are fixed sentences.
 * - [prepare] reads the object once, right before it renders the body: the live `resourceVersion` the body carries is
 *   that read's, the one the diff's base shows. A new object's body carries none.
 * - A Secret's `data` and `stringData` values are sealed at entry ([seal], step A6) and put back into the body
 *   alone ([prepare]); one typed into the text is refused. No problem, tree or reading of this port holds a value.
 * - A kind that a CustomResourceDefinition of the same text defines, unknown to the cluster's discovery, makes [read]
 *   refresh discovery and check again: after that CRD was applied, its kind is served. Once per CRD name in the session
 *   (review M2), so a text that keeps an unapplied CRD, or a CRD of a kind no cluster will serve, costs no discovery on
 *   every read, and never within [MIN_REFRESH_INTERVAL] of the last refresh, so typing a CRD's name letter by letter is
 *   not a refresh per letter. After [definitionApplied] names the CRD, its name stays refreshable, at that pace, until
 *   its kind is served or [APPLIED_WINDOW] passed: the server serves the kind only once it established the CRD, which
 *   can take longer than one refresh (A2 re-review). [prepare] never refreshes it.
 */
internal class KubeManifestPort(
    private val discovery: DiscoveryPort,
    /** The edit port of the same session: the existing object is read and made the diff's base exactly as the editor's. */
    private val edits: KubeEditPort,
    private val masking: EditMasking,
    /** Where texts are read: 512 KiB must not hold up the caller's thread. */
    private val work: CoroutineContext,
    /** The session's monotonic time, which paces the refreshes. */
    private val time: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : ManifestPort {
    /** The CRD names a read refreshed discovery for in this session. */
    private val refreshedFor = mutableSetOf<String>()

    /** The CRDs [definitionApplied] named, each with when; dropped once [APPLIED_WINDOW] passed. */
    private val applied = mutableMapOf<String, ComparableTimeMark>()

    /** When a read last refreshed discovery, or null when the next may refresh at once. */
    private var lastRefresh: ComparableTimeMark? = null
    private val refreshing = Mutex()

    override suspend fun seal(
        text: String,
        factory: SealFactory,
        extending: SealedValues?,
        inEditor: Boolean,
    ): ManifestSealing = withContext(
        work,
    ) {
        val nonce = extending?.nonce ?: EditTexts.hex(masking.random.next(EditTexts.NONCE_BYTES))
        when (val result = SecretSealing.seal(text, nonce, firstNumber = extending?.size ?: 0, inEditor = inEditor)) {
            SecretSealing.Result.Unchanged -> ManifestSealing.Sealed(text, null)
            is SecretSealing.Result.Sealed -> {
                val made = if (extending != null) factory.extended(extending, result.values) else factory.sealed(nonce, result.values)
                if (made ==
                    null
                ) {
                    ManifestSealing.Refused(ManifestProblem(Kind.SEALED_VALUES_DROPPED))
                } else {
                    ManifestSealing.Sealed(result.text, made)
                }
            }
            is SecretSealing.Result.Refused -> ManifestSealing.Refused(result.problem)
        }
    }

    override suspend fun read(
        text: String,
        defaultNamespace: String?,
        sealed: SealedValues?,
        factory: EditFactory,
    ): Outcome<ManifestReading> {
        val objects = when (val split = split(text)) {
            is Split.Objects -> split.objects
            is Split.Refused -> return Outcome.Success(factory.manifestReading(text, defaultNamespace, emptyList(), listOf(split.problem)))
        }
        val checked = when (val outcome = checked(objects, defaultNamespace, refresh = true, sealed, factory)) {
            is Outcome.Success -> outcome.value
            is Outcome.Failure -> return outcome
        }
        val repeated = if (sealed == null) emptyMap() else withContext(work) { repeatsOf(text, checked, sealed, factory) }
        val documents = checked.mapIndexed { index, one ->
            // The Namespace of the same text the object stands in: a dry run's "namespace not found" then names it.
            val namespace = one.target?.namespace
            val namespaceDocument = namespace?.let { name ->
                checked.indexOfFirst { it.apiVersion == "v1" && it.target?.kind == GroupKind.NAMESPACE && it.target.name == name }
                    .takeIf { it >= 0 }
            }
            factory.manifestDocument(
                text = text,
                defaultNamespace = defaultNamespace,
                index = index,
                lines = one.source.lines,
                apiVersion = one.apiVersion,
                target = one.target,
                namespaceFromDefault = one.namespaceFromDefault,
                problems = one.problems + repeated[index].orEmpty(),
                namespaceDocument = namespaceDocument,
                sealed = sealed,
                sealedValues = one.sealed,
            )
        }
        return Outcome.Success(factory.manifestReading(text, defaultNamespace, documents))
    }

    /**
     * Where a sealed value also stands in clear in [text] (A6 review, item 3), as a hint at each place, by the document it
     * stands in (the Secret's when it stands between documents): at most [REPEATS_SHOWN], the last of them with how many
     * more there are. Each names the Secret's document, never the value.
     */
    private fun repeatsOf(
        text: String,
        checked: List<CheckedObject>,
        sealed: SealedValues,
        factory: EditFactory,
    ): Map<Int, List<ManifestProblem>> {
        val repeats = SecretSealing.repeats(ManifestTexts.withoutBom(text), sealed, factory)
        if (repeats.isEmpty()) return emptyMap()
        val secretOf = HashMap<Int, Int>()
        checked.forEachIndexed { index, one -> one.sealed.forEach { secretOf[it.number] = index } }
        val shown = repeats.take(REPEATS_SHOWN)
        val result = HashMap<Int, MutableList<ManifestProblem>>()
        shown.forEachIndexed { at, repeat ->
            val secret = secretOf[repeat.number]
            val place = checked.indexOfFirst { repeat.line in it.source.lines }.takeIf { it >= 0 } ?: secret ?: 0
            val more = if (at == shown.lastIndex && repeats.size > shown.size) repeats.size - shown.size else null
            result.getOrPut(place) { mutableListOf() } +=
                ManifestProblem(Kind.SEALED_VALUE_REPEATED, repeat.line, repeat.column, document = secret, count = more)
        }
        return result
    }

    override suspend fun prepare(document: ManifestDocument, factory: EditFactory): ManifestPreparation =
        when (val rendered = rendered(document, factory)) {
            is RenderedManifest.Body -> ManifestPreparation.Ready(rendered.manifest)
            is RenderedManifest.Not -> rendered.preparation
        }

    /** [document] prepared, its body beside the manifest the domain gets, for this module's tests: the body is the domain's. */
    internal suspend fun rendered(document: ManifestDocument, factory: EditFactory): RenderedManifest {
        fun not(preparation: ManifestPreparation) = RenderedManifest.Not(preparation)
        // Checked again on its own text and on discovery as it is now: a document is data the screen holds.
        val objects = when (val split = split(document.text)) {
            is Split.Objects -> split.objects
            is Split.Refused -> return not(ManifestPreparation.Invalid(listOf(split.problem)))
        }
        val checked = when (val outcome = checked(objects, document.defaultNamespace, refresh = false, document.sealed, factory)) {
            is Outcome.Success -> outcome.value
            is Outcome.Failure -> return not(ManifestPreparation.Failed(outcome.failure))
        }
        val mine = checked.getOrNull(document.index)
        if (mine == null || mine.target != document.target || mine.apiVersion != document.apiVersion ||
            mine.namespaceFromDefault != document.namespaceFromDefault || mine.source.lines != document.lines ||
            mine.sealed != document.sealedValues
        ) {
            return not(ManifestPreparation.Invalid(listOf(ManifestProblem(Kind.IDENTITY_CHANGED))))
        }
        if (!mine.ready) return not(ManifestPreparation.Invalid(mine.problems.filter { it.kind.blocking }))
        val type = checkNotNull(mine.type)
        val target = checkNotNull(mine.target)
        val apiVersion = checkNotNull(mine.apiVersion)
        val root = mine.source.element as JsonObject

        // The one read: its object is the diff's base and its resourceVersion the body's (design 4.1, 4.2).
        val live: EditBase? = when (val read = edits.read(type, target)) {
            is Outcome.Success -> when (val base = edits.base(type, target, read.value, factory)) {
                is Outcome.Success -> base.value
                is Outcome.Failure -> return not(ManifestPreparation.Failed(base.failure))
            }
            is Outcome.Failure -> when (read.failure) {
                is KubeFailure.NotFound -> null
                KubeFailures.OVER_LIMIT -> return not(ManifestPreparation.Invalid(listOf(ManifestProblem(Kind.LIVE_OBJECT_CUT))))
                else -> return not(ManifestPreparation.Failed(read.failure))
            }
        }

        // The sealed values go back here, into the body alone (A6): the text, the problems and the hints keep the tokens.
        val unsealed = SecretSealing.restored(root, mine.sealed, document.sealed, factory)
            ?: return not(ManifestPreparation.Invalid(listOf(ManifestTexts.problem(Kind.SEALED_VALUES_DROPPED, mine.source))))
        val rendered = body(unsealed, target.namespace.takeIf { mine.namespaceFromDefault }, live?.resourceVersion)
        if (ManifestChecks.bodySize(rendered) > ManifestTexts.MAX_BODY_BYTES) {
            return not(ManifestPreparation.Invalid(listOf(ManifestTexts.problem(Kind.BODY_TOO_LARGE, mine.source))))
        }
        val body = withContext(work) { rendered.toString() }
        // The channel refuses a body that is not its own canonical form; one past the limits or that reads back otherwise is no
        // apply that can be sent (M4-1 2.3, S13). UTF-8 must carry every character as the diff shows it.
        val canonical = runCatching { KubeObject.parse(body) }.getOrNull()
        if (canonical == null || canonical.raw.toString() != body) {
            return not(ManifestPreparation.Failed(NOT_CANONICAL))
        }
        if (body.encodeToByteArray().decodeToString() != body) return not(ManifestPreparation.Failed(NOT_UTF8))
        if (body.encodeToByteArray().size > ManifestTexts.MAX_BODY_BYTES) {
            return not(ManifestPreparation.Invalid(listOf(ManifestTexts.problem(Kind.BODY_TOO_LARGE, mine.source))))
        }
        val content = withContext(work) { EditTexts.masked(target.kind, rendered, masking.fingerprints) }
        // The schema of the preferred version only: advice for another version would name fields that version has.
        val reading = if (type.preferred) edits.advice(target.kind, root) else null
        val hints = reading?.hints.orEmpty().map { hint ->
            val kind = when (hint.kind) {
                SchemaHint.Kind.UNKNOWN_FIELD -> Kind.UNKNOWN_FIELD
                SchemaHint.Kind.TYPE_MISMATCH -> Kind.TYPE_MISMATCH
            }
            ManifestTexts.problem(kind, mine.source, hint.path)
        }
        val keys = ListKeys(reading?.listKeys.orEmpty().filterValues { it.isNotEmpty() } + live?.listKeys?.byList.orEmpty())
        val manifest = factory.manifest(
            document = document,
            apiVersion = apiVersion,
            ref = target,
            live = live,
            body = body,
            content = content,
            listKeys = keys,
            statusSubresource = STATUS in type.subresources,
            hints = hints,
        )
        return RenderedManifest.Body(body, manifest)
    }

    override suspend fun leave(document: ManifestDocument, fields: List<FieldManagerConflict>): Outcome<FieldsLeft> = withContext(work) {
        val cutter = cutter(document.text) ?: return@withContext Outcome.Failure(NOT_A_MANIFEST)
        val obj = cutter.objects.getOrNull(document.index)?.element as? JsonObject
        if (obj == null || !names(obj, document)) return@withContext Outcome.Failure(NOT_THE_DOCUMENT)
        val byField = fields.groupBy { it.field }
        val placed = byField.keys.associateWith { field ->
            field?.let { ManifestFieldPaths.resolve(it, obj) }?.takeIf { cutter.cuttable(document.index, it) }
        }
        val paths = placed.values.filterNotNull().distinct()
        // All at once; when the text refuses that, one field at a time: each that goes alone goes, the rest is listed.
        val together = paths.isNotEmpty() && cutter.cut(paths.map { document.index to it })
        val unplaced = byField.flatMap { (field, conflicts) ->
            val path = placed[field]
            when {
                path == null -> conflicts
                together -> emptyList()
                else -> {
                    val current = cutter.objects[document.index].element as JsonObject
                    val again = field?.let { ManifestFieldPaths.resolve(it, current) }
                    if (again != null && cutter.cut(listOf(document.index to again))) emptyList() else conflicts
                }
            }
        }
        Outcome.Success(FieldsLeft(cutter.text, cutter.removed, unplaced))
    }

    override suspend fun withoutServerFields(text: String): Outcome<ServerFieldsRemoved> = withContext(work) {
        val cutter = cutter(text) ?: return@withContext Outcome.Success(ServerFieldsRemoved(text, emptyList(), emptyList()))
        fun fields(index: Int) = (cutter.objects[index].element as? JsonObject)?.let(ManifestChecks::serverFields).orEmpty()
            .filter { cutter.cuttable(index, it) }
            .map { index to it }
        if (cutter.objects.size <= ManifestTexts.MAX_OBJECTS && !cutter.cut(cutter.objects.indices.flatMap(::fields))) {
            // The text refused them all at once: object by object, then field by field.
            for (index in cutter.objects.indices) {
                if (!cutter.cut(fields(index))) fields(index).forEach { cutter.cut(listOf(it)) }
            }
        }
        val left = cutter.objects.flatMap { obj ->
            (obj.element as? JsonObject)?.let(ManifestChecks::serverFields).orEmpty().map {
                ManifestTexts.problem(Kind.SERVER_FIELD, obj, it)
            }
        }
        Outcome.Success(ServerFieldsRemoved(cutter.text, cutter.removed, left))
    }

    private fun cutter(text: String): ManifestCutter? = try {
        ManifestCutter(text)
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Whether [obj] is the object [document] names: the text was read into it. */
    private fun names(obj: JsonObject, document: ManifestDocument): Boolean {
        val metadata = obj["metadata"] as? JsonObject
        return ManifestTexts.text(obj["apiVersion"]) == document.apiVersion &&
            ManifestTexts.text(obj["kind"]) == document.target?.kind?.kind &&
            ManifestTexts.text(metadata?.get("name")) == document.target?.name
    }

    private sealed interface Split {
        class Objects(val objects: List<ManifestObject>) : Split

        class Refused(val problem: ManifestProblem) : Split
    }

    private suspend fun split(text: String): Split = withContext(work) {
        when (val decoded = ManifestTexts.decode(text)) {
            is ManifestTexts.Decoded.Refused -> Split.Refused(decoded.problem)
            is ManifestTexts.Decoded.Stream -> {
                val objects = ManifestTexts.objects(decoded)
                if (objects.size >
                    ManifestTexts.MAX_OBJECTS
                ) {
                    Split.Refused(ManifestProblem(Kind.TOO_MANY_DOCUMENTS))
                } else {
                    Split.Objects(objects)
                }
            }
        }
    }

    override suspend fun definitionApplied(name: String) {
        refreshing.withLock {
            applied[name] = time.markNow()
            // An apply is the user's step, not a keystroke: the next read may look at once.
            lastRefresh = null
        }
    }

    /**
     * [objects] checked against discovery. With [refresh], a kind unknown to it that a CRD of the same text defines may
     * be served since that CRD was applied: discovery is asked again, once per CRD name in the session and for a while
     * after [definitionApplied] named it, never twice within [MIN_REFRESH_INTERVAL], and the objects checked again
     * (design 3.3, review M2, A2 re-review).
     */
    private suspend fun checked(
        objects: List<ManifestObject>,
        defaultNamespace: String?,
        refresh: Boolean,
        sealed: SealedValues?,
        factory: EditFactory,
    ): Outcome<List<CheckedObject>> {
        val catalog = when (val first = catalog()) {
            is Outcome.Success -> first.value
            is Outcome.Failure -> return first
        }
        val checked = withContext(work) { ManifestChecks.check(objects, catalog, defaultNamespace, sealed, factory) }
        if (!refresh) return Outcome.Success(checked)
        val awaited = checked.flatMap { one -> one.problems.filter { it.kind == Kind.UNKNOWN_KIND }.mapNotNull { it.document } }
            .map { definition -> crdName(objects[definition]) }
            .toSet()
        if (awaited.isEmpty() || !refreshDue(awaited)) return Outcome.Success(checked)
        discovery.refresh()
        val refreshed = when (val again = catalog()) {
            is Outcome.Success -> again.value
            is Outcome.Failure -> return again
        }
        return Outcome.Success(withContext(work) { ManifestChecks.check(objects, refreshed, defaultNamespace, sealed, factory) })
    }

    /**
     * Whether a read that waits for the CRDs [awaited] refreshes discovery now, and if so, noted as done: a name not
     * refreshed for yet in this session, or one [definitionApplied] named less than [APPLIED_WINDOW] ago, and the last
     * refresh at least [MIN_REFRESH_INTERVAL] ago. A name skipped as too soon stays new, for a later read.
     */
    private suspend fun refreshDue(awaited: Set<String>): Boolean = refreshing.withLock {
        val now = time.markNow()
        applied.values.removeAll { now - it > APPLIED_WINDOW }
        val fresh = awaited - refreshedFor
        val wanted = fresh.isNotEmpty() || awaited.any { it in applied }
        val last = lastRefresh
        if (!wanted || (last != null && now - last < MIN_REFRESH_INTERVAL)) return@withLock false
        refreshedFor += fresh
        lastRefresh = now
        true
    }

    /** The name a CRD document goes by, `metadata.name` (`widgets.example.com`), or its place when it names none. */
    private fun crdName(definition: ManifestObject): String =
        ManifestTexts.text(((definition.element as? JsonObject)?.get("metadata") as? JsonObject)?.get("name"))
            ?: "#${definition.stream}${definition.prefix}"

    private suspend fun catalog(): Outcome<KindCatalog> = when (val state = discovery.catalog().first { it !is DiscoveryState.Loading }) {
        is DiscoveryState.Ready -> Outcome.Success(state.catalog)
        is DiscoveryState.Failed -> Outcome.Failure(state.failure)
        DiscoveryState.Loading -> Outcome.Failure(KubeFailure.Unexpected("The cluster's kinds are not known yet"))
    }

    override fun toString(): String = "KubeManifestPort"

    internal companion object {
        private const val STATUS = "status"

        /** The places of a sealed value's repeats a reading lists; the last says how many more (A6 review, item 3). */
        const val REPEATS_SHOWN = 20

        /** The least time between two refreshes of discovery a read asks for. */
        val MIN_REFRESH_INTERVAL: Duration = 3.seconds

        /** How long after [definitionApplied] a CRD's name stays refreshable while its kind is not served. */
        val APPLIED_WINDOW: Duration = 60.seconds

        val NOT_CANONICAL: KubeFailure = KubeFailure.Unexpected("The object cannot be sent as it reads")
        val NOT_UTF8: KubeFailure =
            KubeFailure.Unexpected("The manifest holds a character that cannot be sent as UTF-8, such as a lone \\ud800")
        val NOT_A_MANIFEST: KubeFailure = KubeFailure.Unexpected("The manifest's text cannot be read")
        val NOT_THE_DOCUMENT: KubeFailure = KubeFailure.Unexpected("The manifest's text no longer holds this object")

        /**
         * The body of the apply (design 4.2): the object as decoded, with [namespace] put in after the name where the
         * manifest names none, and [resourceVersion], the live object's, after the name and namespace, as kubectl writes
         * it. Nothing else changes, and nothing is added for a new object.
         */
        fun body(root: JsonObject, namespace: String?, resourceVersion: String?): JsonObject {
            if (namespace == null && resourceVersion == null) return root
            val metadata = root.getValue("metadata") as JsonObject
            val entries = LinkedHashMap<String, JsonElement>()
            val keys = metadata.keys.toList()
            val after = keys.indexOf("name").coerceAtLeast(keys.indexOf("namespace"))
            keys.forEachIndexed { index, key ->
                entries[key] = metadata.getValue(key)
                if (key == "name" && namespace != null) entries["namespace"] = JsonPrimitive(namespace)
                if (index == after && resourceVersion != null) entries["resourceVersion"] = JsonPrimitive(resourceVersion)
            }
            return JsonObject(root.mapValues { (key, value) -> if (key == "metadata") JsonObject(entries) else value })
        }
    }
}

/** What the port renders for one document, before the domain gets it. Only [Body.body] is the body. */
internal sealed interface RenderedManifest {
    class Body(val body: String, val manifest: PreparedManifest) : RenderedManifest {
        override fun toString(): String = "Body(${body.length} chars)"
    }

    class Not(val preparation: ManifestPreparation) : RenderedManifest {
        override fun toString(): String = "Not($preparation)"
    }
}
