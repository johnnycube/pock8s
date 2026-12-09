package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.ExecOpening
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailureException
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardFailure
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.WritePort
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * The write channel's own checks (M4-5, step A2), before any request goes out: a ticket of another guard, and a client
 * of another server than the one the user confirmed, send nothing, open no shell and forward no port. The adapters'
 * requests themselves are tested in data-kube, through the sessions that wire them (`WritePortTest`, `ExecPortTest`,
 * `PortForwardPortTest`, `StandardActionsWriteTest`).
 */
/** A discovery that knows pods, as a session's would. */
private fun ready() = FakeDiscoveryPort(DiscoveryState.Ready(KubeWriteChannelsTest.CATALOG))

class KubeWriteChannelsTest {
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN, Fixtures.endpoint("https://lab.example.com:6443"))
    private val prod = Fixtures.cluster(
        "prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW, Fixtures.endpoint("https://prod.example.com:6443"),
    )
    private val pods = GroupVersionResource("", "v1", "pods")
    private val delete = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "team-a", listOf("web-1"))
    private val shell = ExecRequests.request(ExecTarget(ObjectRef(GroupKind.POD, "team-a", "web-1"), "web"))
    private val forward = PortForwardRequests.request(PortForwardTarget(ObjectRef(GroupKind.POD, "team-a", "web-1"), 8080))

    /** A session's connection whose client the gateway reports as of [server] with [tls]; it counts the clients asked for. */
    private class FakeConnection(val client: FakeKubeClient, private val server: String, private val tls: TlsMode) : WriteConnection {
        var opened = 0
        override val closed = MutableStateFlow(false)

        override suspend fun client(): ConnectedClient = ConnectedClient(client, server, tls).also { opened++ }

        override fun failure(error: Throwable, subject: RequestSubject?): KubeFailure =
            (error as? KubeFailureException)?.failure ?: KubeFailure.Unexpected(error::class.simpleName.orEmpty())
    }

    private class Rig(clusters: List<ClusterConfig>) {
        val authority = TestWriteAuthority(clusters = FakeClusterRepository(clusters))
        val channels = KubeWriteChannels.forTests(authority.guard)
        val client = FakeKubeClient()

        fun channel(cluster: ClusterConfig, server: String = cluster.endpoint.server.url, tls: TlsMode = cluster.endpoint.tls) =
            FakeConnection(client, server, tls).let { it to channels.forCluster(cluster.id, it, ready()) }
    }

    @Test
    fun aTicketOfTheGraphsGuardToTheConfirmedServerIsSent() = runTest {
        val rig = Rig(listOf(lab))
        rig.client.put(pods, pod("web-1"))
        val (connection, channel) = rig.channel(lab, server = "https://LAB.example.com:6443/")
        assertEquals(WriteResult.Accepted(pending = false), channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertTrue(connection.opened > 0)
        assertEquals(listOf("DELETE"), rig.client.calls.map { it.verb.name }.filter { it == "DELETE" })
    }

    /** A ticket another guard issued is refused before anything else, and the channel does not even open its client. */
    @Test
    fun aTicketOfASecondGuardSendsNothingOpensNothingAndForwardsNothing() = runTest {
        val rig = Rig(listOf(lab))
        val second = TestWriteAuthority(clusters = FakeClusterRepository(listOf(lab)))
        val (connection, channel) = rig.channel(lab)
        assertEquals(WriteResult.TicketRefused, channel.writes.send(second.ticket(lab.id, delete)))
        assertEquals(ExecOpening.TicketRefused, channel.exec.open(second.ticket(lab.id, shell), TerminalSize(80, 24), this))
        assertEquals(PortForwardOpening.TicketRefused, channel.portForward.open(second.ticket(lab.id, forward), this))
        assertEquals(0, connection.opened)
        assertTrue(rig.client.calls.isEmpty())
        // Not spent by the refusal: the issuer's own ticket is no business of this channel.
        assertTrue(rig.channels.sendsOnlyTicketsOf(rig.authority.guard))
        assertFalse(rig.channels.sendsOnlyTicketsOf(second.guard))
    }

    /**
     * A lab ticket on a session the gateway reports as of the production server (an endpoint edited, a session wired to
     * the wrong client): the guard confirmed the lab's server, so nothing goes out, though the cluster id is the lab's, and
     * the outcome says so (A2 review L6).
     */
    @Test
    fun aClientOfAnotherServerSendsNothingOpensNothingAndForwardsNothing() = runTest {
        val rig = Rig(listOf(lab, prod))
        rig.client.put(pods, pod("web-1"))
        val (connection, channel) = rig.channel(lab, server = prod.endpoint.server.url)
        assertEquals(WriteResult.ServerChanged, channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertEquals(
            ExecOpening.Failed(ExecFailure.ServerChanged),
            channel.exec.open(rig.authority.ticket(lab.id, shell), TerminalSize(80, 24), this),
        )
        assertEquals(
            PortForwardOpening.Failed(PortForwardFailure.ServerChanged),
            channel.portForward.open(rig.authority.ticket(lab.id, forward), this),
        )
        assertTrue(connection.opened > 0, "refused at the client, after it was opened")
        assertTrue(rig.client.calls.none { it.verb.name != "GET" && it.verb.name != "LIST" }, "${rig.client.calls}")
        assertTrue(rig.client.calls.isEmpty(), "not even the reads before a write: the delete has none")
    }

    /** The configured TLS server name is part of the server: one added or changed since the confirmation sends nothing. */
    @Test
    fun aClientWithAnotherTlsServerNameSendsNothing() = runTest {
        val named = lab.copy(endpoint = lab.endpoint.copy(tls = TlsMode.Verified(TrustRoots.System, serverName = "api.internal")))
        val rig = Rig(listOf(named))
        rig.client.put(pods, pod("web-1"))
        val (_, other) = rig.channel(named, tls = TlsMode.Verified(TrustRoots.System, serverName = "other.internal"))
        assertEquals(WriteResult.ServerChanged, other.writes.send(rig.authority.ticket(lab.id, delete)))
        val (_, none) = rig.channel(named, tls = TlsMode.Verified(TrustRoots.System))
        assertEquals(WriteResult.ServerChanged, none.writes.send(rig.authority.ticket(lab.id, delete)))
        assertTrue(rig.client.calls.isEmpty())
        val (_, same) = rig.channel(named, tls = TlsMode.Verified(TrustRoots.System, serverName = "API.internal"))
        assertEquals(WriteResult.Accepted(pending = false), same.writes.send(rig.authority.ticket(lab.id, delete)))
    }

    /**
     * The trust is part of the server (A2 review L8): one URL registered with another CA, with the system's roots or
     * with verification off is another server, so a client the gateway reports with that trust sends nothing.
     */
    @Test
    fun aClientWithAnotherTrustSendsNothing() = runTest {
        val pinned = lab.copy(endpoint = lab.endpoint.copy(tls = TlsMode.Verified(TrustRoots.CustomCa(CA))))
        val rig = Rig(listOf(pinned))
        rig.client.put(pods, pod("web-1"))
        listOf(
            TlsMode.Verified(TrustRoots.CustomCa(CA.replace("AAAA", "BBBB"))),
            TlsMode.Verified(TrustRoots.System),
            TlsMode.InsecureSkipVerify(Instant.fromEpochSeconds(0)),
        ).forEach { tls ->
            val (_, other) = rig.channel(pinned, tls = tls)
            assertEquals(WriteResult.ServerChanged, other.writes.send(rig.authority.ticket(lab.id, delete)), "$tls")
        }
        assertTrue(rig.client.calls.isEmpty())
        val (_, same) = rig.channel(pinned, tls = TlsMode.Verified(TrustRoots.CustomCa(CA.replace("\n", "\r\n"))))
        assertEquals(WriteResult.Accepted(pending = false), same.writes.send(rig.authority.ticket(lab.id, delete)))
    }

    /**
     * A ticket of the graph's guard, confirmed in production's open window, that reaches the channel after the window
     * closed: the channel asks the ticket, which says no, and nothing goes out.
     */
    @Test
    fun aTicketAfterTheWindowClosedSendsNothing() = runTest {
        val verifier = FakeReauthProofVerifier()
        val authority = TestWriteAuthority(verifier = verifier, clusters = FakeClusterRepository(listOf(prod)))
        val client = FakeKubeClient().apply { put(pods, pod("web-1")) }
        val connection = FakeConnection(client, prod.endpoint.server.url, prod.endpoint.tls)
        val channel = KubeWriteChannels.forTests(authority.guard).forCluster(prod.id, connection, ready())
        assertIs<OpenWriteWindow.Result.Opened>(authority.openWriteWindow(prod.id, verifier.issue(ReauthPurpose.OpenWriteWindow(prod.id))))
        val sessions = FakeClusterSessions().apply {
            session(prod.id).writes.delegate = object : WritePort {
                override suspend fun send(ticket: WriteTicket): WriteResult {
                    authority.window.close(prod.id)
                    return channel.writes.send(ticket)
                }
            }
        }
        val gate = authority.writeGate(authority.clusters, sessions, FakeActionLogStore(), TestTime(), SequentialIds())
        assertEquals(WriteProgress.Finished(WriteResult.TicketRefused), gate(prod.id, delete, Confirmation.Typed("web-1")).last())
        assertTrue(client.calls.none { it.verb.name == "DELETE" }, "${client.calls}")
    }

    /**
     * A ticket the guard issued for a cluster it does not know (only a test authority mints one) names no server, and goes
     * nowhere: no server the gateway reports is the confirmed one.
     */
    @Test
    fun aTicketForAnUnknownClusterGoesNowhere() = runTest {
        val rig = Rig(emptyList())
        rig.client.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        assertEquals(WriteResult.ServerChanged, channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertTrue(rig.client.calls.isEmpty())
    }

    @Test
    fun aTicketIsTakenOnce() = runTest {
        val rig = Rig(listOf(lab))
        rig.client.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        val ticket = rig.authority.ticket(lab.id, delete)
        assertEquals(WriteResult.Accepted(pending = false), channel.writes.send(ticket))
        assertEquals(WriteResult.TicketRefused, channel.writes.send(ticket))
        assertEquals(ExecOpening.TicketRefused, channel.exec.open(ticket, TerminalSize(80, 24), this))
    }

    private fun pod(name: String) = KubeObject(
        Json.parseToJsonElement(
            """{"apiVersion":"v1","kind":"Pod","metadata":{"name":"$name","namespace":"team-a","uid":"uid-$name"},
            "status":{"phase":"Running"}}""",
        ).jsonObject,
    )

    internal companion object {
        const val CA = "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n"

        val CATALOG = KindCatalog(
            listOf(
                ResourceType(
                    GroupVersionKind(GroupKind("", "Pod"), "v1"),
                    "pods",
                    namespaced = true,
                    verbs = setOf("get", "list", "create", "patch", "delete"),
                ),
            ),
        )
    }
}
