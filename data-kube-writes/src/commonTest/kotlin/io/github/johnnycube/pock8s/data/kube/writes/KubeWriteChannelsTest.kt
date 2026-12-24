package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.kubekmp.client.DeleteResult
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeClientClosedException
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeFenceRefusedException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.KubeStatus
import io.github.johnnycube.kubekmp.core.StatusCause
import io.github.johnnycube.kubekmp.core.StatusDetails
import io.github.johnnycube.kubekmp.core.TimeoutPhase
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.core.UnauthenticatedReason
import io.github.johnnycube.kubekmp.crypto.PlatformCrypto
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.FakeWriteErrors
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.kubekmp.writes.ConnectionTrust
import io.github.johnnycube.kubekmp.writes.OutgoingWrite
import io.github.johnnycube.kubekmp.writes.TrustKind
import io.github.johnnycube.kubekmp.writes.WriteKind
import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.guard.WriteTicket
import io.github.johnnycube.pock8s.domain.model.AnswerManager
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.ExecOpening
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailureException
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
import io.github.johnnycube.pock8s.domain.testing.DeclaredRequests
import io.github.johnnycube.pock8s.domain.testing.EditRequests
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.StandardFixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import io.github.johnnycube.kubekmp.core.FieldManagerConflict as LibraryConflict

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
    private val lab = Fixtures.cluster(
        "lab",
        "homelab",
        "LAB",
        Environment.LAB,
        WritePolicy.OPEN,
        Fixtures.endpoint("https://lab.example.com:6443"),
    )
    private val prod = Fixtures.cluster(
        "prod",
        "prod-eu",
        "PRD",
        Environment.PRODUCTION,
        WritePolicy.WRITE_WINDOW,
        Fixtures.endpoint("https://prod.example.com:6443"),
    )
    private val withCa = lab.copy(endpoint = lab.endpoint.copy(tls = TlsMode.Verified(TrustRoots.CustomCa(pem(CA_ONE)))))
    private val pods = GroupVersionResource("", "v1", "pods")
    private val delete = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "team-a", listOf("web-1"))
    private val label = ActionRequest(
        ActionVerb.PATCH,
        GroupKind.POD,
        "team-a",
        listOf("web-1"),
        patchType = PatchType.MERGE,
        body = """{"metadata":{"labels":{"a":"b"}}}""",
    )
    private val shell = ExecRequests.request(ExecTarget(ObjectRef(GroupKind.POD, "team-a", "web-1"), "web"))
    private val forward = PortForwardRequests.request(PortForwardTarget(ObjectRef(GroupKind.POD, "team-a", "web-1"), 8080))

    private class Rig(clusters: List<ClusterConfig>, time: TestTimeSource = TestTimeSource()) {
        val authority = TestWriteAuthority(time, clusters = FakeClusterRepository(clusters))
        val channels = KubeWriteChannels.forTests(authority.guard)
        val client = HookedClient()
        val fake: FakeKubeClient get() = client.fake
        val fingerprints = testFingerprints()

        /**
         * The ports of [cluster]'s session, whose client reports [server] for every write, and whose connection maps a
         * failure with [words].
         */
        fun channel(
            cluster: ClusterConfig,
            server: String = cluster.endpoint.server.url,
            words: (Throwable) -> KubeFailure? = { null },
        ) = FakeConnection(client, words).let {
            fake.server = server
            it to channels.forCluster(cluster.id, it, ready(), fingerprints)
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

    /**
     * kube-kmp takes a success that is no JSON, a proxy's login page for example, as a delete without details: the API
     * server may never have seen it, so it is not told as done.
     */
    @Test
    fun aDeleteAnsweredWithoutDetailsHasAnUnknownOutcome() = runTest {
        val rig = Rig(listOf(lab))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        rig.client.deleteAnswer = { DeleteResult.Deleted(KubeStatus(code = 200, status = "Success")) }
        assertEquals(WriteResult.Unknown(UnknownReason.UNREADABLE_ANSWER), channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertEquals(1, rig.client.asked.size, "not sent again by itself")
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
        // The CA pin is not compared: only the trust screen sets it, and the transport checks it on every connection.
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
            "grace period in the body" to {
                it.altered(body = deleteBody.replace("}", ""","gracePeriodSeconds":0}""").encodeToByteArray())
            },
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
            "command" to
                { it.altered(query = it.query.map { (k, v) -> if (k == "command" && v == "/bin/sh") k to "/bin/bash" else k to v }) },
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
            assertEquals(
                ExecOpening.TicketRefused,
                channel.exec.open(rig.authority.ticket(lab.id, shell), TerminalSize(80, 24), this),
                field,
            )
        }
        assertTrue(rig.fake.openedExecs.isEmpty())
        val query = rig.client.asked.first().query
        assertEquals(ExecRequests.SHELL, query.filter { (k, _) -> k == "command" }.map { it.second })
        assertEquals(
            listOf("container" to "web", "stdin" to "true", "stdout" to "true", "tty" to "true"),
            query.filterNot { (k, _) ->
                k ==
                    "command"
            },
        )
    }

    /**
     * kube-kmp asks the check before every attempt, and since 0.5.0 tries a write again only after an attempt whose
     * connect failed, so that nothing of it left (`OutgoingWrite.earlierFailures` says so). A ticket that runs out while
     * the client waits to try again sends nothing more, and says so as a lapse, not as a failure of the server: the fake
     * fails the first connect ([FakeKubeClient.unreachableNext]), the check sees attempt 2 with that failure and refuses
     * it, and nothing reaches the server.
     */
    @Test
    fun aTicketThatRunsOutWhileTheClientRetriesAFailedConnectSendsNothingMore() = runTest {
        val time = TestTimeSource()
        val rig = Rig(listOf(lab), time)
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        rig.fake.unreachableNext(Verb.DELETE)
        rig.client.alter = { write ->
            // The fake tries again at once; the client would wait its backoff first, here past the ticket's 15 seconds.
            if (write.attempt == 2) time += 16.seconds
            write
        }
        assertEquals(WriteResult.LapsedAfterAttempt, channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertEquals(listOf(1, 2), rig.client.asked.map { it.attempt })
        val earlier = assertIs<KubeException.Transport>(rig.client.asked.last().earlierFailures.single())
        assertEquals(TransportFailure.Unreachable, earlier.failure)
        assertTrue(rig.writes.isEmpty(), "neither attempt reached the server: ${rig.fake.calls}")
        assertEquals(1, rig.fake.objects(pods).size)
    }

    /**
     * The app goes to the background while the client waits to try a failed connect again: the next attempt is refused
     * at the check, as a lapse, and nothing reaches the server. The lapse is told apart from a plain one: the check had
     * let the first attempt go to the library, so the words are "Nothing more was sent" (followups 248). Planted: the
     * check's note of the allowed attempt dropped, the result is a plain Lapsed again.
     */
    @Test
    fun aTripToTheBackgroundWhileTheClientRetriesAFailedConnectSendsNothingMore() = runTest {
        val rig = Rig(listOf(lab))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        rig.fake.unreachableNext(Verb.DELETE)
        rig.client.alter = { write ->
            if (write.attempt == 2) rig.authority.window.closeAll()
            write
        }
        assertEquals(WriteResult.LapsedAfterAttempt, channel.writes.send(rig.authority.ticket(lab.id, delete)))
        assertEquals(listOf(1, 2), rig.client.asked.map { it.attempt })
        assertTrue(rig.writes.isEmpty(), "neither attempt reached the server: ${rig.fake.calls}")
        assertEquals(1, rig.fake.objects(pods).size)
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
        val channel = KubeWriteChannels.forTests(authority.guard).forCluster(prod.id, FakeConnection(client), ready(), testFingerprints())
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

    /**
     * Only the first attempt goes out (defence in depth). kube-kmp 0.5.0 tries a write again only after a failed connect,
     * with that failure in `earlierFailures`; the check refuses that attempt and any later one as RETRY, with or without
     * the failures named. It is checked after the server, the request and the ticket: another server and a mismatch are
     * said first, and a ticket that lapsed meanwhile stays a lapse.
     */
    @Test
    fun theCheckRefusesEveryAttemptAfterTheFirst() = runTest {
        val rig = Rig(listOf(lab))
        val expected = ExpectedWrite(WriteKind.DELETE, "", "v1", "pods", null, "team-a", "web-1", emptyList())
        val first = OutgoingWrite(
            WriteKind.DELETE, "DELETE", "https://lab.example.com:6443", null, ConnectionTrust(TrustKind.SYSTEM_ROOTS), "", "v1",
            "pods", null, "team-a", "web-1",
            emptyList(), null, null, 1,
        )
        val unreachable = KubeException.Transport(TransportFailure.Unreachable)
        val connectTimeout = KubeException.Transport(TransportFailure.Timeout(TimeoutPhase.CONNECT))
        val second = first.altered(attempt = 2, earlierFailures = listOf(unreachable))
        val third = first.altered(attempt = 3, earlierFailures = listOf(unreachable, connectTimeout))
        suspend fun taken(): WriteTicket = rig.authority.ticket(lab.id, delete).also { assertEquals(delete, it.takeSend()) }
        fun refusal(ticket: WriteTicket, attempt: OutgoingWrite): TicketCheck.Refusal? =
            TicketCheck(ticket, expected).let { check -> if (check.allows(attempt)) null else check.refusal }

        assertEquals(null, refusal(taken(), first))
        assertEquals(TicketCheck.Refusal.RETRY, refusal(taken(), second))
        assertEquals(TicketCheck.Refusal.RETRY, refusal(taken(), third))
        assertEquals(TicketCheck.Refusal.RETRY, refusal(taken(), first.altered(attempt = 2, earlierFailures = emptyList())))
        assertEquals(TicketCheck.Refusal.MISMATCH, refusal(taken(), second.altered(name = "web-2")))
        assertEquals(TicketCheck.Refusal.SERVER, refusal(taken(), second.altered(server = "https://prod.example.com:6443")))
        val locked = taken()
        rig.authority.window.closeAll()
        assertEquals(TicketCheck.Refusal.LAPSED, refusal(locked, second), "a lapse wins over the retry")
    }

    /**
     * The channel tells a refused second attempt as a write that was not sent because the cluster could not be reached
     * (the first attempt's connect failed), never as a refused ticket, a lapse or a failure of the server; and nothing
     * reached the server.
     */
    @Test
    fun aRefusedSecondAttemptIsAWriteNotSentToAnUnreachableCluster() = runTest {
        val rig = Rig(listOf(lab))
        rig.fake.put(pods, pod("web-1"))
        val (_, channel) = rig.channel(lab)
        rig.client.alter = { it.altered(attempt = 2, earlierFailures = listOf(KubeException.Transport(TransportFailure.Unreachable))) }
        assertEquals(
            WriteResult.Failed(KubeFailure.Unreachable(nothingSent = true)),
            channel.writes.send(rig.authority.ticket(lab.id, delete)),
        )
        assertTrue(rig.writes.isEmpty(), "${rig.fake.calls}")
        rig.client.alter = { it }
        rig.fake.unreachableNext(Verb.DELETE)
        assertEquals(
            WriteResult.Failed(KubeFailure.Unreachable(nothingSent = true)),
            channel.writes.send(rig.authority.ticket(lab.id, delete)),
            "the client's own second attempt after a failed connect",
        )
        assertTrue(rig.writes.isEmpty(), "${rig.fake.calls}")
        assertEquals(1, rig.fake.objects(pods).size)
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

    /**
     * The check notes the later lapse only above the highest attempt it allowed: the same first attempt asked again
     * (kube-kmp asks at resolve and at the engine's queue) and refused there never left, a plain lapse.
     */
    @Test
    fun theCheckNotesALapseAfterAnAttemptOnlyForALaterAttempt() = runTest {
        val rig = Rig(listOf(lab))
        val expected = ExpectedWrite(WriteKind.DELETE, "", "v1", "pods", null, "team-a", "web-1", emptyList())
        val first = OutgoingWrite(
            WriteKind.DELETE, "DELETE", "https://lab.example.com:6443", null, ConnectionTrust(TrustKind.SYSTEM_ROOTS), "", "v1",
            "pods", null, "team-a", "web-1",
            emptyList(), null, null, 1,
        )
        val second = first.altered(attempt = 2, earlierFailures = listOf(KubeException.Transport(TransportFailure.Unreachable)))
        suspend fun taken(): WriteTicket = rig.authority.ticket(lab.id, delete).also { assertEquals(delete, it.takeSend()) }

        val again = TicketCheck(taken(), expected)
        assertTrue(again.allows(first))
        rig.authority.window.closeAll()
        assertFalse(again.allows(first))
        assertEquals(TicketCheck.Refusal.LAPSED, again.refusal, "the same attempt, refused before it left")

        val later = TicketCheck(taken(), expected)
        assertTrue(later.allows(first))
        rig.authority.window.closeAll()
        assertFalse(later.allows(second))
        assertEquals(TicketCheck.Refusal.LAPSED_AFTER_ATTEMPT, later.refusal)
    }

    // Update and apply (M4-1 step A3, design 3.9)

    private val configMaps = GroupVersionResource("", "v1", "configmaps")
    private val dryRunQuery = listOf("dryRun" to "All")
    private val strictQuery = listOf("fieldManager" to "pock8s", "fieldValidation" to "Strict")
    private val secrets = GroupVersionResource("", "v1", "secrets")

    /** The canonical body of the ConfigMap `team-a/settings`, as the read gateway renders it. */
    private fun settings(
        resourceVersion: String? = "7",
        data: String = """{"mode":"on"}""",
        metadata: String = """"name":"settings","namespace":"team-a","uid":"uid-settings"""",
    ): String {
        val version = resourceVersion?.let { ""","resourceVersion":"$it"""" }.orEmpty()
        return """{"apiVersion":"v1","kind":"ConfigMap","metadata":{$metadata$version},"data":$data}"""
    }

    private fun update(body: String, kind: GroupKind = GroupKind.CONFIG_MAP, name: String = "settings") =
        ActionRequest(ActionVerb.UPDATE, kind, "team-a", listOf(name), body = body)

    private fun apply(body: String, force: Boolean = false, name: String = "settings") =
        EditRequests.request(ActionVerb.APPLY, GroupKind.CONFIG_MAP, "team-a", name, body, force = force)

    /**
     * The canonical body of the ConfigMap `team-a/fresh`, which no test seeds: a manifest's new object, without a uid and,
     * unless [resourceVersion] names one, without a version.
     */
    private fun fresh(resourceVersion: String? = null, data: String = """{"mode":"on"}""") =
        settings(resourceVersion, data, """"name":"fresh","namespace":"team-a"""")

    /** The apply of [fresh]'s body. */
    private fun applyFresh(body: String = fresh(), force: Boolean = false) = apply(body, force, "fresh")

    private suspend fun KubeWriteChannel.sent(rig: Rig, request: ActionRequest, dryRun: Boolean = false): WriteResult =
        writes.send(rig.authority.ticket(lab.id, request, dryRun))

    private fun Rig.seedSettings(body: String = settings()) = fake.put(configMaps, KubeObject.parse(body))

    private fun Rig.storedMode(): String? = fake.objects(configMaps).single().raw["data"]?.jsonObject?.get("mode")?.jsonPrimitive?.content

    /**
     * There is one rendering of the body, the read gateway's: an update and an apply, real and dry run, go out with exactly
     * the request's bytes, as kube-kmp describes the attempt to the check (`OutgoingWrite`), with the method, content type
     * and query of design 2.3, and nothing else.
     */
    @Test
    fun anUpdateAndAnApplySendExactlyTheRequestsBytes() = runTest {
        val rig = Rig(listOf(lab))
        rig.seedSettings()
        val (_, channel) = rig.channel(lab)
        val sends = listOf(
            Triple(update(settings(data = """{"mode":"off"}""")), true, dryRunQuery + strictQuery),
            Triple(update(settings(data = """{"mode":"off"}""")), false, strictQuery),
        )
        for ((request, dryRun, query) in sends) {
            assertIs<WriteResult.Accepted>(channel.sent(rig, request, dryRun))
            val asked = rig.client.asked.last()
            assertEquals(WriteKind.UPDATE, asked.kind)
            assertEquals("PUT", asked.method)
            assertEquals(Triple("configmaps", "team-a", "settings"), Triple(asked.resource, asked.namespace, asked.name))
            assertEquals(null, asked.subresource)
            assertEquals("application/json", asked.contentType)
            assertEquals(query, asked.query.sortedBy { it.first })
            assertContentEquals(checkNotNull(request.body).encodeToByteArray(), asked.body(), "the request's bytes, byte for byte")
        }
        assertEquals("off", rig.storedMode())
        // pock8s's update owns `data.mode` now, as an Update; its apply keeps that value, so no manager conflicts.
        val version = rig.fake.objects(configMaps).single().resourceVersion
        val configuration = settings(version, """{"mode":"off","umask":"0022"}""")
        val applies = listOf(
            Triple(apply(configuration), true, dryRunQuery + strictQuery),
            Triple(apply(configuration, force = true), true, dryRunQuery + strictQuery + ("force" to "true")),
            Triple(apply(configuration), false, strictQuery),
        )
        for ((request, dryRun, query) in applies) {
            val result = channel.sent(rig, request, dryRun)
            assertIs<WriteResult.Accepted>(result, "$result")
            val asked = rig.client.asked.last()
            assertEquals(WriteKind.PATCH, asked.kind)
            assertEquals("PATCH", asked.method)
            assertEquals("application/apply-patch+yaml", asked.contentType)
            assertEquals(query, asked.query.sortedBy { it.first })
            assertContentEquals(checkNotNull(request.body).encodeToByteArray(), asked.body(), "the request's bytes, byte for byte")
        }
        assertEquals("0022", rig.fake.objects(configMaps).single().raw["data"]?.jsonObject?.get("umask")?.jsonPrimitive?.content)
        assertEquals(5, rig.client.asked.size, "one attempt each")
    }

    /**
     * A descriptor action's call (0.5 design, section 5; step A4a): a create of a custom kind (CloudNativePG's "Backup
     * now") and a patch of a custom kind's `status` (cert-manager's renew) go out, dry run and real, as the call the
     * confirmation shows ([CallPreview], made from the request): method, path, subresource, content type and the body's
     * bytes. Nothing renders the body again on the way.
     */
    @Test
    fun aDescriptorsCreateAndStatusPatchSendTheBytesTheCallShows() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab)
        val backups = GroupVersionResource(CNPG, "v1", "backups")
        val certificates = GroupVersionResource(CERT_MANAGER, "v1", "certificates")
        rig.fake.put(
            certificates,
            KubeObject.parse(
                """{"apiVersion":"$CERT_MANAGER/v1","kind":"Certificate","metadata":{"name":"web-tls","namespace":"team-a"}}""",
            ),
        )
        val backupBody =
            """{"apiVersion":"$CNPG/v1","kind":"Backup","metadata":{"name":"db-20261222093000"},"spec":{"cluster":{"name":"db"}}}"""
        val backupNow =
            ActionRequest(ActionVerb.CREATE, GroupKind(CNPG, "Backup"), "team-a", listOf("db-20261222093000"), body = backupBody)
        val renewBody = """{"status":{"conditions":[{"type":"Issuing","status":"True","reason":"ManuallyTriggered"}]}}"""
        val renew = ActionRequest(
            ActionVerb.PATCH,
            GroupKind(CERT_MANAGER, "Certificate"),
            "team-a",
            listOf("web-tls"),
            subresource = "status",
            patchType = PatchType.MERGE,
            body = renewBody,
        )
        data class Expected(val kind: WriteKind, val method: String, val resource: String, val name: String?, val type: String)
        val expected = mapOf(
            backupNow to Expected(WriteKind.CREATE, "POST", "backups", null, "application/json"),
            renew to Expected(WriteKind.PATCH, "PATCH", "certificates", "web-tls", "application/merge-patch+json"),
        )
        for ((request, shape) in expected) {
            val call = CallPreview.of(request)
            for (dryRun in listOf(true, false)) {
                val result = channel.sent(rig, request, dryRun)
                assertIs<WriteResult.Accepted>(result, "$request $result")
                val asked = rig.client.asked.last()
                assertEquals(shape.kind, asked.kind)
                assertEquals(shape.method, asked.method)
                assertEquals(Triple(shape.resource, "team-a", shape.name), Triple(asked.resource, asked.namespace, asked.name))
                assertEquals(call.subresource, asked.subresource)
                assertEquals(shape.type, asked.contentType)
                assertEquals(dryRun, ("dryRun" to "All") in asked.query, "$request dry run $dryRun")
                assertContentEquals(checkNotNull(call.body).encodeToByteArray(), asked.body(), "the bytes the call shows, byte for byte")
            }
        }
        assertEquals(listOf("db-20261222093000"), rig.fake.objects(backups).map { it.name })
        assertEquals(4, rig.client.asked.size, "one attempt each")
    }

    /**
     * A descriptor's patch or delete bound to the uid the domain read before its dry run (0.5 A4a review): a delete carries
     * it as the server's precondition; a patch reads the object right before the send and sends nothing to one recreated
     * under the same name since. The patch's bytes stay the ones the call shows.
     */
    @Test
    fun aDescriptorsCallIsSentOnlyToTheObjectItWasPreviewedOn() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab)
        val certificates = GroupVersionResource(CERT_MANAGER, "v1", "certificates")
        fun certificate(uid: String) =
            KubeObject.parse(
                """{"apiVersion":"$CERT_MANAGER/v1","kind":"Certificate","metadata":{"name":"web-tls","namespace":"team-a","uid":"$uid"}}""",
            )
        rig.fake.put(certificates, certificate("uid-1"))
        // As the engine renders it: the uid in the body, for the server's own check (A4a re-review).
        val body = """{"metadata":{"annotations":{"example.com/renew":"20261222093000"},"uid":"uid-1"}}"""
        val kind = GroupKind(CERT_MANAGER, "Certificate")
        val plain = ActionRequest(ActionVerb.PATCH, kind, "team-a", listOf("web-tls"), patchType = PatchType.MERGE, body = body)
        val patch = DeclaredRequests.onObject(plain, "uid-1")
        for (dryRun in listOf(true, false)) assertIs<WriteResult.Accepted>(channel.sent(rig, patch, dryRun))
        assertContentEquals(body.encodeToByteArray(), rig.client.asked.last().body())
        // Recreated under the same name: nothing goes out.
        rig.fake.put(certificates, certificate("uid-2"))
        val attempts = rig.client.asked.size
        assertEquals(
            WriteResult.Failed(KubeFailure.Changed(ObjectRef(kind, "team-a", "web-tls"))),
            channel.sent(rig, patch, dryRun = false),
        )
        assertEquals(attempts, rig.client.asked.size, "no patch was sent")
        val stored = rig.fake.objects(certificates).single { it.name == "web-tls" }
        assertEquals("uid-2", stored.uid)
        assertEquals(null, stored.raw["metadata"]?.jsonObject?.get("annotations"), "nothing applied to the new object")
        // A delete carries the uid as its precondition.
        val delete = DeclaredRequests.onObject(ActionRequest(ActionVerb.DELETE, kind, "team-a", listOf("web-tls")), "uid-1")
        channel.sent(rig, delete, dryRun = false)
        assertEquals(
            """{"kind":"DeleteOptions","apiVersion":"v1","propagationPolicy":"Background","preconditions":{"uid":"uid-1"}}""",
            rig.client.asked.last().body()?.decodeToString(),
        )
    }

    /**
     * One field of the attempt changed at a time, as a fault of the library or the channel would change it: an update or
     * an apply that is not exactly the request sends nothing (S2, S3, S4).
     */
    @Test
    fun anEditAttemptThatDiffersInOneFieldSendsNothing() = runTest {
        val rig = Rig(listOf(lab))
        rig.seedSettings()
        val (_, channel) = rig.channel(lab)
        val bodyByte: (OutgoingWrite) -> OutgoingWrite = {
            it.altered(body = it.body()?.decodeToString()?.replace("\"off\"", "\"of!\"")?.encodeToByteArray())
        }
        val alterations: List<Pair<String, (OutgoingWrite) -> OutgoingWrite>> = listOf(
            "a body byte" to bodyByte,
            "force added" to { it.altered(query = it.query + ("force" to "true")) },
            "fieldValidation dropped" to { it.altered(query = it.query.filterNot { (key, _) -> key == "fieldValidation" }) },
            "fieldValidation Warn" to { it.altered(query = it.query.replacing("fieldValidation", "Warn")) },
            "fieldManager changed" to { it.altered(query = it.query.replacing("fieldManager", "kubectl-edit")) },
            "fieldManager dropped" to { it.altered(query = it.query.filterNot { (key, _) -> key == "fieldManager" }) },
            "dryRun on a real ticket" to { it.altered(query = it.query + ("dryRun" to "All")) },
            "content type" to { it.altered(contentType = "application/merge-patch+json") },
            "kind" to {
                if (it.kind == WriteKind.PATCH) {
                    it.altered(kind = WriteKind.UPDATE, method = "PUT")
                } else {
                    it.altered(kind = WriteKind.PATCH, method = "PATCH")
                }
            },
            "subresource" to { it.altered(subresource = "status") },
        )
        val edited = settings(data = """{"mode":"off"}""")
        // A manifest's new object goes the same way after its existence read (M4-8 design 7.6).
        val created = applyFresh(fresh(data = """{"mode":"off"}"""))
        for ((field, alter) in alterations) {
            rig.client.alter = alter
            assertEquals(WriteResult.TicketRefused, channel.sent(rig, update(edited)), "update: $field")
            assertEquals(WriteResult.TicketRefused, channel.sent(rig, apply(edited)), "apply: $field")
            assertEquals(WriteResult.TicketRefused, channel.sent(rig, created), "new object: $field")
        }
        rig.client.alter = { it.altered(query = it.query.filterNot { (key, _) -> key == "force" }) }
        assertEquals(WriteResult.TicketRefused, channel.sent(rig, apply(edited, force = true)), "force dropped")
        assertEquals(WriteResult.TicketRefused, channel.sent(rig, applyFresh(created.body!!, force = true)), "new object: force dropped")
        rig.client.alter = { it.altered(query = it.query.filterNot { (key, _) -> key == "dryRun" }) }
        assertEquals(WriteResult.TicketRefused, channel.sent(rig, update(edited), dryRun = true), "dry run dropped")
        assertEquals(WriteResult.TicketRefused, channel.sent(rig, apply(edited), dryRun = true), "dry run dropped")
        assertEquals(WriteResult.TicketRefused, channel.sent(rig, created, dryRun = true), "new object: dry run dropped")
        rig.client.alter = { it.altered(namespace = null) }
        assertEquals(WriteResult.TicketRefused, channel.sent(rig, created), "new object: namespace dropped")
        rig.client.alter = { it.altered(name = "other") }
        assertEquals(WriteResult.TicketRefused, channel.sent(rig, created), "new object: name changed")
        assertTrue(rig.writes.isEmpty(), "${rig.fake.calls}")
        assertEquals("on", rig.storedMode())
        assertTrue(rig.fake.objects(configMaps).none { it.name == "fresh" })
        // The control: the same requests unaltered are sent.
        rig.client.alter = { it }
        assertIs<WriteResult.Accepted>(channel.sent(rig, update(edited)))
        assertEquals("off", rig.storedMode())
    }

    /**
     * A body that is not its own canonical text would leave as other bytes than the ones the user saw, if the library
     * rendered it again: refused before any writer is built (S2, S13, S14).
     */
    @Test
    fun aBodyThatIsNotCanonicalIsRefusedBeforeAnyWriter() = runTest {
        val rig = Rig(listOf(lab))
        rig.seedSettings()
        val (_, channel) = rig.channel(lab)
        val deep = (1..300).fold("\"x\"") { inner, _ -> """{"a":$inner}""" }
        val bodies = listOf(
            "a space" to settings().replace(""","data"""", """, "data""""),
            "a trailing newline" to settings() + "\n",
            "an escape" to settings(data = """{"mode":"\u006fn"}"""),
            "a duplicate key" to settings(data = """{"mode":"on","mode":"off"}"""),
            "not JSON" to "mode: on",
            "not an object" to "[]",
            "a lone surrogate" to settings(data = "{\"mode\":\"\uD800\"}"),
            "cut by the limits" to settings(data = """{"mode":$deep}"""),
            "managed fields" to settings(metadata = """"name":"settings","namespace":"team-a","uid":"uid-settings","managedFields":[]"""),
        )
        for ((what, body) in bodies) {
            assertEquals(WriteResult.TicketRefused, channel.sent(rig, update(body)), "update: $what")
            assertEquals(WriteResult.TicketRefused, channel.sent(rig, apply(body), dryRun = true), "apply: $what")
        }
        assertTrue(rig.client.asked.isEmpty(), "no writer asked about an attempt")
        assertTrue(rig.writes.isEmpty())
    }

    /** A token of a masked value would write the placeholder over a Secret value (S7): nowhere in a body does one go out. */
    @Test
    fun aBodyThatHoldsAMaskedValuesTokenIsRefused() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab)
        val token = "⟪masked:0123456789abcdef0123456789abcdef:0⟫"
        fun secret(data: String) =
            """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"team-a","uid":"uid-db",""" +
                """"resourceVersion":"7"},"data":$data}"""
        val bodies = listOf(
            "a value" to secret("""{"password":"$token"}"""),
            "a key" to secret("""{"$token":"c3VwZXJzZWNyZXQ="}"""),
            "inside a text" to secret("""{"password":"x$token"}"""),
            "the marker alone" to secret("""{"password":"⟪masked:"}"""),
        )
        for ((where, body) in bodies) {
            val request = update(body, GroupKind.SECRET, "db")
            assertEquals(WriteResult.TicketRefused, channel.sent(rig, request, dryRun = true), where)
            assertEquals(WriteResult.TicketRefused, channel.sent(rig, request), where)
        }
        assertTrue(rig.client.asked.isEmpty())
    }

    /**
     * The body names the object the guard confirmed (S9): its kind and version as discovery resolved them, its name and
     * namespace, and for an update the uid and version it was opened at. Otherwise nothing is built; an update, an apply,
     * a dry run alike. The request itself must be one object without a subresource or patch type, and `force` an apply's.
     */
    @Test
    fun aBodyOrRequestForAnotherObjectIsRefused() = runTest {
        val rig = Rig(listOf(lab))
        rig.seedSettings()
        val (_, channel) = rig.channel(lab)
        val names = """"name":"settings","namespace":"team-a","uid":"uid-settings""""
        val targets = listOf(
            "kind" to settings().replace("\"ConfigMap\"", "\"Secret\""),
            "apiVersion" to settings().replace("\"v1\"", "\"v2\""),
            "apiVersion with a group" to settings().replace("\"v1\"", "\"apps/v1\""),
            "no apiVersion" to settings().replace(""""apiVersion":"v1",""", ""),
            "name" to settings(metadata = names.replace("settings", "other")),
            "namespace" to settings(metadata = names.replace("team-a", "team-b")),
            "no namespace" to settings(metadata = """"name":"settings","uid":"uid-settings""""),
            "no metadata" to """{"apiVersion":"v1","kind":"ConfigMap","data":{}}""",
        )
        for ((what, body) in targets) {
            assertEquals(WriteResult.TicketRefused, channel.sent(rig, update(body)), "update: $what")
            assertEquals(WriteResult.TicketRefused, channel.sent(rig, apply(body)), "apply: $what")
        }
        // An update pins the object it was opened at: its uid and resourceVersion, as text.
        val unpinned = listOf(
            "no uid" to settings(metadata = """"name":"settings","namespace":"team-a""""),
            "an empty uid" to settings(metadata = """"name":"settings","namespace":"team-a","uid":"""""),
            "a uid that is no text" to settings(metadata = """"name":"settings","namespace":"team-a","uid":7"""),
            "no resourceVersion" to settings(resourceVersion = null),
            "an empty resourceVersion" to settings(resourceVersion = ""),
            "a resourceVersion that is no text" to settings(resourceVersion = null, metadata = "$names,\"resourceVersion\":7"),
        )
        for ((what, body) in unpinned) {
            assertEquals(WriteResult.TicketRefused, channel.sent(rig, update(body)), what)
        }
        // A request of another kind than the body, and requests in a shape the guard never confirms for an edit.
        val body = settings(data = """{"mode":"off"}""")
        fun edit(
            verb: ActionVerb,
            force: Boolean = false,
            subresource: String? = null,
            type: PatchType? = null,
            names: List<String> = listOf("settings"),
        ) = EditRequests.request(verb, GroupKind.CONFIG_MAP, "team-a", "settings", body, force, subresource, type, names)
        val shapes = listOf(
            "another kind" to update(body, GroupKind.SECRET),
            "another name" to update(body, name = "other"),
            "force on an update" to edit(ActionVerb.UPDATE, force = true),
            "a subresource" to edit(ActionVerb.UPDATE, subresource = "status"),
            "a patch type" to edit(ActionVerb.APPLY, type = PatchType.MERGE),
            "two names" to edit(ActionVerb.UPDATE, names = listOf("settings", "b")),
        )
        for ((what, request) in shapes) {
            assertEquals(WriteResult.TicketRefused, channel.sent(rig, request), what)
        }
        assertTrue(rig.client.asked.isEmpty(), "nothing built")
        assertEquals("on", rig.storedMode())
        // The controls: an apply needs neither uid nor version (a manifest's new object, M4-8), and the edit itself is sent.
        assertIs<WriteResult.Accepted>(channel.sent(rig, applyFresh(), dryRun = true))
        assertIs<WriteResult.Accepted>(channel.sent(rig, update(body)))
        assertEquals("off", rig.storedMode())
    }

    /**
     * A concurrent change is a stale 409, at the dry run and at the send, also for an object recreated under the name
     * (another uid); a field owned by another manager is the apply's 409 with each field and owner; a 422 carries its
     * causes. Every other refusal keeps the gateway's mapping, and a 5xx stays unknown (design 3.9 step 6).
     */
    @Test
    fun conflictsAndInvalidObjectsAreMapped() = runTest {
        val rig = Rig(listOf(lab))
        rig.seedSettings(settings(resourceVersion = "8"))
        val (_, channel) = rig.channel(lab)
        val stale = settings(data = """{"mode":"off"}""")
        val conflict = WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Stale))
        assertEquals(conflict, channel.sent(rig, update(stale), dryRun = true))
        assertEquals(conflict, channel.sent(rig, update(stale)))
        assertEquals(conflict, channel.sent(rig, apply(stale), dryRun = true))
        val recreated = settings("8", """{"mode":"off"}""", """"name":"settings","namespace":"team-a","uid":"uid-before"""")
        assertEquals(conflict, channel.sent(rig, update(recreated)))
        assertEquals("on", rig.storedMode())

        // Another manager applied `data.mode`; an apply that changes it conflicts until it forces.
        rig.seedSettings(
            settings(
                "9",
                metadata = """"name":"settings","namespace":"team-a","uid":"uid-settings",""" +
                    """"managedFields":[{"manager":"argocd-controller","operation":"Apply","apiVersion":"v1",""" +
                    """"fieldsType":"FieldsV1","fieldsV1":{"f:data":{"f:mode":{}}}}]""",
            ),
        )
        val taken = settings("9", """{"mode":"off"}""")
        val owners = assertIs<WriteResult.Failed>(channel.sent(rig, apply(taken), dryRun = true))
        val fields = assertIs<ConflictReason.FieldManagers>(assertIs<KubeFailure.Conflict>(owners.failure).reason).fields
        assertEquals(listOf(FieldManagerConflict(".data.mode", "argocd-controller", "Apply")), fields)
        assertIs<WriteResult.Accepted>(channel.sent(rig, apply(taken, force = true)))
        assertEquals("off", rig.storedMode())

        // An owner that wrote with update names its apiVersion; one the server could not read stays unknown.
        rig.fake.failNext(
            Verb.PATCH,
            FakeWriteErrors.fieldManagerConflict(listOf(LibraryConflict(".data.umask", "kubectl-edit", apiVersion = "v1"))),
        )
        val update = assertIs<WriteResult.Failed>(channel.sent(rig, applyFresh()))
        assertEquals(
            KubeFailure.Conflict(
                ConflictReason.FieldManagers(listOf(FieldManagerConflict(".data.umask", "kubectl-edit", "Update", apiVersion = "v1"))),
            ),
            update.failure,
        )

        val current = rig.fake.objects(configMaps).single().resourceVersion
        rig.fake.failNext(
            Verb.UPDATE,
            FakeWriteErrors.invalid("ConfigMap", "settings", listOf(StatusCause("FieldValueInvalid", "must be on or off", "data.mode"))),
        )
        assertEquals(
            WriteResult.Failed(KubeFailure.Invalid(listOf(InvalidCause("data.mode", "FieldValueInvalid", "must be on or off")))),
            channel.sent(rig, update(settings(current, """{"mode":"maybe"}""")), dryRun = true),
        )
        // Not a conflict of an edit: an AlreadyExists 409, and a 400 of strict validation, keep the gateway's words.
        rig.fake.failNext(Verb.UPDATE, KubeException.Api(KubeStatus(code = 409, status = "Failure", reason = "AlreadyExists")))
        val exists = assertIs<WriteResult.Failed>(channel.sent(rig, update(settings(current))))
        assertFalse(exists.failure is KubeFailure.Conflict)
        val leaderChanged = KubeException.Api(KubeStatus(code = 500, status = "Failure", message = "etcdserver: leader changed"))
        rig.fake.failNext(Verb.UPDATE, leaderChanged)
        assertEquals(WriteResult.Unknown(UnknownReason.SERVER_ERROR), channel.sent(rig, update(settings(current))))
    }

    /**
     * Which 409 is which (review L1, L2): an update's is stale whatever causes it names, since it has no `force`; an
     * apply's names its owners, or is stale when its configuration carried a version, or else lists nothing and offers
     * no `force`. An `AlreadyExists` 409 is none of them. An apply whose configuration does not fit the schema is invalid
     * (L3), the same 500 of an update is not.
     */
    @Test
    fun eachConflictIsMappedByItsVerbAndVersion() = runTest {
        val rig = Rig(listOf(lab))
        rig.seedSettings()
        val (_, channel) = rig.channel(lab)
        val current = rig.fake.objects(configMaps).single().resourceVersion
        val owners = FakeWriteErrors.fieldManagerConflict(listOf(LibraryConflict(".data.mode", "argocd-controller")))
        val bare = KubeException.Api(KubeStatus(code = 409, status = "Failure", reason = "Conflict"))
        val exists = KubeException.Api(KubeStatus(code = 409, status = "Failure", reason = "AlreadyExists"))
        val stale = WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Stale))

        rig.fake.failNext(Verb.UPDATE, owners)
        assertEquals(stale, channel.sent(rig, update(settings(current))), "an update takes nothing over")
        rig.fake.failNext(Verb.UPDATE, bare)
        assertEquals(stale, channel.sent(rig, update(settings(current))))

        rig.fake.failNext(Verb.PATCH, owners)
        val named = assertIs<KubeFailure.Conflict>(assertIs<WriteResult.Failed>(channel.sent(rig, applyFresh())).failure)
        assertEquals(ConflictReason.FieldManagers(listOf(FieldManagerConflict(".data.mode", "argocd-controller", "Apply"))), named.reason)
        rig.fake.failNext(Verb.PATCH, bare)
        assertEquals(stale, channel.sent(rig, apply(settings(current))), "a versioned apply's bare 409 is stale")
        rig.fake.failNext(Verb.PATCH, bare)
        assertEquals(
            WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Unlisted)),
            channel.sent(rig, applyFresh()),
            "an unversioned apply's bare 409 names no owner and is not stale",
        )
        val unnamed = StatusDetails(causes = listOf(StatusCause("FieldManagerConflict", "an owner the server did not name", null)))
        rig.fake.failNext(Verb.PATCH, KubeException.Api(KubeStatus(code = 409, status = "Failure", reason = "Conflict", details = unnamed)))
        val unknown = assertIs<KubeFailure.Conflict>(assertIs<WriteResult.Failed>(channel.sent(rig, applyFresh())).failure)
        assertEquals(ConflictReason.Unlisted, unknown.reason, "owners that name no field leave nothing to take over")
        rig.fake.failNext(Verb.PATCH, KubeException.Api(KubeStatus(code = 409, status = "Failure", reason = "Conflict", details = unnamed)))
        assertEquals(stale, channel.sent(rig, apply(settings(current))), "the same of a versioned apply is stale")
        // Fails closed (B1): one cause that names no field, and `force` could take over a field nobody was shown.
        val someNamed = listOf(LibraryConflict(null, "kubectl-edit"), LibraryConflict(".data.mode", "argocd-controller"))
        rig.fake.failNext(Verb.PATCH, FakeWriteErrors.fieldManagerConflict(someNamed))
        assertEquals(
            WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Unlisted)),
            channel.sent(rig, applyFresh()),
            "a list with an unnamed field offers no force",
        )
        rig.fake.failNext(Verb.PATCH, FakeWriteErrors.fieldManagerConflict(someNamed))
        assertEquals(stale, channel.sent(rig, apply(settings(current))), "the same of a versioned apply is stale")
        // Fails closed too when a cause is not a field manager's at all: every cause must be one that names its field.
        val details = requireNotNull(owners.status.details)
        val other = StatusCause("FieldValueInvalid", "not a field manager's", "data.x")
        val mixed = owners.status.changed(
            details = StatusDetails(
                name = details.name,
                group = details.group,
                kind = details.kind,
                uid = details.uid,
                causes = details.causes + other,
                retryAfterSeconds = details.retryAfterSeconds,
            ),
        )
        rig.fake.failNext(Verb.PATCH, KubeException.Api(mixed))
        assertEquals(
            WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Unlisted)),
            channel.sent(rig, applyFresh()),
            "a cause of another kind next to a named field offers no force",
        )
        rig.fake.failNext(Verb.PATCH, KubeException.Api(mixed))
        assertEquals(stale, channel.sent(rig, apply(settings(current))), "the same of a versioned apply is stale")
        val allNamed = listOf(LibraryConflict(".data.a", "kubectl-edit"), LibraryConflict(".data.mode", "argocd-controller"))
        rig.fake.failNext(Verb.PATCH, FakeWriteErrors.fieldManagerConflict(allNamed))
        val listed = assertIs<KubeFailure.Conflict>(assertIs<WriteResult.Failed>(channel.sent(rig, applyFresh())).failure)
        assertEquals(2, assertIs<ConflictReason.FieldManagers>(listed.reason).fields.size, "every field named: they are listed")
        // An empty `resourceVersion` is no version: the server reads the apply as unversioned (A3 re-check).
        rig.fake.failNext(Verb.PATCH, bare)
        assertEquals(
            WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Unlisted)),
            channel.sent(rig, applyFresh(fresh(""))),
            "an empty version is none",
        )

        for ((verb, request) in listOf(Verb.UPDATE to update(settings(current)), Verb.PATCH to applyFresh())) {
            rig.fake.failNext(verb, exists)
            assertFalse(assertIs<WriteResult.Failed>(channel.sent(rig, request)).failure is KubeFailure.Conflict, "$verb")
        }

        val schema = "failed to create typed patch object (team-a/settings; /v1, Kind=ConfigMap): .data.mode: expected string"
        val unfit = KubeException.Api(KubeStatus(code = 500, status = "Failure", message = schema))
        rig.fake.failNext(Verb.PATCH, unfit)
        assertEquals(
            WriteResult.Failed(KubeFailure.Invalid(listOf(InvalidCause(null, null, schema)))),
            channel.sent(rig, applyFresh()),
        )
        rig.fake.failNext(Verb.UPDATE, unfit)
        assertEquals(WriteResult.Unknown(UnknownReason.SERVER_ERROR), channel.sent(rig, update(settings(current))))
        assertEquals("on", rig.storedMode())
        assertTrue(rig.fake.objects(configMaps).none { it.name == "fresh" }, "every refused apply of a new object created nothing")
    }

    /**
     * A Secret's values, in every form a policy may quote, become a fixed marker in the server's text (review M1); a
     * value inside the marker's own words is not hidden twice, and any other kind's text is left as it is.
     */
    @Test
    fun aSecretsValuesAreScrubbedFromTheServersText() {
        val secret = Json.parseToJsonElement(
            """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db"},"data":{"password":"c3VwZXJzZWNyZXQ=","short":"eA=="},""" +
                """"stringData":{"token":"tok-123"}}""",
        ).jsonObject
        val values = SecretValues.of(secret, GroupKind.SECRET)
        val hidden = SecretValues.HIDDEN
        assertEquals(
            "data $hidden is $hidden; token $hidden is $hidden",
            values.scrub("data c3VwZXJzZWNyZXQ= is supersecret; token tok-123 is dG9rLTEyMw=="),
        )
        assertEquals(hidden, values.scrub("supersecret"))
        assertEquals(SecretValues.HIDDEN_TEXT, values.scrub("axb"), "a short value hides the whole text it stands in")
        assertEquals("$hidden is $hidden", values.scrub("eA== is supersecret"), "its encoded form is long enough to cut out")
        val configMap = Json.parseToJsonElement("""{"apiVersion":"v1","kind":"ConfigMap","data":{"mode":"on"}}""").jsonObject
        assertEquals("mode on", SecretValues.of(configMap, GroupKind.CONFIG_MAP).scrub("mode on"))
        assertEquals(hidden, SecretValues.of(secret, GroupKind.CONFIG_MAP).scrub("supersecret"), "a Secret's answer is one")

        val refused = KubeException.Api(
            KubeStatus(
                code = 422,
                status = "Failure",
                reason = "Invalid",
                message = "Secret \"db\" is invalid: data.password: supersecret",
                details = StatusDetails(
                    causes = listOf(
                        StatusCause("FieldValueInvalid", "not tok-123", "y"),
                        StatusCause("tok-123", "a reason of the policy's", "z"),
                    ),
                ),
            ),
        )
        val scrubbed = values.scrubbed(refused)
        assertEquals(422, scrubbed.code)
        assertEquals("Secret \"db\" is invalid: data.password: $hidden", scrubbed.status.message)
        assertEquals("not $hidden", scrubbed.causes.first().message)
        assertEquals("FieldValueInvalid", scrubbed.causes.first().reason, "the server's own reasons stay as they are")
        assertEquals(hidden, scrubbed.causes.last().reason, "any other reason is the server's text too")
        val fielded = values.scrubbed(
            KubeException.Api(
                KubeStatus(code = 422, details = StatusDetails(causes = listOf(StatusCause("FieldValueInvalid", "m", "tok-123")))),
            ),
        )
        assertEquals(hidden, fielded.causes.single().field, "a field is the server's text too")
        assertFalse("supersecret" in scrubbed.message.orEmpty(), "the exception's own message is the scrubbed status's")
        assertEquals(refused, SecretValues.NONE.scrubbed(refused), "nothing to hide changes nothing")

        val invalid = KubeFailure.Invalid(listOf(InvalidCause("data.password", "FieldValueInvalid", "supersecret")))
        assertFalse("supersecret" in invalid.toString() || "supersecret" in invalid.causes.single().toString())
    }

    /**
     * A text that would have to be cut is hidden whole, never cut and scrubbed (A4 security review M1): a cut can split a
     * value and leave its first part, which no search for the whole value finds. A value longer than the limit hides
     * every text, since a policy may quote only a part of it. So the scrub never searches more than the limit.
     */
    @Test
    fun aTextThatNeedsCuttingOrALongValueIsHiddenWhole() {
        fun secret(vararg data: Pair<String, String>) = SecretValues.of(
            Json.parseToJsonElement(
                """{"apiVersion":"v1","kind":"Secret","data":{""" +
                    data.joinToString(",") { (key, value) -> "\"$key\":${JsonPrimitive(Base64.encode(value.encodeToByteArray()))}" } +
                    "}}",
            ).jsonObject,
            GroupKind.SECRET,
        )
        // A value of 200 characters that starts just before the limit: cut first, its first part would stay.
        val token = (0 until 200).joinToString("") { ('a' + it % 26).toString() }
        val values = secret("token" to token)
        val crossing = "w".repeat(SecretValues.MAX_TEXT - 100) + token + " end"
        assertEquals(SecretValues.HIDDEN_TEXT, values.scrub(crossing))
        assertEquals(SecretValues.HIDDEN_TEXT, values.scrub("w".repeat(SecretValues.MAX_TEXT * 50)), "any text over the limit")
        // A kubeconfig in a Secret, longer than the limit, quoted in part by a policy.
        val kubeconfig = "apiVersion: v1\nclusters:\n" + "- cluster: {certificate-authority-data: QUJD}\n".repeat(120)
        assertTrue(kubeconfig.length > SecretValues.MAX_TEXT)
        val quoted = secret("config" to kubeconfig).scrub("policy denies: ${kubeconfig.take(300)}")
        assertEquals(SecretValues.HIDDEN_TEXT, quoted)
        // Within the limit and with values that fit, a value is replaced where it stands, and a text without one stays.
        assertEquals("policy says ${SecretValues.HIDDEN} here", values.scrub("policy says $token here"))
        assertEquals("replicas must be at least 0", values.scrub("replicas must be at least 0"))
    }

    /** The server's warnings reach the domain with the answer, the dry run's and the send's, and say when some were dropped. */
    @Test
    fun warningsAreCarriedIntoTheAnswer() = runTest {
        val rig = Rig(listOf(lab))
        rig.seedSettings()
        val (_, channel) = rig.channel(lab)
        rig.fake.warnings(Verb.UPDATE, listOf("duplicate name \"A\" in env", "policy pocket: mode should be on"))
        val previewed = assertIs<WriteResult.Accepted>(
            channel.sent(rig, update(settings(data = """{"mode":"off"}""")), dryRun = true),
        )
        val answer = checkNotNull(previewed.answer)
        assertEquals(listOf("duplicate name \"A\" in env", "policy pocket: mode should be on"), answer.warnings)
        assertFalse(answer.warningsTruncated)

        rig.fake.warnings(Verb.PATCH, listOf("kept", "a control \u0007 is no header"))
        val applied = assertIs<WriteResult.Accepted>(channel.sent(rig, apply(settings(data = """{"mode":"off"}"""))))
        assertEquals(listOf("kept"), checkNotNull(applied.answer).warnings)
        assertTrue(checkNotNull(applied.answer).warningsTruncated, "the dropped warning is said")
        val stored = rig.fake.objects(configMaps).single().resourceVersion
        assertEquals(stored, applied.answer?.resourceVersion, "the answer's version is the object's")
        // Warnings live in the answer; the toString of a result names their number, never their text.
        assertFalse("pocket" in previewed.toString())
    }

    /**
     * The answer is masked in the channel (S8): a Secret's values and the last-applied copy become masked values with
     * their length and the fingerprint the read gateway gives them (the same key, of a string's characters), and
     * `managedFields` is gone. No text of the answer holds a value.
     */
    @Test
    fun theAnswerIsMaskedWithTheReadGatewaysFingerprints() = runTest {
        val rig = Rig(listOf(lab))
        val password = "c3VwZXJzZWNyZXQ="
        val applied = """{"data":{"password":"$password"}}"""
        val stored =
            """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"team-a","uid":"uid-db","resourceVersion":"7",""" +
                """"annotations":{"kubectl.kubernetes.io/last-applied-configuration":${JsonPrimitive(applied)}}},""" +
                """"type":"Opaque","data":{"password":"$password","user":"YWRtaW4="}}"""
        rig.fake.put(secrets, KubeObject.parse(stored))
        val (_, channel) = rig.channel(lab)
        val labelled = stored.replace(""""annotations":""", """"labels":{"team":"billing"},"annotations":""")
        for (dryRun in listOf(true, false)) {
            val current = labelled.replace(""""resourceVersion":"7"""", """"resourceVersion":"${currentVersion(rig)}"""")
            val request = update(current, GroupKind.SECRET, "db")
            val answer = checkNotNull(assertIs<WriteResult.Accepted>(channel.sent(rig, request, dryRun)).answer)
            val value = assertIs<FieldNode.Masked>(answer.content.at("data", "password"))
            assertEquals(FieldNode.Masked("supersecret".length, rig.fingerprints.of(password)), value)
            assertEquals(rig.fingerprints.of("YWRtaW4="), assertIs<FieldNode.Masked>(answer.content.at("data", "user")).fingerprint)
            val copy = assertIs<FieldNode.Masked>(answer.content.at("metadata", "annotations", KubeObject.LAST_APPLIED_ANNOTATION))
            assertEquals(rig.fingerprints.of(applied), copy.fingerprint)
            assertEquals(FieldNode.Text("billing"), answer.content.at("metadata", "labels", "team"))
            assertEquals(null, answer.content.at("metadata", "managedFields"), "the server's managedFields are dropped")
            assertTrue(texts(answer.content).none { password in it || "supersecret" in it }, "no value in the answer")
            assertFalse(password in answer.toString())
        }
    }

    /**
     * The answer names its field managers, by name and operation only, although its content drops `managedFields` (M4-8
     * review H1): the domain tells by them that a dry-run apply of a "new" object met one someone else made.
     */
    @Test
    fun theAnswerNamesItsManagersWithoutTheirFields() = runTest {
        val rig = Rig(listOf(lab))
        rig.seedSettings(
            settings(
                "9",
                metadata = """"name":"settings","namespace":"team-a","uid":"uid-settings",""" +
                    """"managedFields":[{"manager":"kubectl-create","operation":"Update","apiVersion":"v1",""" +
                    """"fieldsType":"FieldsV1","fieldsV1":{"f:data":{"f:mode":{}}}}]""",
            ),
        )
        val (_, channel) = rig.channel(lab)
        for (dryRun in listOf(true, false)) {
            val current = rig.fake.objects(configMaps).single().resourceVersion
            val answer =
                checkNotNull(assertIs<WriteResult.Accepted>(channel.sent(rig, apply(settings(current, """{"size":"s"}""")), dryRun)).answer)
            assertEquals(null, answer.content.at("metadata", "managedFields"), "the content still has no managedFields")
            assertTrue(AnswerManager("kubectl-create", "Update") in answer.managers, "$dryRun: ${answer.managers}")
            assertTrue(answer.managers.any { it.manager == "pock8s" }, "$dryRun: ${answer.managers}")
            assertTrue(answer.managers.none { "mode" in it.manager || "f:" in it.manager })
        }
    }

    /** Only names and operations, each once, bounded: a hostile answer cannot fill the domain with text. */
    @Test
    fun theManagersOfAnAnswerAreBounded() {
        val long = "m".repeat(AnswerManager.MAX_NAME_LENGTH + 50)
        val entries = (0 until AnswerManager.MAX_MANAGERS + 10).joinToString(",") {
            """{"manager":"manager-$it","operation":"Apply","fieldsV1":{"f:data":{"f:secret":{}}}}"""
        }
        val raw = Json.parseToJsonElement(
            """{"metadata":{"managedFields":[{"manager":"$long","operation":"Update"},{"manager":"$long","operation":"Update"},""" +
                """{"manager":7},"text",$entries]}}""",
        ).jsonObject
        val managers = EditAnswers.managers(raw)
        assertEquals(AnswerManager.MAX_MANAGERS, managers.size)
        assertEquals(AnswerManager("m".repeat(AnswerManager.MAX_NAME_LENGTH), "Update"), managers[0])
        assertEquals(AnswerManager("", null), managers[1])
        assertEquals(AnswerManager("manager-0", "Apply"), managers[2])
        assertEquals(emptyList(), EditAnswers.managers(Json.parseToJsonElement("""{"metadata":{}}""").jsonObject))
    }

    /** Masking does not trust the answer to be of the confirmed kind: a Secret is masked as one whatever was asked. */
    @Test
    fun anAnswerThatIsASecretIsMaskedAsOne() {
        val secret = KubeObject.parse(
            """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"settings","namespace":"team-a"},""" +
                """"data":{"password":"c3VwZXJzZWNyZXQ="}}""",
        )
        val masked = EditAnswers.masked(GroupKind.CONFIG_MAP, secret, testFingerprints())
        assertIs<FieldNode.Masked>(masked.at("data", "password"))
        assertEquals(EditAnswers.fingerprintOf(JsonPrimitive("text")), "text")
        assertEquals(EditAnswers.fingerprintOf(Json.parseToJsonElement("""{"a":[1,true,null]}""")), """{"a":[1,true,null]}""")
    }

    // A manifest's apply (M4-8 step A3, design 7.3 and 7.6)

    private val namespaces = GroupVersionResource("", "v1", "namespaces")

    /**
     * A manifest's new object: its body carries no `resourceVersion`, and the namespace the gateway put in. The channel
     * reads the target right before; a 404 lets the apply go, a dry run and a send alike, with exactly the request's bytes
     * and query.
     */
    @Test
    fun aNewObjectsApplySendsExactlyTheRequestsBytes() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab)
        val request = applyFresh()
        for ((dryRun, query) in listOf(true to dryRunQuery + strictQuery, false to strictQuery)) {
            val result = channel.sent(rig, request, dryRun)
            assertIs<WriteResult.Accepted>(result, "$result")
            val asked = rig.client.asked.last()
            assertEquals(WriteKind.PATCH, asked.kind)
            assertEquals("PATCH", asked.method)
            assertEquals(Triple("configmaps", "team-a", "fresh"), Triple(asked.resource, asked.namespace, asked.name))
            assertEquals("application/apply-patch+yaml", asked.contentType)
            assertEquals(query, asked.query.sortedBy { it.first })
            assertContentEquals(checkNotNull(request.body).encodeToByteArray(), asked.body(), "the request's bytes, byte for byte")
        }
        assertEquals(2, rig.client.asked.size, "one attempt each")
        assertEquals(listOf(Verb.GET, Verb.PATCH, Verb.GET, Verb.PATCH), rig.fake.calls.map { it.verb }, "a read right before each")
        assertEquals("on", rig.fake.objects(configMaps).single().raw["data"]?.jsonObject?.get("mode")?.jsonPrimitive?.content)
    }

    /**
     * An apply without a `resourceVersion` would merge into an object someone made since the preview (design 4.3): the
     * channel reads the target first and, when it is there, sends nothing and says it changed, for a dry run and a send,
     * with `force` or without; an empty version is none, and a uid is no version. The controls: a versioned apply of it
     * reads nothing first and is sent, and so is the unversioned apply of an object that is not there.
     */
    @Test
    fun anUnversionedApplyOfAnObjectThatExistsSendsNothing() = runTest {
        val rig = Rig(listOf(lab))
        rig.seedSettings()
        val (_, channel) = rig.channel(lab)
        val changed = WriteResult.Failed(KubeFailure.Changed(ObjectRef(GroupKind.CONFIG_MAP, "team-a", "settings")))
        val bodies = listOf(
            "no version" to settings(null, """{"mode":"off"}""", """"name":"settings","namespace":"team-a""""),
            "an empty version" to settings("", """{"mode":"off"}""", """"name":"settings","namespace":"team-a""""),
            "a uid without a version" to settings(null, """{"mode":"off"}"""),
        )
        for ((what, body) in bodies) {
            for (dryRun in listOf(true, false)) {
                for (force in listOf(false, true)) {
                    assertEquals(changed, channel.sent(rig, apply(body, force), dryRun), "$what, dry run $dryRun, force $force")
                }
            }
        }
        assertTrue(rig.client.asked.isEmpty(), "no writer asked about an attempt")
        assertTrue(rig.writes.isEmpty())
        assertEquals("on", rig.storedMode())
        assertEquals(bodies.size * 4, rig.fake.calls.count { it.verb == Verb.GET })

        val current = rig.fake.objects(configMaps).single().resourceVersion
        assertIs<WriteResult.Accepted>(channel.sent(rig, apply(settings(current, """{"mode":"off"}"""))))
        assertEquals("off", rig.storedMode())
        assertEquals(bodies.size * 4, rig.fake.calls.count { it.verb == Verb.GET }, "a versioned apply reads nothing first")
        assertIs<WriteResult.Accepted>(channel.sent(rig, applyFresh()))
        assertEquals(listOf(Verb.PATCH, Verb.PATCH), rig.writes)
    }

    /**
     * An object made between the channel's read and the attempt that applies (a short time: kube-kmp 0.5.0 sends the
     * apply once, right after the read, never after a wait of its own) is not stopped by the channel: the answer names
     * the manager that made it, by which the domain says the apply went over an object that appeared since the preview
     * (design 4.3, guard 3). One made by another pock8s, or without `managedFields`, is not told apart.
     */
    @Test
    fun anObjectMadeBetweenTheReadAndTheSendIsNamedByItsManagers() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab)
        rig.client.beforeSend = {
            rig.fake.put(
                configMaps,
                KubeObject.parse(
                    fresh(
                        "1",
                        """{"size":"s"}""",
                    ).replace(
                        """"namespace":"team-a"""",
                        """"namespace":"team-a","managedFields":[{"manager":"kubectl-create","operation":"Update",""" +
                            """"apiVersion":"v1","fieldsType":"FieldsV1","fieldsV1":{"f:data":{"f:size":{}}}}]""",
                    ),
                ),
            )
        }
        val answer = checkNotNull(assertIs<WriteResult.Accepted>(channel.sent(rig, applyFresh())).answer)
        assertTrue(AnswerManager("kubectl-create", "Update") in answer.managers, "${answer.managers}")
    }

    /**
     * A lock or a trip to the background while the existence read is out: the ticket no longer holds when the channel
     * asks it after the read, and nothing is built. The control: the same apply without it is sent.
     */
    @Test
    fun aLockDuringTheExistenceReadSendsNothing() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab)
        rig.client.beforeGet = { rig.authority.window.closeAll() }
        assertEquals(WriteResult.Lapsed, channel.sent(rig, applyFresh()))
        assertEquals(WriteResult.Lapsed, channel.sent(rig, applyFresh(), dryRun = true))
        assertTrue(rig.client.asked.isEmpty())
        assertTrue(rig.writes.isEmpty())
        rig.client.beforeGet = {}
        assertIs<WriteResult.Accepted>(channel.sent(rig, applyFresh()))
    }

    /**
     * A full lock closes the session's client under the existence read, so the read fails, or no client is to be had for
     * it: that is the lock's lapse, as for the write itself, not a closed session or any other failure (design 7.3). The
     * control: the same failures while the ticket still holds (an eviction) are failures.
     */
    @Test
    fun aLockThatClosesTheClientUnderTheExistenceReadIsALapse() = runTest {
        val rig = Rig(listOf(lab))
        val (connection, channel) = rig.channel(lab, words = { (it as? KubeClientClosedException)?.let { KubeFailure.SessionClosed } })
        for (locked in listOf(true, false)) {
            val end = if (locked) WriteResult.Lapsed else WriteResult.Failed(KubeFailure.SessionClosed)
            for (dryRun in listOf(true, false)) {
                for (maybeSent in listOf(true, false)) {
                    rig.client.beforeGet = {
                        if (locked) rig.authority.window.closeAll()
                        throw KubeClientClosedException(maybeSent)
                    }
                    assertEquals(end, channel.sent(rig, applyFresh(), dryRun), "locked $locked, dry run $dryRun, maybe sent $maybeSent")
                }
                rig.client.beforeGet = {}
                connection.opened = 0
                connection.onClient = { number ->
                    if (number == EXISTENCE_READ) {
                        if (locked) rig.authority.window.closeAll()
                        throw KubeFailureException(KubeFailure.SessionClosed)
                    }
                }
                assertEquals(end, channel.sent(rig, applyFresh(), dryRun), "no client: locked $locked, dry run $dryRun")
                connection.onClient = {}
            }
        }
        assertTrue(rig.client.asked.isEmpty())
        assertTrue(rig.writes.isEmpty())
    }

    /** A ticket that lapsed before the existence read, while discovery or the client was waited for, does not even read. */
    @Test
    fun aTicketThatLapsedBeforeTheExistenceReadReadsNothing() = runTest {
        val rig = Rig(listOf(lab))
        val (connection, channel) = rig.channel(lab)
        connection.onClient = { number -> if (number < EXISTENCE_READ) rig.authority.window.closeAll() }
        for (dryRun in listOf(true, false)) {
            connection.opened = 0
            assertEquals(WriteResult.Lapsed, channel.sent(rig, applyFresh(), dryRun))
        }
        assertTrue(rig.fake.calls.isEmpty(), "neither read nor written: ${rig.fake.calls}")
        assertTrue(rig.client.asked.isEmpty())
        connection.onClient = {}
        assertIs<WriteResult.Accepted>(channel.sent(rig, applyFresh()))
        assertEquals(listOf(Verb.GET, Verb.PATCH), rig.fake.calls.map { it.verb })
    }

    /**
     * Only a 404 says the object is not there. A read without an answer, or one that could not start for want of a
     * client, says nothing of it: the apply fails with nothing sent, and is never an unknown outcome, which is a word
     * for a write that may have been applied.
     */
    @Test
    fun anExistenceReadWithoutAnAnswerSendsNothing() = runTest {
        val rig = Rig(listOf(lab))
        val (connection, channel) = rig.channel(lab, words = { (it as? KubeException.Transport)?.let { KubeFailure.Timeout } })
        for (dryRun in listOf(true, false)) {
            for (phase in listOf(TimeoutPhase.READ, TimeoutPhase.REQUEST, TimeoutPhase.CONNECT)) {
                rig.fake.failNext(Verb.GET, KubeException.Transport(TransportFailure.Timeout(phase)))
                assertEquals(WriteResult.Failed(KubeFailure.Timeout), channel.sent(rig, applyFresh(), dryRun), "$phase, dry run $dryRun")
            }
            connection.opened = 0
            connection.onClient = { number -> if (number == EXISTENCE_READ) throw KubeFailureException(KubeFailure.VaultLocked) }
            assertEquals(WriteResult.Failed(KubeFailure.VaultLocked), channel.sent(rig, applyFresh(), dryRun), "no client, dry run $dryRun")
            connection.onClient = {}
        }
        assertTrue(rig.client.asked.isEmpty(), "the writer was never asked")
        assertTrue(rig.writes.isEmpty())
    }

    /**
     * The existence read is not the write: a 403 or a server error on it fails in the words of a GET of the target (the
     * user needs `get` on the kind to check the object is still new), and nothing went out, so none is an unknown outcome.
     */
    @Test
    fun aForbiddenExistenceReadSendsNothing() = runTest {
        val rig = Rig(listOf(lab))
        val (connection, channel) = rig.channel(lab, words = ::serverWords)
        val forbidden = KubeException.Api(
            KubeStatus(code = 403, status = "Failure", reason = "Forbidden", message = "configmaps \"fresh\" is forbidden"),
        )
        val broken = KubeException.Api(KubeStatus(code = 500, status = "Failure", message = "etcdserver: leader changed"))
        for ((error, code) in listOf(forbidden to 403, broken to 500)) {
            for (dryRun in listOf(true, false)) {
                rig.fake.failNext(Verb.GET, error)
                val failed = assertIs<WriteResult.Failed>(channel.sent(rig, applyFresh(), dryRun), "$code, dry run $dryRun")
                assertEquals(code, assertIs<KubeFailure.Server>(failed.failure).code)
            }
        }
        assertEquals(
            RequestSubject("get", "", "configmaps", "team-a", "fresh", ref = ObjectRef(GroupKind.CONFIG_MAP, "team-a", "fresh")),
            connection.subjects.last(),
        )
        assertTrue(rig.client.asked.isEmpty())
        assertTrue(rig.writes.isEmpty())
    }

    /**
     * A cluster-scoped object's apply carries no namespace, in its body, its request or its path, and is read without one
     * first. A namespace in the body, or in the request, of a cluster-scoped kind is refused before any read.
     */
    @Test
    fun aClusterScopedApplyCarriesNoNamespace() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab)
        fun namespace(name: String, metadata: String = "") =
            """{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"$name"$metadata,"labels":{"team":"a"}}}"""
        fun request(name: String, body: String, namespace: String? = null) =
            EditRequests.request(ActionVerb.APPLY, GroupKind.NAMESPACE, namespace, name, body)
        val shop = request("shop", namespace("shop"))
        for (dryRun in listOf(true, false)) assertIs<WriteResult.Accepted>(channel.sent(rig, shop, dryRun))
        val asked = rig.client.asked.last()
        assertEquals(Triple("namespaces", null, "shop"), Triple(asked.resource, asked.namespace, asked.name))
        assertContentEquals(checkNotNull(shop.body).encodeToByteArray(), asked.body())
        assertEquals("shop", rig.fake.objects(namespaces).single().name)
        assertEquals(WriteResult.Failed(KubeFailure.Changed(ObjectRef(GroupKind.NAMESPACE, null, "shop"))), channel.sent(rig, shop))

        val calls = rig.fake.calls.size
        assertEquals(WriteResult.TicketRefused, channel.sent(rig, request("shop2", namespace("shop2", ""","namespace":"team-a""""))))
        assertIs<WriteResult.Failed>(channel.sent(rig, request("shop2", namespace("shop2"), namespace = "team-a")))
        assertEquals(calls, rig.fake.calls.size, "nothing read, nothing sent")
        assertEquals(2, rig.client.asked.size)
    }

    /**
     * A manifest's new Secret (step A6 seals its values; the channel needs nothing more): its `data` and `stringData`
     * values, quoted by a warning, a 422 cause and a status message in either encoding, never reach the domain.
     */
    @Test
    fun aSecretManifestsValuesAreScrubbedFromTheServersText() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab, words = ::serverWords)
        val password = "supersecret"
        val token = "tok-123456"
        val encoded = listOf(password, token).map { Base64.encode(it.encodeToByteArray()) }
        val values = listOf(password, token) + encoded
        val body = """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"team-a"},""" +
            """"data":{"password":"${encoded[0]}"},"stringData":{"token":"$token"}}"""
        val request = EditRequests.request(ActionVerb.APPLY, GroupKind.SECRET, "team-a", "db", body)
        val echo = "password ${encoded[0]} is $password, token $token is ${encoded[1]}"
        fun assertHidden(text: String?, what: String) {
            assertTrue(text != null && values.none { it in text } && SecretValues.HIDDEN in text, "$what: $text")
        }

        rig.fake.warnings(Verb.PATCH, listOf("policy says: $echo"))
        val answer = checkNotNull(assertIs<WriteResult.Accepted>(channel.sent(rig, request, dryRun = true)).answer)
        assertHidden(answer.warnings.single(), "a warning")
        rig.fake.warnings(Verb.PATCH, emptyList())

        rig.fake.failNext(
            Verb.PATCH,
            FakeWriteErrors.invalid("Secret", "db", listOf(StatusCause("FieldValueForbidden", "denied: $echo", "data.password"))),
        )
        val invalid = assertIs<KubeFailure.Invalid>(assertIs<WriteResult.Failed>(channel.sent(rig, request)).failure)
        assertHidden(invalid.causes.single().message, "a 422 cause")

        rig.fake.failNext(
            Verb.PATCH,
            KubeException.Api(KubeStatus(code = 400, status = "Failure", reason = "BadRequest", message = "denied: $echo")),
        )
        val server = assertIs<KubeFailure.Server>(assertIs<WriteResult.Failed>(channel.sent(rig, request)).failure)
        assertHidden(server.message, "a status message")
        assertTrue(rig.fake.objects(secrets).isEmpty())
    }

    /**
     * A Secret's create passes the server's text through the same scrub as a new object's apply (M4-5's open item, closed
     * in M4-8 A3): its object is all there is, so the values it carries, in either encoding, are the ones a policy can
     * quote, and the rest of the text stays. A generic patch's field paths are scrubbed the same way, of the values the
     * patch carries; its other text is hidden (below). Another kind's text stays.
     */
    @Test
    fun aSecretsCreateAndPatchesScrubTheServersText() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab, words = ::serverWords)
        val password = "supersecret"
        val token = "tok-123456"
        val data = Base64.encode(password.encodeToByteArray())
        val values = listOf(password, data, token, Base64.encode(token.encodeToByteArray()))
        val echo = "denied: ${values.joinToString(" and ")}"
        val hidden = SecretValues.HIDDEN
        fun refusal() = KubeException.Api(
            KubeStatus(
                code = 422,
                status = "Failure",
                reason = "Invalid",
                message = echo,
                details = StatusDetails(causes = listOf(StatusCause("FieldValueForbidden", echo, "data[$token][$password]"))),
            ),
        )
        fun text(result: WriteResult, what: String) =
            assertIs<KubeFailure.Server>(assertIs<WriteResult.Failed>(result, what).failure, what).message
        val secret = """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"team-a"},""" +
            """"data":{"password":"$data"},"stringData":{"token":"$token"}}"""
        val create = ActionRequest(ActionVerb.CREATE, GroupKind.SECRET, "team-a", listOf("db"), body = secret)
        rig.fake.failNext(Verb.CREATE, refusal())
        val scrubbed = "denied: $hidden and $hidden and $hidden and $hidden"
        val field = "data[$hidden][$hidden]"
        assertEquals("$scrubbed | $scrubbed | $field | FieldValueForbidden", text(channel.sent(rig, create), "create"))

        val objectPatch = """{"data":{"password":"$data"},"stringData":{"token":"$token"}}"""
        val patches = listOf(
            PatchType.MERGE to objectPatch,
            PatchType.STRATEGIC to objectPatch,
            PatchType.JSON to
                """[{"op":"replace","path":"/data/password","value":"$data"},{"op":"add","path":"/stringData","value":{"token":"$token"}}]""",
            PatchType.JSON to """[{"op":"replace","path":"","value":$secret}]""",
        )
        for ((type, body) in patches) {
            val request = ActionRequest(ActionVerb.PATCH, GroupKind.SECRET, "team-a", listOf("db"), patchType = type, body = body)
            rig.fake.failNext(Verb.PATCH, refusal())
            val message = SecretValues.HIDDEN_MESSAGE
            val shown = text(channel.sent(rig, request), "$type $body")
            // Not the API server's own beginning ("denied: "): no field either (the allow-list of M4-8 A6).
            assertEquals("$message | $message | FieldValueForbidden", shown, "$type $body")
        }

        // The control: a ConfigMap's create keeps the server's words.
        val configMap = """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"db","namespace":"team-a"},""" +
            """"data":{"password":"$password"}}"""
        rig.fake.failNext(Verb.CREATE, refusal())
        val kept = channel.sent(rig, ActionRequest(ActionVerb.CREATE, GroupKind.CONFIG_MAP, "team-a", listOf("db"), body = configMap))
        assertTrue(password in checkNotNull(text(kept, "a ConfigMap")))
    }

    /** The values of a patch's body: an object patch's maps, a JSON patch's values in or over them, and a whole object's. */
    @Test
    fun aPatchsValuesAreFoundWhereverItCarriesThem() {
        val data = Base64.encode("supersecret".encodeToByteArray())
        val echo = "supersecret and tok-123456"
        val both = "${SecretValues.HIDDEN} and ${SecretValues.HIDDEN}"
        fun scrubbed(body: String, json: Boolean) = SecretValues.ofPatch(body, json).scrub(echo)
        val maps = """{"data":{"password":"$data"},"stringData":{"token":"tok-123456"}}"""
        assertEquals(both, scrubbed(maps, json = false))
        assertEquals(both, scrubbed("""[{"op":"replace","path":"","value":$maps}]""", json = true), "the whole object")
        assertEquals(
            both,
            scrubbed(
                """[{"op":"test","path":"/data/password","value":"$data"},""" +
                    """{"op":"add","path":"/stringData","value":{"token":"tok-123456"}}]""",
                json = true,
            ),
        )
        val noMap = """[{"op":"replace","path":"","value":"tok-123456"},{"op":"remove","path":"/data/token"}]"""
        assertEquals(echo, scrubbed(noMap, json = true))
        val label = """[{"op":"add","path":"/metadata/labels/a","value":"tok-123456"}]"""
        assertEquals(echo, scrubbed(label, json = true), "a label is no value")
        assertEquals(echo, scrubbed("not JSON", json = false))
    }

    /**
     * A refused write to a Secret that exists tells none of the server's free text (M4-8 A3 review): a policy may quote a
     * value only the stored object holds (`object.data` on a label's patch, `oldObject` on an edit or a delete), which the
     * request does not carry and so no scrub can find. What stays says who refused and where: the code, the policy and
     * its binding or the webhook, the causes' known reasons and, in the API server's own answers, the field paths (the
     * next test). Every verb, a dry run and a send alike.
     */
    @Test
    fun aRefusedWriteToAnExistingSecretHidesTheServersText() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab, words = ::serverWords)
        val storedOnly = "hunter2-stored"
        val echo = "apikey is $storedOnly, or ${Base64.encode(storedOnly.encodeToByteArray())}"
        fun body(version: String?) = """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"team-a","uid":"uid-db"""" +
            version?.let { ""","resourceVersion":"$it"""" }.orEmpty() + """},"data":{"password":"bmV3LXBhc3N3b3Jk"}}"""
        fun patch(type: PatchType, body: String) =
            ActionRequest(ActionVerb.PATCH, GroupKind.SECRET, "team-a", listOf("db"), patchType = type, body = body)
        fun metadata(verb: ActionVerb, field: MetadataField) =
            StandardChange.Metadata(field, mapOf("tier" to "web"), emptySet())
                .let { StandardFixtures.request(verb, GroupKind.SECRET, "team-a", "db", it) }
        val labels = """{"metadata":{"labels":{"tier":"web"}}}"""
        val writes = listOf(
            Triple("label", Verb.PATCH, metadata(ActionVerb.LABEL, MetadataField.LABELS)),
            Triple("annotate", Verb.PATCH, metadata(ActionVerb.ANNOTATE, MetadataField.ANNOTATIONS)),
            Triple("merge patch", Verb.PATCH, patch(PatchType.MERGE, labels)),
            Triple("strategic patch", Verb.PATCH, patch(PatchType.STRATEGIC, labels)),
            Triple("JSON patch", Verb.PATCH, patch(PatchType.JSON, """[{"op":"add","path":"/metadata/labels/tier","value":"web"}]""")),
            Triple("delete", Verb.DELETE, ActionRequest(ActionVerb.DELETE, GroupKind.SECRET, "team-a", listOf("db"))),
            Triple("update", Verb.UPDATE, update(body("7"), GroupKind.SECRET, "db")),
            Triple("apply", Verb.PATCH, EditRequests.request(ActionVerb.APPLY, GroupKind.SECRET, "team-a", "db", body("7"))),
        )
        val hidden = SecretValues.HIDDEN_MESSAGE
        val policy = "ValidatingAdmissionPolicy 'no-keys.example.com' with binding 'all' denied request:"
        val unexplained = "admission webhook \"validate.kyverno.svc-fail\" denied the request"
        val webhook = "$unexplained:"
        val texts = listOf(
            "$policy $echo" to "$policy $hidden",
            "secrets \"db\" is forbidden: $policy $echo" to "$policy $hidden",
            "$webhook $echo" to "$webhook $hidden",
            // A webhook that gives no reason: the server's own sentence, with nothing to hide, and only when it is all.
            "$unexplained without explanation" to "$unexplained without explanation",
            "$unexplained without explanation, $echo" to hidden,
            "Secret \"db\" is invalid: data.apikey: Invalid value: \"$storedOnly\"" to hidden,
            // Not the server's prefix: a name no policy can have, and one that stands inside the free text.
            "ValidatingAdmissionPolicy '$storedOnly and more' with binding 'all' denied request: no" to hidden,
            "$echo $policy no" to hidden,
        )
        for ((what, verb, request) in writes) {
            for (dryRun in listOf(true, false)) {
                for ((sent, shown) in texts) {
                    val refusal = KubeException.Api(
                        KubeStatus(
                            code = 400,
                            status = "Failure",
                            reason = "BadRequest",
                            message = sent,
                            details = StatusDetails(
                                causes = listOf(
                                    StatusCause("FieldValueForbidden", sent, "data.apikey"),
                                    StatusCause("because $storedOnly", echo),
                                ),
                            ),
                        ),
                    )
                    rig.fake.failNext(verb, refusal)
                    val failed = assertIs<WriteResult.Failed>(channel.sent(rig, request, dryRun), what)
                    val own = listOf("Secret ", "apikey ").any(sent::startsWith)
                    // A webhook's or a policy's refusal is one refusal by admission (M4-8 A4b), with no field of its own;
                    // only the API server's own 422 keeps its field (an allow-list, M4-8 A6).
                    val expected = if (own) {
                        val field = if (sent.startsWith("Secret ")) " | data.apikey" else ""
                        KubeFailure.Server(400, "$shown | $shown$field | FieldValueForbidden | $hidden")
                    } else {
                        KubeFailure.AdmissionDenied(
                            400,
                            shown,
                            listOf(InvalidCause(null, "FieldValueForbidden", shown), InvalidCause(null, null, hidden)),
                            byWebhookOrPolicy = true,
                        )
                    }
                    assertEquals(expected, failed.failure, "$what, dry run $dryRun: $sent")
                }
            }
        }

        // An edit's 422 is told by field and reason, and a configuration that does not fit the schema as what it is.
        val apply = writes.last().third
        val invalid = FakeWriteErrors.invalid("Secret", "db", listOf(StatusCause("FieldValueInvalid", "$policy $echo", "data.apikey")))
        for ((_, verb, request) in writes.takeLast(2)) {
            rig.fake.failNext(verb, invalid)
            assertEquals(
                KubeFailure.Invalid(listOf(InvalidCause("data.apikey", "FieldValueInvalid", "$policy $hidden"))),
                assertIs<WriteResult.Failed>(channel.sent(rig, request)).failure,
            )
        }
        val typed = "failed to create typed patch object"
        val unfit = KubeStatus(code = 500, status = "Failure", message = "$typed (team-a/db; /v1, Kind=Secret): $echo")
        rig.fake.failNext(Verb.PATCH, KubeException.Api(unfit))
        assertEquals(
            KubeFailure.Invalid(listOf(InvalidCause(null, null, "$typed $hidden"))),
            assertIs<WriteResult.Failed>(channel.sent(rig, apply)).failure,
        )

        // The controls: another kind's refusal by admission keeps all of the server's words.
        for ((verb, request) in listOf(Verb.DELETE to delete, Verb.PATCH to label)) {
            rig.fake.failNext(verb, KubeException.Api(KubeStatus(code = 400, status = "Failure", message = "$policy $echo")))
            assertEquals(
                KubeFailure.AdmissionDenied(400, "$policy $echo", byWebhookOrPolicy = true),
                assertIs<WriteResult.Failed>(channel.sent(rig, request)).failure,
            )
        }
    }

    /**
     * A webhook sees the stored Secret and writes its causes' fields itself, so a field can quote a stored value as well as
     * a message can (A3 re-check, L1): a refusal by admission names no field, whatever the webhook is called. The API
     * server's own 422 keeps its fields, which are paths and keys. So do a create and a new object's apply, scrubbed.
     */
    @Test
    fun aRefusalByAdmissionOfAnExistingSecretNamesNoField() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab, words = ::serverWords)
        val stored = "hunter2"
        val sent = Base64.encode("new-password".encodeToByteArray())
        fun body(version: String?) = """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"team-a"""" +
            version?.let { ""","uid":"uid-db","resourceVersion":"$it"""" }.orEmpty() + """},"data":{"password":"$sent"}}"""
        fun apply(version: String?) = EditRequests.request(ActionVerb.APPLY, GroupKind.SECRET, "team-a", "db", body(version))
        fun invalid(message: String, field: String) = KubeException.Api(
            KubeStatus(
                code = 422,
                status = "Failure",
                reason = "Invalid",
                message = message,
                details = StatusDetails(causes = listOf(StatusCause("FieldValueInvalid", "no", field))),
            ),
        )
        val policy = "ValidatingAdmissionPolicy 'p.example.com' with binding 'b' denied request: no"
        val denials = listOf(
            "admission webhook \"w.example.com\" denied the request: no",
            "admission webhook \"w.example.com\" denied the request without explanation",
            "admission webhook \"Not A DNS name\" denied the request: no",
            policy,
            "secrets \"db\" is forbidden: $policy",
        )
        val edits = listOf(Verb.UPDATE to update(body("7"), GroupKind.SECRET, "db"), Verb.PATCH to apply("7"))
        for ((verb, request) in edits) {
            for (dryRun in listOf(true, false)) {
                for (denial in denials) {
                    rig.fake.failNext(verb, invalid(denial, "data.p=$stored"))
                    val failed = assertIs<WriteResult.Failed>(channel.sent(rig, request, dryRun))
                    // One refusal by admission (M4-8 A4b), with no more of the server's text than its fixed prefix.
                    val denied = assertIs<KubeFailure.AdmissionDenied>(failed.failure, denial)
                    assertEquals(422, denied.code)
                    val unexplained = denial.endsWith("without explanation")
                    assertTrue(
                        if (unexplained) denied.message == denial else denied.message.endsWith(SecretValues.HIDDEN_MESSAGE),
                        denied.message,
                    )
                    val cause = denied.causes.single()
                    assertEquals(InvalidCause(null, "FieldValueInvalid", SecretValues.HIDDEN_MESSAGE), cause, denial)
                    assertFalse(stored in "$failed ${failed.failure} $cause ${denied.message}", denial)
                }
                rig.fake.failNext(verb, invalid("Secret \"db\" is invalid: data[p]: no", "data[p]"))
                val own = assertIs<KubeFailure.Invalid>(assertIs<WriteResult.Failed>(channel.sent(rig, request, dryRun)).failure)
                assertEquals(listOf(InvalidCause("data[p]", "FieldValueInvalid", SecretValues.HIDDEN_MESSAGE)), own.causes)
            }
        }

        rig.fake.failNext(Verb.PATCH, invalid(denials.first(), "data.p=$sent"))
        val fresh = assertIs<KubeFailure.AdmissionDenied>(assertIs<WriteResult.Failed>(channel.sent(rig, apply(null))).failure)
        assertEquals(denials.first(), fresh.message)
        assertEquals(listOf(InvalidCause("data.p=${SecretValues.HIDDEN}", "FieldValueInvalid", "no")), fresh.causes)
        rig.fake.failNext(Verb.CREATE, invalid(denials.first(), "data.p=$sent"))
        val create = ActionRequest(ActionVerb.CREATE, GroupKind.SECRET, "team-a", listOf("db"), body = body(null))
        val created = assertIs<WriteResult.Failed>(channel.sent(rig, create)).failure
        assertEquals(
            KubeFailure.AdmissionDenied(
                422,
                denials.first(),
                listOf(InvalidCause("data.p=${SecretValues.HIDDEN}", "FieldValueInvalid", "no")),
                byWebhookOrPolicy = true,
            ),
            created,
        )
    }

    /**
     * Which answers keep their causes' fields on a Secret that exists is an allow-list that fails closed (A3 re-review N1,
     * decided for M4-8 A6): only a status message that begins as the API server's own 422 on a Secret (`Secret "db" is
     * invalid: `, the beginning A5 recorded) or its field-manager conflict (`Apply failed with `). A message with another
     * beginning names no field, whoever wrote it: white space before the words, other capitals, `Error from server:`, a
     * mutating policy, none at all. A create keeps its scrubbed fields, as before.
     */
    @Test
    fun onlyTheServersOwnAnswersOnAnExistingSecretKeepTheirFields() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab, words = ::serverWords)
        val stored = "hunter2"
        val body = """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"team-a","uid":"uid-db",""" +
            """"resourceVersion":"7"},"data":{"password":"bmV3LXBhc3N3b3Jk"}}"""
        fun refusal(message: String?) = KubeException.Api(
            KubeStatus(
                code = 422,
                status = "Failure",
                reason = "Invalid",
                message = message,
                details = StatusDetails(causes = listOf(StatusCause("FieldValueInvalid", "no", "data.p=$stored"))),
            ),
        )
        val kept = listOf("Secret \"db\" is invalid: data.p: no", "Secret \"d\\\"b\" is invalid: data.p: no")
        val dropped = listOf(
            " Secret \"db\" is invalid: data.p: no",
            "secret \"db\" is invalid: data.p: no",
            "SECRET \"db\" is invalid: data.p: no",
            "Error from server: Secret \"db\" is invalid: data.p: no",
            "MutatingAdmissionPolicy 'm.example.com' with binding 'b' denied request: no",
            "Secret \"db\" is invalid",
            "",
            null,
        )
        val edits = listOf(
            Verb.UPDATE to update(body, GroupKind.SECRET, "db"),
            Verb.PATCH to EditRequests.request(ActionVerb.APPLY, GroupKind.SECRET, "team-a", "db", body),
        )
        for ((verb, request) in edits) {
            for (message in kept + dropped) {
                rig.fake.failNext(verb, refusal(message))
                val fields = fieldsOf(assertIs<WriteResult.Failed>(channel.sent(rig, request)).failure, "$message")
                if (message in kept) {
                    assertEquals(listOf("data.p=$stored"), fields, "the API server's own: $message")
                } else {
                    assertEquals(listOf(null), fields, "no field: $message")
                }
            }
        }
        // A create carries every value there is: its fields stay, scrubbed of them.
        val create =
            ActionRequest(
                ActionVerb.CREATE,
                GroupKind.SECRET,
                "team-a",
                listOf("db"),
                body = body.replace(""","uid":"uid-db","resourceVersion":"7"""", ""),
            )
        rig.fake.failNext(Verb.CREATE, refusal("Error from server: no"))
        assertEquals(listOf("data.p=$stored"), fieldsOf(assertIs<WriteResult.Failed>(channel.sent(rig, create)).failure, "create"))
    }

    /** The fields of [failure]'s causes, or for the server's words ([serverWords]) the one that names `data.p`. */
    private fun fieldsOf(failure: KubeFailure, what: String): List<String?> = when (failure) {
        is KubeFailure.Invalid -> failure.causes.map { it.field }
        is KubeFailure.AdmissionDenied -> failure.causes.map { it.field }
        is KubeFailure.Server -> listOf(failure.message?.split(" | ")?.firstOrNull { it.startsWith("data.p=") })
        else -> fail("$what: $failure")
    }

    /**
     * A warning of an accepted write to a Secret that exists is hidden whole (A3 review, decided for M4-8 A6): a policy's
     * warning may quote `oldObject.data`, a value only the stored object holds, which no scrub of the request's values
     * finds. Each warning stays as a fixed text, so their number is still told. A create and a new object's apply keep the
     * scrubbed warning; another kind keeps its words.
     */
    @Test
    fun aWarningOfAnAcceptedWriteToAnExistingSecretIsHiddenWhole() = runTest {
        val rig = Rig(listOf(lab))
        val storedOnly = "hunter2-stored"
        val sent = Base64.encode("new-password".encodeToByteArray())
        rig.fake.put(
            secrets,
            KubeObject.parse(
                """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"team-a","uid":"uid-db",""" +
                    """"resourceVersion":"7"},""" +
                    """"data":{"password":"${Base64.encode(storedOnly.encodeToByteArray())}"}}""",
            ),
        )
        val (_, channel) = rig.channel(lab)
        fun body(name: String, version: String?) =
            """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"$name","namespace":"team-a"""" +
                version?.let { ""","uid":"uid-db","resourceVersion":"$it"""" }.orEmpty() + """},"data":{"password":"$sent"}}"""
        val warnings = listOf("old value was $storedOnly", "policy p.example.com: rotate soon")
        rig.fake.warnings(Verb.PATCH, warnings)
        rig.fake.warnings(Verb.UPDATE, warnings)
        for ((what, request) in listOf(
            "apply" to EditRequests.request(ActionVerb.APPLY, GroupKind.SECRET, "team-a", "db", body("db", currentVersion(rig))),
            "update" to update(body("db", currentVersion(rig)), GroupKind.SECRET, "db"),
        )) {
            val answer = checkNotNull(assertIs<WriteResult.Accepted>(channel.sent(rig, request, dryRun = true), what).answer)
            assertEquals(List(2) { SecretValues.HIDDEN_WARNING }, answer.warnings, what)
        }
        // The controls: a new Secret's apply keeps the scrubbed words, and another kind all of them.
        val fresh = checkNotNull(
            assertIs<WriteResult.Accepted>(
                channel.sent(
                    rig,
                    EditRequests.request(ActionVerb.APPLY, GroupKind.SECRET, "team-a", "fresh", body("fresh", null)),
                    dryRun = true,
                ),
            ).answer,
        )
        assertEquals(warnings, fresh.warnings)
        rig.seedSettings()
        val other =
            checkNotNull(
                assertIs<WriteResult.Accepted>(channel.sent(rig, update(settings(data = """{"mode":"off"}""")), dryRun = true)).answer,
            )
        assertEquals(warnings, other.warnings)
    }

    /**
     * A field-manager conflict on a Secret still names its fields and owners, which the conflict view needs: the API
     * server writes those causes itself, from `managedFields`, which hold no value. A webhook's 409 is none, whatever causes
     * it carries: it names no field and no owner, offers nothing to force, and is not told as an object that changed, but
     * as the webhook's refusal.
     */
    @Test
    fun onlyTheServersOwnConflictOnAnExistingSecretNamesItsOwners() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab, words = ::serverWords)
        val body = """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"team-a","uid":"uid-db",""" +
            """"resourceVersion":"7"},"data":{"password":"bmV3LXBhc3N3b3Jk"}}"""
        val apply = EditRequests.request(ActionVerb.APPLY, GroupKind.SECRET, "team-a", "db", body)
        val own = FakeWriteErrors.fieldManagerConflict(listOf(LibraryConflict(".data.password", "external-secrets", apiVersion = "v1")))
        rig.fake.failNext(Verb.PATCH, own)
        val owners = listOf(FieldManagerConflict(".data.password", "external-secrets", "Update", apiVersion = "v1"))
        assertEquals(
            KubeFailure.Conflict(ConflictReason.FieldManagers(owners)),
            assertIs<WriteResult.Failed>(channel.sent(rig, apply)).failure,
        )

        val denied = "admission webhook \"w.example.com\" denied the request:"
        val forged = KubeException.Api(
            own.status.changed(
                message = "$denied no",
                details = StatusDetails(
                    causes = listOf(StatusCause("FieldManagerConflict", "conflict with \"hunter2\"", ".data.p=hunter2")),
                ),
            ),
        )
        val hidden = SecretValues.HIDDEN_MESSAGE
        for ((verb, request) in listOf(Verb.PATCH to apply, Verb.UPDATE to update(body, GroupKind.SECRET, "db"))) {
            for (dryRun in listOf(true, false)) {
                rig.fake.failNext(verb, forged)
                val failure = assertIs<WriteResult.Failed>(channel.sent(rig, request, dryRun)).failure
                assertEquals(
                    KubeFailure.AdmissionDenied(
                        409,
                        "$denied $hidden",
                        listOf(InvalidCause(null, "FieldManagerConflict", hidden)),
                        byWebhookOrPolicy = true,
                    ),
                    failure,
                )
            }
        }
        // The server's own stale version stays one.
        rig.fake.failNext(Verb.UPDATE, FakeWriteErrors.modified("secrets", "db"))
        val stale = assertIs<WriteResult.Failed>(channel.sent(rig, update(body, GroupKind.SECRET, "db"))).failure
        assertEquals(KubeFailure.Conflict(ConflictReason.Stale), stale)
    }

    /**
     * Every refusal by a webhook or an admission policy is one refusal with the server's words, for every kind and every
     * write, whatever its code (M4-8 A4b; decided 12 December 2026): a 403 is no missing permission, a 409 no stale version
     * and no field-manager conflict (so nothing can offer `force` over it), a 422 names the webhook, also without causes.
     * The API server's own answers keep their meaning (the controls), and a 5xx with the same words stays unknown.
     */
    @Test
    fun anAdmissionRefusalIsOneRefusalForEveryKindAndWrite() = runTest {
        val rig = Rig(listOf(lab))
        rig.seedSettings()
        val (_, channel) = rig.channel(lab, words = ::serverWords)
        val current = checkNotNull(rig.fake.objects(configMaps).single().resourceVersion)
        val webhook = "admission webhook \"guard.example.com\" denied the request: mode must be on"
        val policy = "configmaps \"settings\" is forbidden: ValidatingAdmissionPolicy 'mode.example.com' with binding 'b' denied " +
            "request: no"
        val owners = listOf(StatusCause("FieldManagerConflict", "conflict with \"argocd\"", ".data.mode"))
        val field = listOf(StatusCause("FieldValueInvalid", "must be on", "data.mode"))
        fun refusal(code: Int, message: String, causes: List<StatusCause> = emptyList()) = KubeException.Api(
            KubeStatus(
                code = code,
                status = "Failure",
                reason = if (code == 409) "Conflict" else null,
                message = message,
                details = causes.takeIf { it.isNotEmpty() }?.let { StatusDetails(causes = it) },
            ),
        )
        val writes = listOf(
            Verb.UPDATE to update(settings(current, """{"mode":"off"}""")),
            Verb.PATCH to apply(settings(current, """{"mode":"off"}""")),
            Verb.PATCH to applyFresh(),
            Verb.CREATE to
                ActionRequest(ActionVerb.CREATE, GroupKind.CONFIG_MAP, "team-a", listOf("made"), body = fresh().replace("fresh", "made")),
            Verb.PATCH to ActionRequest(
                ActionVerb.PATCH,
                GroupKind.CONFIG_MAP,
                "team-a",
                listOf("settings"),
                patchType = PatchType.MERGE,
                body = """{"data":{"a":"b"}}""",
            ),
            Verb.DELETE to ActionRequest(ActionVerb.DELETE, GroupKind.CONFIG_MAP, "team-a", listOf("settings")),
        )
        for ((verb, request) in writes) {
            for (message in listOf(webhook, policy)) {
                for ((code, causes) in listOf(403 to emptyList(), 409 to owners, 422 to field, 422 to emptyList(), 400 to emptyList())) {
                    for (dryRun in listOf(true, false)) {
                        val what = "${request.verb} $code ${causes.size} causes, dry run $dryRun: $message"
                        rig.fake.failNext(verb, refusal(code, message, causes))
                        val failed = assertIs<WriteResult.Failed>(channel.sent(rig, request, dryRun), what)
                        val expected = KubeFailure.AdmissionDenied(
                            code,
                            message,
                            causes.map { InvalidCause(it.field, it.reason, it.message) },
                            byWebhookOrPolicy = true,
                        )
                        assertEquals(expected, failed.failure, what)
                    }
                }
            }
        }
        // A new Secret's apply: the same refusal, its values scrubbed from the server's words.
        val password = "hunter2-long"
        val secret = """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"team-a"},"stringData":{"p":"$password"}}"""
        rig.fake.failNext(Verb.PATCH, refusal(409, "admission webhook \"w.example.com\" denied the request: $password is weak", owners))
        val secretApply = EditRequests.request(ActionVerb.APPLY, GroupKind.SECRET, "team-a", "db", secret)
        val denied =
            assertIs<KubeFailure.AdmissionDenied>(assertIs<WriteResult.Failed>(channel.sent(rig, secretApply, dryRun = true)).failure)
        assertEquals("admission webhook \"w.example.com\" denied the request: ${SecretValues.HIDDEN} is weak", denied.message)
        assertFalse(password in "$denied ${denied.message} ${denied.causes}")

        // The controls: RBAC's own 403, the server's own conflict and 422 keep their meaning.
        val rbac = "configmaps \"settings\" is forbidden: User \"ada\" cannot patch resource \"configmaps\" in the namespace \"team-a\""
        rig.fake.failNext(Verb.PATCH, KubeException.Api(KubeStatus(code = 403, status = "Failure", reason = "Forbidden", message = rbac)))
        assertEquals(KubeFailure.Server(403, rbac), assertIs<WriteResult.Failed>(channel.sent(rig, writes[1].second)).failure)
        rig.fake.failNext(Verb.PATCH, FakeWriteErrors.fieldManagerConflict(listOf(LibraryConflict(".data.mode", "argocd-controller"))))
        assertIs<ConflictReason.FieldManagers>(
            assertIs<KubeFailure.Conflict>(assertIs<WriteResult.Failed>(channel.sent(rig, applyFresh())).failure).reason,
        )
        rig.fake.failNext(Verb.UPDATE, FakeWriteErrors.invalid("ConfigMap", "settings", field))
        assertIs<KubeFailure.Invalid>(assertIs<WriteResult.Failed>(channel.sent(rig, writes[0].second)).failure)
        // A 5xx may come after the change was stored, whatever words it carries.
        rig.fake.failNext(Verb.UPDATE, refusal(500, webhook))
        assertEquals(WriteResult.Unknown(UnknownReason.SERVER_ERROR), channel.sent(rig, writes[0].second))
        assertEquals("on", rig.storedMode(), "no refusal changed the object")
    }

    /**
     * A webhook's 401 of an EXISTING Secret (B1): kube-kmp reports it as a rejected credential with the answer as its cause,
     * and the channel tells it as the webhook's refusal with no more of its words than the fixed prefix, since a webhook
     * sees the stored Secret and may quote it, at the dry run and at the send of an update and an apply. Only the API
     * server's exact words for a webhook's refusal count (L1): a 401 whose message has a lead, is a policy's, names no DNS
     * name, or only starts like a webhook's is not admission's and stays the credential's.
     */
    @Test
    fun aWebhooks401OfAnExistingSecretIsItsRefusalWithItsWordsHidden() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab, words = ::serverWords)
        val stored = "hunter2-long"
        val sent = Base64.encode("new-password".encodeToByteArray())
        val body = """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"team-a","uid":"uid-db",""" +
            """"resourceVersion":"7"},"data":{"password":"$sent"}}"""
        val apply = EditRequests.request(ActionVerb.APPLY, GroupKind.SECRET, "team-a", "db", body)
        fun unauthenticated(message: String) = KubeException.Unauthenticated(
            UnauthenticatedReason.REJECTED,
            "Unauthorized",
            KubeException.Api(KubeStatus(code = 401, status = "Failure", reason = "Unauthorized", message = message)),
        )
        val prefix = "admission webhook \"probe.example.com\" denied the request:"
        val silent = "admission webhook \"probe.example.com\" denied the request without explanation"
        for ((verb, request) in listOf(Verb.UPDATE to update(body, GroupKind.SECRET, "db"), Verb.PATCH to apply)) {
            for (dryRun in listOf(true, false)) {
                rig.fake.failNext(verb, unauthenticated("$prefix the old value was $stored"))
                val failed = assertIs<WriteResult.Failed>(channel.sent(rig, request, dryRun))
                assertEquals(
                    KubeFailure.AdmissionDenied(401, "$prefix ${SecretValues.HIDDEN_MESSAGE}", byWebhookOrPolicy = true),
                    failed.failure,
                    "$verb $dryRun",
                )
                // The texts themselves: toString hides the server's words, so a check against it would prove nothing.
                val texts = textsOf(failed.failure) + listOfNotNull(failed.detail)
                assertTrue(texts.none { stored in it || "old value" in it }, "$verb $dryRun: the server's words got through")
                rig.fake.failNext(verb, unauthenticated(silent))
                assertEquals(
                    KubeFailure.AdmissionDenied(401, silent, byWebhookOrPolicy = true),
                    assertIs<WriteResult.Failed>(channel.sent(rig, request, dryRun)).failure,
                )
            }
        }
        val notAWebhooks = listOf(
            "secrets \"db\" is forbidden: $prefix no",
            "ValidatingAdmissionPolicy 'p.example.com' with binding 'b' denied request: no",
            "admission webhook \"Not A DNS name\" denied the request: no",
            "admission webhook \"probe.example.com\" denied the requests: no",
            "$silent, $stored",
            "Unauthorized",
        )
        for (message in notAWebhooks) {
            rig.fake.failNext(Verb.PATCH, unauthenticated(message))
            val failure = assertIs<WriteResult.Failed>(channel.sent(rig, apply, dryRun = true)).failure
            assertFalse(failure is KubeFailure.AdmissionDenied, "$message: $failure")
            assertTrue(textsOf(failure).none { stored in it }, "$message: the stored value got through")
        }
        assertEquals(emptyList(), rig.fake.objects(secrets).map { it.name }, "nothing was stored")
    }

    /**
     * Three answers of k3s 1.37 that the request's own words told wrongly (M4-8 A5, `LiveManifestTest`), each next to its
     * control. A webhook that denies with 401 reached the domain as rejected credentials, because kube-kmp reads every 401
     * as one: it is the webhook's refusal; a real 401 stays the credential's. RBAC's 403 of an apply of a new object names
     * `create` (the server checks it once the object turns out to be new): the missing permission is `create`, not the
     * request's `patch`; RBAC's `patch` stays `patch`. A 404 of an apply says the namespace does not exist: the failure
     * names the namespace, not the object.
     */
    @Test
    fun aWebhooks401ACreateRbacLacksAndAMissingNamespaceAreToldAsTheServerSaidThem() = runTest {
        val rig = Rig(listOf(lab))
        val (connection, channel) = rig.channel(lab, words = ::serverWords)
        fun status(code: Int, message: String, reason: String? = null, details: StatusDetails? = null) =
            KubeException.Api(KubeStatus(code = code, status = "Failure", reason = reason, message = message, details = details))

        val webhook = "admission webhook \"probe.pock8s-it.example\" denied the request: pock8s-it webhook says no with code401"
        val made = fresh().replace("fresh", "made")
        val create = ActionRequest(ActionVerb.CREATE, GroupKind.CONFIG_MAP, "team-a", listOf("made"), body = made)
        for (dryRun in listOf(true, false)) {
            for (request in listOf(applyFresh(), create)) {
                val verb = if (request.verb == ActionVerb.CREATE) Verb.CREATE else Verb.PATCH
                rig.fake.failNext(verb, KubeException.Unauthenticated(UnauthenticatedReason.REJECTED, webhook, status(401, webhook)))
                val failed = assertIs<WriteResult.Failed>(channel.sent(rig, request, dryRun))
                assertEquals(KubeFailure.AdmissionDenied(401, webhook, byWebhookOrPolicy = true), failed.failure)
            }
        }
        val credential =
            KubeException.Unauthenticated(UnauthenticatedReason.REJECTED, "Unauthorized", status(401, "Unauthorized", "Unauthorized"))
        rig.fake.failNext(Verb.PATCH, credential)
        val rejected = assertIs<WriteResult.Failed>(channel.sent(rig, applyFresh(), dryRun = true)).failure
        assertFalse(rejected is KubeFailure.AdmissionDenied, "$rejected")

        fun rbac(verb: String) = status(
            403,
            "configmaps \"fresh\" is forbidden: User \"system:serviceaccount:team-a:patcher\" cannot $verb resource \"configmaps\" " +
                "in API group \"\" in the namespace \"team-a\"",
            "Forbidden",
        )
        rig.fake.failNext(Verb.PATCH, rbac("create"))
        assertIs<WriteResult.Failed>(channel.sent(rig, applyFresh(), dryRun = true))
        assertEquals("create", connection.subjects.last()?.verb)
        assertEquals(null, connection.subjects.last()?.name, "RBAC names no object for a create")
        rig.fake.failNext(Verb.PATCH, rbac("patch"))
        assertIs<WriteResult.Failed>(channel.sent(rig, applyFresh(), dryRun = true))
        assertEquals("patch", connection.subjects.last()?.verb)
        assertEquals("fresh", connection.subjects.last()?.name)

        val missing = status(404, "namespaces \"team-a\" not found", "NotFound", StatusDetails(name = "team-a", kind = "namespaces"))
        rig.fake.failNext(Verb.PATCH, missing)
        assertIs<WriteResult.Failed>(channel.sent(rig, applyFresh(), dryRun = true))
        assertEquals(ObjectRef(GroupKind.NAMESPACE, null, "team-a"), connection.subjects.last()?.ref)
        val other = status(404, "namespaces \"elsewhere\" not found", "NotFound", StatusDetails(name = "elsewhere", kind = "namespaces"))
        rig.fake.failNext(Verb.PATCH, other)
        assertIs<WriteResult.Failed>(channel.sent(rig, applyFresh(), dryRun = true))
        val own = connection.subjects.last()?.ref
        assertEquals(ObjectRef(GroupKind.CONFIG_MAP, "team-a", "fresh"), own, "only the request's own namespace")
        assertEquals(emptyList(), rig.fake.objects(configMaps).map { it.name }, "nothing was stored")

        // RBAC's escalation check, as k3s 1.37 words it: `escalate` on the role, `bind` on the role a binding names.
        val escalation = "user \"system:serviceaccount:team-a:limited\" (groups=[\"system:serviceaccounts\" \"system:authenticated\"]) " +
            "is attempting to grant RBAC permissions not currently held:\n{APIGroups:[\"\"], Resources:[\"secrets\"], Verbs:[\"delete\"]}"
        val role = """{"apiVersion":"$RBAC/v1","kind":"Role","metadata":{"name":"more","namespace":"team-a"},""" +
            """"rules":[{"apiGroups":[""],"resources":["secrets"],"verbs":["delete"]}]}"""
        val binding = """{"apiVersion":"$RBAC/v1","kind":"RoleBinding","metadata":{"name":"rb","namespace":"team-a"},""" +
            """"roleRef":{"apiGroup":"$RBAC","kind":"ClusterRole","name":"admin"},""" +
            """"subjects":[{"kind":"ServiceAccount","name":"limited","namespace":"team-a"}]}"""
        val grants = listOf(
            Triple(EditRequests.request(ActionVerb.APPLY, GroupKind(RBAC, "Role"), "team-a", "more", role), "roles", "more"),
            Triple(EditRequests.request(ActionVerb.APPLY, GroupKind(RBAC, "RoleBinding"), "team-a", "rb", binding), "rolebindings", "rb"),
        )
        for ((request, resource, name) in grants) {
            rig.fake.failNext(Verb.PATCH, status(403, "$resource.$RBAC \"$name\" is forbidden: $escalation", "Forbidden"))
            assertIs<WriteResult.Failed>(channel.sent(rig, request, dryRun = true))
        }
        val (escalate, bind) = connection.subjects.takeLast(2)
        assertEquals(listOf("escalate", RBAC, "roles", "more"), listOf(escalate?.verb, escalate?.group, escalate?.resource, escalate?.name))
        assertEquals(listOf("bind", RBAC, "clusterroles", "admin"), listOf(bind?.verb, bind?.group, bind?.resource, bind?.name))
        assertEquals("team-a", bind?.namespace)
    }

    private fun currentVersion(rig: Rig): String = checkNotNull(rig.fake.objects(secrets).single().resourceVersion)

    private fun List<Pair<String, String>>.replacing(key: String, value: String) = map { (k, v) -> if (k == key) k to value else k to v }

    private fun texts(node: FieldNode): List<String> = when (node) {
        is FieldNode.Fields -> node.entries.flatMap { listOf(it.name) + texts(it.value) }
        is FieldNode.Items -> node.values.flatMap(::texts)
        is FieldNode.Text -> listOf(node.value)
        is FieldNode.Numeric -> listOf(node.literal)
        else -> emptyList()
    }

    private fun pod(name: String) = KubeObject(
        Json.parseToJsonElement(
            """{"apiVersion":"v1","kind":"Pod","metadata":{"name":"$name","namespace":"team-a","uid":"uid-$name"},
            "status":{"phase":"Running"}}""",
        ).jsonObject,
    )

    internal companion object {
        /** The client the existence read asks the connection for: the second of a send, after the one that prepares it. */
        private const val EXISTENCE_READ = 2

        private val EDIT_VERBS = setOf("get", "list", "create", "update", "patch", "delete")

        private const val RBAC = "rbac.authorization.k8s.io"
        private const val CNPG = "postgresql.cnpg.io"
        private const val CERT_MANAGER = "cert-manager.io"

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
                ResourceType(GroupVersionKind(GroupKind.CONFIG_MAP, "v1"), "configmaps", namespaced = true, verbs = EDIT_VERBS),
                ResourceType(GroupVersionKind(GroupKind.SECRET, "v1"), "secrets", namespaced = true, verbs = EDIT_VERBS),
                ResourceType(GroupVersionKind(GroupKind.NAMESPACE, "v1"), "namespaces", namespaced = false, verbs = EDIT_VERBS),
                ResourceType(GroupVersionKind(GroupKind(RBAC, "Role"), "v1"), "roles", namespaced = true, verbs = EDIT_VERBS),
                ResourceType(GroupVersionKind(GroupKind(RBAC, "RoleBinding"), "v1"), "rolebindings", namespaced = true, verbs = EDIT_VERBS),
                ResourceType(
                    GroupVersionKind(GroupKind(CNPG, "Backup"), "v1"),
                    "backups",
                    namespaced = true,
                    verbs = EDIT_VERBS,
                    subresources = setOf("status"),
                ),
                ResourceType(
                    GroupVersionKind(GroupKind(CERT_MANAGER, "Certificate"), "v1"),
                    "certificates",
                    namespaced = true,
                    verbs = EDIT_VERBS,
                    subresources = setOf("status"),
                ),
            ),
        )
    }

    /**
     * A refused apply of a Secret that exists is judged on the server's own answer, before its text is hidden (M4-8 A4b
     * re-review, the reviewer's probe C5): RBAC's 403 and a blank one are left to the gateway's mapping (here the rig's
     * [serverWords]), never a refusal by admission; a quota's 403 is the cluster's refusal with its text hidden.
     */
    @Test
    fun aRefusalOfAnExistingSecretIsJudgedBeforeItsTextIsHidden() = runTest {
        val rig = Rig(listOf(lab))
        val (_, channel) = rig.channel(lab, words = ::serverWords)
        val body =
            """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"team-a","uid":"uid-db","resourceVersion":"7"},""" +
                """"data":{"password":"bmV3LXBhc3N3b3Jk"}}"""
        val apply = EditRequests.request(ActionVerb.APPLY, GroupKind.SECRET, "team-a", "db", body)
        fun forbidden(
            message: String,
        ) = KubeException.Api(KubeStatus(code = 403, status = "Failure", reason = "Forbidden", message = message))
        val rbac = "secrets \"db\" is forbidden: User \"ada\" cannot patch resource \"secrets\" in API group \"\" in the namespace " +
            "\"team-a\""
        for (dryRun in listOf(true, false)) {
            for (message in listOf(rbac, "")) {
                rig.fake.failNext(Verb.PATCH, forbidden(message))
                val failed = assertIs<WriteResult.Failed>(channel.sent(rig, apply, dryRun))
                assertIs<KubeFailure.Server>(failed.failure, "[$message] ${failed.failure}")
            }
            rig.fake.failNext(Verb.PATCH, forbidden("secrets \"db\" is forbidden: exceeded quota: q, old value hunter2"))
            assertEquals(
                KubeFailure.AdmissionDenied(403, SecretValues.HIDDEN_MESSAGE, byWebhookOrPolicy = false),
                assertIs<WriteResult.Failed>(channel.sent(rig, apply, dryRun)).failure,
            )
        }
    }
}

/**
 * Every text of [failure] that may hold the server's words: the message and each cause's field, reason and message of a
 * refusal, whose toString hides them on purpose. A leak check reads these, never toString.
 */
internal fun textsOf(failure: KubeFailure): List<String> = when (failure) {
    is KubeFailure.AdmissionDenied -> listOf(failure.message) + failure.causes.flatMap { listOfNotNull(it.field, it.reason, it.message) }
    is KubeFailure.Invalid -> failure.causes.flatMap { listOfNotNull(it.field, it.reason, it.message) }
    is KubeFailure.Server -> listOfNotNull(failure.message)
    is KubeFailure.Unexpected -> listOf(failure.message)
    else -> listOf("$failure")
}

/** This status with another message or details; the library's classes have no `copy`. */
private fun KubeStatus.changed(message: String? = this.message, details: StatusDetails? = this.details): KubeStatus =
    KubeStatus(code, status, reason, message, details, continueToken)
