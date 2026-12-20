package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ManagedFields
import io.github.johnnycube.kubekmp.yaml.KubeYaml
import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.EditProblem
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.flatMap
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.port.EditPort
import io.github.johnnycube.pock8s.domain.port.SecureRandomBytes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * The process's means to mask an edit: the fingerprint key the write channel masks its answers with too
 * ([fingerprints], one per process, from the graph), and the random source of each opening's nonce.
 */
class EditMasking(val fingerprints: MaskFingerprints, val random: SecureRandomBytes) {
    override fun toString(): String = "EditMasking"
}

/**
 * The read side of the YAML edit (M4-1 design 3.3 and 3.5): opens an object as text with
 * a token for each masked value, checks an edited text, puts the masked values back from the object at the base's
 * `resourceVersion`, and renders the canonical body the dry run sends, the permit binds and the write channel compares
 * byte for byte. It sends no write.
 *
 * No value that [io.github.johnnycube.pock8s.domain.model.SecretMasking] hides leaves this class except inside
 * [PreparedEdit.body]: not in the text, the tree, a problem or an exception. The port keeps nothing between calls, so a
 * draft outlives the session it was opened in (the lock closes sessions): the nonce is read back from the base's
 * text, and the values from the cluster.
 */
internal class KubeEditPort(
    private val holder: ClientHolder,
    private val discovery: DiscoveryPort,
    private val schema: SchemaReader,
    private val masking: EditMasking,
    private val auth: AuthContext,
    /** Where texts are read and written: a 5,000-line object must not hold up the caller's thread. */
    private val work: CoroutineContext,
) : EditPort {
    override suspend fun open(ref: ObjectRef, factory: EditFactory): Outcome<EditBase> = resolve(ref.kind).flatMap { type ->
        // A kind the server does not update has no editor, whatever the user may do.
        if (UPDATE !in type.verbs) return@flatMap Outcome.Failure(NOT_UPDATABLE)
        read(type, ref).flatMap { obj -> base(type, ref, obj, factory) }
    }

    /**
     * [obj], read as [type], as the base the editor and the diff start from: masked with fingerprints, tokens in its text,
     * its owners and list keys. A manifest's apply (M4-8) diffs against the same base, from the one read whose
     * `resourceVersion` its body carries.
     */
    internal suspend fun base(type: ResourceType, ref: ObjectRef, obj: KubeObject, factory: EditFactory): Outcome<EditBase> {
        if (obj.truncated) return Outcome.Success(truncated(type, ref, obj, factory))
        val uid = obj.uid ?: return Outcome.Failure(NO_VERSION)
        val version = obj.resourceVersion ?: return Outcome.Failure(NO_VERSION)
        val raw = withoutManagedFields(obj.raw)
        return outcomeOf(null, auth) {
            val (content, json) = withContext(work) {
                val content = EditTexts.masked(ref.kind, raw, masking.fingerprints)
                val nonce = EditTexts.hex(masking.random.next(EditTexts.NONCE_BYTES))
                val numbers = EditTexts.maskedValues(content).withIndex().associate { (index, entry) -> entry.first to index }
                content to checkNotNull(EditTexts.json(content) { path, _ -> numbers[path]?.let { EditTexts.token(nonce, it) } })
            }
            // Text of the cluster that holds the token's marker outside a masked value would be refused on every
            // save, an unedited one included (TOKEN_MISPLACED): say so now.
            if (withContext(work) { EditTexts.holdsForeignMarker(json, EditTexts.maskedValues(content).map { it.first }.toSet()) }) {
                return@outcomeOf Outcome.Failure(FOREIGN_MARKER)
            }
            val text = withContext(work) { KubeYaml.encode(json) }
            // An object whose text the editor cannot read back (a key past the reader's limits) can never be saved.
            if (!withContext(work) { EditTexts.readsBack(text, json) }) return@outcomeOf Outcome.Failure(UNREADABLE)
            // The schema reads the text as the editor shows it, tokens and all: it never sees a masked value.
            val schemaKeys = advice(ref.kind, json as JsonObject)?.listKeys.orEmpty()
            withContext(work) {
                val entries = ManagedFields.of(obj)
                val keys = EditOwnership.listKeys(obj, entries, schemaKeys)
                Outcome.Success(
                    factory.base(
                        ref = Objects.ref(ref.kind, obj),
                        apiVersion = obj.apiVersion.orEmpty(),
                        uid = uid,
                        resourceVersion = version,
                        text = text,
                        content = content,
                        ownership = EditOwnership.ownership(obj, entries, keys),
                        listKeys = keys,
                        statusSubresource = STATUS in type.subresources,
                    ),
                )
            }
        }.flatMap { it }
    }

    /**
     * The schema's reading of [obj], or none when the reader fails: its list keys and hints are advice, and the strict
     * dry run decides. A cancellation is not a failure of the reader and goes on.
     */
    internal suspend fun advice(kind: GroupKind, obj: JsonObject): SchemaReading? = try {
        schema.read(kind, obj)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** A cut object: neither its text nor its tree, which would carry the cut, only that it cannot be edited (S13). */
    private fun truncated(type: ResourceType, ref: ObjectRef, obj: KubeObject, factory: EditFactory): EditBase = factory.base(
        ref = Objects.ref(ref.kind, obj).takeIf { it.name.isNotEmpty() } ?: ref,
        apiVersion = obj.apiVersion ?: type.gvk.let { if (it.groupKind.isCore) it.version else "${it.group}/${it.version}" },
        uid = obj.uid.orEmpty(),
        resourceVersion = obj.resourceVersion.orEmpty(),
        text = "",
        content = FieldNode.Fields.Empty,
        truncated = true,
    )

    override suspend fun prepare(base: EditBase, text: String, factory: EditFactory): EditPreparation =
        when (val rendered = rendered(base, text)) {
            // The one place an edit is made: from the body and the tree of the same text (domain review L2).
            is Rendered.Body -> EditPreparation.Ready(factory.prepared(base, rendered.body, rendered.content, rendered.hints))
            is Rendered.Not -> rendered.preparation
        }

    /**
     * [text] checked as an edit of [base] and rendered: the canonical body with its masked values put back, the masked
     * tree of the same body and the schema's advice, or why there is none.
     */
    internal suspend fun rendered(base: EditBase, text: String): Rendered {
        if (base.truncated) return Rendered.Not(EditPreparation.Failed(TRUNCATED))
        val checked = when (val check = withContext(work) { EditChecks.check(base, text) }) {
            is EditCheck.Passed -> check
            is EditCheck.Refused -> return Rendered.Not(EditPreparation.Invalid(check.problems))
            EditCheck.NotAnOpening -> return Rendered.Not(EditPreparation.Failed(NOT_AN_OPENING))
        }
        val restored = if (checked.kept.isEmpty()) {
            checked.document
        } else {
            when (val values = restore(base, checked)) {
                is Outcome.Success -> values.value
                is Outcome.Failure -> return Rendered.Not(EditPreparation.Failed(values.failure))
            }
        }
        val body = restored.toString()
        // The channel refuses a body that is not its own canonical form; one that is cut or reads back otherwise is no
        // edit that can be sent (2.3, S13).
        val canonical = runCatching { KubeObject.parse(body) }.getOrNull()
        if (canonical == null || canonical.truncated || canonical.raw.toString() != body) {
            return Rendered.Not(EditPreparation.Failed(NOT_CANONICAL))
        }
        // The body goes out as UTF-8: a lone surrogate (a typed "\ud800") would be sent as `?` while the diff showed it.
        if (body.encodeToByteArray().decodeToString() != body) return Rendered.Not(EditPreparation.Failed(NOT_UTF8))
        val content = withContext(work) { EditTexts.masked(base.ref.kind, restored, masking.fingerprints) }
        // Advice from the text as the user wrote it, tokens and all: the schema never sees a masked value.
        val hints = advice(base.ref.kind, checked.document)?.hints.orEmpty().map { hint ->
            val kind = when (hint.kind) {
                SchemaHint.Kind.UNKNOWN_FIELD -> EditProblem.Kind.UNKNOWN_FIELD
                SchemaHint.Kind.TYPE_MISMATCH -> EditProblem.Kind.TYPE_MISMATCH
            }
            checked.problem(kind, hint.path)
        }
        return Rendered.Body(body, content, hints)
    }

    /**
     * The edited document with each kept token replaced by its value, read now from the object, which must still be at
     * the base's `resourceVersion` (S6): a newer object is a stale conflict, never a source of values, and another
     * object under the same name has nothing to give. Each value must have the fingerprint the base showed.
     */
    private suspend fun restore(base: EditBase, checked: EditCheck.Passed): Outcome<JsonObject> {
        val type = when (val resolved = resolve(base.ref.kind)) {
            is Outcome.Success -> resolved.value
            is Outcome.Failure -> return resolved
        }
        return read(type, base.ref).flatMap { live ->
            when {
                live.truncated -> Outcome.Failure(TRUNCATED)
                live.uid != base.uid -> Outcome.Failure(KubeFailure.Changed(base.ref))
                live.resourceVersion != base.resourceVersion -> Outcome.Failure(STALE)
                else -> {
                    val held = EditTexts.maskedValues(base.content)
                    var document: JsonElement = checked.document
                    for ((path, number) in checked.kept) {
                        val value = EditTexts.at(live.raw, path) ?: return@flatMap Outcome.Failure(STALE)
                        val fingerprint = masking.fingerprints.of(EditTexts.fingerprintOf(value))
                        if (fingerprint != held[number].second.fingerprint) return@flatMap Outcome.Failure(STALE)
                        document = EditTexts.replaced(document, path.steps, value)
                    }
                    Outcome.Success(document as JsonObject)
                }
            }
        }
    }

    override suspend fun render(base: EditBase, content: FieldNode.Fields): Outcome<String> = withContext(work) {
        val opening = EditTexts.opening(base) ?: return@withContext Outcome.Failure(NOT_AN_OPENING)
        // A masked value the base does not hold at that path, with that fingerprint, has no token: it is not rendered.
        val json = EditTexts.json(content) { path, value -> opening.tokenFor(path, value) }
            ?: return@withContext Outcome.Failure(MASKED_VALUE_NOT_HELD)
        outcomeOf(null, auth) { KubeYaml.encode(json) }
    }

    internal suspend fun read(type: ResourceType, ref: ObjectRef): Outcome<KubeObject> {
        val subject = RequestSubject("get", type.group, type.plural, ref.namespace, ref.name, ref = ref)
        return outcomeOf(subject, auth) {
            holder.get().get(KubeResourcePort.resourceRef(type).obj(ref.name, ref.namespace.takeIf { type.namespaced }))
        }
    }

    private suspend fun resolve(kind: GroupKind): Outcome<ResourceType> =
        when (val ready = discovery.catalog().first { it !is DiscoveryState.Loading }) {
            is DiscoveryState.Ready ->
                ready.catalog.find(kind)?.let { Outcome.Success(it) } ?: Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
            is DiscoveryState.Failed -> Outcome.Failure(ready.failure)
            DiscoveryState.Loading -> Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
        }

    private fun withoutManagedFields(raw: JsonObject): JsonObject {
        val metadata = raw["metadata"] as? JsonObject ?: return raw
        if ("managedFields" !in metadata) return raw
        return JsonObject(raw.mapValues { (name, value) -> if (name == "metadata") JsonObject(metadata - "managedFields") else value })
    }

    private companion object {
        const val UPDATE = "update"
        const val STATUS = "status"
        val STALE: KubeFailure = KubeFailure.Conflict(ConflictReason.Stale)
        val NOT_UPDATABLE: KubeFailure = KubeFailure.Unexpected("The cluster does not update objects of this kind")
        val NO_VERSION: KubeFailure = KubeFailure.Unexpected("The object has no uid or resourceVersion to save against")
        val TRUNCATED: KubeFailure = KubeFailure.Unexpected("The object was cut when it was read; saving it would write the cut")
        val NOT_AN_OPENING: KubeFailure = KubeFailure.Unexpected("The edit was not opened from this object's text")
        val NOT_CANONICAL: KubeFailure = KubeFailure.Unexpected("The edited object cannot be sent as it reads")
        val MASKED_VALUE_NOT_HELD: KubeFailure = KubeFailure.Unexpected("A masked value is not the object's at that place")
        val NOT_UTF8: KubeFailure =
            KubeFailure.Unexpected("The edited text holds a character that cannot be sent as UTF-8, such as a lone \\ud800")
        val FOREIGN_MARKER: KubeFailure = KubeFailure.Unexpected(
            "This object contains text the editor uses for hidden values (⟪masked:), so it cannot be edited as text",
        )
        val UNREADABLE: KubeFailure = KubeFailure.Unexpected(
            "This object holds a key or value past the editor's limits (such as a key over 4,096 characters), " +
                "so it cannot be edited as text",
        )
    }
}

/** What the port renders from an edited text, before the domain makes the edit of it. Only [Body.body] holds masked values. */
internal sealed interface Rendered {
    class Body(val body: String, val content: FieldNode.Fields, val hints: List<EditProblem>) : Rendered {
        override fun toString(): String = "Body(${body.length} chars, ${hints.size} hints)"
    }

    class Not(val preparation: EditPreparation) : Rendered {
        override fun toString(): String = "Not($preparation)"
    }
}
