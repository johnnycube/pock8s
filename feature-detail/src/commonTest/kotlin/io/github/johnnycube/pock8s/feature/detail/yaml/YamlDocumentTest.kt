package io.github.johnnycube.pock8s.feature.detail.yaml

import io.github.johnnycube.pock8s.domain.testing.WallBudget
import io.github.johnnycube.pock8s.ui.yaml.YamlTokenKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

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
    fun theVersionIsTheObjectsOwn() {
        fun version(text: String) = YamlDocument.parse(text).resourceVersion
        val nested = "metadata:\n  labels:\n    resourceVersion: \"1\"\n  resourceVersion: \"7\"\nspec:\n  resourceVersion: \"2\""
        assertEquals("7", version(nested))
        assertEquals("7", version("metadata:\n  resourceVersion: 7"))
        assertNull(version("data:\n  resourceVersion: \"2\""))
        assertNull(version("metadata:\nspec:\n  resourceVersion: \"2\""))
        assertNull(document.resourceVersion)
    }

    /** Lines added above and beside closed folds: each stays closed at its new line, and no other closes in its place. */
    @Test
    fun closedFoldsAreFoundAgainInANewerText() {
        val old = YamlDocument.parse("metadata:\n  labels:\n    a: b\nspec:\n  ports:\n  - name: x\n    port: 1\n  - name: x\n    port: 2")
        val new = YamlDocument.parse(
            "metadata:\n  annotations:\n    n: m\n  labels:\n    a: b\nspec:\n  ports:\n  - name: x\n    port: 1\n  - name: x\n    port: 3",
        )
        assertEquals(setOf(3, 9), new.foldsFrom(old, setOf(1, 7)))
        assertEquals(new.foldStarts() - 1, new.foldsFrom(old, old.foldStarts()))
        assertEquals(emptySet(), new.foldsFrom(old, emptySet()))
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

    /**
     * A 5,000-line object is highlighted and its folds computed well inside one frame budget per hundred lines. The
     * cost is compared with that of 500 lines a moment earlier (linear work is 10 times, the limit is 25), so a busy
     * machine does not fail it and a pass that is quadratic in the lines does.
     */
    @Test
    fun fiveThousandLinesParseWithinBudget() {
        fun cost(lines: Int): Duration {
            val text = YamlSamples.large(lines)
            YamlDocument.parse(text)
            return WallBudget.bestOf { YamlDocument.parse(text) }
        }

        val reference = cost(500)
        val elapsed = cost(5_000)
        val parsed = YamlDocument.parse(YamlSamples.large(5_000))

        assertTrue(parsed.lineCount >= 5_000)
        assertTrue(parsed.foldStarts().size > 1_000)
        WallBudget.assertScalesLikeReference("5,000 lines", reference, elapsed, maxRatio = 25.0)
        val collapsedAll = parsed.visibleLines(parsed.foldStarts())
        assertTrue(collapsedAll.size < 10, "collapse all leaves the top level")
    }
}
