package io.github.johnnycube.pock8s.domain.edit

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldOwner
import io.github.johnnycube.pock8s.domain.model.FieldOwnership
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListKeys
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ObjectDiffTest {
    private val base = deployment()

    private fun diff(
        edited: FieldNode.Fields,
        result: FieldNode.Fields = edited,
        keys: ListKeys = deploymentKeys,
        ownership: FieldOwnership = FieldOwnership.NONE,
        statusSubresource: Boolean = true,
    ) = ObjectDiff.of(base, edited, result, GroupKind.DEPLOYMENT, keys, ownership, statusSubresource)

    @Test
    fun anImageChangeIsOneChangeOfTheKeyedItem() {
        val edited = deployment(containers = listOf(container("web", "nginx:1.27"), container("log", "fluent:2")))
        // The server stores it with a new resourceVersion and generation: noise, and a rollout.
        val stored = deployment(
            containers = listOf(container("web", "nginx:1.27"), container("log", "fluent:2")), resourceVersion = "101", generation = 5,
        )
        val diff = diff(edited, stored)
        assertEquals(
            listOf(DiffEntry(containers.item("name" to text("web")).key("image"), text("nginx:1.25"), text("nginx:1.27"), ChangeOrigin.YOURS, emptyList())),
            diff.entries,
        )
        assertEquals("spec.template.spec.containers[web].image", diff.entries.single().path.text)
        assertTrue(diff.startsRollout)
    }

    @Test
    fun eachChangeSaysWhoMadeIt() {
        val edited = deployment(replicas = 3, containers = listOf(container("web", "nginx:1.27"), container("log", "fluent:2")))
        val stored = deployment(
            replicas = 4,
            containers = listOf(container("web", "nginx:1.27", "imagePullPolicy" to text("IfNotPresent")), container("log", "fluent:2")),
        )
        val byPath = diff(edited, stored).entries.associate { it.path.text to it.origin }
        assertEquals(
            mapOf(
                "spec.replicas" to ChangeOrigin.YOURS_CHANGED_BY_SERVER,
                "spec.template.spec.containers[web].image" to ChangeOrigin.YOURS,
                "spec.template.spec.containers[web].imagePullPolicy" to ChangeOrigin.SERVER,
            ),
            byPath,
        )
    }

    @Test
    fun aChangeTheServerIgnoresIsShownAsChangedByIt() {
        val edited = deployment(labels = obj("app" to text("web"), "tier" to text("front")))
        val entry = diff(edited, result = base).entries.single()
        assertEquals("metadata.labels.tier", entry.path.text)
        assertEquals(ChangeOrigin.YOURS_CHANGED_BY_SERVER, entry.origin)
        assertEquals(null, entry.after)
    }

    @Test
    fun itemsOfAKeyedListMatchByKeyNotByPosition() {
        val added = deployment(containers = listOf(container("web", "nginx:1.25"), container("log", "fluent:2"), container("proxy", "envoy:1")))
        assertEquals(
            listOf(containers.item("name" to text("proxy"))),
            diff(added).entries.map { it.path },
        )
        val removed = deployment(containers = listOf(container("log", "fluent:2")))
        val entry = diff(removed).entries.single()
        assertEquals(containers.item("name" to text("web")), entry.path)
        assertEquals(null, entry.after)
    }

    @Test
    fun aKeyedListInAnotherOrderIsOneChangeOfTheList() {
        val swapped = deployment(containers = listOf(container("log", "fluent:2"), container("web", "nginx:1.25")))
        assertEquals(listOf(containers), diff(swapped).entries.map { it.path })
    }

    @Test
    fun aListWithoutKeysIsOneChange() {
        val tolerations = list(obj("key" to text("a")), obj("key" to text("b")))
        val before = deployment(tolerations = tolerations)
        val after = deployment(tolerations = list(obj("key" to text("a")), obj("key" to text("c"))))
        val changes = ObjectDiff.changes(before, after, deploymentKeys, Noise(statusSubresource = true))
        assertEquals(listOf(path("spec", "template", "spec", "tolerations")), changes.map { it.path })
        // Without keys, the containers are a list like any other.
        val image = deployment(containers = listOf(container("web", "nginx:1.27"), container("log", "fluent:2")))
        assertEquals(listOf(containers), diff(image, keys = ListKeys.NONE).entries.map { it.path })
    }

    @Test
    fun aKeyedListWithTwoItemsOfOneKeyIsOneChange() {
        val twice = deployment(containers = listOf(container("web", "nginx:1.25"), container("web", "nginx:1.27")))
        assertEquals(listOf(containers), diff(twice).entries.map { it.path })
    }

    @Test
    fun whatTheServerKeepsForItselfIsNoChange() {
        val noisy = deployment(resourceVersion = "999", generation = 9, status = obj("readyReplicas" to num(0))).let { tree ->
            val metadata = (tree["metadata"] as FieldNode.Fields).let { obj(*(it.entries.map { f -> f.name to f.value } + ("managedFields" to list())).toTypedArray()) }
            FieldNode.Fields(tree.entries.map { if (it.name == "metadata") it.copy(value = metadata) else it })
        }
        assertTrue(diff(noisy).isEmpty)
        // Status is a change where the kind has no status subresource: a write of the object writes it.
        assertEquals(listOf("status.readyReplicas"), diff(noisy, statusSubresource = false).entries.map { it.path.text })
    }

    @Test
    fun theOrderOfAnObjectsKeysIsNoChange() {
        val reordered = FieldNode.Fields(base.entries.reversed())
        assertTrue(diff(reordered).isEmpty)
    }

    @Test
    fun maskedValuesCompareByFingerprint() {
        val secret = obj("data" to obj("a" to masked("f1"), "b" to masked("f2"), "c" to masked(null)))
        fun changes(other: FieldNode.Fields) = ObjectDiff.changes(secret, other, ListKeys.NONE, Noise(false)).map { it.path.text }
        assertEquals(listOf("data.c"), changes(obj("data" to obj("a" to masked("f1"), "b" to masked("f2"), "c" to masked(null)))))
        assertEquals(listOf("data.b", "data.c"), changes(obj("data" to obj("a" to masked("f1"), "b" to masked("f3"), "c" to masked(null)))))
    }

    @Test
    fun eachChangeNamesTheFieldsOwners() {
        val argo = FieldOwner("argocd-controller", "Apply")
        val kubectl = FieldOwner("kubectl-edit", "Update")
        val image = containers.item("name" to text("web")).key("image")
        val ownership = FieldOwnership(mapOf(image to listOf(argo), path("spec", "replicas") to listOf(kubectl)))
        val edited = deployment(replicas = 3, containers = listOf(container("web", "nginx:1.27"), container("log", "fluent:2")))
        val owners = diff(edited, ownership = ownership).entries.associate { it.path.text to it.owners }
        assertEquals(listOf(argo), owners["spec.template.spec.containers[web].image"])
        assertEquals(listOf(kubectl), owners["spec.replicas"])
        // A container added as a whole has no owner yet; the enclosing value's owner is named instead.
        val withEnclosing = FieldOwnership(mapOf(containers to listOf(argo)))
        val added = deployment(containers = listOf(container("web", "nginx:1.25"), container("log", "fluent:2"), container("proxy", "envoy:1")))
        assertEquals(listOf(argo), diff(added, ownership = withEnclosing).entries.single().owners)
    }
}
