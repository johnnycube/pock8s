package io.github.johnnycube.pock8s.domain.usecase.manifest

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestProblem.Kind
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ServerFieldsRemoved
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.TEXT
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RemoveServerFieldsTest {
    private val h = ManifestHarness()

    @Test
    fun theGatewayTakesTheServersFieldsOutOfTheTextAndNothingIsSent() = runTest {
        val asked = mutableListOf<String>()
        val removed =
            ServerFieldsRemoved(TEXT, removed = listOf(4..5), unplaced = listOf(ManifestProblem(Kind.SERVER_FIELD, 9, 3, "status")))
        h.manifests().serverFieldsRemoved = {
            asked += it
            Outcome.Success(removed)
        }
        assertEquals<Outcome<ServerFieldsRemoved>>(Outcome.Success(removed), h.removeServerFields(h.lab.id, "uid: x\n$TEXT"))
        assertEquals(listOf("uid: x\n$TEXT"), asked)
        assertTrue(h.writes().sent.isEmpty() && h.writes().dryRuns.isEmpty(), "nothing is sent")
    }

    /** The screen offers the unplaced fields for removal by hand: a gateway that lists another problem is not believed. */
    @Test
    fun aGatewayThatListsAnotherProblemAsUnplacedIsNotBelieved() = runTest {
        h.manifests().serverFieldsRemoved =
            { Outcome.Success(ServerFieldsRemoved(it, emptyList(), listOf(ManifestProblem(Kind.SYNTAX, 1, 1)))) }
        assertIs<Outcome.Failure>(h.removeServerFields(h.lab.id, TEXT))
    }

    @Test
    fun aFailureOfTheGatewayIsHandedOn() = runTest {
        h.manifests().serverFieldsRemoved = { Outcome.Failure(KubeFailure.Unexpected("no")) }
        assertEquals<Outcome<ServerFieldsRemoved>>(Outcome.Failure(KubeFailure.Unexpected("no")), h.removeServerFields(h.lab.id, TEXT))
    }
}
