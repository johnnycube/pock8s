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
            containers = listOf(container("web", "nginx:1.27"), container("log", "fluent:2")),
            resourceVersion = "101",
            generation = 5,
        )
        val diff = diff(edited, stored)
        assertEquals(
            listOf(
                DiffEntry(
                    containers.item("name" to text("web")).key("image"),
                    text("nginx:1.25"),
                    text("nginx:1.27"),
                    ChangeOrigin.YOURS,
                    emptyList(),
                ),
            ),
            diff.entries,
        )
        assertEquals("spec.template.spec.containers[web].image", diff.entries.single().path.text)
        assertTrue(diff.startsRollout)
    }

    private fun rollouts(kind: GroupKind, base: FieldNode.Fields, result: FieldNode.Fields): Set<Boolean> = setOf(
        ObjectDiff.of(base, result, result, kind).startsRollout,
        ObjectDiff.ofApply(base, result, result, kind).startsRollout,
    )

    /** The server raises the generation for every change of the spec; the pods are replaced for a new template only. */
    @Test
    fun scalingStartsNoRollout() {
        val scaled = deployment(replicas = 3, resourceVersion = "101", generation = 5)
        assertEquals(setOf(false), rollouts(GroupKind.DEPLOYMENT, base, scaled))
        val image = deployment(
            replicas = 3,
            containers = listOf(container("web", "nginx:1.27"), container("log", "fluent:2")),
            resourceVersion = "101",
            generation = 5,
        )
        assertEquals(setOf(true), rollouts(GroupKind.DEPLOYMENT, base, image))
    }

    @Test
    fun aRolloutIsSaidForTheKindsThatHaveOneAndOnlyWhenItStarts() {
        fun workload(image: String, generation: Int, vararg spec: Pair<String, FieldNode>) = obj(
            "metadata" to obj("name" to text("web"), "generation" to num(generation)),
            "spec" to obj(*spec, "template" to obj("spec" to obj("containers" to list(container("web", image))))),
        )

        fun changed(kind: GroupKind, vararg spec: Pair<String, FieldNode>) =
            rollouts(kind, workload("nginx:1.25", 4, *spec), workload("nginx:1.27", 5, *spec))

        val onDelete = "updateStrategy" to obj("type" to text("OnDelete"))
        val rolling = "updateStrategy" to obj("type" to text("RollingUpdate"))
        assertEquals(setOf(true), changed(GroupKind.DEPLOYMENT))
        assertEquals(setOf(false), changed(GroupKind.DEPLOYMENT, "paused" to FieldNode.Bool(true)), "held until it is resumed")
        for (kind in listOf(GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET)) {
            assertEquals(setOf(true), changed(kind, rolling), "$kind")
            assertEquals(setOf(false), changed(kind, onDelete), "$kind: the pods stay until someone deletes them")
            val strategy = rollouts(kind, workload("nginx:1.25", 4, rolling), workload("nginx:1.25", 5, onDelete))
            assertEquals(setOf(false), strategy, "$kind: a change beside the template")
        }
    }

    /** Its template is for the Jobs still to come. */
    @Test
    fun aCronJobHasNoRollout() {
        fun cronJob(image: String, generation: Int) = obj(
            "metadata" to obj("name" to text("backup"), "generation" to num(generation)),
            "spec" to obj(
                "jobTemplate" to obj(
                    "spec" to obj("template" to obj("spec" to obj("containers" to list(container("web", image))))),
                ),
            ),
        )
        assertEquals(setOf(false), rollouts(GroupKind.CRON_JOB, cronJob("backup:1", 1), cronJob("backup:2", 2)))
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
        val added =
            deployment(containers = listOf(container("web", "nginx:1.25"), container("log", "fluent:2"), container("proxy", "envoy:1")))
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
            val metadata = (tree["metadata"] as FieldNode.Fields).let {
                obj(
                    *(
                        it.entries.map { f -> f.name to f.value } +
                            ("managedFields" to list())
                        ).toTypedArray(),
                )
            }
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
        val added =
            deployment(containers = listOf(container("web", "nginx:1.25"), container("log", "fluent:2"), container("proxy", "envoy:1")))
        assertEquals(listOf(argo), diff(added, ownership = withEnclosing).entries.single().owners)
    }

    /** A small Deployment as a manifest names it: no server fields, only what it applies. */
    private fun manifest(
        replicas: Int = 2,
        labels: FieldNode.Fields = obj("app" to text("web")),
        metadata: List<Pair<String, FieldNode>> = emptyList(),
    ) = obj(
        "apiVersion" to text("apps/v1"),
        "kind" to text("Deployment"),
        "metadata" to obj("name" to text("web"), "namespace" to text("shop"), *metadata.toTypedArray(), "labels" to labels),
        "spec" to obj(
            "replicas" to num(replicas),
            "template" to obj("spec" to obj("containers" to list(container("web", "nginx:1.25")))),
        ),
    )

    /** What a dry run of the new object answers: the manifest, the server's defaults and the fields it makes up. */
    private val created = obj(
        "apiVersion" to text("apps/v1"),
        "kind" to text("Deployment"),
        "metadata" to obj(
            "name" to text("web"),
            "namespace" to text("shop"),
            "uid" to text("u-new"),
            "creationTimestamp" to text("2026-12-11T10:00:00Z"),
            "generation" to num(1),
            "managedFields" to list(obj("manager" to text("pock8s"), "operation" to text("Apply"))),
            "labels" to obj("app" to text("web")),
        ),
        "spec" to obj(
            "replicas" to num(2),
            "strategy" to obj("type" to text("RollingUpdate")),
            "template" to
                obj("spec" to obj("containers" to list(container("web", "nginx:1.25", "imagePullPolicy" to text("IfNotPresent"))))),
        ),
        "status" to obj(),
    )

    @Test
    fun aNewObjectListsEveryValueWithWhoSetIt() {
        val diff = ObjectDiff.ofApply(null, manifest(), created, GroupKind.DEPLOYMENT, deploymentKeys, statusSubresource = true)
        val web = "spec.template.spec.containers[web]"
        assertEquals(
            mapOf(
                "apiVersion" to ChangeOrigin.YOURS,
                "kind" to ChangeOrigin.YOURS,
                "metadata.name" to ChangeOrigin.YOURS,
                "metadata.namespace" to ChangeOrigin.YOURS,
                "metadata.labels.app" to ChangeOrigin.YOURS,
                "spec.replicas" to ChangeOrigin.YOURS,
                "spec.strategy.type" to ChangeOrigin.SERVER,
                "$web.name" to ChangeOrigin.YOURS,
                "$web.image" to ChangeOrigin.YOURS,
                "$web.imagePullPolicy" to ChangeOrigin.SERVER,
            ),
            diff.entries.associate { it.path.text to it.origin },
        )
        assertTrue(diff.entries.all { it.before == null })
        // A new workload has no rollout to start: its first pods come with it.
        assertEquals(false, diff.startsRollout)
    }

    @Test
    fun theUidAndCreationTimeADryRunMakesUpAreNoChangeOfANewObject() {
        val noise = Noise(statusSubresource = false, newObject = true)
        assertTrue(noise.covers(path("metadata", "uid")))
        assertTrue(noise.covers(path("metadata", "creationTimestamp")))
        assertTrue(noise.covers(path("metadata", "managedFields").key("0")))
        assertEquals(false, noise.covers(path("metadata", "name")))
        assertEquals(false, Noise(statusSubresource = false).covers(path("metadata", "uid")))
    }

    @Test
    fun anApplyLeavesTheFieldsItDoesNotNameAndSaysWhatItNoLongerApplies() {
        val live = deployment(labels = obj("app" to text("web"), "tier" to text("front")))
        val configuration = manifest(replicas = 3, metadata = listOf("resourceVersion" to text("100")))
        // The server sets replicas, keeps every field others own (the second container, status) and removes the label
        // pock8s applied before and this manifest no longer sets.
        val stored = deployment(replicas = 3, resourceVersion = "101")
        val applied = FieldOwner("pock8s", "Apply")
        val ownership = FieldOwnership(mapOf(path("metadata", "labels", "tier") to listOf(applied)))
        val diff = ObjectDiff.ofApply(
            live,
            configuration,
            stored,
            GroupKind.DEPLOYMENT,
            deploymentKeys,
            ownership,
            statusSubresource = true,
        )
        assertEquals(
            listOf(
                DiffEntry(path("metadata", "labels", "tier"), text("front"), null, ChangeOrigin.NO_LONGER_APPLIED, listOf(applied)),
                DiffEntry(path("spec", "replicas"), num(2), num(3), ChangeOrigin.YOURS, emptyList()),
            ),
            diff.entries.sortedBy { it.path.text },
        )
        // Nothing says pock8s applied it (no owner, or another manager's update): the server removed it.
        val kubectl = FieldOwner("kubectl-edit", "Update")
        for (owners in listOf(FieldOwnership.NONE, FieldOwnership(mapOf(path("metadata", "labels", "tier") to listOf(kubectl))))) {
            val removed = ObjectDiff.ofApply(
                live,
                configuration,
                stored,
                GroupKind.DEPLOYMENT,
                deploymentKeys,
                owners,
                statusSubresource = true,
            )
            assertEquals(
                ChangeOrigin.REMOVED_BY_SERVER,
                removed.entries.single {
                    it.path.text == "metadata.labels.tier"
                }.origin,
                "$owners",
            )
        }
        assertTrue(
            ObjectDiff.ofApply(
                live,
                manifest(metadata = listOf("resourceVersion" to text("100"))),
                live,
                GroupKind.DEPLOYMENT,
                deploymentKeys,
            ).isEmpty,
        )
    }

    /**
     * pock8s owns a field by an edit's `Update` and by a manifest's `Apply`: both entries are kept, so the `Update`
     * listed first does not hide the `Apply` and the removal is still "no longer applied".
     */
    @Test
    fun aFieldPock8sOwnsByAnUpdateAndAnApplyIsStillNoLongerApplied() {
        val live = deployment(labels = obj("app" to text("web"), "tier" to text("front")))
        val configuration = manifest(replicas = 3, metadata = listOf("resourceVersion" to text("100")))
        val stored = deployment(replicas = 3, resourceVersion = "101")
        val updated = FieldOwner("pock8s", "Update")
        val applied = FieldOwner("pock8s", "Apply")
        val tier = path("metadata", "labels", "tier")
        val ownership = FieldOwnership(mapOf(tier to listOf(updated, applied)))
        assertEquals(listOf(updated, applied), ownership.ownersOf(tier))
        val diff = ObjectDiff.ofApply(
            live,
            configuration,
            stored,
            GroupKind.DEPLOYMENT,
            deploymentKeys,
            ownership,
            statusSubresource = true,
        )
        val entry = diff.entries.single { it.path == tier }
        assertEquals(ChangeOrigin.NO_LONGER_APPLIED, entry.origin)
        assertEquals(listOf(updated, applied), entry.owners)
        // The same manager and operation twice, on the value and inside it, is one owner.
        val twice = FieldOwnership(mapOf(path("metadata", "labels") to listOf(applied), tier to listOf(applied)))
        assertEquals(listOf(applied), twice.ownersOf(path("metadata", "labels")))
    }

    @Test
    fun aValueOfTheManifestTheServerDoesNotStoreIsYoursChangedByIt() {
        val configuration = manifest(labels = obj("app" to text("web"), "tier" to text("front")))
        val diff = ObjectDiff.ofApply(base, configuration, base, GroupKind.DEPLOYMENT, deploymentKeys, statusSubresource = true)
        val entry = diff.entries.single()
        assertEquals("metadata.labels.tier", entry.path.text)
        assertEquals(ChangeOrigin.YOURS_CHANGED_BY_SERVER, entry.origin)
        assertEquals(null, entry.before)
        assertEquals(null, entry.after)
        // And a value both set and the server changed.
        val defaulted = ObjectDiff.ofApply(
            base,
            manifest(replicas = 3),
            deployment(replicas = 4),
            GroupKind.DEPLOYMENT,
            deploymentKeys,
            statusSubresource = true,
        )
        assertEquals(listOf(ChangeOrigin.YOURS_CHANGED_BY_SERVER), defaulted.entries.map { it.origin })
    }

    @Test
    fun anAddedListWithoutKeysIsListedItemByItem() {
        val configuration = obj("spec" to obj("args" to list(text("--a"), text("--b"))))
        val diff = ObjectDiff.ofApply(null, configuration, configuration, GroupKind.DEPLOYMENT)
        assertEquals(listOf("spec.args[0]", "spec.args[1]"), diff.entries.map { it.path.text })
        assertTrue(diff.entries.all { it.origin == ChangeOrigin.YOURS })
        // An empty object or list is one value.
        val empty = obj("spec" to obj("selector" to obj(), "args" to list()))
        assertEquals(
            listOf("spec.selector", "spec.args"),
            ObjectDiff.ofApply(null, empty, empty, GroupKind.DEPLOYMENT).entries.map {
                it.path.text
            },
        )
    }

    @Test
    fun anApplyNamesTheOwnersOfWhatItChanges() {
        val argo = FieldOwner("argocd-controller", "Apply")
        val ownership = FieldOwnership(mapOf(path("spec", "replicas") to listOf(argo)))
        val diff = ObjectDiff.ofApply(
            base,
            manifest(replicas = 3),
            deployment(replicas = 3),
            GroupKind.DEPLOYMENT,
            deploymentKeys,
            ownership,
            true,
        )
        assertEquals(listOf(argo), diff.entries.single().owners)
    }
}
