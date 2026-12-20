package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.pock8s.data.kube.EditFixtures.CONFIG_MAPS_RESOURCE
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.testing.EditRequests
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.FakeWritePort
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The domain's tests stand on [FakeWritePort]; it must answer as the real write channel does (M4-8 A1 re-review): the
 * same apply through both, the server's answer holding `metadata.managedFields`, comes back without them from each, and
 * with the same content.
 */
class FakeWritePortParityTest {
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)

    /** At the live object's version: an apply without one of an object that exists sends nothing (M4-8 design 7.3). */
    private val body =
        """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"settings","namespace":"team-a","resourceVersion":"7"},"data":{"mode":"fast"}}"""

    private val live = KubeObject.parse(
        """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"settings","namespace":"team-a","uid":"uid-settings",""" +
            """"resourceVersion":"7","managedFields":[{"manager":"kubectl","operation":"Update","apiVersion":"v1",""" +
            """"time":"2026-12-02T09:00:00Z","fieldsType":"FieldsV1","fieldsV1":{"f:data":{".":{},"f:mode":{}}}}]},""" +
            """"data":{"mode":"slow"}}""",
    )

    @Test
    fun theFakeDropsTheManagedFieldsAsTheChannelDoes() = runTest {
        val client = serving(lab).apply { put(CONFIG_MAPS_RESOURCE, live) }
        val authority = TestWriteAuthority(clusters = FakeClusterRepository(listOf(lab)))
        val channel =
            writeChannel(lab.id, ClientHolder { client }, authority.guard, FakeDiscoveryPort(DiscoveryState.Ready(EditFixtures.CATALOG)))
        val request = EditRequests.request(ActionVerb.APPLY, GroupKind.CONFIG_MAP, "team-a", "settings", body, force = true)
        val real =
            checkNotNull(assertIs<WriteResult.Accepted>(channel.writes.send(authority.ticket(lab.id, request, dryRun = true))).answer)
        assertTrue(client.objects(CONFIG_MAPS_RESOURCE).single().raw.toString().contains("managedFields"), "the server holds them")
        assertNull(real.content.at("metadata", "managedFields"), "the channel drops them")
        assertTrue(real.managers.any { it.manager == "pock8s" }, "and names who manages the object")

        // The server's answer as the fake is scripted with it: the channel's content with the managedFields put back.
        val metadata = real.content["metadata"] as FieldNode.Fields
        val withManagers = FieldNode.Fields(
            real.content.entries.map { field ->
                if (field.name != "metadata") {
                    field
                } else {
                    Field(
                        "metadata",
                        FieldNode.Fields(metadata.entries + Field("managedFields", FieldNode.Items(listOf(FieldNode.Text("kubectl"))))),
                    )
                }
            },
        )
        assertNotNull(withManagers.at("metadata", "managedFields"))
        val fake = FakeWritePort().apply { result = { WriteResult.Accepted(answer = real.copy(content = withManagers)) } }
        val faked = checkNotNull(assertIs<WriteResult.Accepted>(fake.send(authority.ticket(lab.id, request, dryRun = true))).answer)
        assertEquals(real, faked)

        // An answer without them is handed on as it is.
        val plain = FakeWritePort().apply { result = { WriteResult.Accepted(answer = real) } }
        assertEquals(real, assertIs<WriteResult.Accepted>(plain.send(authority.ticket(lab.id, request, dryRun = true))).answer)
    }
}
