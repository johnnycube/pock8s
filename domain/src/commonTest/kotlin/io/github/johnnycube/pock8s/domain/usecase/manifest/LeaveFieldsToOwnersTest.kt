package io.github.johnnycube.pock8s.domain.usecase.manifest

import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.FieldsLeft
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.document
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.live
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.prepared
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LeaveFieldsToOwnersTest {
    private val h = ManifestHarness()
    private val mode = FieldManagerConflict(".data.mode", "kubectl-create", "Update", apiVersion = "v1")
    private val size = FieldManagerConflict(".data.size", "helm", "Apply")

    private suspend fun conflict(): ManifestConflict {
        h.writes().result = { WriteResult.Failed(KubeFailure.Conflict(ConflictReason.FieldManagers(listOf(mode, size)))) }
        return assertIs<ManifestPreview.Conflict>(h.preview(h.lab.id, prepared(document(), live()))).conflict
    }

    @Test
    fun theGatewayTakesTheConflictsFieldsOutOfTheDocumentsText() = runTest {
        val conflict = conflict()
        val asked = mutableListOf<Pair<Any, List<FieldManagerConflict>>>()
        val left = FieldsLeft("apiVersion: v1\n", removed = listOf(6..6), unplaced = listOf(size))
        h.manifests().left = { document, fields ->
            asked += document to fields
            Outcome.Success(left)
        }
        assertEquals<Outcome<FieldsLeft>>(Outcome.Success(left), h.leave(h.lab.id, conflict))
        assertSame(conflict.manifest.document, asked.single().first)
        assertEquals(listOf(mode, size), asked.single().second)
        assertTrue(h.writes().sent.isEmpty(), "nothing is sent")
    }

    @Test
    fun aGatewayThatListsAFieldOfNoConflictIsNotBelieved() = runTest {
        val conflict = conflict()
        val other = FieldManagerConflict(".data.other", "someone", "Apply")
        h.manifests().left = { _, _ -> Outcome.Success(FieldsLeft("", emptyList(), listOf(other))) }
        assertIs<Outcome.Failure>(h.leave(h.lab.id, conflict))
    }

    /** A conflict of one cluster is not left to owners on another (review M2). */
    @Test
    fun aConflictIsLeftOnlyOnItsCluster() = runTest {
        val conflict = conflict()
        h.manifests(h.prod.id).left = { document, _ -> Outcome.Success(FieldsLeft(document.text, emptyList(), emptyList())) }
        assertEquals<Outcome<FieldsLeft>>(Outcome.Failure(KubeFailure.Unexpected(OTHER_CLUSTER)), h.leave(h.prod.id, conflict))
    }
}
