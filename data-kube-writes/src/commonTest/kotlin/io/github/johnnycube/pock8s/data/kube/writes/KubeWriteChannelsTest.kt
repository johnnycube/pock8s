package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeFenceRefusedException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.crypto.PlatformCrypto
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.kubekmp.writes.ConnectionTrust
import io.github.johnnycube.kubekmp.writes.OutgoingWrite
import io.github.johnnycube.kubekmp.writes.TrustKind
import io.github.johnnycube.kubekmp.writes.WriteKind
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.PatchType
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
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.UnknownReason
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
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** A discovery that knows pods, as a session's would. */
private fun ready() = FakeDiscoveryPort(DiscoveryState.Ready(KubeWriteChannelsTest.CATALOG))

/**
 * The write channel's own checks (M4-5, steps A2 and A3), with kube-kmp's fake client: a ticket of another guard sends
 * nothing; every attempt goes out on the client's writer, whose check ([TicketCheck]) kube-kmp asks right before it
 * leaves, and that check refuses an attempt to another server than the confirmed one, one the ticket no longer holds for,
 * and one that differs in any field from the request the channel rendered (design 8.2: the fake is told to alter one
 * field at a time). The adapters' requests themselves are tested in data-kube, through the sessions that wire them
 * (`WritePortTest`, `ExecPortTest`, `PortForwardPortTest`, `StandardActionsWriteTest`); a running forward's connections in
 * `PortForwardChannelTest`.
 */
class KubeWriteChannelsTest {
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN, Fixtures.endpoint("https://lab.example.com:6443"))
    private val prod = Fixtures.cluster(
        "prod", "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW, Fixtures.endpoint("https://prod.example.com:6443"),
    )
    private val withCa = lab.copy(endpoint = lab.endpoint.copy(tls = TlsMode.Verified(TrustRoots.CustomCa(pem(CA_ONE)))))
    private val pods = GroupVersionResource("", "v1", "pods")
    private val delete = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "team-a", listOf("web-1"))
    private val label = ActionRequest(
        ActionVerb.PATCH, GroupKind.POD, "team-a", listOf("web-1"), patchType = PatchType.MERGE, body = """{"metadata":{"labels":{"a":"b"}}}""",
    )
    private val shell = ExecRequests.request(ExecTarget(ObjectRef(GroupKind.POD, "team-a", "web-1"), "web"))
    private val forward = PortForwardRequests.request(PortForwardTarget(ObjectRef(GroupKind.POD, "team-a", "web-1"), 8080))

    private class Rig(clusters: List<ClusterConfig>, time: TestTimeSource = TestTimeSource()) {
        val authority = TestWriteAuthority(time, clusters = FakeClusterRepository(clusters))
        val channels = KubeWriteChannels.forTests(authority.guard)
        val client = HookedClient()
        val fake: FakeKubeClient get() = client.fake

        /** The ports of [cluster]'s session, whose client reports [server] for every write. */
        fun channel(cluster: ClusterConfig, server: String = cluster.endpoint.server.url) = FakeConnection(client).let {
            fake.server = server
            it to channels.forCluster(cluster.id, it, ready())
        }

        val writes: List<Verb> get() = fake.calls.map { it.verb }.filter { it != Verb.GET && it != Verb.LIST }
    }

    @Test
    fun aTicketOfTheGraphsGuardToTheConfirmedServerIsSent() = runTest {
        val rig = Rig(listOf(lab))
        rig.fake.put(pods, pod("web-1"))
        val (connection, channel) = rig.channel(lab, server = "https://LAB.example.com:6443/")
        assertEquals(WriteResult.Accepted(pending = false), channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertTrue(connection.opened > 0)
        assertEquals(listOf(Verb.DELETE), rig.writes)
        val asked = rig.client.asked.single()
        assertEquals(WriteKind.DELETE, asked.kind)
        assertEquals("""{"kind":"DeleteOptions","apiVersion":"v1","propagationPolicy":"Background"}""", asked.body()?.decodeToString())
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
        assertTrue(rig.fake.calls.isEmpty())
        assertTrue(rig.client.asked.isEmpty())
        // Not spent by the refusal: the issuer's own ticket is no business of this channel.
        assertTrue(rig.channels.sendsOnlyTicketsOf(rig.authority.guard))
        assertFalse(rig.channels.sendsOnlyTicketsOf(second.guard))
    }

    /**
     * A lab ticket on a session whose client sends to the production server (an endpoint edited, a session wired to the
     * wrong client): the guard confirmed the lab's server, and kube-kmp reports where each write goes, so nothing goes
     * out, though the cluster id is the lab's, and the outcome says so (A2 review L6). A forward to another server listens,
     * as nothing is sent before a connection; `PortForwardChannelTest` refuses its first connection.
     */
    @Test
    fun aClientOfAnotherServerSendsNothingAndOpensNothing() = runTest {
        val rig = Rig(listOf(lab, prod))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab, server = prod.endpoint.server.url)
        assertEquals(WriteResult.ServerChanged, channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertEquals(WriteResult.ServerChanged, channel.writes.send(rig.authority.ticket(lab.id, label)))
        assertEquals(
            ExecOpening.Failed(ExecFailure.ServerChanged),
            channel.exec.open(rig.authority.ticket(lab.id, shell), TerminalSize(80, 24), this),
        )
        assertTrue(rig.writes.isEmpty(), "${rig.fake.calls}")
        assertTrue(rig.fake.openedExecs.isEmpty())
        assertEquals(3, rig.client.asked.size, "asked once each: a refusal is final")
    }

    /**
     * The configured TLS server name is part of the server: kube-kmp reports the one the client was configured with, and
     * one added, changed or dropped since the confirmation sends nothing.
     */
    @Test
    fun anAttemptWithAnotherTlsServerNameSendsNothing() = runTest {
        val named = lab.copy(endpoint = lab.endpoint.copy(tls = TlsMode.Verified(TrustRoots.System, serverName = "api.internal")))
        val rig = Rig(listOf(named))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(named)
        listOf(null, "other.internal").forEach { name ->
            rig.client.alter = { it.altered(tlsServerName = name) }
            assertEquals(WriteResult.ServerChanged, channel.writes.send(rig.authority.ticket(lab.id, delete)), "$name")
        }
        assertTrue(rig.writes.isEmpty())
        // kube-kmp lowercases the name it reports.
        rig.client.alter = { it.altered(tlsServerName = "api.internal") }
        assertEquals(WriteResult.Accepted(pending = false), channel.writes.send(rig.authority.ticket(lab.id, delete)))
    }

    /** The confirmed CA bundle's certificates, by kube-kmp's digest of their DER, in order: the trust a write must carry. */
    @Test
    fun theConfirmedCaSendsTheWrite() = runTest {
        val rig = Rig(listOf(withCa))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(withCa)
        rig.fake.trust = ConnectionTrust(TrustKind.CUSTOM_CA, listOf(sha256(CA_ONE)))
        assertEquals(WriteResult.Accepted(pending = false), channel.writes.send(rig.authority.ticket(lab.id, delete)))
        // The CA pin of trust on first use is not compared: the first connection may set it after the confirmation.
        rig.fake.put(pods, pod("web-1"))
        rig.fake.trust = ConnectionTrust(TrustKind.CUSTOM_CA, listOf(sha256(CA_ONE)), setOf(sha256(CA_TWO)))
        assertEquals(WriteResult.Accepted(pending = false), channel.writes.send(rig.authority.ticket(lab.id, delete)))
    }

    /** A client that verifies the server with another CA than the confirmed one sends nothing: another server. */
    @Test
    fun anotherCaIsAnotherServer() = runTest {
        assertTrustRefused(withCa, ConnectionTrust(TrustKind.CUSTOM_CA, listOf(sha256(CA_TWO))))
    }

    /** One certificate added to the confirmed bundle is one more trust anchor: another server, before or after it. */
    @Test
    fun anAddedCertificateIsAnotherServer() = runTest {
        assertTrustRefused(withCa, ConnectionTrust(TrustKind.CUSTOM_CA, listOf(sha256(CA_ONE), sha256(CA_TWO))))
        assertTrustRefused(withCa, ConnectionTrust(TrustKind.CUSTOM_CA, listOf(sha256(CA_TWO), sha256(CA_ONE))))
        // And the other way round: a confirmed bundle of two, a client with one of them.
        val both = withCa.copy(endpoint = withCa.endpoint.copy(tls = TlsMode.Verified(TrustRoots.CustomCa(pem(CA_ONE, CA_TWO)))))
        assertTrustRefused(both, ConnectionTrust(TrustKind.CUSTOM_CA, listOf(sha256(CA_ONE))))
    }

    /** A client that verifies nothing, against a confirmed CA, sends nothing. */
    @Test
    fun insecureAgainstACaIsAnotherServer() = runTest {
        assertTrustRefused(withCa, ConnectionTrust(TrustKind.INSECURE_SKIP_VERIFY))
        assertTrustRefused(withCa, ConnectionTrust(TrustKind.SYSTEM_ROOTS))
    }

    /** A client without TLS, against a confirmed CA, sends nothing. */
    @Test
    fun plainHttpAgainstACaIsAnotherServer() = runTest {
        assertTrustRefused(withCa, ConnectionTrust(TrustKind.PLAIN_HTTP))
    }

    /** And against the system roots: a custom CA or no verification is another trust than the confirmed one. */
    @Test
    fun anyOtherTrustThanTheSystemRootsIsAnotherServer() = runTest {
        assertTrustRefused(lab, ConnectionTrust(TrustKind.CUSTOM_CA, listOf(sha256(CA_ONE))))
        assertTrustRefused(lab, ConnectionTrust(TrustKind.INSECURE_SKIP_VERIFY))
    }

    /** A confirmed CA bundle kube-kmp's parser refuses, or one without a certificate, admits no trust at all. */
    @Test
    fun aConfirmedCaThatDoesNotParseAdmitsNothing() = runTest {
        listOf("no certificate here", "-----BEGIN CERTIFICATE-----\n%%%\n-----END CERTIFICATE-----\n").forEach { bundle ->
            val broken = withCa.copy(endpoint = withCa.endpoint.copy(tls = TlsMode.Verified(TrustRoots.CustomCa(bundle))))
            assertTrustRefused(broken, ConnectionTrust(TrustKind.CUSTOM_CA, listOf(sha256(CA_ONE))))
        }
    }

    /** [cluster]'s ticket on a client whose writes report [trust]: refused as another server, a write, a patch and a shell. */
    private suspend fun TestScope.assertTrustRefused(cluster: ClusterConfig, trust: ConnectionTrust) {
        val rig = Rig(listOf(cluster))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(cluster)
        rig.fake.trust = trust
        assertEquals(WriteResult.ServerChanged, channel.writes.send(rig.authority.ticket(cluster.id, delete)), "$trust")
        assertEquals(WriteResult.ServerChanged, channel.writes.send(rig.authority.ticket(cluster.id, label)), "$trust")
        assertEquals(
            ExecOpening.Failed(ExecFailure.ServerChanged),
            channel.exec.open(rig.authority.ticket(cluster.id, shell), TerminalSize(80, 24), this),
        )
        assertTrue(rig.writes.isEmpty(), "${rig.fake.calls}")
        assertTrue(rig.fake.openedExecs.isEmpty())
    }

    /** A dry-run ticket goes out with `dryRun=All` and never without it, on a delete (query and body) and on a patch. */
    @Test
    fun aDryRunTicketCannotSendARealWrite() = runTest {
        val rig = Rig(listOf(lab))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        rig.client.alter = { it.altered(query = it.query.filterNot { (key, _) -> key == "dryRun" }) }
        assertEquals(WriteResult.TicketRefused, channel.writes.send(rig.authority.ticket(lab.id, delete, dryRun = true)))
        assertEquals(WriteResult.TicketRefused, channel.writes.send(rig.authority.ticket(lab.id, label, dryRun = true)))
        // The body of a delete carries the dry run too: one without it is no match either.
        rig.client.alter = { it.altered(body = it.body()?.decodeToString()?.replace(""","dryRun":["All"]""", "")?.encodeToByteArray()) }
        assertEquals(WriteResult.TicketRefused, channel.writes.send(rig.authority.ticket(lab.id, delete, dryRun = true)))
        assertTrue(rig.writes.isEmpty())
        rig.client.alter = { it }
        assertEquals(WriteResult.Accepted(pending = false), channel.writes.send(rig.authority.ticket(lab.id, delete, dryRun = true)))
        assertEquals(listOf("dryRun" to "All"), rig.client.asked.last().query)
        assertEquals(WriteResult.Accepted(pending = false), channel.writes.send(rig.authority.ticket(lab.id, label, dryRun = true)))
        assertEquals(listOf("dryRun" to "All", "fieldManager" to "pock8s"), rig.client.asked.last().query)
        assertEquals(1, rig.fake.objects(pods).size, "a dry run changes nothing")
    }

    /**
     * Every field of an attempt is compared with the request the channel rendered from the ticket: one changed field,
     * an added query parameter or one changed body byte sends nothing (design 4.2, 8.2).
     */
    @Test
    fun anAttemptThatDiffersInAnyFieldSendsNothing() = runTest {
        val rig = Rig(listOf(lab))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        val deleteBody = """{"kind":"DeleteOptions","apiVersion":"v1","propagationPolicy":"Background"}"""
        val alterations: List<Pair<String, (OutgoingWrite) -> OutgoingWrite>> = listOf(
            "namespace" to { it.altered(namespace = "team-b") },
            "name" to { it.altered(name = "web-2") },
            "resource" to { it.altered(resource = "secrets") },
            "group" to { it.altered(group = "apps") },
            "version" to { it.altered(version = "v2") },
            "subresource" to { it.altered(subresource = "status") },
            "kind" to { it.altered(kind = WriteKind.DELETE_COLLECTION, name = null) },
            "query added" to { it.altered(query = it.query + ("gracePeriodSeconds" to "0")) },
            "force" to { it.altered(query = it.query + ("force" to "true")) },
            "propagation" to { it.altered(body = deleteBody.replace("Background", "Orphan").encodeToByteArray()) },
            "precondition" to {
                it.altered(body = deleteBody.replace("}", ""","preconditions":{"uid":"uid-other"}}""").encodeToByteArray())
            },
            "grace period in the body" to { it.altered(body = deleteBody.replace("}", ""","gracePeriodSeconds":0}""").encodeToByteArray()) },
            "a space" to { it.altered(body = deleteBody.replace(",", ", ").encodeToByteArray()) },
            "content type" to { it.altered(contentType = "application/yaml") },
            "no body" to { it.altered(contentType = null, body = null) },
        )
        alterations.forEach { (field, alter) ->
            rig.client.alter = alter
            assertEquals(WriteResult.TicketRefused, channel.writes.send(rig.authority.ticket(lab.id, delete)), field)
        }
        val patchAlterations: List<Pair<String, (OutgoingWrite) -> OutgoingWrite>> = listOf(
            "field manager" to { it.altered(query = listOf("fieldManager" to "kubectl")) },
            "no field manager" to { it.altered(query = emptyList()) },
            "field validation" to { it.altered(query = it.query + ("fieldValidation" to "Ignore")) },
            "body byte" to { it.altered(body = it.body()?.decodeToString()?.replace("\"b\"", "\"c\"")?.encodeToByteArray()) },
            "patch type" to { it.altered(contentType = "application/json-patch+json") },
        )
        patchAlterations.forEach { (field, alter) ->
            rig.client.alter = alter
            assertEquals(WriteResult.TicketRefused, channel.writes.send(rig.authority.ticket(lab.id, label)), field)
        }
        assertTrue(rig.writes.isEmpty(), "${rig.fake.calls}")
        rig.client.alter = { it }
        assertEquals(WriteResult.Accepted(pending = false), channel.writes.send(rig.authority.ticket(lab.id, label)))
    }

    /** A shell with another command, container or terminal setting than the confirmed one opens nothing. */
    @Test
    fun anUpgradeThatDiffersFromTheConfirmedShellOpensNothing() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab)
        val alterations: List<Pair<String, (OutgoingWrite) -> OutgoingWrite>> = listOf(
            "command" to { it.altered(query = it.query.map { (k, v) -> if (k == "command" && v == "/bin/sh") k to "/bin/bash" else k to v }) },
            "command order" to {
                val words = it.query.filter { (k, _) -> k == "command" }.reversed()
                it.altered(query = words + it.query.filterNot { (k, _) -> k == "command" })
            },
            "container" to { it.altered(query = it.query.map { (k, v) -> if (k == "container") k to "sidecar" else k to v }) },
            "stderr" to { it.altered(query = it.query + ("stderr" to "true")) },
            "pod" to { it.altered(name = "web-2") },
        )
        alterations.forEach { (field, alter) ->
            rig.client.alter = alter
            assertEquals(ExecOpening.TicketRefused, channel.exec.open(rig.authority.ticket(lab.id, shell), TerminalSize(80, 24), this), field)
        }
        assertTrue(rig.fake.openedExecs.isEmpty())
        val query = rig.client.asked.first().query
        assertEquals(ExecRequests.SHELL, query.filter { (k, _) -> k == "command" }.map { it.second })
        assertEquals(listOf("container" to "web", "stdin" to "true", "stdout" to "true", "tty" to "true"), query.filterNot { (k, _) -> k == "command" })
    }

    /**
     * kube-kmp asks again before every attempt: a ticket that runs out while the client waits (a 429 and its
     * `Retry-After`, a credential refresh) sends nothing more, and says so as a lapse, not as a failure of the server.
     */
    @Test
    fun aTicketThatRunsOutWhileTheClientWaitsSendsNothingMore() = runTest {
        val time = TestTimeSource()
        val rig = Rig(listOf(lab), time)
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        rig.fake.throttleNext(Verb.DELETE)
        rig.client.alter = { write ->
            // The fake retries at once; the client would wait for the server's Retry-After, past the ticket's 15 seconds.
            if (write.attempt == 2) time += 16.seconds
            write
        }
        assertEquals(WriteResult.Lapsed, channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertEquals(listOf(1, 2), rig.client.asked.map { it.attempt })
        assertEquals(1, rig.fake.objects(pods).size, "the 429 applied nothing and the retry was not sent")
    }

    /** The app goes to the background while the client waits for the server: the next attempt is refused at the check. */
    @Test
    fun aTripToTheBackgroundWhileTheClientWaitsSendsNothingMore() = runTest {
        val rig = Rig(listOf(lab))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        rig.fake.throttleNext(Verb.DELETE)
        rig.client.alter = { write ->
            if (write.attempt == 2) rig.authority.window.closeAll()
            write
        }
        assertEquals(WriteResult.Lapsed, channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertEquals(listOf(1, 2), rig.client.asked.map { it.attempt })
        assertEquals(1, rig.fake.objects(pods).size, "the 429 applied nothing and the retry was not sent")
    }

    /**
     * A ticket of the graph's guard, confirmed in production's open window, that reaches the channel after the window
     * closed: the channel asks the ticket, which says no, and nothing goes out.
     */
    @Test
    fun aTicketAfterTheWindowClosedSendsNothing() = runTest {
        val verifier = FakeReauthProofVerifier()
        val authority = TestWriteAuthority(verifier = verifier, clusters = FakeClusterRepository(listOf(prod)))
        val client = FakeKubeClient().apply {
            server = prod.endpoint.server.url
            put(pods, pod("web-1"))
        }
        val channel = KubeWriteChannels.forTests(authority.guard).forCluster(prod.id, FakeConnection(client), ready())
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
        assertTrue(client.calls.none { it.verb == Verb.DELETE }, "${client.calls}")
    }

    /**
     * A ticket the guard issued for a cluster it does not know (only a test authority mints one) names no server, and goes
     * nowhere: no server kube-kmp reports is the confirmed one.
     */
    @Test
    fun aTicketForAnUnknownClusterGoesNowhere() = runTest {
        val rig = Rig(emptyList())
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        assertEquals(WriteResult.ServerChanged, channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertTrue(rig.writes.isEmpty())
    }

    @Test
    fun aTicketIsTakenOnce() = runTest {
        val rig = Rig(listOf(lab))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        val ticket = rig.authority.ticket(lab.id, delete)
        assertEquals(WriteResult.Accepted(pending = false), channel.writes.send(ticket))
        assertEquals(WriteResult.TicketRefused, channel.writes.send(ticket))
        assertEquals(ExecOpening.TicketRefused, channel.exec.open(ticket, TerminalSize(80, 24), this))
        assertEquals(listOf(Verb.DELETE), rig.writes)
    }

    /**
     * kube-kmp's run-time fence refusing a call (`KubeFenceRefusedException`) is a fault of the library with nothing
     * sent, logged in its own word and not tried again.
     */
    @Test
    fun aCallTheLibraryRefusesIsItsFaultAndSendsNothing() = runTest {
        val rig = Rig(listOf(lab))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        rig.client.beforeSend = { throw KubeFenceRefusedException() }
        assertEquals(WriteResult.Failed(LIBRARY_REFUSED, LIBRARY_REFUSED_DETAIL), channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertEquals(
            ExecOpening.Failed(ExecFailure.Kube(LIBRARY_REFUSED)),
            channel.exec.open(rig.authority.ticket(lab.id, shell), TerminalSize(80, 24), this),
        )
        assertTrue(rig.writes.isEmpty())
        assertTrue(rig.fake.openedExecs.isEmpty())
    }

    /**
     * A client the session closed before the call (`KubeClientClosedException`, `maybeSent` false; kube-kmp's fake
     * throws it after its close, before the check is asked) sent nothing: the session's end, not a fault and not unknown.
     */
    @Test
    fun aClientClosedBeforeTheCallSendsNothing() = runTest {
        val rig = Rig(listOf(lab))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        rig.fake.close()
        assertEquals(WriteResult.Failed(KubeFailure.SessionClosed), channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertEquals(
            ExecOpening.Failed(ExecFailure.Kube(KubeFailure.SessionClosed)),
            channel.exec.open(rig.authority.ticket(lab.id, shell), TerminalSize(80, 24), this),
        )
        assertTrue(rig.client.asked.isEmpty())
    }

    /**
     * An `IllegalStateException` that is neither of kube-kmp's typed faults says nothing about whether the request left,
     * before or after it was sent: the outcome is unknown, never "nothing was sent" (as in poctos).
     */
    @Test
    fun anotherIllegalStateIsNotTakenForNothingSent() = runTest {
        val rig = Rig(listOf(lab))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        rig.client.beforeSend = { throw IllegalStateException("something else") }
        assertEquals(WriteResult.Unknown(UnknownReason.SENDER_ERROR), channel.writes.send(rig.authority.ticket(lab.id, delete)))
        rig.client.beforeSend = {}
        rig.client.afterSend = { throw IllegalStateException("something else") }
        assertEquals(WriteResult.Unknown(UnknownReason.SENDER_ERROR), channel.writes.send(rig.authority.ticket(lab.id, label)))
    }

    /**
     * kube-kmp's client fails a call its close cut short with `KubeClientClosedException` and `maybeSent` true, after
     * the request may have left (A3 review M2, review F1): the session closed it under the write (a lock, an eviction, a
     * removal), so the outcome is unknown and the user must check the object, never "nothing was sent".
     */
    @Test
    fun aSessionThatClosesWhileTheWriteIsOutLeavesItsOutcomeUnknown() = runTest {
        val rig = Rig(listOf(lab))
        rig.fake.put(pods, pod("web-1"))
        val (connection, channel) = rig.channel(lab)
        rig.client.afterSend = { closedDuringTheCall(connection) }
        assertEquals(WriteResult.Unknown(UnknownReason.SESSION_CLOSED), channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertEquals(1, rig.fake.calls.count { it.verb == Verb.DELETE }, "the delete went out")
    }

    /**
     * The check takes nothing and changes nothing: kube-kmp may ask it more than once per attempt (on OkHttp also where
     * the request leaves the engine's queue), and from any thread, and each answer is the same.
     */
    @Test
    fun theCheckIsIdempotentAndTakesNothing() = runTest {
        val rig = Rig(listOf(lab))
        val ticket = rig.authority.ticket(lab.id, delete)
        val expected = ExpectedWrite(WriteKind.DELETE, "", "v1", "pods", null, "team-a", "web-1", emptyList())
        val check = TicketCheck(ticket, expected)
        val write = OutgoingWrite(
            WriteKind.DELETE, "DELETE", "https://lab.example.com:6443", null, ConnectionTrust(TrustKind.SYSTEM_ROOTS), "", "v1",
            "pods", null, "team-a", "web-1",
            emptyList(), null, null, 1,
        )
        // Not taken yet: the channel takes the ticket before it builds the writer, never the check.
        assertFalse(check.allows(write))
        assertEquals(TicketCheck.Refusal.LAPSED, check.refusal)
        assertEquals(delete, ticket.takeSend())
        repeat(3) { assertTrue(check.allows(write)) }
        assertTrue(ticket.stillAllowed())
        assertEquals(null, ticket.takeSend(), "taken once, by the channel")
        // The note keeps the first reason; a later one changes no answer.
        assertFalse(check.allows(write.altered(server = "https://prod.example.com:6443")))
        assertEquals(TicketCheck.Refusal.LAPSED, check.refusal)
        assertTrue(check.allows(write))
    }

    /**
     * The check says why it refused, and only a ticket that stopped holding is a lapse: after the channel took it, a lock,
     * a closed window and its run-out time note LAPSED; another request is a MISMATCH and another server SERVER, also
     * when the ticket has lapsed too (the server first, then the request, then the ticket).
     */
    @Test
    fun theCheckNotesALapseApartFromAMismatchAndAnotherServer() = runTest {
        val time = TestTimeSource()
        val rig = Rig(listOf(lab), time)
        val expected = ExpectedWrite(WriteKind.DELETE, "", "v1", "pods", null, "team-a", "web-1", emptyList())
        val write = OutgoingWrite(
            WriteKind.DELETE, "DELETE", "https://lab.example.com:6443", null, ConnectionTrust(TrustKind.SYSTEM_ROOTS), "", "v1",
            "pods", null, "team-a", "web-1",
            emptyList(), null, null, 1,
        )
        suspend fun taken(): WriteTicket = rig.authority.ticket(lab.id, delete).also { assertEquals(delete, it.takeSend()) }
        fun refusal(ticket: WriteTicket, attempt: OutgoingWrite = write): TicketCheck.Refusal? =
            TicketCheck(ticket, expected).let { check -> if (check.allows(attempt)) null else check.refusal }

        assertEquals(null, refusal(taken()))
        assertEquals(TicketCheck.Refusal.MISMATCH, refusal(taken(), write.altered(name = "web-2")))
        assertEquals(TicketCheck.Refusal.SERVER, refusal(taken(), write.altered(server = "https://prod.example.com:6443")))

        val locked = taken()
        rig.authority.window.closeAll()
        assertEquals(TicketCheck.Refusal.LAPSED, refusal(locked))
        assertEquals(TicketCheck.Refusal.MISMATCH, refusal(locked, write.altered(name = "web-2")), "a mismatch is said first")
        assertEquals(TicketCheck.Refusal.SERVER, refusal(locked, write.altered(server = "https://prod.example.com:6443")))

        val late = taken()
        time += 16.seconds
        assertEquals(TicketCheck.Refusal.LAPSED, refusal(late))
    }

    /** A request that is not the rendered one stays a refused ticket, apart from a lapse: a fault, not the user's lock. */
    @Test
    fun aMismatchIsARefusedTicketAndALapseIsLapsed() = runTest {
        val rig = Rig(listOf(lab))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        rig.client.alter = { write -> write.altered(name = "web-2") }
        assertEquals(WriteResult.TicketRefused, channel.writes.send(rig.authority.ticket(lab.id, delete)))
        rig.client.alter = { write ->
            rig.authority.window.closeAll()
            write
        }
        assertEquals(WriteResult.Lapsed, channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertTrue(rig.writes.isEmpty())
    }

    private fun pod(name: String) = KubeObject(
        Json.parseToJsonElement(
            """{"apiVersion":"v1","kind":"Pod","metadata":{"name":"$name","namespace":"team-a","uid":"uid-$name"},
            "status":{"phase":"Running"}}""",
        ).jsonObject,
    )

    internal companion object {
        /** Two certificates' DER; kube-kmp's PEM parser does not read inside a certificate, so any bytes stand in. */
        val CA_ONE = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x01)
        val CA_TWO = byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x02)

        fun pem(vararg certificates: ByteArray): String = certificates.joinToString("") {
            "-----BEGIN CERTIFICATE-----\n${Base64.encode(it)}\n-----END CERTIFICATE-----\n"
        }

        /** Lowercase hex SHA-256, as kube-kmp describes a CA certificate in `ConnectionTrust`. */
        fun sha256(der: ByteArray): String =
            PlatformCrypto.sha256.digest(der).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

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
