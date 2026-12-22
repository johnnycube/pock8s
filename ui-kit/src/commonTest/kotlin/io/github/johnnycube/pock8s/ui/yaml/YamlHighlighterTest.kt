package io.github.johnnycube.pock8s.ui.yaml

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The YAML line highlighter of the viewer, the editor and the Helm screens: token kinds by line, without a parser. */
class YamlHighlighterTest {
    private fun kinds(text: String): List<Pair<String, YamlTokenKind>> =
        YamlHighlighter.highlight(listOf(text)).single().let { line ->
            line.tokens.map { line.text.substring(it.start, it.end) to it.kind }
        }

    @Test
    fun keysAndScalarsHaveTheirKinds() {
        assertTrue("replicas" to YamlTokenKind.KEY in kinds("replicas: 3"))
        assertTrue("3" to YamlTokenKind.NUMBER in kinds("replicas: 3"))
        assertTrue("true" to YamlTokenKind.BOOLEAN in kinds("enabled: true"))
        assertTrue("~" to YamlTokenKind.NULL in kinds("value: ~"))
        assertTrue("\"3\"" to YamlTokenKind.STRING in kinds("tag: \"3\""))
        assertTrue("# why" to YamlTokenKind.COMMENT in kinds("port: 80 # why"))
    }

    @Test
    fun aBlockScalarIsTextUnderItsKey() {
        val lines = YamlHighlighter.highlight(listOf("notes: |", "  key: not a key", "next: 1"))
        assertTrue(lines[1].tokens.none { it.kind == YamlTokenKind.KEY }, "${lines[1]}")
        assertEquals(YamlTokenKind.KEY, lines[2].tokens.first().kind)
    }

    @Test
    fun documentMarkersAndSequencesAreMarked() {
        assertTrue(kinds("---").isNotEmpty())
        assertTrue(kinds("- name: web").any { it.second == YamlTokenKind.PUNCTUATION })
    }
}
