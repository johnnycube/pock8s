package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.yaml.YamlLimits
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTextReading
import io.github.johnnycube.pock8s.domain.model.FieldNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A descriptor as an author writes it; `as: colour` stands at line 12 (M6-1's acceptance). */
internal val COLOUR_DESCRIPTOR = """
    apiVersion: descriptors.pock8s.johnnycube.github.io/v1alpha1
    kind: ResourceDescriptor
    metadata:
      name: widget
    spec:
      match: {group: example.com, kind: Widget}
      columns:
        - name: Ready
          path: .status.ready
        # The size, as the author wants it shown.
        - name: Size
          as: colour
          path: .spec.size
      sections:
      - name: Storage
        fields:
          - label: Class
            path: .spec.storageClass
""".trimIndent() + "\n"

class DescriptorTextsTest {
    private val texts = KubeDescriptorTexts()

    private fun read(text: String) = assertIs<DescriptorTextReading.Read>(texts.read(text)).trees

    /**
     * A1 review, L1: the reader takes kube-kmp's descriptor profile, not the wider manifest one: 256 KiB, depth 64,
     * 100,000 nodes, 10,000 nodes made by aliases.
     */
    @Test
    fun theReaderUsesTheDescriptorLimits() {
        assertEquals(YamlLimits.Descriptor, KubeDescriptorTexts.LIMITS)
        assertEquals(YamlLimits(256 * 1024, 64, 100_000, 10_000, 100, 4_096), KubeDescriptorTexts.LIMITS)
    }

    @Test
    fun everyEntryGetsTheLineOfItsKey() {
        val tree = read(COLOUR_DESCRIPTOR).single()
        val lines = tree.lines
        assertEquals(12, lines["/spec/columns/1/as"])
        assertEquals(11, lines["/spec/columns/1/name"])
        assertEquals(1, lines["/apiVersion"])
        // A block value hangs from its key's line, not from the line it starts on.
        assertEquals(3, lines["/metadata"])
        assertEquals(5, lines["/spec"])
        assertEquals(6, lines["/spec/match"])
        assertEquals(7, lines["/spec/columns"])
        assertEquals(14, lines["/spec/sections"])
        assertEquals(16, lines["/spec/sections/0/fields"])
        // A list item has no key: it starts on its own line.
        assertEquals(11, lines["/spec/columns/1"])
        assertEquals(17, lines["/spec/sections/0/fields/0"])
    }

    @Test
    fun theTreeIsTheDomainsTree() {
        val content = read("a: 10000000000000000000001\nb: [x, true, null]\nc: {d: '1'}\n").single().content
        assertEquals(FieldNode.Numeric("10000000000000000000001"), content.entries[0].value)
        assertEquals(
            listOf(FieldNode.Text("x"), FieldNode.Bool(true), FieldNode.Null),
            (content.entries[1].value as FieldNode.Items).values,
        )
        assertEquals(FieldNode.Text("1"), (content.entries[2].value as FieldNode.Fields).entries.single().value)
    }

    @Test
    fun documentsAreReadInOrderAndEmptyOnesSkipped() {
        val trees = read("---\na: 1\n---\n# only a comment\n---\nb: 2\n")
        assertEquals(listOf("a", "b"), trees.map { it.content.entries.single().name })
        assertEquals(6, trees[1].lines["/b"])
        assertEquals(1, read("\uFEFFa: 1\n").size)
        assertEquals(emptyList(), read(""))
    }

    @Test
    fun aDocumentThatIsNotAMappingIsRefusedAtItsLine() {
        val refused = assertIs<DescriptorTextReading.Refused>(texts.read("a: 1\n---\n- x\n- y\n")).problem
        assertEquals(DescriptorProblem.Code.DOCUMENT_NOT_MAPPING, refused.code)
        assertEquals(3, refused.line)
    }

    @Test
    fun aSyntaxErrorHasItsLineAndNoneOfTheText() {
        val secretish = "s3cr3t-token-value"
        val refused = assertIs<DescriptorTextReading.Refused>(texts.read("a: 1\nb: [$secretish\nc: {: $secretish\n")).problem
        assertTrue(refused.line != null && refused.line!! >= 2, "$refused")
        assertTrue(secretish !in refused.toString(), refused.toString())
        assertEquals(DescriptorProblem.Code.YAML_SYNTAX, refused.code)
        assertEquals(emptyList(), refused.args)
        val duplicate = assertIs<DescriptorTextReading.Refused>(texts.read("a: $secretish\na: $secretish\n")).problem
        assertEquals(DescriptorProblem.Code.YAML_DUPLICATE_KEY, duplicate.code)
        assertEquals(2, duplicate.line)
        val tagged = assertIs<DescriptorTextReading.Refused>(texts.read("a: !$secretish x\n")).problem
        assertTrue(secretish !in tagged.toString(), tagged.toString())
    }

    /** The billion laughs: the library stops at 10,000 values made by aliases, long before the tree grows. */
    @Test
    fun anAnchorBombIsRefused() {
        val bomb = buildString {
            append("a: &a [x, x, x, x, x, x, x, x, x, x]\n")
            for (level in 'b'..'i') {
                val previous = level - 1
                append(
                    "$level: &$level [*$previous, *$previous, *$previous, *$previous, *$previous, *$previous, *$previous, *$previous, *$previous, *$previous]\n",
                )
            }
        }
        val refused = assertIs<DescriptorTextReading.Refused>(texts.read(bomb)).problem
        assertEquals(DescriptorProblem.Code.YAML_LIMIT, refused.code)
    }

    @Test
    fun aTextOverTheLimitIsRefusedBeforeReading() {
        val large = "a: \"" + "\u00E9".repeat(KubeDescriptorTexts.MAX_BYTES / 2) + "\"\n"
        val refused = assertIs<DescriptorTextReading.Refused>(texts.read(large)).problem
        assertEquals(DescriptorProblem(DescriptorProblem.Code.TEXT_TOO_LARGE, args = listOf("256")), refused)
        val lone = assertIs<DescriptorTextReading.Refused>(texts.read("a: 1\nb: \"\uD800\"\n")).problem
        assertEquals(DescriptorProblem(DescriptorProblem.Code.TEXT_INVALID_CHARACTER, line = 2), lone)
    }

    /** The library counts columns in code points; characters outside the basic plane before a flow value must not shift it. */
    @Test
    fun aFlowValueAfterCharactersOutsideTheBasicPlaneKeepsItsKeysLine() {
        val faces = "\uD83D\uDE00".repeat(6)
        val lines = read("spec:\n  columns:\n  - {name: \"$faces\", columns: [x]}\n").single().lines
        assertEquals(3, lines["/spec/columns/0/columns"])
        assertEquals(2, lines["/spec/columns"])
        val same = read("a: {b: \"$faces\", c: {d: 1}}\ne:\n  f: {g: [1]}\n").single().lines
        assertEquals(1, same["/a/c"])
        assertEquals(3, same["/e/f/g"])
    }

    @Test
    fun aKeyLineIsFoundOnlyWhereTheKeyStands() {
        // A comment above a list item and a quoted key; an anchor after the key.
        val lines = read("x:\n  # note\n  \"y\": &anchor\n    - 1\nz:\n\n  - 2\n").single().lines
        assertEquals(1, lines["/x"])
        assertEquals(3, lines["/x/y"])
        assertEquals(5, lines["/z"])
        assertEquals(4, lines["/x/y/0"])
    }
}
