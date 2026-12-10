package io.github.johnnycube.pock8s.feature.detail.edit

import io.github.johnnycube.pock8s.domain.edit.Noise
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.testing.WallBudget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The line diff of an edit's dry run (M4-1 design 3.7): the YAML it diffs, the Myers script, folding and pairing. */
class LineDiffTest {
    private val noise = Noise(statusSubresource = true)
    private val masked: (Int?) -> String = { MaskedLabel.marker(it) }

    private fun obj(vararg fields: Pair<String, FieldNode>) = FieldNode.Fields(fields.map { (name, value) -> Field(name, value) })

    @Test
    fun theTreeIsBlockYamlWithoutTheNoise() {
        val tree = obj(
            "metadata" to obj(
                "name" to FieldNode.Text("web"),
                "resourceVersion" to FieldNode.Text("7"),
                "generation" to FieldNode.Numeric("3"),
            ),
            "spec" to obj(
                "replicas" to FieldNode.Numeric("2"),
                "paused" to FieldNode.Bool(false),
                "ports" to FieldNode.Items(
                    listOf(obj("name" to FieldNode.Text("http"), "port" to FieldNode.Numeric("80")), FieldNode.Text("x")),
                ),
                "empty" to FieldNode.Fields(emptyList()),
                "note" to FieldNode.Text("yes"),
                "path" to FieldNode.Text("a: b"),
            ),
            "data" to obj("password" to FieldNode.Masked(12, "f1")),
            "status" to obj("ready" to FieldNode.Numeric("2")),
        )
        assertEquals(
            listOf(
                "metadata:",
                "  name: web",
                "spec:",
                "  replicas: 2",
                "  paused: false",
                "  ports:",
                "  - name: http",
                "    port: 80",
                "  - x",
                "  empty: {}",
                "  note: \"yes\"",
                "  path: \"a: b\"",
                "data:",
                "  password: ${MaskedLabel.marker(12)}",
            ),
            TreeText.lines(tree, noise, masked),
        )
    }

    /** A text value that spells the marker is quoted, so only a masked value ends its line in the bare marker. */
    @Test
    fun onlyAMaskedValueReadsAsMasked() {
        val lines = TreeText.lines(obj("a" to FieldNode.Masked(3), "b" to FieldNode.Text(MaskedLabel.marker(3))), noise, masked)
        assertEquals(MaskedLabel.Masked("a: ", 3), MaskedLabel.parse(lines[0]))
        assertNull(MaskedLabel.parse(lines[1]))
    }

    @Test
    fun theScriptIsTheShortest() {
        val old = listOf("a", "b", "c", "d", "e")
        val new = listOf("a", "c", "x", "d", "e", "f")
        assertEquals(
            listOf(
                DiffLine.Same(0, 0, "a"),
                DiffLine.Removed(1, "b"),
                DiffLine.Same(2, 1, "c"),
                DiffLine.Added(2, "x"),
                DiffLine.Same(3, 3, "d"),
                DiffLine.Same(4, 4, "e"),
                DiffLine.Added(5, "f"),
            ),
            LineDiff.of(old, new),
        )
        assertEquals(old.map { DiffLine.Same(old.indexOf(it), old.indexOf(it), it) }, LineDiff.of(old, old))
        assertEquals(listOf(DiffLine.Added(0, "a")), LineDiff.of(emptyList(), listOf("a")))
    }

    @Test
    fun everyLineOfBothTextsIsInTheScriptInOrder() {
        val old = (0 until 300).map { "line $it" }
        val new = old.filterIndexed { index, _ -> index % 7 != 0 }.map { if (it.endsWith("5")) "$it changed" else it } + "tail"
        val diff = LineDiff.of(old, new)
        assertEquals(old, diff.mapNotNull { (it as? DiffLine.Same)?.text ?: (it as? DiffLine.Removed)?.text })
        assertEquals(new, diff.mapNotNull { (it as? DiffLine.Same)?.text ?: (it as? DiffLine.Added)?.text })
    }

    /** Two unrelated texts beyond the edit limit: the middle is removed and added whole, quickly and in bounded memory. */
    @Test
    fun aHugeDifferenceIsShownWhole() {
        val old = (0 until 3_000).map { "old $it" }
        val new = (0 until 3_000).map { "new $it" }
        val diff = LineDiff.of(old, new)
        assertEquals(3_000, diff.count { it is DiffLine.Removed })
        assertEquals(3_000, diff.count { it is DiffLine.Added })
        // Ten times the lines, with the edit limit in between: linear in the limit, so well within ten times ten.
        val reference = WallBudget.bestOf { LineDiff.of(old.take(300), new.take(300)) }
        val measured = WallBudget.bestOf { LineDiff.of(old, new) }
        WallBudget.assertScalesLikeReference("line diff of 3,000 unrelated lines", reference, measured, maxRatio = 30.0)
    }

    @Test
    fun equalRunsAreFoldedToTheirContext() {
        val old = (0 until 20).map { "l$it" }
        val new = old.toMutableList().also { it[10] = "changed" }
        val folded = LineDiff.folded(LineDiff.of(old, new))
        assertEquals(DiffLine.Skipped(7), folded.first())
        assertEquals(DiffLine.Skipped(6), folded.last())
        assertEquals(listOf("l7", "l8", "l9"), folded.subList(1, 4).map { (it as DiffLine.Same).text })
        assertTrue(DiffLine.Removed(10, "l10") in folded && DiffLine.Added(10, "changed") in folded)
    }

    @Test
    fun aChangedLineStandsBesideItsNewVersion() {
        val rows = LineDiff.sideBySide(LineDiff.of(listOf("a", "b", "c"), listOf("a", "B", "x", "c")))
        assertEquals(
            listOf(
                SideBySide(DiffLine.Same(0, 0, "a"), DiffLine.Same(0, 0, "a")),
                SideBySide(DiffLine.Removed(1, "b"), DiffLine.Added(1, "B")),
                SideBySide(null, DiffLine.Added(2, "x")),
                SideBySide(DiffLine.Same(2, 3, "c"), DiffLine.Same(2, 3, "c")),
            ),
            rows,
        )
    }
}
