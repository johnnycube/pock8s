package io.github.johnnycube.pock8s.domain.edit

import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ThreeWayMergeTest {
    private val base = deployment(tolerations = list(obj("key" to text("a")), obj("key" to text("b"))))

    private fun merge(theirs: FieldNode.Fields, mine: FieldNode.Fields, choose: (ObjectPath) -> MergeSide = { MergeSide.THEIRS }) =
        ThreeWayMerge.merge(base, theirs, mine, deploymentKeys, statusSubresource = true, choose)

    private fun overlaps(theirs: FieldNode.Fields, mine: FieldNode.Fields) =
        ThreeWayMerge.overlaps(base, theirs, mine, deploymentKeys, statusSubresource = true).map { it.path.text }

    @Test
    fun changesOfDifferentValuesMergeByThemselves() {
        val theirs = base.with(path("spec", "replicas"), num(5))
        val mine = base.with(containers.item("name" to text("web")).key("image"), text("nginx:1.27"))
        assertEquals(emptyList(), overlaps(theirs, mine))
        val merged = merge(theirs, mine)
        assertEquals(num(5), Trees.at(merged.content, path("spec", "replicas")))
        assertEquals(text("nginx:1.27"), Trees.at(merged.content, containers.item("name" to text("web")).key("image")))
        assertFalse(merged.keptMine)
    }

    @Test
    fun theSameChangeOnBothSidesIsNoOverlap() {
        val both = base.with(path("spec", "replicas"), num(5))
        assertEquals(emptyList(), overlaps(both, both))
        assertEquals(both, merge(both, both).content)
    }

    @Test
    fun anOverlapKeepsTheirsUnlessTheUserChoosesMine() {
        val theirs = base.with(path("spec", "replicas"), num(5))
        val mine = base.with(path("spec", "replicas"), num(3))
        assertEquals(listOf("spec.replicas"), overlaps(theirs, mine))
        assertEquals(num(5), Trees.at(merge(theirs, mine).content, path("spec", "replicas")))
        val overwritten = merge(theirs, mine) { MergeSide.MINE }
        assertEquals(num(3), Trees.at(overwritten.content, path("spec", "replicas")))
        assertTrue(overwritten.keptMine)
    }

    @Test
    fun aChangeInsideAValueTheyRemovedOverlapsWithTheRemoval() {
        val log = containers.item("name" to text("log"))
        val theirs = base.with(log, null)
        val mine = base.with(log.key("image"), text("fluent:3"))
        assertEquals(listOf("spec.template.spec.containers[log]"), overlaps(theirs, mine))
        assertEquals(null, Trees.at(merge(theirs, mine).content, log))
        assertEquals(text("fluent:3"), Trees.at(merge(theirs, mine) { MergeSide.MINE }.content, log.key("image")))
    }

    @Test
    fun itemsBothSidesAddToAKeyedListAreBothKept() {
        val theirs = base.with(containers.item("name" to text("a")), container("a", "a:1"))
        val mine = base.with(containers.item("name" to text("b")), container("b", "b:1"))
        assertEquals(emptyList(), overlaps(theirs, mine))
        val names = (Trees.at(merge(theirs, mine).content, containers) as FieldNode.Items).values.map { (it as FieldNode.Fields)["name"] }
        assertEquals(listOf("web", "log", "b", "a").map(::text), names)
    }

    @Test
    fun aListWithoutKeysOverlapsAsAWhole() {
        val tolerations = path("spec", "template", "spec", "tolerations")
        val theirs = base.with(tolerations, list(obj("key" to text("x")), obj("key" to text("b"))))
        val mine = base.with(tolerations, list(obj("key" to text("a")), obj("key" to text("y"))))
        assertEquals(listOf(tolerations.text), overlaps(theirs, mine))
    }

    @Test
    fun theMergeCarriesTheirVersionAndStatus() {
        val theirs = deployment(
            tolerations = list(obj("key" to text("a")), obj("key" to text("b"))),
            resourceVersion = "200",
            generation = 7,
            status = obj("readyReplicas" to num(0)),
        )
        val mine = base.with(path("spec", "replicas"), num(3)).with(path("status", "readyReplicas"), num(9))
        // Others changed only what the server keeps: nothing to choose.
        assertEquals(emptyList(), overlaps(theirs, mine))
        val merged = merge(theirs, mine).content
        assertEquals(text("200"), Trees.at(merged, path("metadata", "resourceVersion")))
        assertEquals(num(7), Trees.at(merged, path("metadata", "generation")))
        assertEquals(num(0), Trees.at(merged, path("status", "readyReplicas")))
        assertEquals(num(3), Trees.at(merged, path("spec", "replicas")))
    }

    @Test
    fun aMergeOfAnUnchangedObjectIsTheEdit() {
        repeat(RUNS) { run ->
            val random = Random(run)
            val mine = Edits.random(base, random, side = Side.MINE, slots = Edits.SLOTS.filter { random.nextBoolean() })
            assertEquals(mine, merge(base, mine).content, "run $run")
            assertEquals(emptyList(), overlaps(base, mine), "run $run")
        }
    }

    @Test
    fun theUsersChangesApplyOnTheirs() {
        repeat(RUNS) { run ->
            val (theirs, mine) = Edits.disjoint(base, Random(run))
            val merged = merge(theirs, mine).content
            assertEquals(emptyList(), overlaps(theirs, mine), "run $run")
            val noise = Noise(statusSubresource = true)
            for (change in ObjectDiff.changes(base, mine, deploymentKeys, noise)) {
                assertTrue(Trees.same(change.after, Trees.at(merged, change.path)), "run $run: mine at ${change.path.text}")
            }
            for (change in ObjectDiff.changes(base, theirs, deploymentKeys, noise)) {
                assertTrue(Trees.same(change.after, Trees.at(merged, change.path)), "run $run: theirs at ${change.path.text}")
            }
        }
    }

    @Test
    fun disjointChangesCommute() {
        repeat(RUNS) { run ->
            val (theirs, mine) = Edits.disjoint(base, Random(run))
            val one = merge(theirs, mine).content
            val other = merge(mine, theirs).content
            assertEquals(canonical(one), canonical(other), "run $run")
        }
    }

    @Test
    fun noChoiceOfAnOverlapLosesAChangeElsewhere() {
        repeat(RUNS) { run ->
            val random = Random(run)
            val theirs = Edits.random(base, random, Side.THEIRS, Edits.SLOTS.filter { random.nextBoolean() })
            val mine = Edits.random(base, random, Side.MINE, Edits.SLOTS.filter { random.nextBoolean() })
            val overlaps = ThreeWayMerge.overlaps(base, theirs, mine, deploymentKeys, statusSubresource = true)
            for (side in MergeSide.entries) {
                val merged = merge(theirs, mine) { side }.content
                for (overlap in overlaps) {
                    val expected = if (side == MergeSide.MINE) overlap.mine else overlap.theirs
                    assertTrue(Trees.same(expected, Trees.at(merged, overlap.path)), "run $run, $side at ${overlap.path.text}")
                }
                val outside = ObjectDiff.changes(base, mine, deploymentKeys, Noise(true)).filter { change ->
                    overlaps.none { it.path.overlaps(change.path) }
                }
                for (change in outside) {
                    assertTrue(
                        Trees.same(change.after, Trees.at(merged, change.path)),
                        "run $run, $side: ${change.path.text}",
                    )
                }
            }
        }
    }

    /** Keeping mine on an overlap overwrites the overlap only, never a change of theirs next to it (review L5). */
    @Test
    fun theirChangesOutsideTheOverlapsSurviveEitherChoice() {
        repeat(RUNS) { run ->
            val random = Random(run)
            val theirs = Edits.random(base, random, Side.THEIRS, Edits.SLOTS.filter { random.nextBoolean() })
            val mine = Edits.random(base, random, Side.MINE, Edits.SLOTS.filter { random.nextBoolean() })
            val overlaps = ThreeWayMerge.overlaps(base, theirs, mine, deploymentKeys, statusSubresource = true)
            val outside = ObjectDiff.changes(base, theirs, deploymentKeys, Noise(true)).filter { change ->
                overlaps.none { it.path.overlaps(change.path) }
            }
            for (side in MergeSide.entries) {
                val merged = merge(theirs, mine) { side }.content
                for (change in outside) {
                    assertTrue(
                        Trees.same(change.after, Trees.at(merged, change.path)),
                        "run $run, $side: ${change.path.text}",
                    )
                }
            }
        }
    }

    @Test
    fun keepingMineInsideAListKeepsTheirItems() {
        // They added a container; I changed the image of another. Keeping mine on the overlap of the web image must not
        // put my whole list back over theirs.
        val web = containers.item("name" to text("web")).key("image")
        val theirs = base.with(web, text("nginx:theirs")).with(containers.item("name" to text("a")), container("a", "a:1"))
        val mine = base.with(web, text("nginx:mine"))
        val merged = merge(theirs, mine) { MergeSide.MINE }.content
        assertEquals(text("nginx:mine"), Trees.at(merged, web))
        assertEquals(container("a", "a:1"), Trees.at(merged, containers.item("name" to text("a"))))
    }

    private enum class Side { THEIRS, MINE }

    /**
     * Random edits of [base] in slots that touch different values, so two sides that take different slots never overlap.
     * Each side adds a container of its own name.
     */
    private object Edits {
        val SLOTS = listOf("replicas", "label", "newLabel", "webImage", "log", "addContainer", "tolerations", "annotations")

        fun disjoint(base: FieldNode.Fields, random: Random): Pair<FieldNode.Fields, FieldNode.Fields> {
            val theirs = mutableListOf<String>()
            val mine = mutableListOf<String>()
            for (slot in SLOTS) {
                when (random.nextInt(3)) {
                    0 -> theirs += slot
                    1 -> mine += slot
                }
            }
            return random(base, random, Side.THEIRS, theirs) to random(base, random, Side.MINE, mine)
        }

        fun random(base: FieldNode.Fields, random: Random, side: Side, slots: List<String>): FieldNode.Fields {
            var tree = base
            val tag = side.name.lowercase()
            for (slot in slots) {
                tree = when (slot) {
                    "replicas" -> tree.with(path("spec", "replicas"), num(random.nextInt(10, 99)))
                    "label" -> tree.with(
                        path("metadata", "labels", "app"),
                        if (random.nextBoolean()) text("app-${random.nextInt(100)}") else null,
                    )
                    "newLabel" -> tree.with(path("metadata", "labels", "by-$tag"), text("v${random.nextInt(100)}"))
                    "webImage" -> tree.with(containers.item("name" to text("web")).key("image"), text("nginx:${random.nextInt(100)}"))
                    "log" -> if (random.nextBoolean()) {
                        tree.with(containers.item("name" to text("log")), null)
                    } else {
                        tree.with(containers.item("name" to text("log")).key("image"), text("fluent:${random.nextInt(100)}"))
                    }
                    "addContainer" -> tree.with(containers.item("name" to text(tag)), container(tag, "$tag:${random.nextInt(9)}"))
                    "tolerations" -> tree.with(
                        path("spec", "template", "spec", "tolerations"),
                        list(obj("key" to text("t${random.nextInt(100)}"))),
                    )
                    "annotations" -> tree.with(path("metadata", "annotations"), obj("by" to text(tag)))
                    else -> error(slot)
                }
            }
            return tree
        }
    }

    private companion object {
        const val RUNS = 200

        /** The tree set at [path] as a user's edit would: a new value at the end of its container. */
        fun FieldNode.Fields.with(path: ObjectPath, value: FieldNode?): FieldNode.Fields {
            val container = path.parent?.let { Trees.at(this, it) }
            val last = container?.let { Trees.steps(it, deploymentKeys.at(path.parent!!.field)) }?.lastOrNull()
            return Trees.set(this, path, value, listOfNotNull(last)) as FieldNode.Fields
        }

        /** Objects by key, keyed items by name: two trees that say the same compare equal. */
        fun canonical(node: FieldNode): FieldNode = when (node) {
            is FieldNode.Fields -> FieldNode.Fields(node.entries.sortedBy { it.name }.map { Field(it.name, canonical(it.value)) })
            is FieldNode.Items -> FieldNode.Items(
                node.values.map(::canonical).let { items ->
                    if (items.all {
                            it is FieldNode.Fields && it["name"] != null
                        }
                    ) {
                        items.sortedBy { ((it as FieldNode.Fields)["name"] as FieldNode.Text).value }
                    } else {
                        items
                    }
                },
            )
            else -> node
        }
    }
}
