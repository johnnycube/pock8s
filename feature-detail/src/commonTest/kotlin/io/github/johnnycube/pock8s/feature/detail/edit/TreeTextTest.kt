package io.github.johnnycube.pock8s.feature.detail.edit

import io.github.johnnycube.pock8s.domain.edit.Noise
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The text of an edit's line diff (M4-1 design 3.7): the block YAML it diffs and the masked values in it. */
class TreeTextTest {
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
}
