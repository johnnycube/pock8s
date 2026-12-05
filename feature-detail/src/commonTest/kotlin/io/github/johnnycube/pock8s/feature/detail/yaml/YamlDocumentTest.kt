package io.github.johnnycube.pock8s.feature.detail.yaml

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.measureTime

class YamlDocumentTest {
    private val document = YamlDocument.parse(YamlSamples.deployment)

    private fun kinds(line: Int): List<Pair<String, YamlTokenKind>> =
        document.lines[line].tokens.map { document.lines[line].text.substring(it.start, it.end) to it.kind }

    private fun lineOf(text: String): Int = document.lines.indexOfFirst { it.text.trim() == text }

    @Test
    fun highlightsKeysAndScalarTypes() {
        assertEquals(
            listOf("replicas" to YamlTokenKind.KEY, ":" to YamlTokenKind.PUNCTUATION, "3" to YamlTokenKind.NUMBER),
            kinds(lineOf("replicas: 3")),
        )
        assertEquals(YamlTokenKind.BOOLEAN, kinds(lineOf("paused: false")).last().second)
        assertEquals(YamlTokenKind.NULL, kinds(lineOf("resources: ~")).last().second)
        assertEquals(YamlTokenKind.STRING, kinds(lineOf("status: \"True\"")).last().second, "a quoted True is a string")
        assertEquals(YamlTokenKind.STRING, kinds(lineOf("name: api")).last().second)
    }

    @Test
    fun separatesCommentsAndSequenceMarkers() {
        val image = kinds(lineOf("image: \"registry.example.com/api:1.4.2\" # pinned"))
        assertEquals(
            listOf(
                "image" to YamlTokenKind.KEY,
                ":" to YamlTokenKind.PUNCTUATION,
                "\"registry.example.com/api:1.4.2\"" to YamlTokenKind.STRING,
                "# pinned" to YamlTokenKind.COMMENT,
            ),
            image,
        )
        assertEquals(listOf("-" to YamlTokenKind.PUNCTUATION, "--port=8080" to YamlTokenKind.STRING), kinds(lineOf("- --port=8080")))
        assertEquals("-" to YamlTokenKind.PUNCTUATION, kinds(lineOf("- name: api")).first())
    }

    @Test
    fun blockScalarsAreTextNotKeys() {
        val script = YamlDocument.parse(YamlSamples.configMapWithScript)
        val echo = script.lines.indexOfFirst { it.text.trim() == "echo key: value" }
        assertEquals(listOf(YamlTokenKind.STRING), script.lines[echo].tokens.map { it.kind })
        assertEquals(YamlTokenKind.KEY, script.lines.last().tokens.first().kind, "the block ends at the next key")
        assertEquals(echo + 1, script.foldEnd(script.lines.indexOfFirst { it.text.trim() == "run.sh: |" }))
    }

    @Test
    fun foldsFollowIndentationAndSequencesUnderTheirKey() {
        val containers = lineOf("containers:")
        assertEquals(lineOf("resources: ~"), document.foldEnd(containers), "the sequence at the key's indent belongs to the key")
        assertEquals(lineOf("status:") - 1, document.foldEnd(lineOf("spec:")), "top-level spec ends before status")
        assertNull(document.foldEnd(lineOf("replicas: 3")))
    }

    @Test
    fun collapsedFoldsHideTheirLinesAndSearchRevealsThem() {
        val spec = lineOf("spec:")
        val visible = document.visibleLines(setOf(spec))
        assertTrue(lineOf("replicas: 3") !in visible)
        assertTrue(lineOf("status:") in visible)

        val hit = document.search("8080").single()
        assertEquals(lineOf("- --port=8080"), hit.line)
        assertEquals(setOf(spec), document.foldsHiding(hit.line, setOf(spec, lineOf("status:"))))
    }

    @Test
    fun searchFindsEveryOccurrenceIgnoringCase() {
        val image = lineOf("image: \"registry.example.com/api:1.4.2\" # pinned")
        val hits = document.search("API").filter { it.line == image }
        assertEquals(listOf("api"), hits.map { document.lines[image].text.substring(it.start, it.end) })
        val annotation = document.lines.indexOfFirst { it.text.contains("last-applied") }
        assertEquals(2, document.search("ub").count { it.line == annotation }, "kubectl and kubernetes")
        assertTrue(document.search("").isEmpty())
    }

    /** M3-7: a 5,000-line object is highlighted and its folds computed well inside one frame budget per hundred lines. */
    @Test
    fun fiveThousandLinesParseWithinBudget() {
        val text = YamlSamples.large(5_000)
        YamlDocument.parse(text)

        val elapsed = measureTime { repeat(5) { YamlDocument.parse(text) } } / 5
        val parsed = YamlDocument.parse(text)

        assertTrue(parsed.lineCount >= 5_000)
        assertTrue(parsed.foldStarts().size > 1_000)
        assertTrue(elapsed < 300.milliseconds, "5,000 lines took $elapsed")
        val collapsedAll = parsed.visibleLines(parsed.foldStarts())
        assertTrue(collapsedAll.size < 10, "collapse all leaves the top level")
    }
}
