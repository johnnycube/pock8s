package io.github.johnnycube.pock8s.domain.usecase.edit

import io.github.johnnycube.pock8s.domain.edit.MergeSide
import io.github.johnnycube.pock8s.domain.edit.Trees
import io.github.johnnycube.pock8s.domain.edit.container
import io.github.johnnycube.pock8s.domain.edit.containers
import io.github.johnnycube.pock8s.domain.edit.deployment
import io.github.johnnycube.pock8s.domain.edit.item
import io.github.johnnycube.pock8s.domain.edit.key
import io.github.johnnycube.pock8s.domain.edit.masked
import io.github.johnnycube.pock8s.domain.edit.num
import io.github.johnnycube.pock8s.domain.edit.obj
import io.github.johnnycube.pock8s.domain.edit.path
import io.github.johnnycube.pock8s.domain.edit.text
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.edit.EditHarness.Companion.WEB
import io.github.johnnycube.pock8s.domain.usecase.edit.EditHarness.Companion.base
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RebaseEditTest {
    private val h = EditHarness()
    private val base = base()
    private val theirs = base(deployment(replicas = 5, resourceVersion = "101"), resourceVersion = "101")
    private val image = containers.item("name" to text("web")).key("image")
    private val mine = h.prepared(
        base,
        deployment(replicas = 3, containers = listOf(container("web", "nginx:1.27"), container("log", "fluent:2"))),
    )

    private suspend fun conflict(): EditConflict {
        h.edits().objects[WEB] = theirs
        return assertIs<Outcome.Success<EditConflict>>(h.readConflict(h.lab.id, mine)).value
    }

    @Test
    fun aRebaseKeepsTheirsOnAnOverlapAndAppliesTheRest() = runTest {
        val rebased = assertIs<RebaseOutcome.Rebased>(h.rebase(h.lab.id, conflict()))
        assertEquals("rendered", rebased.text)
        val (on, merged) = h.edits().renders.single()
        assertEquals(theirs, on)
        assertEquals(num(5), Trees.at(merged, path("spec", "replicas")))
        assertEquals(text("nginx:1.27"), Trees.at(merged, image))
        assertEquals(text("101"), Trees.at(merged, path("metadata", "resourceVersion")))
        // The editor reopens on theirs, at its version, with the usual tier: nothing of theirs was overwritten.
        assertEquals("101", rebased.base.resourceVersion)
        assertEquals(RiskTier.T0_READ, rebased.base.minimumTier)
        assertFalse(rebased.keptMine)
        assertTrue(h.writes().sent.isEmpty() && h.writes().dryRuns.isEmpty(), "a rebase sends nothing")
    }

    @Test
    fun anOverwriteIsT3FromTheNextDryRunOn() = runTest {
        val conflict = conflict()
        val rebased = assertIs<RebaseOutcome.Rebased>(h.rebase(h.lab.id, conflict, conflict.keepingMine()))
        assertTrue(rebased.keptMine)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, rebased.base.minimumTier)
        assertEquals(num(3), Trees.at(h.edits().renders.single().second, path("spec", "replicas")))
        // The merged text needs a new dry run, whose confirmation is the object's name typed.
        val merged = h.edits().renders.single().second
        val ready = assertIs<EditPreview.Ready>(h.preview(h.lab.id, h.prepared(rebased.base, merged)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, ready.tier)
        assertIs<Friction.TypedConfirmation>(ready.friction)
        assertIs<WriteProgress.Rejected>(h.apply(h.lab.id, ready, Confirmation.DiffAccepted(ready.receipt)).last())
        assertIs<WriteProgress.Finished>(h.apply(h.lab.id, ready, Confirmation.Typed("web", ready.receipt)).last())
        assertEquals(listOf(ready.request), h.writes().sent)
    }

    /** Opening the object again at their version, or a base made without the floor, keeps the overwrite at T3 (review L1). */
    @Test
    fun theFloorOfAnOverwriteSurvivesOpeningTheObjectAgain() = runTest {
        val conflict = conflict()
        assertIs<RebaseOutcome.Rebased>(h.rebase(h.lab.id, conflict, conflict.keepingMine()))
        val reopened = assertIs<EditOpening.Opened>(h.open(h.lab.id, WEB)).base
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, reopened.minimumTier)
        val fresh = base(deployment(replicas = 5, resourceVersion = "101"), resourceVersion = "101")
        val edited = deployment(replicas = 3, resourceVersion = "101")
        val ready = assertIs<EditPreview.Ready>(h.preview(h.lab.id, h.prepared(fresh, edited)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, ready.tier)
        // Another version of the object, or another object under its name, is no conflict that was overwritten.
        val newer = base(deployment(replicas = 5, resourceVersion = "102"), resourceVersion = "102")
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, assertIs<EditPreview.Ready>(h.preview(h.lab.id, h.prepared(newer, edited))).tier)
        val recreated = base(deployment(replicas = 5, resourceVersion = "101"), resourceVersion = "101", uid = "u-2")
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, assertIs<EditPreview.Ready>(h.preview(h.lab.id, h.prepared(recreated, edited))).tier)
        // The floor is the object's, not the registration's: another registration that reads the same object keeps it.
        h.openWindow()
        val elsewhere = assertIs<EditPreview.Ready>(h.preview(h.prod.id, h.prepared(fresh, edited)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, elsewhere.tier)
    }

    /** A rebase that kept their values sets no floor, so it cannot push a real one out of the bounded store (N2). */
    @Test
    fun rebasesThatKeepTheirValuesEvictNoFloor() = runTest {
        val conflict = conflict()
        assertIs<RebaseOutcome.Rebased>(h.rebase(h.lab.id, conflict, conflict.keepingMine()))
        repeat(EditFloors.CAPACITY + 1) { version ->
            val other = base(deployment(resourceVersion = "v$version"), resourceVersion = "v$version", uid = "other-$version")
            h.authority.editFloors.raise(other, RiskTier.T0_READ)
        }
        assertEquals("EditFloors(1)", h.authority.editFloors.toString())
        assertEquals(
            RiskTier.T3_DESTRUCTIVE_WIDE,
            h.authority.editFloors.of(base(deployment(resourceVersion = "101"), resourceVersion = "101")),
        )
        // Rebases on their side through the use case take no room either.
        repeat(3) { assertIs<RebaseOutcome.Rebased>(h.rebase(h.lab.id, conflict)) }
        assertEquals("EditFloors(1)", h.authority.editFloors.toString())
    }

    @Test
    fun theOldestOfMoreThanItsCapacityOfFloorsGoes() = runTest {
        val floors = h.authority.editFloors
        val bases = (0..EditFloors.CAPACITY).map { base(deployment(resourceVersion = "v$it"), resourceVersion = "v$it", uid = "o-$it") }
        bases.forEach { floors.raise(it, RiskTier.T3_DESTRUCTIVE_WIDE) }
        assertEquals(RiskTier.T0_READ, floors.of(bases.first()))
        bases.drop(1).forEach { assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, floors.of(it)) }
    }

    @Test
    fun theOldPreviewDoesNotConfirmTheMergedEdit() = runTest {
        h.writes().result = { WriteResult.Accepted() }
        val before = assertIs<EditPreview.Ready>(h.preview(h.lab.id, mine))
        val rebased = assertIs<RebaseOutcome.Rebased>(h.rebase(h.lab.id, conflict()))
        val merged = h.prepared(rebased.base, h.edits().renders.single().second)
        val after = assertIs<EditPreview.Ready>(h.preview(h.lab.id, merged))
        // The receipt of the first dry run binds the first bytes only.
        assertIs<WriteProgress.Rejected>(h.apply(h.lab.id, after, Confirmation.DiffAccepted(before.receipt)).last())
        assertTrue(h.writes().sent.isEmpty())
    }

    @Test
    fun aMaskedValueOnlyAnOlderVersionHeldIsNeverKept() = runTest {
        val secret = ObjectRef(GroupKind.SECRET, "shop", "db")
        fun content(data: FieldNode.Fields?, version: String) = obj(
            "apiVersion" to text("v1"),
            "kind" to text("Secret"),
            "metadata" to obj("name" to text("db"), "namespace" to text("shop"), "resourceVersion" to text(version)),
            *listOfNotNull(data?.let { "data" to it }).toTypedArray(),
        )
        val secretBase = EditBase.of(secret, "v1", "u-9", "5", "yaml", content(obj("a" to masked("f1")), "5"))
        // Someone removed the data; the user added a key next to the masked one.
        h.edits().objects[secret] = EditBase.of(secret, "v1", "u-9", "6", "yaml", content(null, "6"))
        val mine = h.prepared(secretBase, content(obj("a" to masked("f1"), "b" to text("new")), "5"))
        val conflict = assertIs<Outcome.Success<EditConflict>>(h.readConflict(h.lab.id, mine)).value
        assertEquals(listOf(path("data")), conflict.overlaps.map { it.path })
        assertEquals(RebaseOutcome.MaskedValueChanged(listOf(path("data", "a"))), h.rebase(h.lab.id, conflict, conflict.keepingMine()))
        assertTrue(h.edits().renders.isEmpty())
        // Theirs on the overlap keeps nothing of the old version.
        assertIs<RebaseOutcome.Rebased>(h.rebase(h.lab.id, conflict))
    }

    @Test
    fun aRenderThatFailsIsAFailure() = runTest {
        h.edits().rendered = { _, _ -> Outcome.Failure(KubeFailure.Unexpected("no token for a masked value")) }
        assertEquals(RebaseOutcome.Failed(KubeFailure.Unexpected("no token for a masked value")), h.rebase(h.lab.id, conflict()))
    }

    @Test
    fun theUsersChoicesDecideEachOverlap() = runTest {
        val conflict = conflict()
        val rebased = h.rebase(h.lab.id, conflict, mapOf(path("spec", "replicas") to MergeSide.THEIRS))
        assertEquals(RiskTier.T0_READ, assertIs<RebaseOutcome.Rebased>(rebased).base.minimumTier)
    }
}
