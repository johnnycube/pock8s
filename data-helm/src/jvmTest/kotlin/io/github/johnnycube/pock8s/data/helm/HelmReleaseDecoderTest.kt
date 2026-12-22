package io.github.johnnycube.pock8s.data.helm

import io.github.johnnycube.pock8s.domain.model.DecodedHelmRelease
import io.github.johnnycube.pock8s.domain.model.HelmChart
import io.github.johnnycube.pock8s.domain.model.HelmDecoding
import io.github.johnnycube.pock8s.domain.model.HelmHook
import io.github.johnnycube.pock8s.domain.model.HelmLimits
import io.github.johnnycube.pock8s.domain.model.HelmPayload
import io.github.johnnycube.pock8s.domain.model.HelmRefusal
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.HelmValuesDecoding
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Decoding Helm's stored releases (M7-5): real storage Secrets written by helm 3.22.2 and helm 4.3.3 (a small chart with a
 * Secret in its manifest, a hook and user values; made on a throwaway cluster, uids and resource versions replaced), and
 * hostile payloads built here: a gzip bomb, a cut and a broken stream, too large, not base64, not JSON, too deep, too many
 * values, no release.
 */
class HelmReleaseDecoderTest {
    private val decoder = HelmReleaseDecoder(GzipInflate)

    private suspend fun decoded(payload: ByteArray): DecodedHelmRelease =
        assertIs<HelmDecoding.Decoded>(decoder.decode(HelmPayload(payload))).release

    private suspend fun refusal(payload: ByteArray): HelmRefusal = assertIs<HelmDecoding.Refused>(
        decoder.decode(HelmPayload(payload)),
    ).refusal

    @Test
    fun aReleaseOfHelm3Decodes() = runTest {
        val release = decoded(HelmFixtures.payload("h3-v2"))
        assertEquals("demo3", release.name)
        assertEquals("a10-helm-h3", release.namespace)
        assertEquals(2, release.revision)
        assertEquals(HelmStatus.DEPLOYED, release.status)
        assertEquals(HelmChart("a10demo", "0.1.0", "1.0"), release.chart)
        assertEquals("Upgrade complete", release.description)
        assertTrue(release.hasNotes)
        assertEquals("", release.deleted)
        assertTrue(release.firstDeployed.startsWith("2026-12-22T"))
        val hook = HelmHook("demo3-hook", "ConfigMap", "a10demo/templates/hook.yaml", listOf("post-install", "post-upgrade"))
        assertEquals(listOf(hook), release.hooks)
        assertTrue(release.hasValues)
        assertNull(release.applyMethod, "Helm 3 writes no apply method")
        assertContains(release.manifest, "kind: Secret")
        assertContains(release.manifest, "kind: ConfigMap")
    }

    /** Helm 4 writes the same storage: the same labels and value, its JSON adds `apply_method` and leaves out `deleted`. */
    @Test
    fun aReleaseOfHelm4DecodesTheSame() = runTest {
        val three = decoded(HelmFixtures.payload("h3-v1"))
        val four = decoded(HelmFixtures.payload("h4-v1"))
        assertEquals("demo4", four.name)
        assertEquals(1, four.revision)
        assertEquals(HelmStatus.SUPERSEDED, four.status)
        assertEquals("Install complete", four.description)
        assertEquals("ssa", four.applyMethod)
        assertEquals("", four.deleted)
        assertEquals(three.chart, four.chart)
        assertEquals(three.hooks.map { it.kind to it.events }, four.hooks.map { it.kind to it.events })
        assertEquals(three.manifest.replace("demo3", "demo4").replace("\n\n", "\n"), four.manifest.replace("\n\n", "\n"))
    }

    @Test
    fun theUsersValuesAreNotHandedOutByDecodeButOnlyByValues() = runTest {
        val payload = HelmFixtures.payload("h4-v2")
        val release = decoded(payload)
        val handedOut = listOf(release.toString(), release.description, release.hooks.toString(), release.chart.toString())
        handedOut.forEach { assertFalse(USER_VALUE in it, it) }
        assertFalse(USER_VALUE in release.toString())

        val values = assertIs<HelmValuesDecoding.Decoded>(decoder.values(HelmPayload(payload)))
        assertEquals("demo4", values.name)
        assertEquals("a10-helm-h4", values.namespace)
        assertEquals(2, values.revision)
        val tree = Json.parseToJsonElement(values.text).jsonObject
        assertEquals(USER_VALUE, tree.getValue("auth").jsonObject.getValue("password").jsonPrimitive.content)
        assertEquals("hi", tree.getValue("greeting").jsonPrimitive.content)
        assertFalse(USER_VALUE in values.toString())
        assertFalse("chart-default" in values.text, "the chart's defaults are not the user's values")
        assertEquals("Thank you for installing a10demo as demo4.\n", values.notes, "the notes come with the values only")
        assertFalse("Thank you" in values.toString())
    }

    @Test
    fun aReleaseWithoutNotesSaysSo() = runTest {
        val json = HelmFixtures.json("h3-v1").replace(Regex(""""notes":"[^"]*""""), "\"notes\":\"\"")
        assertFalse(decoded(HelmFixtures.stored(json)).hasNotes)
        assertEquals("", assertIs<HelmValuesDecoding.Decoded>(decoder.values(HelmPayload(HelmFixtures.stored(json)))).notes)
    }

    /**
     * Review A10, item 1: values about 126 deep around many numbers pass the caps of the JSON as text but render, indented, to
     * hundreds of millions of characters. The renderer stops at the cap instead of making that text first.
     */
    @Test
    fun valuesThatWouldRenderPastTheCapAreRefusedWhileRendering() = runTest {
        // The review's payload: 490,000 numbers 126 levels deep, some 1 MB as JSON. Refused now before it is parsed.
        assertEquals(
            HelmRefusal.TOO_COMPLEX,
            assertIs<HelmValuesDecoding.Refused>(decoder.values(HelmPayload(deepValues(490_000)))).refusal,
        )
        // The same renderer on that tree stops at the cap.
        val tree = Json.parseToJsonElement(deepConfig(490_000))
        assertNull(BoundedJson.render(tree, HelmLimits.MAX_REVEALED_CHARS))
        // Below the count cap, it passes the JSON's caps, decodes, and is refused only when rendered.
        val below = deepValues(190_000)
        assertTrue(decoded(below).hasValues)
        assertEquals(HelmRefusal.REVEAL_TOO_LARGE, assertIs<HelmValuesDecoding.Refused>(decoder.values(HelmPayload(below))).refusal)
        // Notes longer than the cap are refused as well.
        val longNotes = HelmFixtures.json(
            "h3-v1",
        ).replace(Regex(""""notes":"[^"]*""""), "\"notes\":\"${"n".repeat(HelmLimits.MAX_REVEALED_CHARS + 1)}\"")
        assertEquals(
            HelmRefusal.REVEAL_TOO_LARGE,
            assertIs<HelmValuesDecoding.Refused>(decoder.values(HelmPayload(HelmFixtures.stored(longNotes, gzipped = true)))).refusal,
        )
    }

    @Test
    fun theRendererIndentsAsJsonDoesAndStopsExactlyAtTheCap() {
        val tree = Json.parseToJsonElement("""{"a":[1,"x\"y\\z\u0001\b\f\n\t",{}],"b":{"c":null},"d":[]}""")
        val pretty = Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), tree)
        assertEquals(pretty, BoundedJson.render(tree, pretty.length))
        assertNull(BoundedJson.render(tree, pretty.length - 1))
    }

    /** A value of control characters, six characters each when quoted, is refused before it is quoted. */
    @Test
    fun aStringOfControlCharactersIsMeasuredQuoted() {
        val controls = JsonPrimitive("\u0001".repeat(200_000))
        assertNull(BoundedJson.render(controls, HelmLimits.MAX_REVEALED_CHARS), "1.2 Mi characters quoted, past the cap")
        val quoted = controls.toString()
        assertEquals(quoted, BoundedJson.render(controls, quoted.length))
        assertNull(BoundedJson.render(controls, quoted.length - 1))
    }

    /** A release whose `config` nests [numbers] numbers in arrays down to the depth cap, stored as Helm stores it. */
    private fun deepValues(numbers: Int): ByteArray {
        val release = Json.parseToJsonElement(HelmFixtures.json("h3-v1")).jsonObject
        val json = Json.encodeToString(JsonObject.serializer(), JsonObject(release - "config"))
        return HelmFixtures.stored(json.dropLast(1) + ",\"config\":" + deepConfig(numbers) + "}", gzipped = true)
    }

    /** `{"deep":[[...[1,1,...]...]]}`, as deep as a release's `config` may be: 126 levels below the release itself. */
    private fun deepConfig(numbers: Int): String {
        val arrays = HelmLimits.MAX_JSON_DEPTH - 3
        return "{\"deep\":" + "[".repeat(arrays) + List(numbers) { "1" }.joinToString(",") + "]".repeat(arrays) + "}"
    }

    @Test
    fun aReleaseWithoutUserValuesSaysSo() = runTest {
        val json = HelmFixtures.without("h3-v1", "config")
        assertFalse(decoded(HelmFixtures.stored(json)).hasValues)
        val values = assertIs<HelmValuesDecoding.Decoded>(decoder.values(HelmPayload(HelmFixtures.stored(json))))
        assertEquals("{}", values.text)
    }

    @Test
    fun aGzipBombStopsAtTheCap() = runTest {
        val bomb = HelmFixtures.stored(gzip(ByteArray(HelmLimits.MAX_INFLATED_BYTES + 1)), gzipped = true)
        assertTrue(bomb.size < HelmLimits.MAX_STORED_BYTES, "the bomb passes the first cap")
        assertEquals(HelmRefusal.INFLATED_TOO_LARGE, refusal(bomb))
    }

    @Test
    fun theInflaterStopsOnceTheOutputPassesTheCapWithoutInflatingTheRest() {
        // 128 MiB of zeros in some 128 KiB: inflated whole it would take an eighth of a gigabyte.
        val bomb = zeros(128 * 1024 * 1024)
        val cap = 1024 * 1024
        val buffers = mutableListOf<Int>()
        assertEquals(Inflated.TooLarge, GzipInflate.inflate(bomb, cap) { buffers += it })
        assertTrue(buffers.all { it <= cap }, "no buffer beyond the cap: $buffers")
        assertTrue(buffers.sum() <= 2 * cap, "doubling up to the cap allocates less than twice it: $buffers")
        assertEquals(cap, buffers.last())

        val exact = assertIs<Inflated.Done>(GzipInflate.inflate(gzip(ByteArray(1024) { 7 }), 1024))
        assertEquals(1024, exact.size)
        assertTrue(exact.bytes.take(exact.size).all { it == 7.toByte() })
        assertEquals(Inflated.TooLarge, GzipInflate.inflate(gzip(ByteArray(1025)), 1024))
        val small = mutableListOf<Int>()
        val done = assertIs<Inflated.Done>(GzipInflate.inflate(gzip("hello".encodeToByteArray()), cap) { small += it })
        assertEquals("hello", done.bytes.decodeToString(0, done.size))
        assertEquals(1, small.size, "a small stream needs one buffer, handed out without a copy")
    }

    @Test
    fun aCutOrBrokenStreamIsRefused() = runTest {
        val stream = Base64.Default.decode(HelmFixtures.payload("h3-v2"))
        val cut = stream.copyOf(stream.size / 2)
        assertEquals(HelmRefusal.BAD_GZIP, refusal(Base64.Default.encodeToByteArray(cut)))
        val noTrailer = stream.copyOf(stream.size - 4)
        assertEquals(HelmRefusal.BAD_GZIP, refusal(Base64.Default.encodeToByteArray(noTrailer)))
        val badCrc = stream.copyOf().also { it[it.size - 6] = (it[it.size - 6] + 1).toByte() }
        assertEquals(HelmRefusal.BAD_GZIP, refusal(Base64.Default.encodeToByteArray(badCrc)))
        val badDeflate = stream.copyOf().also { for (i in 12 until 40) it[i] = 0xff.toByte() }
        assertEquals(HelmRefusal.BAD_GZIP, refusal(Base64.Default.encodeToByteArray(badDeflate)))
    }

    @Test
    fun aValueLargerThanTheCapIsRefusedBeforeItIsDecoded() = runTest {
        val large = ByteArray(HelmLimits.MAX_STORED_BYTES + 1) { 'A'.code.toByte() }
        assertEquals(HelmRefusal.TOO_LARGE, refusal(large))
        assertEquals(HelmRefusal.NOT_BASE64, refusal("not base64 at all!".encodeToByteArray()))
        val wiped = HelmPayload(HelmFixtures.payload("h3-v1")).also { it.wipe() }
        assertIs<HelmDecoding.Refused>(decoder.decode(wiped))
    }

    @Test
    fun jsonThatIsBrokenTooDeepTooLargeOrNoReleaseIsRefused() = runTest {
        assertEquals(HelmRefusal.NOT_JSON, refusal(HelmFixtures.stored("{\"name\": ")))
        assertEquals(HelmRefusal.NOT_A_RELEASE, refusal(HelmFixtures.stored("[1, 2]")))
        assertEquals(HelmRefusal.TOO_COMPLEX, refusal(HelmFixtures.stored("[".repeat(HelmLimits.MAX_JSON_DEPTH + 1))))
        val many = "[" + "1,".repeat(HelmLimits.MAX_JSON_ELEMENTS) + "1]"
        assertEquals(HelmRefusal.TOO_COMPLEX, refusal(HelmFixtures.stored(many, gzipped = true)))
        val inflated = " ".repeat(HelmLimits.MAX_INFLATED_BYTES) + "{}"
        assertEquals(HelmRefusal.INFLATED_TOO_LARGE, refusal(HelmFixtures.stored(inflated, gzipped = true)))

        fun without(key: String) = HelmFixtures.without("h3-v2", key)
        listOf("name", "namespace", "version", "info", "chart").forEach {
            assertEquals(HelmRefusal.NOT_A_RELEASE, refusal(HelmFixtures.stored(without(it))), it)
        }
        val badName = HelmFixtures.json("h3-v2").replace("\"name\":\"demo3\"", "\"name\":\"../../demo\"")
        assertEquals(HelmRefusal.NOT_A_RELEASE, refusal(HelmFixtures.stored(badName)))
        val textRevision = HelmFixtures.json("h3-v2").replace("\"version\":2", "\"version\":\"2\"")
        assertEquals(HelmRefusal.NOT_A_RELEASE, refusal(HelmFixtures.stored(textRevision)))
        assertEquals(
            HelmRefusal.NOT_A_RELEASE,
            assertIs<HelmValuesDecoding.Refused>(decoder.values(HelmPayload(HelmFixtures.stored(without("name"))))).refusal,
        )
    }

    @Test
    fun aValueWithoutGzipIsReadAsJsonAsHelmDoes() = runTest {
        assertEquals("demo3", decoded(HelmFixtures.stored(HelmFixtures.json("h3-v2"))).name)
    }

    @Test
    fun theDepthAndCountScanSkipsStringsAndEscapes() {
        assertTrue(JsonShape.within("""{"a":"[[[[[[","b":"\"[[["}""", 1, 10))
        assertFalse(JsonShape.within("""{"a":[[1]]}""", 2, 10))
        assertTrue(JsonShape.within("""{"a":[[1]]}""", 3, 10))
        assertFalse(JsonShape.within("""[1,2,3,true,null,"x"]""", 8, 6))
        assertTrue(JsonShape.within("""[1,2,3,true,null,"x"]""", 8, 7))
        assertTrue(JsonShape.within("""[-1.5e+10]""", 8, 2))
    }

    /** What holds a release's text (its manifest with a Secret's value, the values, the notes) never prints it. */
    @Test
    fun whatHoldsAReleaseNeverPrintsIt() = runTest {
        val payload = HelmFixtures.payload("h3-v2")
        val release = decoded(payload)
        assertContains(release.manifest, SECRET_IN_MANIFEST, message = "the fixture's manifest holds the Secret's value")
        val values = assertIs<HelmValuesDecoding.Decoded>(decoder.values(HelmPayload(payload)))
        assertContains(values.text, USER_VALUE)
        val printed =
            listOf(release.toString(), HelmDecoding.Decoded(release).toString(), values.toString(), HelmPayload(payload).toString())
        for (text in printed) {
            listOf(SECRET_IN_MANIFEST, USER_VALUE, "Thank you", payload.decodeToString().take(24)).forEach {
                assertFalse(it in text, "$it in $text")
            }
        }
    }

    /** The gate is the process's: two decoders, as a graph without a scope would make, still take turns. */
    @Test
    fun twoDecodersTakeTurnsToo() = runTest {
        val running = java.util.concurrent.atomic.AtomicInteger()
        val most = java.util.concurrent.atomic.AtomicInteger()
        val counting = HelmInflate { gzip, max ->
            most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            Thread.sleep(5)
            GzipInflate.inflate(gzip, max).also { running.decrementAndGet() }
        }
        val decoders = List(2) { HelmReleaseDecoder(counting, kotlinx.coroutines.Dispatchers.Default) }
        val payload = HelmFixtures.payload("h3-v2")
        kotlinx.coroutines.coroutineScope {
            List(8) { index -> async { decoders[index % 2].values(HelmPayload(payload)) } }.awaitAll()
        }.forEach { assertIs<HelmValuesDecoding.Decoded>(it) }
        assertEquals(1, most.get(), "never two inflations at once, whichever decoder")
    }

    /** One decoding at a time: two callers at once take turns on the gate, and both get their release. */
    @Test
    fun decodingsTakeTurns() = runTest {
        val running = java.util.concurrent.atomic.AtomicInteger()
        val most = java.util.concurrent.atomic.AtomicInteger()
        val counting = HelmInflate { gzip, max ->
            most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            Thread.sleep(5)
            GzipInflate.inflate(gzip, max).also { running.decrementAndGet() }
        }
        val gated = HelmReleaseDecoder(counting, kotlinx.coroutines.Dispatchers.Default)
        val payload = HelmFixtures.payload("h4-v1")
        val results = kotlinx.coroutines.coroutineScope {
            List(8) { index ->
                async {
                    if (index % 2 ==
                        0
                    ) {
                        gated.decode(HelmPayload(payload))
                    } else {
                        gated.values(HelmPayload(payload))
                    }
                }
            }.awaitAll()
        }
        assertEquals(8, results.size)
        assertEquals(1, most.get(), "never two inflations at once")
    }

    /** [size] zeros, gzipped a chunk at a time, so the test never holds them whole either. */
    private fun zeros(size: Int): ByteArray = ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { zip ->
            val chunk = ByteArray(1024 * 1024)
            repeat(size / chunk.size) { zip.write(chunk) }
        }
    }.toByteArray()

    private fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { it.write(bytes) }
    }.toByteArray()

    private companion object {
        /** The user's value of the fixtures' second revision (made up). */
        const val USER_VALUE = "fixture-user-value-two"

        /** The fixtures' Secret value, base64 in the manifest's `data` (made up). */
        const val SECRET_IN_MANIFEST = "Zml4dHVyZS11c2VyLXZhbHVlLXR3bw=="
    }
}

/** The fixtures of real storage Secrets, and payloads built like Helm builds them. */
internal object HelmFixtures {
    fun secret(name: String): String = requireNotNull(HelmFixtures::class.java.getResource("/helm/$name.secret.json")).readText()

    /** The `release` value of a fixture as the gateway hands it over: Helm's base64 text. */
    fun payload(name: String): ByteArray {
        val api = Json.parseToJsonElement(secret(name)).jsonObject.getValue("data").jsonObject.getValue("release").jsonPrimitive.content
        return Base64.Default.decode(api)
    }

    /** The release's JSON of a fixture. */
    fun json(name: String): String =
        java.util.zip.GZIPInputStream(Base64.Default.decode(payload(name)).inputStream()).readBytes().decodeToString()

    /** The release's JSON of a fixture without its field [key]. */
    fun without(name: String, key: String): String {
        val tree = Json.parseToJsonElement(json(name)).jsonObject
        return Json.encodeToString(JsonObject.serializer(), JsonObject(tree - key))
    }

    /** [json] stored as Helm stores it: gzipped when [gzipped], then base64. */
    fun stored(json: String, gzipped: Boolean = false): ByteArray = stored(json.encodeToByteArray(), gzipped)

    fun stored(bytes: ByteArray, gzipped: Boolean): ByteArray {
        val body = if (gzipped && !(bytes.size > 2 && bytes[0] == 0x1f.toByte())) {
            ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()
        } else {
            bytes
        }
        return Base64.Default.encodeToByteArray(body)
    }
}
