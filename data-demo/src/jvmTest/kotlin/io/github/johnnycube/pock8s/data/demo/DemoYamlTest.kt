package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.testing.Fixtures.fields
import io.github.johnnycube.pock8s.domain.testing.Fixtures.text
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DemoYamlTest {
    @Test
    fun itIsLaidOutAsKubectlDoes() {
        val content = fields(
            "spec" to fields(
                "containers" to FieldNode.Items(
                    listOf(fields("name" to text("api"), "ports" to FieldNode.Items(listOf(fields("port" to FieldNode.Numeric("80")))))),
                ),
                "empty" to fields(),
                "none" to FieldNode.Items(emptyList()),
                "nothing" to FieldNode.Null,
                "paused" to FieldNode.Bool(true),
            ),
            "values" to FieldNode.Items(listOf(text("a"), FieldNode.Items(listOf(text("b"))), FieldNode.Masked(4))),
        )
        val expected = """
            |spec:
            |  containers:
            |  - name: api
            |    ports:
            |    - port: 80
            |  empty: {}
            |  none: []
            |  nothing: null
            |  paused: true
            |values:
            |- a
            |- - b
            |- "***"
            |
        """.trimMargin()
        assertEquals(expected, DemoYaml.write(content))
    }

    /** Text stays text: whatever YAML would read as something else is in quotes. */
    @Test
    fun textThatReadsAsSomethingElseIsQuoted() {
        val plain =
            listOf("api", "registry.demo.pock8s.invalid/api:1.4.2", "250m", "64Mi", "app.kubernetes.io/name", "Created pod:api", "/etc/api")
        plain.forEach { assertEquals("a: $it\n", DemoYaml.write(fields("a" to text(it)))) }
        val words = listOf("", "true", "No", "null", "1.5", "14", "6c9d8b7f54", "2026-12-05T10:00:00Z", "0/3 x")
        val signs = listOf("a: b", "a #b", "-", "a ", " a", "a:", "*")
        (words + signs).forEach { assertEquals("a: \"$it\"\n", DemoYaml.write(fields("a" to text(it)))) }
        assertEquals("a: \"\\\"x\\\"\\\\ \\n \\x1b\"\n", DemoYaml.write(fields("a" to text("\"x\"\\ \n \u001B"))))
        assertEquals("a: |\n  b\n\n    c\n", DemoYaml.write(fields("a" to text("b\n\n  c\n"))))
    }

    @Test
    fun theYamlOfADeploymentSaysWhatTheListDoes() = runTest {
        val session = DemoKit(this).session()
        val yaml = session.resources.yaml(API, SecretMasking.policyFor(API.kind)).value()
        listOf("  replicas: 2\n", "  readyReplicas: 1\n", "    reason: MinimumReplicasUnavailable\n", "      app: api\n")
            .forEach { assertEquals(true, it in yaml, it + yaml) }
        val config = ObjectRef(GroupKind.CONFIG_MAP, "shop", "api-config")
        val data = session.resources.yaml(config, SecretMasking.policyFor(config.kind)).value()
        assertEquals(true, "data:\n  config.yaml: |\n    cache:\n      path: /var/cache/api\n" in data, data)
    }
}
