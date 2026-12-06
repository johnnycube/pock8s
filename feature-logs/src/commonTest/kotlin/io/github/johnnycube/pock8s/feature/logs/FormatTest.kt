package io.github.johnnycube.pock8s.feature.logs

import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.domain.model.LogMarker
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

class FormatTest {
    private val a = LogSource("shop", "api-a", "api")
    private val b = LogSource("shop", "api-b", "api")

    @Test
    fun tagsNameThePodThenTheContainer() {
        assertEquals("A1", SourceTags.tag(0, 0))
        assertEquals("B3", SourceTags.tag(1, 2))
        assertEquals("a1", SourceTags.tag(26, 0))
        assertEquals("0A", SourceTags.tag(52, 9))
        assertEquals("A1", SourceTags.tag(62, 35), "beyond the alphabet the tag repeats; the colour and the label still tell them apart")
    }

    @Test
    fun labelsAreAsShortAsTheSourcesAllow() {
        val sidecar = LogSource("shop", "api-a", "envoy")
        assertEquals(mapOf(a to "api", sidecar to "envoy"), SourceTags.labels(listOf(a, sidecar)))
        assertEquals(mapOf(a to "a", b to "b"), SourceTags.labels(listOf(a, b)), "the shared name of the pods goes")
        assertEquals("a/envoy", SourceTags.labels(listOf(a, b, sidecar)).getValue(sidecar))

        val replicaSet = listOf("orders-7d9c8-x2k4q", "orders-7d9c8-m5n7p").map { LogSource("shop", it, "orders") }
        assertEquals(listOf("x2k4q", "m5n7p"), SourceTags.labels(replicaSet).values.toList())
        val rollout = listOf("orders-7d9c8-x2k4q", "orders-5f6b7-q9w2e").map { LogSource("shop", it, "orders") }
        assertEquals(listOf("7d9c8-x2k4q", "5f6b7-q9w2e"), SourceTags.labels(rollout).values.toList(), "cut at a dash only")
        val statefulSet = listOf("db", "db-1").map { LogSource("shop", it, "postgres") }
        assertEquals(listOf("db", "db-1"), SourceTags.labels(statefulSet).values.toList(), "no shared part ending in a dash")
    }

    @Test
    fun theClockIsUtcWithMilliseconds() {
        assertEquals("00:00:00.000Z", LogFormat.clock(Instant.fromEpochSeconds(0)))
        assertEquals("10:15:30.120Z", LogFormat.clock(Instant.parse("2026-12-05T10:15:30.120456Z")))
        assertEquals("23:59:59.999Z", LogFormat.clock(Instant.parse("1969-12-31T23:59:59.999Z")))
    }

    @Test
    fun copiedTextHasOneLinePerLogLineAndNoMarkers() {
        val time = Instant.parse("2026-12-05T10:15:30Z")
        val rows = listOf(
            LogRow.Line(1, LogLine(a, time, "GET / 200"), null),
            LogRow.Marker(2, LogMarker.PodAdded, null, "api-b", Fixtures.Now, null),
            LogRow.Line(3, LogLine(b, time + 5.milliseconds, "GET /x 404"), null),
        )
        assertEquals("GET / 200\nGET /x 404", LogFormat.copy(rows, sources = false, timestamps = false))
        assertEquals(
            "api-a/api 2026-12-05T10:15:30Z GET / 200\napi-b/api 2026-12-05T10:15:30.005Z GET /x 404",
            LogFormat.copy(rows, sources = true, timestamps = true),
        )
    }

    @Test
    fun jsonLinesArePrettyPrintedAsWritten() {
        val line = """{"level":"info","msg":"order \"A-1\" created","items":[1,2.5e3,{"sku":"x"}],"ok":true,"none":null,"empty":{}}"""
        val expected = """
            {
              "level": "info",
              "msg": "order \"A-1\" created",
              "items": [
                1,
                2.5e3,
                {
                  "sku": "x"
                }
              ],
              "ok": true,
              "none": null,
              "empty": {}
            }
        """.trimIndent()
        assertEquals(expected, JsonPretty.format(line))
        assertEquals("[]", JsonPretty.format("  [ ]  "))
    }

    @Test
    fun anythingButOneJsonValueIsLeftAlone() {
        assertNull(JsonPretty.format("INFO {\"a\":1}"))
        assertNull(JsonPretty.format("\"just a string\""))
        assertNull(JsonPretty.format("{\"a\":1} trailing"))
        assertNull(JsonPretty.format("{\"a\":01}"))
        assertNull(JsonPretty.format("{\"a\":\"unterminated}"))
        assertNull(JsonPretty.format("{\"a\":\"bad \\x escape\"}"))
        assertNull(JsonPretty.format("{a:1}"))
        assertNull(JsonPretty.format("[1,]"))
        assertNull(JsonPretty.format("[".repeat(100) + "]".repeat(100)), "too deep to indent sensibly")
        assertNotNull(JsonPretty.format("[".repeat(64) + "]".repeat(64)), "deep, but within the limit")
    }
}
