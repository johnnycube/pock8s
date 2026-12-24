package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.KubeStatus
import io.github.johnnycube.kubekmp.core.KubeWarning
import io.github.johnnycube.kubekmp.core.StatusCause
import io.github.johnnycube.kubekmp.core.StatusCauseReasons
import io.github.johnnycube.kubekmp.core.StatusDetails
import io.github.johnnycube.kubekmp.core.UnauthenticatedReason
import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.AnswerManager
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
import io.github.johnnycube.pock8s.domain.model.serverText
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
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
            // Over a Secret that exists a warning may quote what only the stored object holds, which no scrub finds: it is
            // hidden whole, as a refusal's text is (A3 review, decided for M4-8 A6). A create keeps the scrubbed warning.
            warnings = warnings.map { if (values.stored) SecretValues.HIDDEN_WARNING else values.scrub(it.text) },
            warningsTruncated = truncated,
            managers = managers(answer.raw),
        )
    }

    /**
     * The managers of [raw]'s `metadata.managedFields`, by name and operation only (M4-8 review H1): taken before the
     * masking drops them, without a field set or a value, each once, bounded in number and length. The domain tells by
     * them whether a dry-run apply of a new object met an object someone else made.
     */
    fun managers(raw: JsonObject): List<AnswerManager> {
        val entries = (raw["metadata"] as? JsonObject)?.get("managedFields") as? JsonArray ?: return emptyList()
        return entries.asSequence()
            .mapNotNull { it as? JsonObject }
            .map { entry ->
                AnswerManager(
                    text(entry, "manager").orEmpty().take(AnswerManager.MAX_NAME_LENGTH),
                    text(entry, "operation")?.take(AnswerManager.MAX_NAME_LENGTH),
                )
            }
            .distinct()
            .take(AnswerManager.MAX_MANAGERS)
            .toList()
    }

    private fun text(json: JsonObject, key: String): String? = (json[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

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
     * - An apply's 409 whose causes are all field managers' and all name a field is a field-manager conflict, which
     *   `force` may take over. One with a cause of another kind or one that names no field fails closed: `force` would
     *   take over a field nobody was shown (B1), so it is stale when the configuration carried a non-empty
     *   `resourceVersion`, else [ConflictReason.Unlisted], and offers no `force` (review L2, A3 re-check).
     * - A 422, and an apply whose configuration does not fit the kind's schema (a 500 "failed to create typed patch
     *   object" from a 1.37 server, kube-kmp's `isApplySchemaError`), are invalid (review L3).
     *
     * Text from the cluster stays untrusted; the domain never logs it.
     */
    fun failure(error: KubeException.Api, verb: ActionVerb, versioned: Boolean): KubeFailure? = when {
        !error.isConflict && error.code == CONFLICT -> null
        error.isConflict && verb == ActionVerb.UPDATE -> KubeFailure.Conflict(ConflictReason.Stale)
        // Only a list in which every cause is a field manager's and names its field says all that `force` would take
        // over (A3 re-check, B1 review): a cause of another kind, or one without a field, fails closed.
        error.isConflict && error.fieldManagerConflicts.isNotEmpty() &&
            error.causes.size == error.fieldManagerConflicts.size && error.fieldManagerConflicts.all { it.field != null } ->
            KubeFailure.Conflict(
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
            causesOf(error),
        )
        error.code == INVALID -> KubeFailure.Invalid(causesOf(error))
        else -> null
    }

    private fun causesOf(error: KubeException.Api): List<InvalidCause> =
        error.causes.asInvalid().ifEmpty { listOf(InvalidCause(null, null, error.status.message?.serverText())) }

    private const val CONFLICT = 409
    private const val INVALID = 422
}

/** The cause as the domain carries it, each text cut to the longest a screen gets (review finding M16). */
private fun StatusCause.asInvalid() = InvalidCause(field?.serverText(), reason?.serverText(), message?.serverText())

/** At most [MAX_INVALID_CAUSES] of them, as many as a screen lists. Of a longer list the last one says how many are left out. */
private fun List<StatusCause>.asInvalid(): List<InvalidCause> {
    if (size <= MAX_INVALID_CAUSES) return map { it.asInvalid() }
    val named = MAX_INVALID_CAUSES - 1
    return take(named).map { it.asInvalid() } + InvalidCause(null, "\u2026", "and ${size - named} more")
}

internal const val MAX_INVALID_CAUSES = 50

/**
 * A refusal by a webhook or an admission policy, for every write and every kind (M4-8 A4b; decided 12 December 2026):
 * one refusal with the server's words, whatever its status. The API server starts the message of each with fixed words
 * ([SecretValues.byAdmission]): `admission webhook "<name>" denied the request:` or `ValidatingAdmissionPolicy '<name>'
 * with binding '<binding>' denied request:`, maybe after `<resource> "<name>" is forbidden: `. Read by its code alone
 * such a refusal says something else: a 403 "no permission" (as if RBAC were missing), a 409 "the object changed" or a
 * field-manager conflict (which would offer `force`), a 422 the causes without the webhook's name, or nothing at all.
 *
 * Only a 4xx is a refusal here: a 5xx with these words leaves open whether the write was stored, as every 5xx of a write
 * does, so it stays unknown. The words are read from the server's own answer, before the scrub of a Secret's values;
 * what the domain gets is the scrubbed one ([shown]), so a Secret that exists shows the prefix and no more.
 */
internal object Admission {
    /**
     * [raw] as the domain's refusal, with the text of [shown], when admission refused it ([SecretValues.byAdmission]: a
     * webhook, a policy, or a 403 that is not RBAC's); null otherwise. Only a webhook's or a policy's is told as
     * admission control's ([KubeFailure.AdmissionDenied.byWebhookOrPolicy]); it is judged on [raw] alone, never on a text
     * the scrub left.
     */
    fun denial(raw: KubeException.Api, shown: KubeException.Api = raw): KubeFailure.AdmissionDenied? {
        if (raw.code !in REFUSALS || !SecretValues.byAdmission(raw)) return null
        val causes = shown.causes.asInvalid()
        val message = shown.status.message.orEmpty().serverText()
        return KubeFailure.AdmissionDenied(raw.code, message, causes, SecretValues.byWebhookOrPolicy(raw))
    }

    /**
     * The server's own answer inside kube-kmp's [KubeException.Unauthenticated], when that 401 came from a webhook (M4-8
     * A5): a webhook may deny with any code, 401 included (k3s 1.37 passes a webhook's `status.code` 401 through as it is;
     * a ValidatingAdmissionPolicy cannot, the API server refuses the reason `Unauthorized` in its spec). kube-kmp reports
     * every 401 of a write as [KubeException.Unauthenticated] with the server's answer as the cause, sent once (0.5.0); it
     * asks the credential source to renew only after the API server's own refusal of the credentials, never after a
     * webhook's, so an OIDC sign-in keeps its token. The gateway's mapping would say "the cluster rejected the
     * credentials". Null for every other 401, which stays that: only the whole of a webhook's words is taken, exactly as
     * the API server writes them for a webhook's 401 ([SecretValues.byWebhook401]), with no lead and no policy's.
     */
    fun unauthenticated(error: KubeException.Unauthenticated): KubeException.Api? = (error.cause as? KubeException.Api)?.takeIf {
        error.reason == UnauthenticatedReason.REJECTED && it.isUnauthorized && SecretValues.byWebhook401(it)
    }

    /** Thrown out of a writer's call when admission refused it, so [KubeWritePort]'s one catch tells it as such. */
    class Refused(val failure: KubeFailure.AdmissionDenied) : Exception() {
        override val message: String get() = failure.toString()
    }

    /**
     * Thrown out of a writer's call with the server's refusal as the domain may see it ([error], scrubbed for a Secret)
     * once [denial] found no admission refusal in the server's own answer. The scrubbed text of a Secret that exists is a
     * note in place of the server's words, which [denial] must never judge again (M4-8 A4b re-review): RBAC's 403 would
     * read as a refusal by admission.
     *
     * [named] corrects what the request's own words would say of it, from the server's own answer (M4-8 A5): RBAC's 403 of
     * a server-side apply that would create the object lacks `create`, which the API server checks after `patch`; RBAC's
     * escalation check lacks `escalate` on the role or `bind` on the role a binding names; a 404 of an apply is the
     * namespace's, not the object's.
     */
    class Judged(
        val error: KubeException.Api,
        val named: (RequestSubject) -> RequestSubject = { it },
    ) : Exception() {
        override val message: String get() = "Judged(${error.code})"
    }

    private val REFUSALS = 400..499
}

/**
 * The values of a Secret an update or an apply carried or got back, in every form an admission policy may quote them
 * (M4-1 review M1): a Kyverno or ValidatingAdmissionPolicy `messageExpression` can put `object.data.password` into a
 * warning, a 422 cause or the status message, and that text reaches the screen. Each `data` value as sent (base64) and
 * decoded, each `stringData` value as sent and base64-encoded, is replaced with [HIDDEN] wherever it stands, longest
 * first.
 *
 * Hiding more than needed leaks nothing, so a text is replaced as a whole with [HIDDEN_TEXT] whenever part of a value
 * could stay in it (A4 security review M1): when it is longer than [MAX_TEXT] (cutting it first could cut a value in
 * two and leave its first part standing), when a form of a value is longer than [MAX_TEXT] (a kubeconfig in a Secret,
 * which a policy may quote in part), and when it holds a value shorter than [SHORT] characters (such a value stands
 * in too many words to be cut out of them; its context around the marker would narrow it down). This also bounds the
 * scrub's cost: it only ever searches a text of at most [MAX_TEXT] characters, and a form longer than the text cannot
 * stand in it and is not looked for.
 *
 * No search finds a value only the stored object holds (a policy's `oldObject` of a key the edit removed, its `object` on
 * a label's patch). So a write to a Secret that exists shows none of the server's free text ([overStored]): neither a
 * refusal's message nor a warning of an accepted write (M4-8 A6); only a create, and the apply of an object the
 * existence read did not find, keep the scrubbed text. Out of reach stay such a value where someone created the object
 * after that read, and any value quoted in another encoding than these.
 */
internal class SecretValues private constructor(
    private val forms: List<String>,
    /** The write goes to a Secret that exists ([overStored]): the server's free text and warnings are hidden whole. */
    val stored: Boolean = false,
) {
    operator fun plus(other: SecretValues): SecretValues =
        SecretValues((forms + other.forms).distinct().sortedByDescending { it.length }, stored || other.stored)

    /**
     * These values, carried by a write to a Secret that exists: [scrubbed] then hides the server's messages whole, since
     * they may quote what only the stored object holds (M4-8 A3 review).
     */
    fun overStored(): SecretValues = SecretValues(forms, stored = true)

    private val short: List<String> = forms.filter { it.length < SHORT }
    private val long: List<String> = forms.filter { it.length >= SHORT }

    /** One pass over a text, longest form first, so a short value never matches inside a longer one or the marker. */
    private val pattern: Regex? = pattern(long)

    fun scrub(text: String): String {
        if (forms.isEmpty()) return text
        if (text.length > MAX_TEXT || tooLong || short.any { it in text }) return HIDDEN_TEXT
        val fitting = if (long.all { it.length <= text.length }) pattern else pattern(long.filter { it.length <= text.length })
        return fitting?.replace(text) { HIDDEN } ?: text
    }

    /** A form longer than any text that is scrubbed in place: a text may quote only a part of it, which no search finds. */
    private val tooLong: Boolean = forms.any { it.length > MAX_TEXT }

    private fun scrubOrNull(text: String?): String? = text?.let(::scrub)

    /**
     * [error] with every text the server sent scrubbed: the message and every cause's message, field and reason, and
     * without the warnings of the error answer, which the domain does not carry. A cause's reason is one of the server's
     * own words ([KNOWN_REASONS]) or is scrubbed like any other text. The code, the status's reason and its details stay,
     * so every mapping reads the same answer; the exception's own message is the status's and so scrubbed too.
     *
     * For a Secret that exists ([overStored]) the messages are hidden ([hidden]) and a reason that is not the server's
     * own is dropped. A field stays only in the API server's own answers, where it is a path: a webhook sees the stored
     * object and writes the fields of its refusal itself (A3 re-check, L1). Which answers are the API server's own is an
     * allow-list that fails closed ([serversOwn], A3 re-review N1, decided for M4-8 A6): a status message that begins as
     * its 422 on a Secret does (`Secret "db" is invalid: `) or as its field-manager conflict (`Apply failed with `);
     * any other beginning (admission's words, white space, other capitals, `Error from server:`, none at all) names no
     * field. The causes of the API server's own field-manager conflict stay whole, since they name owners from
     * `managedFields` and no value: the conflict view lives on them.
     */
    fun scrubbed(error: KubeException.Api): KubeException.Api = if (forms.isEmpty() && !stored) {
        error
    } else {
        val status = error.status
        val fieldsHidden = stored && !serversOwn(error)
        val ownConflict = status.code == CONFLICT && status.message?.startsWith(APPLY_CONFLICT) == true
        fun message(text: String?, ofConflict: Boolean = false) = if (stored && !ofConflict) text?.let(::hidden) else scrubOrNull(text)
        val details = status.details?.let { details ->
            StatusDetails(
                name = details.name,
                group = details.group,
                kind = details.kind,
                uid = details.uid,
                causes = details.causes.map {
                    StatusCause(
                        reason = it.reason?.let { reason -> if (reason in KNOWN_REASONS) reason else scrub(reason).takeUnless { stored } },
                        message = message(it.message, ofConflict = ownConflict && it.reason == StatusCauseReasons.FIELD_MANAGER_CONFLICT),
                        field = if (fieldsHidden) null else scrubOrNull(it.field),
                    )
                },
                retryAfterSeconds = details.retryAfterSeconds,
            )
        }
        val scrubbed = KubeStatus(
            code = status.code,
            status = status.status,
            reason = status.reason,
            message = message(status.message),
            details = details,
            continueToken = status.continueToken,
        )
        KubeException.Api(scrubbed, error.retryAfterSeconds)
    }

    companion object {
        /** What stands in a cluster's text where a Secret's value stood. */
        const val HIDDEN = "⟪secret value hidden⟫"

        /** What stands for a whole text of the cluster that held a short value of the Secret. */
        const val HIDDEN_TEXT = "⟪text hidden: it may quote a secret value⟫"

        /** What stands for the server's free text on a refused write to a Secret that exists ([overStored]). */
        const val HIDDEN_MESSAGE = "(message hidden: it may quote the Secret's stored values)"

        /** What stands for each warning of an accepted write to a Secret that exists ([overStored]). */
        const val HIDDEN_WARNING = "(warning hidden: it may quote the Secret's stored values)"

        /**
         * How the API server's own answers on a Secret begin, which A5 recorded against k3s 1.37.3: its 422, `Secret "db"
         * is invalid: ` (the name quoted as Go's `%q` quotes it), and its field-manager conflict.
         */
        private val SERVERS_OWN = Regex("^(?:Secret \"(?:[^\"\\\\]|\\\\.)*\" is invalid: |${Regex.escape(APPLY_CONFLICT)})")

        /**
         * Whether [error] is one of the API server's own answers on a Secret ([SERVERS_OWN]), whose causes' fields are
         * paths it wrote; everything else is judged a text that may quote a stored value.
         */
        fun serversOwn(error: KubeException.Api): Boolean = error.status.message?.let { SERVERS_OWN.find(it) } != null

        /** The longest text of the cluster that is scrubbed in place; a longer one is hidden whole. */
        const val MAX_TEXT = 4096

        /** Values shorter than this hide the whole text they stand in. */
        const val SHORT = 4

        /** The reasons a server gives a cause: its own words, which say nothing of a value and which the mappings read. */
        private val KNOWN_REASONS = setOf(
            StatusCauseReasons.FIELD_MANAGER_CONFLICT,
            StatusCauseReasons.FIELD_VALUE_INVALID,
            StatusCauseReasons.FIELD_VALUE_REQUIRED,
            StatusCauseReasons.FIELD_VALUE_DUPLICATE,
            StatusCauseReasons.FIELD_VALUE_NOT_FOUND,
            StatusCauseReasons.FIELD_VALUE_NOT_SUPPORTED,
            StatusCauseReasons.FIELD_VALUE_FORBIDDEN,
            StatusCauseReasons.FIELD_VALUE_TOO_LONG,
            StatusCauseReasons.FIELD_VALUE_TOO_MANY,
            StatusCauseReasons.FIELD_VALUE_TYPE_INVALID,
        )

        val NONE = SecretValues(emptyList())

        private const val CONFLICT = 409

        /** How the API server's message of a field-manager conflict starts; a webhook's refusal starts with its own prefix. */
        private const val APPLY_CONFLICT = "Apply failed with "

        /**
         * The words the API server may put before a refusal's own, as an optional pattern: `secrets "db" is forbidden: `,
         * `certificates.cert-manager.io "web" is forbidden: ` (a group may hold hyphens, review M2), `configmaps is
         * forbidden: ` for a create without a name, or a bare `forbidden: `. The name is quoted as Go's `%q` quotes it, so it
         * may hold an escaped quote (re-review L-a).
         */
        private const val FORBIDDEN = "(?:[a-z0-9.-]+(?: \"(?:[^\"\\\\]|\\\\.)*\")? is forbidden: |forbidden: )?"

        private const val DNS_NAME = "[a-z0-9](?:[-a-z0-9.]{0,251}[a-z0-9])?"

        /**
         * The fixed words a refusal starts with: the policy and its binding or the webhook that denied it, after the
         * [FORBIDDEN] the API server may put before them, and the schema error by which kube-kmp knows one
         * (`isApplySchemaError`). A name must be written like a DNS name, so no sentence passes as one; whether it is the
         * name of a policy or a webhook is not checked.
         */
        private val FIXED_PREFIX = Regex(
            "^$FORBIDDEN" +
                "(ValidatingAdmissionPolicy '$DNS_NAME'(?: with binding '$DNS_NAME')? denied request:" +
                "|admission webhook \"$DNS_NAME\" denied the request:" +
                "|failed to create typed patch object)",
        )

        /** The API server's whole message for a webhook that gave none. */
        private val NO_EXPLANATION = Regex("admission webhook \"$DNS_NAME\" denied the request without explanation")

        /** [text] as its fixed prefix, when it starts with one, and [HIDDEN_MESSAGE]; [NO_EXPLANATION] has nothing to hide. */
        private fun hidden(text: String): String = if (NO_EXPLANATION.matches(text)) {
            text
        } else {
            listOfNotNull(FIXED_PREFIX.find(text)?.groupValues?.get(1), HIDDEN_MESSAGE).joinToString(" ")
        }

        /** The bare words, whatever name follows them: taking more than admission's own for a denial only hides more. */
        private val ADMISSION = Regex("^$FORBIDDEN(?:admission webhook|ValidatingAdmissionPolicy)")

        /**
         * RBAC's own words for a missing permission, after the [FORBIDDEN] lead: `User "ada" cannot patch resource …`; the
         * same after the owner-reference check's sentence, which asks RBAC whether the user may set finalizers on the owner;
         * and RBAC's escalation check, `user "ada" (groups=[…]) is attempting to grant RBAC permissions not currently held`
         * (re-review L-a).
         */
        private val RBAC = Regex(
            "^$FORBIDDEN(?:(?:${Regex.escape(OWNER_REFERENCE)})?User \"|user \"[^\n]*$ESCALATION)",
        )

        private const val OWNER_REFERENCE =
            "cannot set blockOwnerDeletion if an ownerReference refers to a resource you can't set finalizers on: "

        private const val ESCALATION = "is attempting to grant RBAC permissions not currently held"

        private const val FORBIDDEN_CODE = 403

        /**
         * Whether admission refused the write: a webhook or a policy, whose message the API server starts with fixed
         * words, whatever the code; or any other 403 than RBAC's own (review M2):
         * PodSecurity, ResourceQuota, LimitRanger and a namespace being terminated are admission plugins that answer
         * 403 too, and none of them is a permission the user lacks. A 403 without a message says nothing more and stays
         * one of RBAC.
         */
        fun byAdmission(error: KubeException.Api): Boolean {
            val message = error.status.message ?: return false
            if (ADMISSION.find(message) != null) return true
            return error.code == FORBIDDEN_CODE && message.isNotBlank() && RBAC.find(message) == null
        }

        /**
         * Whether the message names a webhook or a policy as who refused it: only then is a refusal told as admission
         * control's (re-review L-a). Any other 403 of [byAdmission] is told as the
         * cluster's, in neutral words: Pod Security, a quota, a limit range, or a proxy in front of the API server.
         */
        fun byWebhookOrPolicy(error: KubeException.Api): Boolean = error.status.message?.let { ADMISSION.find(it) } != null

        /**
         * Whether a 401's message is a webhook's refusal, as the API server writes it and nothing else (B1, L1):
         * `admission webhook "<name>" denied the request: ` and the webhook's words, or `… denied the request without
         * explanation`, with no `is forbidden:` lead (a webhook's refusal has none) and a name written like a DNS name. A
         * policy cannot answer 401, and any other 401 is the API server's refusal of the credentials.
         */
        fun byWebhook401(error: KubeException.Api): Boolean = error.status.message?.let { WEBHOOK_401.find(it) } != null

        private val WEBHOOK_401 = Regex("^admission webhook \"$DNS_NAME\" denied the request(?:: | without explanation$)")

        /**
         * The verb RBAC's own 403 says the user lacks, `User "<name>" cannot <verb> resource …` after the [FORBIDDEN] lead;
         * null for any other answer, the escalation check's and the owner-reference check's included.
         */
        fun rbacVerb(error: KubeException.Api): String? {
            if (error.code != FORBIDDEN_CODE) return null
            return RBAC_VERB.find(error.status.message ?: return null)?.groupValues?.get(1)
        }

        /** Whether RBAC's escalation check refused the write: the user would grant what the user does not hold. */
        fun escalation(error: KubeException.Api): Boolean =
            error.code == FORBIDDEN_CODE && error.status.message?.let { ESCALATION_CHECK.find(it) } != null

        private val ESCALATION_CHECK = Regex("^${FORBIDDEN}user \"[^\n]*${Regex.escape(ESCALATION)}")

        private val RBAC_VERB = Regex("^${FORBIDDEN}User \"(?:[^\"\\\\]|\\\\.)*\" cannot ([a-z]+) resource ")

        private fun pattern(forms: List<String>): Regex? = forms.takeIf {
            it.isNotEmpty()
        }?.joinToString("|") { Regex.escape(it) }?.toRegex()

        /** The values of [obj] when it is a Secret, or [kind] says it is one; nothing for any other kind. */
        fun of(obj: JsonObject, kind: GroupKind): SecretValues {
            val apiVersion = (obj["apiVersion"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val objKind = (obj["kind"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (kind != GroupKind.SECRET && GroupKind.fromApiVersion(apiVersion, objKind) != GroupKind.SECRET) return NONE
            return of(strings(obj["data"]), strings(obj["stringData"]))
        }

        /**
         * The values a patch of a Secret carries: a merge or strategic patch's `data` and `stringData` as an object's; a
         * JSON patch's every `value` at or under `/data` or `/stringData`, and those of a whole object set at the root.
         * Nothing for a body that is not JSON of that shape: the server refuses it before any policy reads a value.
         */
        fun ofPatch(body: String, json: Boolean): SecretValues {
            val parsed = try {
                Json.parseToJsonElement(body)
            } catch (_: SerializationException) {
                return NONE
            }
            if (!json) return (parsed as? JsonObject)?.let { of(strings(it["data"]), strings(it["stringData"])) } ?: NONE
            val data = mutableListOf<String>()
            val stringData = mutableListOf<String>()
            for (operation in (parsed as? JsonArray).orEmpty()) {
                val op = operation as? JsonObject ?: continue
                val path = (op["path"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
                val value = op["value"] ?: continue
                fun under(field: String) = path == "/$field" || path.startsWith("/$field/")

                // A whole map, or one of its values.
                fun valuesOf(element: JsonElement): List<String> =
                    if (element is JsonObject) {
                        strings(element)
                    } else {
                        listOfNotNull(
                            (element as? JsonPrimitive)?.takeIf {
                                it.isString
                            }?.content,
                        )
                    }
                when {
                    under("data") -> data += valuesOf(value)
                    under("stringData") -> stringData += valuesOf(value)
                    path.isEmpty() && value is JsonObject -> {
                        data += strings(value["data"])
                        stringData += strings(value["stringData"])
                    }
                }
            }
            return of(data, stringData)
        }

        /** Each `data` value as sent (base64) and decoded, each `stringData` value as sent and base64-encoded. */
        private fun of(data: List<String>, stringData: List<String>): SecretValues {
            val forms = data.flatMap { listOfNotNull(it, decoded(it)) } +
                stringData.flatMap { listOf(it, Base64.encode(it.encodeToByteArray())) }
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
