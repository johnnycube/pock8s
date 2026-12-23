package io.github.johnnycube.pock8s.data.observability

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The decoders' own rules (M7-3, M7-4), over their main sources: no file, no network, no log, and no refusal that carries a
 * parser's message, which can quote the answer. The module rule (`ModuleDependencyRules`, kind DATA_OBSERVABILITY) keeps
 * clients and network libraries off the classpath; this keeps the JDK's own off the code. Lists of words, not proofs.
 */
class ObservabilityArchitectureTest {
    private val module = File(".").canonicalFile.let { if (it.name == "data-observability") it else it.resolve("data-observability") }

    private val sources: Map<String, String> = module.resolve("src").walkTopDown()
        .filter { it.isFile && it.extension == "kt" && it.parentFile.path.contains("Main${File.separator}") }
        .associate { it.relativeTo(module).invariantSeparatorsPath to it.readText() }

    private fun filesMatching(regex: Regex): Set<String> = sources.filterValues { regex.containsMatchIn(it) }.keys

    @Test
    fun theSourcesAreFound() {
        assertTrue(DECODERS.all { it in sources }, sources.keys.toString())
    }

    @Test
    fun noFileNoNetworkNoLog() {
        val forbidden = Regex(
            """\b(java\.|java\.net|FileInputStream|Socket|URL\s*\(|println|print\s*\(|printStackTrace|System\.(out|err)|""" +
                """android\.util\.Log|Logger)""",
        )
        assertEquals(emptySet(), filesMatching(forbidden))
    }

    @Test
    fun noRefusalCarriesAnExceptionOrItsMessage() {
        assertEquals(emptySet(), filesMatching(Regex("""\.(message|localizedMessage|cause)\b|\bthrow\b""")))
    }

    @Test
    fun everyTextIsMeasuredBeforeItIsParsed() {
        for (path in DECODERS) {
            val decoder = sources.getValue(path)
            assertEquals(1, Regex("""Json\.parseToJsonElement""").findAll(decoder).count(), path)
            assertTrue(decoder.indexOf("JsonShape.within(") in 0 until decoder.indexOf("Json.parseToJsonElement"), path)
        }
        assertEquals(DECODERS, filesMatching(Regex("""parseToJsonElement""")))
    }

    private companion object {
        const val ROOT = "src/commonMain/kotlin/io/github/johnnycube/pock8s/data/observability"
        val DECODERS = setOf("$ROOT/MetricsJsonDecoder.kt", "$ROOT/PrometheusJsonDecoder.kt")
    }
}
