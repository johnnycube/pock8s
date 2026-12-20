package io.github.johnnycube.pock8s.domain.usecase.edit

import io.github.johnnycube.pock8s.domain.edit.container
import io.github.johnnycube.pock8s.domain.edit.containers
import io.github.johnnycube.pock8s.domain.edit.deployment
import io.github.johnnycube.pock8s.domain.edit.item
import io.github.johnnycube.pock8s.domain.edit.key
import io.github.johnnycube.pock8s.domain.edit.num
import io.github.johnnycube.pock8s.domain.edit.obj
import io.github.johnnycube.pock8s.domain.edit.path
import io.github.johnnycube.pock8s.domain.edit.text
import io.github.johnnycube.pock8s.domain.model.FieldOwner
import io.github.johnnycube.pock8s.domain.model.FieldOwnership
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.usecase.edit.EditHarness.Companion.WEB
import io.github.johnnycube.pock8s.domain.usecase.edit.EditHarness.Companion.base
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ReadEditConflictTest {
    private val h = EditHarness()
    private val base = base()
    private val hpa = FieldOwner("hpa-controller", "Update")
    private val image = containers.item("name" to text("web")).key("image")

    private fun mine(replicas: Int = 2) =
        h.prepared(base, deployment(replicas = replicas, containers = listOf(container("web", "nginx:1.27"), container("log", "fluent:2"))))

    @Test
    fun theViewListsTheirChangesWithOwnersMineAndTheOverlaps() = runTest {
        val theirs = base(
            deployment(replicas = 5, resourceVersion = "101"),
            resourceVersion = "101",
            ownership = FieldOwnership(mapOf(path("spec", "replicas") to listOf(hpa))),
        )
        h.edits().objects[WEB] = theirs
        val conflict = assertIs<Outcome.Success<EditConflict>>(h.readConflict(h.lab.id, mine(replicas = 3))).value
        assertEquals(listOf(ConflictChange(path("spec", "replicas"), num(2), num(5), listOf(hpa))), conflict.theirChanges)
        assertEquals(
            listOf(
                ConflictChange(path("spec", "replicas"), num(2), num(3), clean = false),
                ConflictChange(image, text("nginx:1.25"), text("nginx:1.27"), clean = true),
            ),
            conflict.myChanges,
        )
        assertEquals(listOf(path("spec", "replicas")), conflict.overlaps.map { it.path })
        assertFalse(conflict.statusOnly)
    }

    @Test
    fun aConflictOfStatusAloneNeedsNoChoice() = runTest {
        h.edits().objects[WEB] = base(deployment(resourceVersion = "101", status = obj("readyReplicas" to num(0))), resourceVersion = "101")
        val conflict = assertIs<Outcome.Success<EditConflict>>(h.readConflict(h.lab.id, mine())).value
        assertTrue(conflict.statusOnly)
        assertTrue(conflict.overlaps.isEmpty())
    }

    @Test
    fun anObjectRecreatedUnderTheSameNameIsNoConflictToRebase() = runTest {
        h.edits().objects[WEB] = base(deployment(resourceVersion = "3"), resourceVersion = "3", uid = "u-2")
        assertEquals(Outcome.Failure(KubeFailure.Changed(WEB)), h.readConflict(h.lab.id, mine()))
        h.edits().objects[WEB] = base(deployment(), resourceVersion = "101", truncated = true)
        assertEquals(Outcome.Failure(KubeFailure.Changed(WEB)), h.readConflict(h.lab.id, mine()))
    }
}
