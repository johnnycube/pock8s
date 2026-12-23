package io.github.johnnycube.pock8s.data.observability

import io.github.johnnycube.pock8s.domain.model.PrometheusDecoding
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.PrometheusPayload
import io.github.johnnycube.pock8s.domain.model.PrometheusRefusal
import io.github.johnnycube.pock8s.domain.model.PrometheusResultType
import io.github.johnnycube.pock8s.domain.model.PrometheusSample
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

/**
 * Prometheus's answers (M7-4): the two result types the built-in queries ask for, in the shape Prometheus 3 writes them,
 * and hostile answers a workload behind the proxy could send, which must be refused or skipped, never read as zero.
 */
class PrometheusJsonDecoderTest {
    private val decoder = PrometheusDecoders.json()
    private val matrix = PrometheusResultType.MATRIX
    private val vector = PrometheusResultType.VECTOR

    private fun fixture(name: String) = PrometheusPayload(checkNotNull(javaClass.getResource("/prometheus/$name")).readBytes())

    private fun text(json: String) = PrometheusPayload(json.encodeToByteArray())

    private fun refusal(json: String, type: PrometheusResultType = matrix) =
        assertIs<PrometheusDecoding.Refused>(decoder.decode(text(json), type)).refusal

    private fun range(values: String) =
        """{"status":"success","data":{"resultType":"matrix","result":[{"metric":{},"values":[$values]}]}}"""

    @Test
    fun aRangeIsReadAsItsSamples() {
        val decoded = assertIs<PrometheusDecoding.Decoded>(decoder.decode(fixture("range-cpu.json"), matrix))
        assertEquals(0, decoded.skipped)
        assertEquals(
            listOf(
                PrometheusSample(Instant.fromEpochSeconds(1766484000), 0.012403),
                PrometheusSample(Instant.fromEpochSeconds(1766484060), 0.0131),
                PrometheusSample(Instant.fromEpochSeconds(1766484120), 0.011998),
            ),
            decoded.series.single(),
        )
    }

    /**
     * Answers recorded from Prometheus v3.5.0 on k3s v1.35.5 through the API server's proxy, for the built-in node queries
     * a few minutes after Prometheus started (`recorded-*.json`): every sample read, none skipped, at the step asked for.
     */
    @Test
    fun recordedAnswersOfPrometheusAreReadWhole() {
        val cpu = assertIs<PrometheusDecoding.Decoded>(decoder.decode(fixture("recorded-range-cpu.json"), matrix))
        assertEquals(0, cpu.skipped)
        assertEquals(4, cpu.series.single().size)
        assertEquals(PrometheusSample(Instant.fromEpochSeconds(1798052760), 0.010450456237012998), cpu.series.single().first())
        val memory = assertIs<PrometheusDecoding.Decoded>(decoder.decode(fixture("recorded-range-memory.json"), matrix))
        assertEquals(listOf(732827648.0, 735940608.0, 742744064.0, 742051840.0, 746618880.0), memory.series.single().map { it.value })
        assertEquals(listOf(60L, 60L, 60L, 60L), memory.series.single().zipWithNext { a, b -> (b.at - a.at).inWholeSeconds })
        // The restarts of a workload on a cluster without kube-state-metrics: no series, which the chart shows as no data.
        assertEquals(PrometheusDecoding.Decoded(emptyList()), decoder.decode(fixture("recorded-instant-empty.json"), vector))
    }

    @Test
    fun anInstantVectorIsOneSampleWithItsFractionOfASecond() {
        val decoded = assertIs<PrometheusDecoding.Decoded>(decoder.decode(fixture("instant-restarts.json"), vector))
        assertEquals(PrometheusSample(Instant.fromEpochMilliseconds(1766487600123), 2.0), decoded.series.single().single())
    }

    @Test
    fun noSeriesIsAnEmptyAnswerNotZero() {
        assertEquals(PrometheusDecoding.Decoded(emptyList()), decoder.decode(fixture("empty-matrix.json"), matrix))
    }

    @Test
    fun prometheusOwnErrorGivesItsTypeNeverItsText() {
        assertEquals(PrometheusDecoding.Failed("bad_data"), decoder.decode(fixture("error-bad-data.json"), matrix))
        val long = """{"status":"error","errorType":"${"x".repeat(200)}","error":"ignored"}"""
        assertEquals(PrometheusDecoding.Failed(null), decoder.decode(text(long), matrix))
        assertEquals(PrometheusDecoding.Failed(null), decoder.decode(text("""{"status":"error","errorType":"Bad Data<script>"}"""), matrix))
    }

    @Test
    fun onlyTheResultTypeTheQueryAsksForIsRead() {
        assertEquals(PrometheusRefusal.WRONG_TYPE, refusal(String(fixture("range-cpu.json").bytes), vector))
        assertEquals(PrometheusRefusal.WRONG_TYPE, refusal(String(fixture("instant-restarts.json").bytes), matrix))
        assertEquals(PrometheusRefusal.WRONG_TYPE, refusal("""{"status":"success","data":{"resultType":"scalar","result":[1,"2"]}}"""))
        assertEquals(PrometheusRefusal.WRONG_TYPE, refusal("""{"status":"success","data":{"resultType":"string","result":[1,"x"]}}"""))
        assertEquals(PrometheusRefusal.NOT_PROMETHEUS, refusal("""{"status":"success","data":{"resultType":"streams","result":[]}}"""))
    }

    @Test
    fun anythingElseIsNoAnswerOfPrometheus() {
        for (json in listOf(
            "",
            "not json",
            "[]",
            "<html>502 Bad Gateway</html>",
            """{"kind":"Status","status":"Failure"}""",
            """{"status":"success"}""",
            """{"status":"success","data":{"resultType":"matrix"}}""",
            """{"status":"success","data":{"resultType":"matrix","result":{}}}""",
            """{"status":"success","data":{"resultType":"matrix","result":[1]}}""",
            """{"status":"success","data":{"resultType":"matrix","result":[{"values":[]}]}}""",
            """{"status":"success","data":{"resultType":"matrix","result":[{"metric":{},"values":{}}]}}""",
            """{"status":"success","data":{"resultType":"vector","result":[{"metric":{}}]}}""",
        )) {
            assertEquals(PrometheusRefusal.NOT_PROMETHEUS, refusal(json, if ("vector" in json) vector else matrix), json)
        }
    }

    @Test
    fun valuesThatAreNoFiniteNumberAreSkippedAndCounted() {
        val decoded = assertIs<PrometheusDecoding.Decoded>(
            decoder.decode(
                text(
                    range(
                        """[1,"NaN"],[2,"+Inf"],[3,"-Inf"],[4,5],[5,"five"],["6","1"],[7],[8,"1",9],[-9,"1"],[1e12,"1"],""" +
                            """[10,"${"9".repeat(100)}"],[11,"0.5"]""",
                    ),
                ),
                matrix,
            ),
        )
        assertEquals(listOf(PrometheusSample(Instant.fromEpochSeconds(11), 0.5)), decoded.series.single())
        assertEquals(11, decoded.skipped)
    }

    @Test
    fun tooManySeriesOrPointsAreRefusedWholeNotCut() {
        val series = (1..PrometheusLimits.MAX_SERIES + 1).joinToString(",") { """{"metric":{"pod":"p$it"},"values":[[1,"1"]]}""" }
        assertEquals(
            PrometheusRefusal.TOO_MANY,
            refusal("""{"status":"success","data":{"resultType":"matrix","result":[$series]}}"""),
        )
        val points = (1..PrometheusLimits.MAX_POINTS + 1).joinToString(",") { """[$it,"1"]""" }
        assertEquals(PrometheusRefusal.TOO_MANY, refusal(range(points)))
        val most = (1..PrometheusLimits.MAX_POINTS).joinToString(",") { """[$it,"1"]""" }
        assertEquals(
            PrometheusLimits.MAX_POINTS,
            assertIs<PrometheusDecoding.Decoded>(decoder.decode(text(range(most)), matrix)).series.single().size,
        )
    }

    @Test
    fun nestingOrCountsBuiltToExhaustTheParserAreRefusedBeforeParsing() {
        val deep = """{"status":"success","data":{"resultType":"matrix","result":[{"metric":${"[".repeat(10_000)}"""
        assertEquals(PrometheusRefusal.NOT_PROMETHEUS, refusal(deep))
        val wide = """{"status":"success","data":{"resultType":"matrix","result":[{"metric":{${(1..60_000).joinToString(",") {
            "\"l$it\":\"v\""
        }}},"values":[]}]}}"""
        assertEquals(PrometheusRefusal.NOT_PROMETHEUS, refusal(wide))
        // As large as the gateway lets through, one long string: read, and nothing in it is kept.
        val huge = """{"status":"success","data":{"resultType":"matrix","result":[{"metric":{"x":"${"a".repeat(
            PrometheusLimits.MAX_BODY_BYTES.toInt() - 200,
        )}"},"values":[[1,"1"]]}]}}"""
        val decoded = assertIs<PrometheusDecoding.Decoded>(decoder.decode(text(huge), matrix))
        assertEquals(1.0, decoded.series.single().single().value)
    }

    @Test
    fun aMissingErrorTypeIsNoCode() {
        assertNull(assertIs<PrometheusDecoding.Failed>(decoder.decode(text("""{"status":"error"}"""), vector)).errorType)
    }
}
