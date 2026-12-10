package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.KubeWarning
import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.WriteAnswer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlin.io.encoding.Base64

/**
 * What the channel checks of an update or an apply before it builds anything (M4-1 design 3.9 steps 2 and 3, S2, S7,
 * S9, S13): the request's body is the one rendering of the object, and it names the object the guard confirmed.
 *
 * The body is the read gateway's canonical JSON (`EditTexts` in `data-kube`): the compact text kotlinx.serialization
 * writes for the tree, members in order. The channel never renders it again; it only reads it to see that reading and
 * writing it gives back the very same text, so the library's own serialization of the object (an update's
 * `obj.raw.toString()`) is these bytes as well, and [TicketCheck] compares them with the request's anyway.
 *
 * Pure: no client, no clock.
 */
internal object EditBodies {
    /**
     * How every token of a masked value starts in the editor's text (`EditTexts.MARKER` in `data-kube`). A body that
     * holds it would write a placeholder over a Secret value (S7). The body is canonical, so the marker cannot hide
     * behind a JSON escape.
     */
    const val TOKEN_MARKER: String = "⟪masked:"

    /** Why [request]'s body may not go out as an update or apply of [type]. */
    enum class Refusal {
        /** Not one object, or not the one confirmed: names, subresource, patch type, a standard change, or `force` on an update. */
        SHAPE,

        /** Not JSON, cut by the limits, not the canonical text of its tree, or not text UTF-8 carries as it is. */
        NOT_CANONICAL,

        /** It holds a token of a masked value. */
        TOKEN,

        /** It carries `metadata.managedFields`, which only the server writes. */
        MANAGED_FIELDS,

        /** `apiVersion`, `kind`, name or namespace is not the confirmed object's, or an update lacks its uid or `resourceVersion`. */
        TARGET,
    }

    /** The object [request]'s body holds, or why it may not be sent as an update or apply of [type]. */
    fun check(request: ActionRequest, type: ResourceType): Pair<KubeObject?, Refusal?> {
        val body = request.body
        val shaped = (request.verb == ActionVerb.UPDATE || request.verb == ActionVerb.APPLY) &&
            body != null &&
            request.names.size == 1 &&
            request.subresource == null &&
            request.patchType == null &&
            request.change == null &&
            (!request.force || request.verb == ActionVerb.APPLY)
        if (!shaped || body == null) return null to Refusal.SHAPE
        if (TOKEN_MARKER in body) return null to Refusal.TOKEN
        // Sent as UTF-8: a lone surrogate would go out as `?` while the diff showed it.
        if (body.encodeToByteArray().decodeToString() != body) return null to Refusal.NOT_CANONICAL
        val obj = try {
            KubeObject.parse(body)
        } catch (_: KubeException.Decode) {
            return null to Refusal.NOT_CANONICAL
        }
        if (obj.truncated || obj.raw.toString() != body) return null to Refusal.NOT_CANONICAL
        val metadata = obj.raw["metadata"] as? JsonObject ?: return null to Refusal.TARGET
        if ("managedFields" in metadata) return null to Refusal.MANAGED_FIELDS
        val named = text(obj.raw, "apiVersion") == type.gvk.apiVersion &&
            text(obj.raw, "kind") == request.target.kind &&
            type.gvk.groupKind == request.target &&
            text(metadata, "name") == request.names.single() &&
            // Exactly the confirmed namespace, and none for a cluster-scoped object: the server would take a missing
            // one from the path, but the body is what the user saw.
            text(metadata, "namespace") == request.namespace &&
            (metadata["namespace"] == null) == (request.namespace == null)
        // An update is a compare-and-swap on the object the user opened (S10): its uid stops a write to an object
        // recreated under the name, its version a write over a change made since.
        val pinned = request.verb != ActionVerb.UPDATE ||
            (!text(metadata, "uid").isNullOrEmpty() && !text(metadata, "resourceVersion").isNullOrEmpty())
        return if (named && pinned) obj to null else null to Refusal.TARGET
    }

    /** A string member of [json], or null when it is absent or not a string. */
    private fun text(json: JsonObject, key: String): String? = (json[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}

/**
 * The server's answer to an update or an apply as the domain may see it (M4-1 design 3.6, S8): the object converted to
 * the domain's neutral tree and masked with [SecretMasking] here, before it leaves the channel, each masked value with
 * its fingerprint under the process's key, and the server's warnings as untrusted text.
 *
 * The conversion and the fingerprints are those of the read gateway (`Objects.fields` and `EditTexts.masked` in
 * `data-kube`), duplicated because this module may not depend on that one; `EditAnswerFingerprintsTest` in `data-kube`
 * holds the two to the same fingerprints.
 */
internal object EditAnswers {
    /**
     * The answer as the domain may see it. [sent] holds the values of the Secret the request carried; they and the
     * answer's own are scrubbed from the warnings, which an admission policy may write from the object (M4-1 review M1).
     */
    fun of(
        target: GroupKind,
        answer: KubeObject,
        warnings: List<KubeWarning>,
        truncated: Boolean,
        fingerprints: MaskFingerprints,
        sent: SecretValues,
    ): WriteAnswer {
        val values = sent + SecretValues.of(answer.raw, target)
        return WriteAnswer(
            content = masked(target, answer, fingerprints),
            resourceVersion = answer.resourceVersion,
            warnings = warnings.map { values.scrub(it.text) },
            warningsTruncated = truncated,
        )
    }

    /**
     * [answer] masked as [target]'s, and as a Secret's should the server have answered with one for another target:
     * masking more than needed hides nothing a person needs, masking less leaks.
     */
    fun masked(target: GroupKind, answer: KubeObject, fingerprints: MaskFingerprints): FieldNode.Fields {
        val answered = GroupKind.fromApiVersion(answer.apiVersion.orEmpty(), answer.kind.orEmpty())
        val kind = if (answered == GroupKind.SECRET) GroupKind.SECRET else target
        val masked = SecretMasking.mask(fields(answer.raw), SecretMasking.policyFor(kind))
        return fingerprinted(masked, answer.raw, fingerprints) as FieldNode.Fields
    }

    /**
     * What a masked value's fingerprint is taken of, as the read gateway takes it (`EditTexts.fingerprintOf`): a string's
     * characters, anything else as its compact JSON.
     */
    fun fingerprintOf(value: JsonElement): String = if (value is JsonPrimitive && value.isString) value.content else value.toString()

    private fun fingerprinted(node: FieldNode, raw: JsonElement?, fingerprints: MaskFingerprints): FieldNode = when (node) {
        is FieldNode.Masked -> FieldNode.Masked(node.length, raw?.let { fingerprints.of(fingerprintOf(it)) })
        is FieldNode.Fields -> FieldNode.Fields(
            node.entries.map { Field(it.name, fingerprinted(it.value, (raw as? JsonObject)?.get(it.name), fingerprints)) },
        )
        is FieldNode.Items -> FieldNode.Items(
            node.values.mapIndexed { index, value -> fingerprinted(value, (raw as? JsonArray)?.getOrNull(index), fingerprints) },
        )
        else -> node
    }

    private fun fields(json: JsonObject): FieldNode.Fields =
        FieldNode.Fields(json.entries.map { (name, value) -> Field(name, node(value)) })

    private fun node(json: JsonElement): FieldNode = when (json) {
        is JsonObject -> fields(json)
        is JsonArray -> FieldNode.Items(json.map(::node))
        JsonNull -> FieldNode.Null
        is JsonPrimitive -> when {
            json.isString -> FieldNode.Text(json.content)
            json.booleanOrNull != null -> FieldNode.Bool(json.booleanOrNull == true)
            else -> FieldNode.Numeric(json.content)
        }
    }

    /**
     * The server's refusal of an update or an apply in the domain's words (design 3.9 step 6), or null for every other
     * answer, which the gateway's one mapping names. [error] must already be scrubbed ([SecretValues.scrubbed]).
     *
     * - An update's 409 (other than `AlreadyExists`) is stale: its version or uid is no longer the object's. Causes that
     *   name field managers change nothing, since an update has no `force` to take them over (review L1).
     * - An apply's 409 that names its owners is a field-manager conflict, which `force` may take over; one that names
     *   none is stale only when the configuration carried a `resourceVersion`, else nobody can say what `force` would
     *   take, and it is [ConflictReason.Unlisted] (review L2).
     * - A 422, and an apply whose configuration does not fit the kind's schema (a 500 "failed to create typed patch
     *   object" from a 1.37 server, kube-kmp's `isApplySchemaError`), are invalid (review L3).
     *
     * Text from the cluster stays untrusted; the domain never logs it.
     */
    fun failure(error: KubeException.Api, verb: ActionVerb, versioned: Boolean): KubeFailure? = when {
        !error.isConflict && error.code == CONFLICT -> null
        error.isConflict && verb == ActionVerb.UPDATE -> KubeFailure.Conflict(ConflictReason.Stale)
        error.isConflict && error.isFieldManagerConflict -> KubeFailure.Conflict(
            ConflictReason.FieldManagers(
                error.fieldManagerConflicts.map {
                    FieldManagerConflict(
                        field = it.field,
                        manager = it.manager,
                        // The server names an apiVersion only for an owner that wrote with update or patch; one that
                        // applied has none (kube-kmp's `FieldManagerConflict.apiVersion`). Unknown when the cause could not be read.
                        operation = when {
                            it.apiVersion != null -> "Update"
                            it.manager != null -> "Apply"
                            else -> null
                        },
                        subresource = it.subresource,
                        apiVersion = it.apiVersion,
                    )
                },
            ),
        )
        error.isConflict && versioned -> KubeFailure.Conflict(ConflictReason.Stale)
        error.isConflict -> KubeFailure.Conflict(ConflictReason.Unlisted)
        verb == ActionVerb.APPLY && error.isApplySchemaError -> KubeFailure.Invalid(
            causes(error).ifEmpty { listOf(InvalidCause(null, null, error.status.message)) },
        )
        error.code == INVALID -> KubeFailure.Invalid(causes(error))
        else -> null
    }

    private fun causes(error: KubeException.Api) = error.causes.map { InvalidCause(it.field, it.reason, it.message) }

    private const val CONFLICT = 409
    private const val INVALID = 422
}

/**
 * The values of a Secret an update or an apply carried or got back, in every form an admission policy may quote them
 * (M4-1 review M1): a Kyverno or ValidatingAdmissionPolicy `messageExpression` can put `object.data.password` into a
 * warning, a 422 cause or the status message, and that text reaches the screen. Each `data` value as sent (base64) and
 * decoded, each `stringData` value as sent and base64-encoded, is replaced with [HIDDEN] wherever it stands, longest
 * first. Hiding a short value that also stands in other words hides more than needed, which leaks nothing.
 *
 * Out of reach: a value only the stored object holds (a policy's `oldObject` of a key the edit removed), and one quoted
 * in another encoding than these.
 */
internal class SecretValues private constructor(private val forms: List<String>) {
    operator fun plus(other: SecretValues): SecretValues = SecretValues((forms + other.forms).distinct().sortedByDescending { it.length })

    /** One pass over [text], longest form first, so a short value never matches inside a longer one or the marker. */
    private val pattern: Regex? = forms.takeIf { it.isNotEmpty() }?.joinToString("|") { Regex.escape(it) }?.toRegex()

    fun scrub(text: String): String = pattern?.replace(text) { HIDDEN } ?: text

    private fun scrubOrNull(text: String?): String? = text?.let(::scrub)

    /**
     * [error] with every text the server sent scrubbed: the message and every cause's, and without the warnings of the
     * error answer, which the domain does not carry. The code, reason and details stay, so every mapping reads the
     * same answer; the exception's own message is the status's and so scrubbed too.
     */
    fun scrubbed(error: KubeException.Api): KubeException.Api = if (forms.isEmpty()) {
        error
    } else {
        val status = error.status
        val details = status.details?.let { details ->
            details.copy(causes = details.causes.map { it.copy(message = scrubOrNull(it.message), field = scrubOrNull(it.field)) })
        }
        KubeException.Api(status.copy(message = scrubOrNull(status.message), details = details), error.retryAfterSeconds)
    }

    companion object {
        /** What stands in a cluster's text where a Secret's value stood. */
        const val HIDDEN = "⟪secret value hidden⟫"

        val NONE = SecretValues(emptyList())

        /** The values of [obj] when it is a Secret, or [kind] says it is one; nothing for any other kind. */
        fun of(obj: JsonObject, kind: GroupKind): SecretValues {
            val apiVersion = (obj["apiVersion"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val objKind = (obj["kind"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (kind != GroupKind.SECRET && GroupKind.fromApiVersion(apiVersion, objKind) != GroupKind.SECRET) return NONE
            val forms = strings(obj["data"]).flatMap { listOfNotNull(it, decoded(it)) } +
                strings(obj["stringData"]).flatMap { listOf(it, Base64.encode(it.encodeToByteArray())) }
            return SecretValues(forms.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length })
        }

        private fun strings(map: JsonElement?): List<String> =
            (map as? JsonObject)?.values?.mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content }.orEmpty()

        private fun decoded(value: String): String? = try {
            Base64.decode(value).decodeToString()
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
