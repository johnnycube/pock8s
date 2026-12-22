package io.github.johnnycube.pock8s.data.helm

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The decoder's own rules (M7-5), over its main sources: it inflates only in the JVM's [GzipInflate], a chunk at a time with
 * the cap, never a stream read whole; it reads no file, opens no connection and logs nothing. The module rule
 * (`ModuleDependencyRules`, kind DATA_HELM) keeps clients, network and database libraries off its classpath; this keeps the
 * JDK's own off its code. Lists of words over the sources, not proofs.
 */
class HelmArchitectureTest {
    private val module = File(".").canonicalFile.let { if (it.name == "data-helm") it else it.resolve("data-helm") }

    private val sources: Map<String, String> = module.resolve("src").walkTopDown()
        .filter { it.isFile && it.extension == "kt" && it.parentFile.path.contains("Main${File.separator}") }
        .associate { it.relativeTo(module).invariantSeparatorsPath to it.readText() }

    private fun filesMatching(regex: Regex): Set<String> = sources.filterValues { regex.containsMatchIn(it) }.keys

    @Test
    fun theSourcesAreFound() {
        assertTrue("src/commonMain/kotlin/io/github/johnnycube/pock8s/data/helm/HelmReleaseDecoder.kt" in sources, sources.keys.toString())
        assertTrue("src/jvmMain/kotlin/io/github/johnnycube/pock8s/data/helm/GzipInflate.kt" in sources)
    }

    @Test
    fun onlyTheJvmInflaterKnowsJavaUtilZip() {
        assertEquals(setOf(GZIP), filesMatching(Regex("""import\s+java\.util\.zip\b""")))
        assertTrue(sources.keys.filter { it.startsWith("src/commonMain/") }.none { sources.getValue(it).contains("import java.") })
    }

    @Test
    fun nothingIsReadWholeOrWithoutTheCap() {
        assertEquals(emptySet(), filesMatching(Regex("""\b(readBytes|readAllBytes|readText|readNBytes|transferTo|copyTo)\s*\(""")))
        // The one call of the inflater passes the domain's cap.
        assertEquals(setOf(DECODER), filesMatching(Regex("""\binflate\s*\.\s*inflate\s*\(""")))
        assertTrue(sources.getValue(DECODER).contains("inflate.inflate(decoded, HelmLimits.MAX_INFLATED_BYTES)"))
        assertTrue(Regex("""if \(size >= max\)""").containsMatchIn(sources.getValue(GZIP)))
        assertTrue(Regex("""ByteArray\(minOf\(max, """).findAll(sources.getValue(GZIP)).count() == 2, "every buffer is bounded by the cap")
        // The values are rendered by the bounded renderer only, never by a serializer that makes the whole text first.
        assertEquals(emptySet(), filesMatching(Regex("""prettyPrint|encodeToString""")))
    }

    @Test
    fun noFileNoNetworkNoLog() {
        val forbidden = Regex(
            """\b(java\.net|java\.nio\.file|java\.io\.File\b|FileInputStream|FileOutputStream|Socket|URL\s*\(|println|print\s*\(|""" +
                """printStackTrace|System\.(out|err)|android\.util\.Log|java\.util\.logging|Logger)""",
        )
        assertEquals(emptySet(), filesMatching(forbidden))
    }

    @Test
    fun noRefusalCarriesAnExceptionOrItsMessage() {
        // Exceptions are caught by type and dropped: a parser's message can quote the payload.
        assertEquals(emptySet(), filesMatching(Regex("""\.(message|localizedMessage|cause)\b|\bthrow\b""")))
    }

    private companion object {
        const val DECODER = "src/commonMain/kotlin/io/github/johnnycube/pock8s/data/helm/HelmReleaseDecoder.kt"
        const val GZIP = "src/jvmMain/kotlin/io/github/johnnycube/pock8s/data/helm/GzipInflate.kt"
    }
}
