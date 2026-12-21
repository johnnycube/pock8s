package io.github.johnnycube.pock8s.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals

class KeptFieldsTest {
    private fun fields(vararg entries: Pair<String, FieldNode>) = FieldNode.Fields(entries.map { (name, value) -> Field(name, value) })

    private val obj = fields(
        "apiVersion" to FieldNode.Text("example.com/v1"),
        "kind" to FieldNode.Text("Widget"),
        "metadata" to fields("name" to FieldNode.Text("w"), "labels" to fields("app" to FieldNode.Text("w"))),
        "spec" to fields("size" to FieldNode.Numeric("3"), "template" to fields("big" to FieldNode.Text("x".repeat(100)))),
        "status" to fields(
            "conditions" to FieldNode.Items(listOf(fields("type" to FieldNode.Text("Ready"), "status" to FieldNode.Text("True")))),
            "phase" to FieldNode.Text("Running"),
        ),
    )

    @Test
    fun onlyTheIdentityAndTheSubtreesAtTheLeadingKeysStay() {
        val kept = KeptFields.of(obj, setOf(ObjectPath.of("status", "conditions"), ObjectPath.of("spec", "size")))
        assertEquals(
            fields(
                "apiVersion" to FieldNode.Text("example.com/v1"),
                "kind" to FieldNode.Text("Widget"),
                "spec" to fields("size" to FieldNode.Numeric("3")),
                "status" to obj.at("status").let { status -> fields("conditions" to (status as FieldNode.Fields)["conditions"]!!) },
            ),
            kept,
        )
    }

    @Test
    fun aWiderPathWinsWhateverTheOrderAndAPathThroughAValueKeepsNothing() {
        val wide = KeptFields.of(obj, linkedSetOf(ObjectPath.of("status", "phase"), ObjectPath.of("status")))
        assertEquals(obj["status"], wide["status"])
        val through = KeptFields.of(obj, setOf(ObjectPath.of("status", "phase", "deeper")))
        assertEquals(fields(), through["status"])
        assertEquals(null, KeptFields.of(obj, emptySet())["metadata"])
    }

    /** A2 review L2: a path that does not start with a key keeps no more than the identity, never the whole object. */
    @Test
    fun aPathThatDoesNotStartWithAKeyKeepsOnlyTheIdentity() {
        val index = ObjectPath(listOf(ObjectPath.Step.Index(0), ObjectPath.Step.Key("status")))
        assertEquals(KeptFields.of(obj, emptySet()), KeptFields.of(obj, setOf(index)))
        assertEquals(listOf("apiVersion", "kind"), KeptFields.of(obj, setOf(index)).entries.map { it.name })
        val plan = KeptFields.plan(setOf(index, ObjectPath.of("spec", "size")))
        assertEquals(listOf("apiVersion", "kind", "spec"), plan.children.keys.toList())
        assertEquals(true, plan.children.getValue("spec").children.getValue("size").whole)
    }

    /** A path that stops at an index keeps the subtree where its keys end. */
    @Test
    fun aPathKeepsTheSubtreeAtItsLastLeadingKey() {
        val conditions = ObjectPath(listOf(ObjectPath.Step.Key("status"), ObjectPath.Step.Key("conditions"), ObjectPath.Step.Index(0)))
        assertEquals(
            (obj["status"] as FieldNode.Fields)["conditions"],
            (KeptFields.of(obj, setOf(conditions))["status"] as FieldNode.Fields)["conditions"],
        )
    }

    @Test
    fun nodesAreCountedUpToTheLimitOnly() {
        assertEquals(1, KeptFields.nodes(FieldNode.Text("a")))
        val many = FieldNode.Items(List(10_000) { FieldNode.Text("v") })
        assertEquals(KeptFields.MAX_NODES + 1, KeptFields.nodes(many))
    }
}
