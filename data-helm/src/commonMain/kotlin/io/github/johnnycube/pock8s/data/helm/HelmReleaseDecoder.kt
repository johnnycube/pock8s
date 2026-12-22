package io.github.johnnycube.pock8s.data.helm

import io.github.johnnycube.pock8s.domain.model.DecodedHelmRelease
import io.github.johnnycube.pock8s.domain.model.HelmChart
import io.github.johnnycube.pock8s.domain.model.HelmDecoding
import io.github.johnnycube.pock8s.domain.model.HelmHook
import io.github.johnnycube.pock8s.domain.model.HelmLimits
import io.github.johnnycube.pock8s.domain.model.HelmManifest
import io.github.johnnycube.pock8s.domain.model.HelmOwner
import io.github.johnnycube.pock8s.domain.model.HelmPayload
import io.github.johnnycube.pock8s.domain.model.HelmRefusal
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.HelmValuesDecoding
import io.github.johnnycube.pock8s.domain.port.HelmDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.io.encoding.Base64

/**
 * Decodes a release as Helm's Secret driver stores it (M7-5): its base64 text, then gzip, then the release's JSON. Helm 3
 * and Helm 4 write the same: Helm 4 adds `apply_method` and the chart's `modtime`, and leaves out an empty `info.deleted`
 * (checked with helm 3.22.2 and 4.3.3).
 *
 * Every step has its bound, checked before the next step starts: the stored text at most [HelmLimits.MAX_STORED_BYTES],
 * inflating stopped at [HelmLimits.MAX_INFLATED_BYTES] ([HelmInflate]), the JSON measured ([JsonShape]) against
 * [HelmLimits.MAX_JSON_DEPTH] and [HelmLimits.MAX_JSON_ELEMENTS] before it is parsed. A value that does not start with
 * gzip's magic bytes is read as JSON, as Helm reads it.
 *
 * [decode] hands out neither the user's values (`config`) nor the notes, only whether there are any, and no hook's
 * manifest; the parsed tree holds them until it is garbage. [values] renders the values and the chart's defaults
 * (`chart.values`) as YAML with [BoundedYaml], which stops at [HelmLimits.MAX_REVEALED_CHARS]: indentation grows with
 * depth, so a small JSON could otherwise render to gigabytes. Defaults past the cap are left out, the values not. One
 * decoding runs at a time in the whole process, however many decoders are made (the gate is shared, not per instance). The release's manifest is handed out whole, for the domain to seal at once. Nothing of a
 * payload goes into a refusal, an exception or a log. The work runs on [context], off the caller's thread.
 */
class HelmReleaseDecoder(
    private val inflate: HelmInflate,
    private val context: CoroutineContext = Dispatchers.Default,
) : HelmDecoder {
    override suspend fun decode(payload: HelmPayload): HelmDecoding = GATE.withPermit {
        withContext(context) { decoded(payload) }
    }

    override suspend fun values(payload: HelmPayload): HelmValuesDecoding = GATE.withPermit {
        withContext(context) { revealed(payload) }
    }

    private fun decoded(payload: HelmPayload): HelmDecoding =
        when (val read = parse(payload)) {
            is Parsed.Refused -> HelmDecoding.Refused(read.refusal)
            is Parsed.Tree -> release(read.root)?.let(HelmDecoding::Decoded) ?: HelmDecoding.Refused(HelmRefusal.NOT_A_RELEASE)
        }

    private fun revealed(payload: HelmPayload): HelmValuesDecoding {
        val root = when (val read = parse(payload)) {
            is Parsed.Refused -> return HelmValuesDecoding.Refused(read.refusal)
            is Parsed.Tree -> read.root
        }
        val identity = identity(root) ?: return HelmValuesDecoding.Refused(HelmRefusal.NOT_A_RELEASE)
        val config = when (val found = root["config"]) {
            null, JsonNull -> JsonObject(emptyMap())
            is JsonObject -> found
            else -> return HelmValuesDecoding.Refused(HelmRefusal.NOT_A_RELEASE)
        }
        val notes = when (val info = root["info"]) {
            is JsonObject -> info.text("notes").orEmpty()
            else -> return HelmValuesDecoding.Refused(HelmRefusal.NOT_A_RELEASE)
        }
        if (notes.length > HelmLimits.MAX_REVEALED_CHARS) return HelmValuesDecoding.Refused(HelmRefusal.REVEAL_TOO_LARGE)
        val text = BoundedYaml.render(config, HelmLimits.MAX_REVEALED_CHARS)
            ?: return HelmValuesDecoding.Refused(HelmRefusal.REVEAL_TOO_LARGE)
        // The chart's defaults: shown with the values, or said to be too long; they never refuse the reveal.
        val defaults = when (val found = ((root["chart"] as? JsonObject)?.get("values"))) {
            null, JsonNull -> ""
            is JsonObject -> if (found.isEmpty()) "" else BoundedYaml.render(found, HelmLimits.MAX_REVEALED_CHARS)
            else -> return HelmValuesDecoding.Refused(HelmRefusal.NOT_A_RELEASE)
        }
        return HelmValuesDecoding.Decoded(identity.name, identity.namespace, identity.revision, text, notes, defaults)
    }

    override fun owner(sealed: HelmManifest.Sealed): HelmOwner? = HelmOwners.of(sealed.text)

    private sealed interface Parsed {
        class Tree(val root: JsonObject) : Parsed

        data class Refused(val refusal: HelmRefusal) : Parsed
    }

    private fun parse(payload: HelmPayload): Parsed {
        val stored = payload.bytes() ?: return Parsed.Refused(HelmRefusal.NOT_BASE64)
        if (stored.size > HelmLimits.MAX_STORED_BYTES) return Parsed.Refused(HelmRefusal.TOO_LARGE)
        val decoded = try {
            Base64.Default.decode(stored)
        } catch (_: IllegalArgumentException) {
            return Parsed.Refused(HelmRefusal.NOT_BASE64)
        }
        val (json, size) = if (isGzip(decoded)) {
            val inflated = inflate.inflate(decoded, HelmLimits.MAX_INFLATED_BYTES)
            decoded.fill(0)
            when (inflated) {
                is Inflated.Done -> inflated.bytes to inflated.size
                Inflated.TooLarge -> return Parsed.Refused(HelmRefusal.INFLATED_TOO_LARGE)
                Inflated.Broken -> return Parsed.Refused(HelmRefusal.BAD_GZIP)
            }
        } else {
            decoded to decoded.size
        }
        if (size > HelmLimits.MAX_INFLATED_BYTES) return Parsed.Refused(HelmRefusal.INFLATED_TOO_LARGE)
        val text = json.decodeToString(0, size)
        json.fill(0)
        if (!JsonShape.within(text, HelmLimits.MAX_JSON_DEPTH, HelmLimits.MAX_JSON_ELEMENTS)) {
            return Parsed.Refused(HelmRefusal.TOO_COMPLEX)
        }
        val root = try {
            Json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            return Parsed.Refused(HelmRefusal.NOT_JSON)
        } catch (_: IllegalArgumentException) {
            return Parsed.Refused(HelmRefusal.NOT_JSON)
        }
        return (root as? JsonObject)?.let(Parsed::Tree) ?: Parsed.Refused(HelmRefusal.NOT_A_RELEASE)
    }

    private class Identity(val name: String, val namespace: String, val revision: Int)

    private fun identity(root: JsonObject): Identity? {
        val name = root.text("name")?.takeIf(HelmLimits::isReleaseName) ?: return null
        val namespace = root.text("namespace")?.takeIf(HelmLimits::isNamespace) ?: return null
        val revision = (root["version"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it >= 1 } ?: return null
        return Identity(name, namespace, revision)
    }

    private fun release(root: JsonObject): DecodedHelmRelease? {
        val identity = identity(root) ?: return null
        val info = root["info"] as? JsonObject ?: return null
        val metadata = (root["chart"] as? JsonObject)?.get("metadata") as? JsonObject ?: return null
        val chart = HelmChart(
            name = metadata.text("name") ?: return null,
            version = metadata.text("version") ?: return null,
            appVersion = metadata.text("appVersion"),
        )
        val statusWord = info.text("status") ?: return null
        val hooks = when (val list = root["hooks"]) {
            null, JsonNull -> emptyList()
            is JsonArray -> list.map { hook(it) ?: return null }
            else -> return null
        }
        val config = root["config"]
        return DecodedHelmRelease(
            name = identity.name,
            namespace = identity.namespace,
            revision = identity.revision,
            status = HelmStatus.of(statusWord),
            statusWord = statusWord,
            chart = chart,
            description = info.text("description").orEmpty(),
            firstDeployed = info.text("first_deployed").orEmpty(),
            lastDeployed = info.text("last_deployed").orEmpty(),
            deleted = info.text("deleted").orEmpty(),
            hasNotes = !info.text("notes").isNullOrEmpty(),
            hooks = hooks,
            hasValues = config is JsonObject && config.isNotEmpty(),
            applyMethod = root.text("apply_method"),
            manifest = root.text("manifest").orEmpty(),
        )
    }

    private fun hook(element: JsonElement): HelmHook? {
        val hook = element as? JsonObject ?: return null
        val events = when (val list = hook["events"]) {
            null, JsonNull -> emptyList()
            is JsonArray -> list.map { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content ?: return null }
            else -> return null
        }
        return HelmHook(hook.text("name").orEmpty(), hook.text("kind").orEmpty(), hook.text("path").orEmpty(), events)
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    override fun toString(): String = "HelmReleaseDecoder"

    private companion object {
        /**
         * One decoding at a time in the process, a read's or a reveal's, of any decoder: the peak memory is one release's,
         * whatever the screens ask and however the app wires its decoders.
         */
        val GATE = Semaphore(1)

        /** gzip's magic bytes and its one compression method, deflate, as Helm's reader checks them. */
        fun isGzip(bytes: ByteArray): Boolean =
            bytes.size >= 3 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte() && bytes[2] == 0x08.toByte()
    }
}
