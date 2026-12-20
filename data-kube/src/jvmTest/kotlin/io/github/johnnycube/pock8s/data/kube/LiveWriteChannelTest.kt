package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.KubeEngines
import io.github.johnnycube.kubekmp.client.ListOptions
import io.github.johnnycube.kubekmp.client.listAll
import io.github.johnnycube.kubekmp.client.platformDefault
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.core.Secret
import io.github.johnnycube.kubekmp.transport.CredentialSource
import io.github.johnnycube.kubekmp.transport.Credentials
import io.github.johnnycube.kubekmp.transport.EngineFactory
import io.github.johnnycube.kubekmp.transport.EnginePool
import io.github.johnnycube.kubekmp.transport.JvmClientIdentity
import io.github.johnnycube.kubekmp.transport.NoCredentialSource
import io.github.johnnycube.kubekmp.transport.OkHttpEngineFactory
import io.github.johnnycube.kubekmp.transport.StaticTokenCredentialSource
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.GuardDecision
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecEnd
import io.github.johnnycube.pock8s.domain.model.ExecOpening
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PortForwardEnd
import io.github.johnnycube.pock8s.domain.model.PortForwardHandle
import io.github.johnnycube.pock8s.domain.model.PortForwardLimits
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.port.WritePort
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeConnectionPool
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeTokenRefreshes
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.StandardFixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import io.github.johnnycube.pock8s.domain.usecase.write.ActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.write.PrepareAction
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okhttp3.tls.decodeCertificatePem
import org.junit.Assume.assumeTrue
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.X509KeyManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/**
 * The write channel (M4-5, step A4) against the throwaway k3d cluster `pock8s-test` named by `POCK8S_IT_KUBECONFIG`, as
 * the other live tests reach it: skipped when the variable is unset, never the default kubeconfig, only the context of
 * that cluster, kubectl on the path for the setup ([KubectlAdmin]). Each test works in a namespace of its own,
 * `POCK8S_IT_NAMESPACE_PREFIX` (default `pock8s-it-`) plus `wc-` and its subject, deleted at the end.
 *
 * What the channel's unit tests show with kube-kmp's fake, here with kube-kmp's real client, its OkHttp engine and the
 * real API server: the bodies the library serialises are the ones the channel rendered (a create, each patch type, the
 * deletes and their dry runs); a lock while a write waits in the engine's queue sends nothing; a write answered with 429
 * or with the API server's own 401 is sent once and fails (kube-kmp 0.5.0), and after the 401 the next write carries the
 * renewed credentials; an exec carries its command in order to the named container with a terminal; a forward's
 * connections end with the lock, its deadline and the maximum duration and outlive the window; an edited server,
 * TLS server name or CA is `SERVER_CHANGED`; and a lab registration of the production server gets production's friction.
 *
 * Two of these cannot be made to happen by the API server on demand, so a local proxy in front of the cluster stands in
 * for that part: it holds the reads that fill the engine's dispatcher, and it answers one write with 429 and a
 * `Retry-After`; everything else it forwards to the cluster, which applies what it gets. The forward's deadlines run on a
 * test clock ([TestTimeSource]); the cluster and the forward are real.
 */
class LiveWriteChannelTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()
    private val prefix = "$SUITE-"

    /** The admin's writes for setup and cleanup: only the write channel compiles against kube-kmp's writes (M4-5). */
    private val adminWrites = KubectlAdmin(path, CONTEXT)
    private val vault = FakeCredentialVault()

    @Volatile
    private var keyManager: X509KeyManager? = null

    /** What each test opened, closed in reverse at the end, the namespace first. */
    private val closing = Collections.synchronizedList(mutableListOf<suspend () -> Unit>())

    @AfterTest
    fun tearDown() {
        runBlocking {
            for (step in closing.toList().asReversed()) {
                try {
                    step()
                } catch (_: Exception) {
                    // Best effort: the next step still runs.
                }
            }
        }
    }

    /** The cluster as a test reaches it: its pinned endpoint, its CA and an admin client that reads back. */
    private class Cluster(val endpoint: Endpoint, val caPem: String, val admin: KubeClient)

    private fun live(block: suspend CoroutineScope.() -> Unit) = runBlocking<Unit> { withTimeout(5.minutes) { block() } }

    private fun gatewayFor(authority: TestWriteAuthority): KubeGateway = KubeGateway.create(
        GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser()),
        clientKeys = { _ -> keyManager?.let { Outcome.Success(ClientKeyManager("pock8s-it", it)) } ?: Outcome.Failure(MISSING) },
        channels = KubeWriteChannels.forTests(authority.guard),
        masking = KubeFixtures.editMasking(),
        reveals = authority.secretReveals,
    ).also { gateway -> closing += { gateway.close() } }

    /** Reads the kubeconfig, pins the cluster's CA as the app does on import, and makes [namespace]. */
    private suspend fun cluster(namespace: String): Cluster {
        assumeTrue("POCK8S_IT_KUBECONFIG is not set", path.isNotBlank())
        val file = File(path)
        assumeTrue("POCK8S_IT_KUBECONFIG names no file", file.isFile)
        check(file.canonicalPath != File(System.getProperty("user.home"), ".kube/config").canonicalPath) { "never the default kubeconfig" }
        val probe = gatewayFor(TestWriteAuthority(sha256 = SHA256))
        val preview = (probe.kubeconfigReader.read(KubeconfigSource(SecretValue(file.readText()))) as Outcome.Success).value
        val context = preview.contexts.single { it.contextName == CONTEXT }
        val identity = keyManagerOf(assertIs<ImportedCredential.ClientCertificate>(context.credential))
        keyManager = identity
        val caPem = requireNotNull(context.tls.caPem)
        // k3d publishes the API on 0.0.0.0; the computer running the test reaches it on 127.0.0.1, which is in its SANs.
        val local = address("https://127.0.0.1:${requireNotNull(context.serverAddress).origin.port}")
        val bare = Endpoint(local, TlsMode.Verified(TrustRoots.CustomCa(caPem)))
        val probed = when (val result = probe.connectionProbe.probe(bare)) {
            is Outcome.Success -> result.value
            is Outcome.Failure -> fail("probe failed: ${result.failure}")
        }
        val endpoint = bare.withPin(probed.caFingerprint)
        val engines = KubeEngines.platformDefault()
        val admin = Connections(engines).client(
            endpoint,
            NoCredentialSource,
            identity = object : JvmClientIdentity {
                override val id: String = "pock8s-it-admin"

                override fun keyManager(): X509KeyManager = identity
            },
            pin = endpoint.pin?.let { setOf(Connections.fingerprint(it)) },
        )
        closing += {
            admin.close()
            engines.close()
        }
        if (swept.compareAndSet(false, true)) adminWrites.sweep(SUITE)
        adminWrites.create(
            NAMESPACES.clusterWide(),
            parse("""{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"$namespace","labels":{${KubectlAdmin.itLabel(SUITE)}}}}"""),
        )
        closing += { adminWrites.delete(NAMESPACES.obj(namespace)) }
        return Cluster(endpoint, caPem, admin)
    }

    private fun lab(endpoint: Endpoint, id: String, auth: AuthRef = certificate(id)): ClusterConfig = Fixtures.cluster(
        id = id,
        name = "lab-$id",
        code = "LAB",
        environment = Environment.LAB,
        writePolicy = WritePolicy.OPEN,
        endpoint = endpoint,
        auth = auth,
    )

    private fun production(endpoint: Endpoint, id: String, auth: AuthRef = certificate(id)): ClusterConfig = Fixtures.cluster(
        id = id,
        name = "prod-$id",
        code = "PRD",
        environment = Environment.PRODUCTION,
        writePolicy = WritePolicy.WRITE_WINDOW,
        endpoint = endpoint,
        auth = auth,
    )

    private fun certificate(id: String) = AuthRef.ClientCertificate(VaultRef.forCluster(ClusterId(id), VaultRef.Purpose.CLIENT_CERTIFICATE))

    private suspend fun session(gateway: KubeGateway, config: ClusterConfig): ManagedClusterSession =
        gateway.sessionFactory.create(config).also { session -> closing += { session.close() } }

    /** The gate and the dry run of [authority], over sessions a test wires, with the confirmation the guard asks for. */
    private class Gate(val authority: TestWriteAuthority) {
        val sessions = FakeClusterSessions()
        val log = FakeActionLogStore()
        val gate = authority.writeGate(authority.clusters, sessions, log, Clock.System, SequentialIds())
        private val preview = authority.previewWrite(authority.clusters, sessions, log, Clock.System, SequentialIds())
        private val prepare = PrepareAction(sessions, Clock.System, SequentialIds())

        fun wire(cluster: ClusterId, session: ManagedClusterSession) {
            sessions.session(cluster).writes.delegate = session.writes
        }

        /** The confirmation the guard asks for [request] on [cluster], as the app's sheet gives it. */
        suspend fun confirmation(cluster: ClusterId, request: ActionRequest): Confirmation =
            when (val decision = authority.guard.decide(request, cluster)) {
                is GuardDecision.Proceed -> when (val friction = decision.friction) {
                    Friction.None, Friction.UndoSnackbar -> Confirmation.Implicit()
                    is Friction.ConfirmSheet -> Confirmation.Sheet(held = friction.holdToConfirm)
                    is Friction.DiffConfirm -> Confirmation.DiffAccepted(held = friction.holdToConfirm)
                    is Friction.TypedConfirmation -> Confirmation.Typed(friction.text)
                }
                else -> Confirmation.Sheet(held = true)
            }

        suspend fun send(cluster: ClusterId, request: ActionRequest): WriteProgress =
            gate(cluster, request, confirmation(cluster, request)).last()

        suspend fun result(cluster: ClusterId, request: ActionRequest): WriteResult =
            assertIs<WriteProgress.Finished>(send(cluster, request), "$request").result

        /**
         * A create, with a ticket of [authority] straight to the session's write port. No screen sends a create, and the
         * guard confirms one only on the receipt of an accepted dry run, which only the domain's use cases ask for (M4-8
         * design, finding 2); the channel's part is the same either way.
         */
        suspend fun created(cluster: ClusterId, request: ActionRequest): WriteResult =
            sessions.session(cluster).writes.send(authority.ticket(cluster, request))

        suspend fun dryRun(cluster: ClusterId, request: ActionRequest): WriteResult =
            assertIs<WriteProgress.Finished>(preview(cluster, request), "dry run of $request").result

        /** A delete as the domain builds it from what it read: the uid, no owner, no finalizers. */
        suspend fun readDelete(cluster: ClusterId, ref: ObjectRef, uid: String, propagation: Propagation): ActionRequest {
            sessions.session(cluster).resources.obj(ref).value = ObjectState.Ready(ObjectDetail(ref, uid, null))
            val prepared = prepare(cluster, ref, StandardAction.DELETE, ActionInput.DeleteWith(propagation))
            return assertIs<ActionPreparation.Ready>(prepared).request
        }
    }

    /**
     * Item 1 of A4: every body kube-kmp serialises is the one the channel rendered, byte for byte, or the check would
     * refuse it as a mismatch (`TicketRefused`). The standard actions run in `LiveStandardActionsTest`; here the rest of
     * the shapes: a create from a pretty-printed body with its members out of order and every kind of JSON escape, a
     * create with numbers, a JSON, a merge and a strategic merge patch, a delete that orphans and one in the background,
     * each dry run first where the app offers one, and each read back from the server.
     */
    @Test
    fun aCreateEachPatchTypeAndEachDeleteGoOutAsTheChannelRenderedThem() = live {
        val namespace = prefix + "bodies"
        val cluster = cluster(namespace)
        val authority = TestWriteAuthority(sha256 = SHA256)
        val lab = lab(cluster.endpoint, "itbodies")
        authority.clusters.save(lab)
        val gate = Gate(authority).apply { wire(lab.id, session(gatewayFor(authority), lab)) }

        val createMade = ActionRequest(ActionVerb.CREATE, GroupKind.CONFIG_MAP, namespace, listOf("made"), body = made(namespace))
        assertEquals(WriteResult.Accepted(), gate.dryRun(lab.id, createMade))
        assertEquals(404, statusOf { cluster.admin.get(CONFIG_MAPS.obj("made", namespace)) }, "a dry run creates nothing")
        assertEquals(WriteResult.Accepted(), gate.created(lab.id, createMade))
        assertEquals(MADE_DATA, cluster.admin.get(CONFIG_MAPS.obj("made", namespace)).stringMap("data"))

        val createNumbers = ActionRequest(ActionVerb.CREATE, GroupKind.DEPLOYMENT, namespace, listOf("numbers"), body = numbers(namespace))
        assertEquals(WriteResult.Accepted(), gate.created(lab.id, createNumbers))
        val numbers = cluster.admin.get(DEPLOYMENTS.obj("numbers", namespace))
        assertEquals(3L, numbers.long("spec", "revisionHistoryLimit"))
        assertEquals(600L, numbers.long("spec", "progressDeadlineSeconds"))

        val json = patch(GroupKind.CONFIG_MAP, namespace, "made", PatchType.JSON, JSON_PATCH)
        assertEquals(WriteResult.Accepted(), gate.dryRun(lab.id, json))
        assertEquals(MADE_DATA, cluster.admin.get(CONFIG_MAPS.obj("made", namespace)).stringMap("data"), "a dry run changes nothing")
        assertEquals(WriteResult.Accepted(), gate.result(lab.id, json))
        assertEquals("ünïcødé \"ok\"", cluster.admin.get(CONFIG_MAPS.obj("made", namespace)).stringMap("data")["unicode"])

        val merge = patch(GroupKind.CONFIG_MAP, namespace, "made", PatchType.MERGE, """{"data":{"empty":null,"added":"ä \"b\" \\ c"}}""")
        assertEquals(WriteResult.Accepted(), gate.result(lab.id, merge))
        val merged = cluster.admin.get(CONFIG_MAPS.obj("made", namespace)).stringMap("data")
        assertEquals("ä \"b\" \\ c", merged["added"])
        assertFalse("empty" in merged, "$merged")

        val strategic = patch(
            GroupKind.DEPLOYMENT,
            namespace,
            "numbers",
            PatchType.STRATEGIC,
            """{"spec":{"template":{"spec":{"containers":[{"name":"main","image":"busybox:1.37"}]}}}}""",
        )
        assertEquals(WriteResult.Accepted(), gate.result(lab.id, strategic))
        assertTrue("busybox:1.37" in cluster.admin.get(DEPLOYMENTS.obj("numbers", namespace)).raw.toString())

        // The orphaning delete: the Deployment goes, its ReplicaSets stay without an owner.
        val uid = requireNotNull(cluster.admin.get(DEPLOYMENTS.obj("numbers", namespace)).uid)
        eventually("a ReplicaSet of numbers") {
            cluster.admin.listAll(REPLICA_SETS.inNamespace(namespace), ListOptions()).items.firstOrNull { it.controller?.uid == uid }
        }
        val orphan = gate.readDelete(lab.id, ObjectRef(GroupKind.DEPLOYMENT, namespace, "numbers"), uid, Propagation.ORPHAN)
        assertIs<WriteResult.Accepted>(gate.dryRun(lab.id, orphan))
        cluster.admin.get(DEPLOYMENTS.obj("numbers", namespace))
        assertIs<WriteResult.Accepted>(gate.result(lab.id, orphan))
        eventually("numbers gone and its ReplicaSets orphaned") {
            val gone = statusOf { cluster.admin.get(DEPLOYMENTS.obj("numbers", namespace)) } == 404
            val replicaSets = cluster.admin.listAll(REPLICA_SETS.inNamespace(namespace), ListOptions()).items
            Unit.takeIf { gone && replicaSets.isNotEmpty() && replicaSets.all { it.controller == null } }
        }

        val madeUid = requireNotNull(cluster.admin.get(CONFIG_MAPS.obj("made", namespace)).uid)
        val background = gate.readDelete(lab.id, ObjectRef(GroupKind.CONFIG_MAP, namespace, "made"), madeUid, Propagation.BACKGROUND)
        assertIs<WriteResult.Accepted>(gate.result(lab.id, background))
        assertEquals(404, statusOf { cluster.admin.get(CONFIG_MAPS.obj("made", namespace)) })
        assertTrue(gate.log.entries.none { it.outcome.name == "FAILED" }, "${gate.log.entries}")
    }

    /**
     * A lab registration whose server is a local HTTPS proxy in front of the cluster ([ForwardingProxy]), with a service
     * account's token the proxy passes on, and the write channel's port over the app's client on kube-kmp's OkHttp engine.
     * The API server holds no read and answers no 429 on demand; the proxy does, and forwards everything else, so the
     * cluster applies what gets through. The client, its engine, the channel and its check are the app's.
     */
    private inner class Proxied(val namespace: String, val cluster: Cluster, token: String) {
        val proxy = ForwardingProxy("https://127.0.0.1:${cluster.endpoint.origin.port}", cluster.caPem)
        private val root = HeldCertificate.Builder().certificateAuthority(0).commonName("pock8s-a4-proxy-ca").ecdsa256().build()
        private val server = MockWebServer().apply {
            val leaf = HeldCertificate.Builder().commonName("127.0.0.1").addSubjectAlternativeName("127.0.0.1")
                .signedBy(root).ecdsa256().build()
            useHttps(HandshakeCertificates.Builder().heldCertificate(leaf, root.certificate).build().sslSocketFactory())
            dispatcher = proxy
            start(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0)
            closing += {
                proxy.release()
                close()
                proxy.close()
            }
        }
        val endpoint = Endpoint(address("https://127.0.0.1:${server.port}"), TlsMode.Verified(TrustRoots.CustomCa(root.certificatePem())))
        val config = lab(endpoint, "itproxied")
        val authority = TestWriteAuthority(sha256 = SHA256)

        /** The engine kube-kmp's factory built for the endpoint, to see its dispatcher's queue. */
        @Volatile
        var engine: HttpClientEngine? = null
        private val engines = KubeEngines(EnginePool(EngineFactory { spec -> OkHttpEngineFactory().create(spec).also { engine = it } }))
            .also { engines -> closing += { engines.close() } }
        private val connections = Connections(engines)
        private val credentials = StaticTokenCredentialSource(Secret(token))
        private val holder = ClientHolder { connections.client(endpoint, credentials) }.also { holder -> closing += { holder.close() } }
        val port: WritePort = writeChannel(config.id, holder, authority.guard, FakeDiscoveryPort(DiscoveryState.Ready(CATALOG))).writes

        /** A client on the same engine (same TLS settings), for the reads that fill its dispatcher. */
        suspend fun reader(): KubeClient = connections.client(endpoint, credentials).also { client -> closing += { client.close() } }

        suspend fun send(value: String): WriteResult = port.send(authority.ticket(config.id, phase(namespace, value)))

        fun sent(value: String): Int = proxy.writes().count { value in it.second }
    }

    private suspend fun proxied(subject: String): Proxied {
        val namespace = prefix + subject
        val cluster = cluster(namespace)
        val token = serviceAccount(namespace, "writer", "edit")
        adminWrites.create(CONFIG_MAPS.inNamespace(namespace), configMap("target", namespace))
        return Proxied(namespace, cluster, token).also { it.authority.clusters.save(it.config) }
    }

    /**
     * Item 2 of A4: a lock while a write waits in OkHttp's queue sends nothing. The proxy holds 256 reads, which fill the
     * dispatcher of kube-kmp's engine for that host, so the write waits in its queue after the check said yes right
     * before kube-kmp handed it over; the app locks; the reads end. The engine asks the check again where the write
     * leaves the queue, and it refuses. The control, without the lock, is applied by the cluster.
     */
    @Test
    fun aLockWhileAWriteWaitsInTheEnginesQueueSendsNothing() = live {
        val rig = proxied("queue")
        val reader = rig.reader()

        suspend fun queued(lock: Boolean, value: String): WriteResult = coroutineScope {
            rig.proxy.hold()
            val reads = (0 until SLOTS).map { n -> async { runCatching { reader.get(CONFIG_MAPS.obj("slow-$n", rig.namespace)) } } }
            withTimeout(30.seconds) { while (rig.proxy.held.get() < SLOTS) delay(20) }
            val write = async { rig.send(value) }
            // In the queue means past the check kube-kmp asks right before it hands the write to the engine.
            withTimeout(30.seconds) { while (queuedCalls(requireNotNull(rig.engine)) < 1) delay(20) }
            delay(300)
            assertEquals(0, rig.sent(value), "the write waits in the engine's queue")
            if (lock) rig.authority.window.closeAll()
            rig.proxy.release()
            reads.awaitAll()
            write.await()
        }

        assertEquals(WriteResult.Accepted(), queued(lock = false, "queued-control"))
        assertEquals("queued-control", phaseOf(rig.cluster, rig.namespace))
        assertEquals(WriteResult.Lapsed, queued(lock = true, "queued-locked"))
        delay(500)
        assertEquals(0, rig.sent("queued-locked"), "${rig.proxy.writes()}")
        assertEquals("queued-control", phaseOf(rig.cluster, rig.namespace))
    }

    /**
     * Item 3 of A4, the 429 half, since kube-kmp 0.5.0: the proxy answers the write with 429 and `Retry-After: 2`. The
     * client does not send it again after the wait: the write fails with the 429 and its wait, sent once, and the cluster has nothing.
     * The same with a lock while the client would have waited: there is no further attempt to stop.
     */
    @Test
    fun aThrottledWriteIsSentOnceAndNotAgainAfterTheWait() = live {
        val rig = proxied("retry")

        suspend fun throttled(lock: Boolean, value: String): WriteResult = coroutineScope {
            rig.proxy.throttleNext(retryAfterSeconds = 2)
            val write = async { rig.send(value) }
            withTimeout(30.seconds) { while (rig.proxy.throttled.get() < 1) delay(10) }
            if (lock) rig.authority.window.closeAll()
            write.await()
        }

        for ((lock, value) in listOf(false to "retry-control", true to "retry-locked")) {
            val result = throttled(lock, value)
            assertEquals(WriteResult.Failed(KubeFailure.TooManyRequests(2, write = true)), result, "$value: the 429 with the server's wait")
            delay(3.seconds)
            assertEquals(1, rig.sent(value), "only the attempt the proxy answered with 429: ${rig.proxy.writes()}")
        }
        assertEquals("start", phaseOf(rig.cluster, rig.namespace), "nothing reached the cluster: the phase it was made with")
    }

    /**
     * Item 3 of A4, the 401 half, against the API server itself, since kube-kmp 0.5.0: the client's attempt carries a
     * token the server does not know and gets the API server's own 401. The client asks the credential source to renew,
     * as an OIDC source would, and does not send the write again: it fails once, told as a renewed sign-in, with the renewed credentials
     * kept for the next request, and nothing changed. Confirmed again, the write goes out with them and is applied, without a
     * further renewal. A lock while the source renews changes nothing: there is no further attempt to stop. Only an OIDC
     * session renews in the app; the source here stands in for it, the client, its engine, the channel and the server are
     * real.
     */
    @Test
    fun aWriteRefusedWithA401IsSentOnceAndTheNextOneCarriesTheRenewedSignIn() = live {
        val namespace = prefix + "unauthorized"
        val cluster = cluster(namespace)
        val token = serviceAccount(namespace, "writer", "edit")
        adminWrites.create(CONFIG_MAPS.inNamespace(namespace), configMap("target", namespace))
        val config = lab(cluster.endpoint, "it401")
        val authority = TestWriteAuthority(sha256 = SHA256).also { it.clusters.save(config) }
        val engines = KubeEngines.platformDefault()
        closing += { engines.close() }
        val connections = Connections(engines)

        var stored = "start"
        for ((lock, value) in listOf(false to "refresh-control", true to "refresh-locked")) {
            val source = Refreshing(good = token) { if (lock) authority.window.closeAll() }
            val holder = ClientHolder { connections.client(cluster.endpoint, source) }
            try {
                val port = writeChannel(config.id, holder, authority.guard, FakeDiscoveryPort(DiscoveryState.Ready(CATALOG))).writes
                val first = port.send(authority.ticket(config.id, phase(namespace, value)))
                assertEquals(WriteResult.Failed(KubeFailure.SignInRenewed), first, "$value: told as a renewed sign-in")
                assertEquals(1, source.refreshes.get(), value)
                assertEquals(stored, phaseOf(cluster, namespace), "$value: nothing changed")
                val again = "$value-again"
                assertEquals(WriteResult.Accepted(), port.send(authority.ticket(config.id, phase(namespace, again))), again)
                assertEquals(1, source.refreshes.get(), "$again: the renewed sign-in was used, not renewed again")
                assertEquals(again, phaseOf(cluster, namespace))
                stored = again
            } finally {
                holder.close()
            }
        }
    }

    /**
     * Item 4 of A4: the API server accepts the exec upgrade the channel's check let out, with the command's words in
     * their order, the named container of a pod with two, and a terminal (stdin and tty).
     */
    @Test
    fun anExecRunsItsCommandInOrderInTheNamedContainerWithATerminal() = live {
        val namespace = prefix + "exec"
        val cluster = cluster(namespace)
        adminWrites.create(PODS.inNamespace(namespace), duo(namespace))
        awaitRunning(cluster, namespace, "duo")
        val authority = TestWriteAuthority(sha256 = SHA256)
        val lab = lab(cluster.endpoint, "itexec")
        authority.clusters.save(lab)
        val session = session(gatewayFor(authority), lab)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scope -> closing += { scope.cancel() } }

        suspend fun run(container: String, words: List<String>): Pair<ExecEnd, String> {
            val target = ExecTarget(ObjectRef(GroupKind.POD, namespace, "duo"), container)
            val script = "echo \"order:\$0:\$1:\$2 who:\$WHO\"; if [ -t 0 ]; then echo tty:yes; else echo tty:no; fi; exit 4"
            val ticket = authority.ticket(lab.id, ExecRequests.request(target, listOf("sh", "-c", script) + words))
            val connection = assertIs<ExecOpening.Opened>(session.exec.open(ticket, TerminalSize(80, 24), scope)).connection
            val output = StringBuilder()
            val reader = scope.launch { connection.output.collect { synchronized(output) { output.append(it.decodeToString()) } } }
            val end = withTimeout(30.seconds) { connection.awaitEnd() }
            reader.join()
            return end to synchronized(output) { output.toString() }
        }

        val (second, secondOutput) = run("second", listOf("a", "b", "c"))
        assertEquals(ExecEnd.Exited(4), second)
        assertTrue("order:a:b:c who:second" in secondOutput, secondOutput)
        assertTrue("tty:yes" in secondOutput, secondOutput)
        val (first, firstOutput) = run("first", listOf("c", "b", "a"))
        assertEquals(ExecEnd.Exited(4), first)
        assertTrue("order:c:b:a who:first" in firstOutput, firstOutput)
    }

    /**
     * Item 5 of A4: a running forward to a real pod opens a connection per local connection, each after the
     * channel's check asked the ticket's session. One after the window closed and past the ticket's own seconds is
     * forwarded; one after the lock, after the lock's deadline in the background (the lock's own timer not fired), or
     * after the forward's maximum duration is refused and ends the forward. The forwards are not in the registry the
     * lock stops, so only the check ends them; the deadlines run on a test clock.
     */
    @Test
    fun aForwardsConnectionsEndWithTheLockItsDeadlineAndTheMaximumDurationNotWithTheWindow() = live {
        val namespace = prefix + "forward"
        val cluster = cluster(namespace)
        adminWrites.create(PODS.inNamespace(namespace), webServer(namespace))
        awaitRunning(cluster, namespace, "web")
        val time = TestTimeSource()
        val authority = TestWriteAuthority(time, sha256 = SHA256)
        val prod = production(cluster.endpoint, "itforward")
        authority.clusters.save(prod)
        val session = session(gatewayFor(authority), prod)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scope -> closing += { scope.cancel() } }
        val forwards = PortForwards(time, scope.coroutineContext)
        val lock = LockApp(
            FakeClusterSessions(time),
            FakeConnectionPool(),
            FakeCredentialVault(),
            forwards,
            authority.window,
            FakeTokenRefreshes(),
        )
        val target = PortForwardTarget(ObjectRef(GroupKind.POD, namespace, "web"), 8080)

        suspend fun open(): PortForwardHandle = assertIs<PortForwardOpening.Opened>(
            withTimeout(30.seconds) { session.portForward.open(authority.ticket(prod.id, PortForwardRequests.request(target)), scope) },
        ).handle

        suspend fun answered(handle: PortForwardHandle): Boolean = "hello-pf" in fetch(handle.localPort)

        suspend fun refused(handle: PortForwardHandle): PortForwardEnd {
            assertFalse(answered(handle), "a refused connection reaches no pod")
            return withTimeout(10.seconds) { handle.awaitEnd() }
        }

        val outlives = open()
        assertTrue(answered(outlives))
        authority.window.closeAll()
        time += 1.minutes
        assertTrue(answered(outlives), "the window and the ticket's seconds do not bound a running forward")
        outlives.close()

        val locked = open()
        assertTrue(answered(locked))
        lock()
        assertEquals(PortForwardEnd.Stopped(PortForwardStopReason.LOCKED), refused(locked))

        val background = open()
        lock.dueAt(time.markNow() + 5.minutes)
        time += 4.minutes
        assertTrue(answered(background))
        time += 2.minutes
        assertEquals(PortForwardEnd.Stopped(PortForwardStopReason.LOCKED), refused(background))
        lock.dueAt(null)

        val long = open()
        time += PortForwardLimits.maxDuration - 1.minutes
        assertTrue(answered(long))
        time += 2.minutes
        assertEquals(PortForwardEnd.Stopped(PortForwardStopReason.LOCKED), refused(long))
    }

    /**
     * Item 6 of A4: the user edits the registration's server (the same API server, written `localhost`), adds a TLS
     * server name, or changes its CA, after the session's client was built. A write confirmed then names the edited
     * server; the session's client still reports the old one, so the check refuses it as `SERVER_CHANGED` and the server
     * gets nothing. A session opened for the edited registration sends (the server answers to that name and that bundle),
     * so the refusal was the edit and nothing else. Another CA only has no control: its session cannot connect.
     */
    @Test
    fun anEditedServerTlsServerNameOrCaIsServerChangedAndSendsNothing() = live {
        val namespace = prefix + "server"
        val cluster = cluster(namespace)
        adminWrites.create(CONFIG_MAPS.inNamespace(namespace), configMap("target", namespace))
        val authority = TestWriteAuthority(sha256 = SHA256)
        val gateway = gatewayFor(authority)
        val original = lab(cluster.endpoint, "itserver")
        authority.clusters.save(original)
        val gate = Gate(authority).apply { wire(original.id, session(gateway, original)) }
        assertEquals(WriteResult.Accepted(), gate.result(original.id, label(namespace, "original")))
        assertEquals("original", labelOf(cluster, namespace))

        val tls = cluster.endpoint.tls as TlsMode.Verified
        val other = HeldCertificate.Builder().certificateAuthority(0).commonName("pock8s-a4-other-ca").ecdsa256().build().certificatePem()
        val localhost = Endpoint(address("https://localhost:${cluster.endpoint.origin.port}"), tls)
        val serverName = Endpoint(cluster.endpoint.server, tls.copy(serverName = "kubernetes"))
        val added = Endpoint(cluster.endpoint.server, tls.copy(roots = TrustRoots.CustomCa(cluster.caPem.trimEnd() + "\n" + other)))
        val otherCa = Endpoint(cluster.endpoint.server, tls.copy(roots = TrustRoots.CustomCa(other)))
        val edits = listOf("localhost" to localhost, "server-name" to serverName, "added-ca" to added, "other-ca" to otherCa)
        for ((what, endpoint) in edits) {
            authority.clusters.save(lab(endpoint, "itserver"))
            assertEquals(WriteResult.ServerChanged, gate.result(original.id, label(namespace, what)), what)
            assertEquals("original", labelOf(cluster, namespace), what)
        }
        for ((what, endpoint) in edits.filter { it.first != "other-ca" }) {
            val edited = lab(endpoint, "itserver")
            authority.clusters.save(edited)
            gate.wire(edited.id, session(gateway, edited))
            assertEquals(WriteResult.Accepted(), gate.result(edited.id, label(namespace, what)), what)
            assertEquals(what, labelOf(cluster, namespace), what)
        }
        assertTrue(gate.log.entries.isNotEmpty())
    }

    /**
     * Item 7 of A4: one k3d server registered twice, as a lab cluster with a view account's token and as production
     * with the admin's certificate. Alone, the lab registration writes with lab friction, and the server refuses the view
     * account. Next to the production one it needs a write window and production's confirmation, though it is still the
     * lab registration and its own account that write (refused by the server again). The production registration writes
     * inside its window as the admin.
     */
    @Test
    fun aLabRegistrationOfTheProductionServerGetsProductionFriction() = live {
        val namespace = prefix + "q96"
        val cluster = cluster(namespace)
        adminWrites.create(CONFIG_MAPS.inNamespace(namespace), configMap("target", namespace))
        val viewer = serviceAccount(namespace, "viewer", "view")
        val verifier = FakeReauthProofVerifier()
        val authority = TestWriteAuthority(verifier = verifier, sha256 = SHA256)
        val gateway = gatewayFor(authority)
        val tokenRef = VaultRef.forCluster(ClusterId("itlabview"), VaultRef.Purpose.TOKEN)
        vault.entries[tokenRef] = VaultSecret.BearerToken(SecretValue(viewer))
        val labView = lab(cluster.endpoint, "itlabview", AuthRef.Token(tokenRef))
        val prodAdmin = production(cluster.endpoint, "itprodadmin")
        authority.clusters.save(labView)
        val gate = Gate(authority).apply {
            wire(labView.id, session(gateway, labView))
            wire(prodAdmin.id, session(gateway, prodAdmin))
        }

        val alone = label(namespace, "lab-alone")
        assertIs<GuardDecision.Proceed>(authority.guard.decide(alone, labView.id))
        assertForbidden(gate.result(labView.id, alone))

        authority.clusters.save(prodAdmin)
        val beside = label(namespace, "lab-beside")
        assertEquals(GuardDecision.RequiresWriteWindow, authority.guard.decide(beside, labView.id))
        assertEquals(WriteProgress.RequiresWriteWindow, gate.gate(labView.id, beside, Confirmation.Sheet(held = true)).last())
        authority.openWriteWindow(labView.id, verifier.issue(ReauthPurpose.OpenWriteWindow(labView.id)))
        val asked = gate.confirmation(labView.id, beside)
        assertEquals(gate.confirmation(prodAdmin.id, beside), asked, "the lab registration asks production's confirmation")
        assertForbidden(gate.result(labView.id, beside))
        assertEquals("none", labelOf(cluster, namespace))

        val admin = label(namespace, "prod-admin")
        assertEquals(WriteProgress.RequiresWriteWindow, gate.gate(prodAdmin.id, admin, Confirmation.Sheet(held = true)).last())
        authority.openWriteWindow(prodAdmin.id, verifier.issue(ReauthPurpose.OpenWriteWindow(prodAdmin.id)))
        assertEquals(WriteResult.Accepted(), gate.result(prodAdmin.id, admin))
        assertEquals("prod-admin", labelOf(cluster, namespace))
    }

    private fun assertForbidden(result: WriteResult) {
        val failed = assertIs<WriteResult.Failed>(result, "$result")
        assertIs<KubeFailure.Forbidden>(failed.failure, "$failed")
    }

    /** A service account with [role] in [namespace] and a token of it; both go with the namespace. */
    private suspend fun serviceAccount(namespace: String, name: String, role: String): String {
        adminWrites.create(
            SERVICE_ACCOUNTS.inNamespace(namespace),
            parse("""{"apiVersion":"v1","kind":"ServiceAccount","metadata":{"name":"$name","namespace":"$namespace"}}"""),
        )
        adminWrites.create(
            ROLE_BINDINGS.inNamespace(namespace),
            parse(
                """{"apiVersion":"rbac.authorization.k8s.io/v1","kind":"RoleBinding","metadata":{"name":"$name","namespace":"$namespace"},
                "roleRef":{"apiGroup":"rbac.authorization.k8s.io","kind":"ClusterRole","name":"$role"},
                "subjects":[{"kind":"ServiceAccount","name":"$name","namespace":"$namespace"}]}""",
            ),
        )
        return adminWrites.token(namespace, name)
    }

    private suspend fun awaitRunning(cluster: Cluster, namespace: String, pod: String) {
        withTimeout(2.minutes) {
            while (cluster.admin.get(PODS.obj(pod, namespace)).string("status", "phase") != "Running") delay(POLL_MILLIS)
        }
    }

    private suspend fun phaseOf(cluster: Cluster, namespace: String): String? =
        cluster.admin.get(CONFIG_MAPS.obj("target", namespace)).stringMap("data")["phase"]

    private suspend fun labelOf(cluster: Cluster, namespace: String): String =
        cluster.admin.get(CONFIG_MAPS.obj("target", namespace)).labels["a4"] ?: "none"

    private suspend fun <T : Any> eventually(what: String, probe: suspend () -> T?): T {
        repeat(ATTEMPTS) {
            probe()?.let { return it }
            delay(POLL_MILLIS)
        }
        fail("not seen: $what")
    }

    private suspend fun statusOf(read: suspend () -> Unit): Int? = try {
        read()
        null
    } catch (error: KubeException.Api) {
        error.code
    }

    private suspend fun fetch(port: Int): String = withContext(Dispatchers.IO) {
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port), 2_000)
                socket.soTimeout = 15_000
                socket.getOutputStream().apply {
                    write("GET /index.html HTTP/1.0\r\n\r\n".encodeToByteArray())
                    flush()
                }
                socket.getInputStream().readBytes().decodeToString()
            }
        } catch (_: java.io.IOException) {
            ""
        }
    }

    private fun keyManagerOf(credential: ImportedCredential.ClientCertificate): X509KeyManager {
        val chain = TestPemKeys.certificates(credential.certificatePem)
        val key = TestPemKeys.privateKey(credential.privateKeyPem.reveal())
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("client", key, CharArray(0), chain.toTypedArray())
        }
        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, CharArray(0)) }
        return factory.keyManagers.filterIsInstance<X509KeyManager>().single()
    }

    private companion object {
        const val CONTEXT = "k3d-pock8s-test"

        /** The suite's label value and namespace prefix (`pock8s-it-wc`), which everything it makes carries. */
        val SUITE = KubectlAdmin.suiteOf(System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "wc-")

        /** Whether this run swept what an earlier one left ([KubectlAdmin.sweep]), once, before its first namespace. */
        val swept = AtomicBoolean()
        const val POLL_MILLIS = 500L
        const val ATTEMPTS = 120

        /** OkHttpEngineFactory's calls per host. */
        const val SLOTS = 256
        val SHA256: (ByteArray) -> ByteArray = { MessageDigest.getInstance("SHA-256").digest(it) }
        val MISSING = KubeFailure.Unexpected("no client key")
        val NAMESPACES = ResourceRef(GroupVersionResource("", "v1", "namespaces"), namespaced = false)
        val CONFIG_MAPS = ResourceRef(GroupVersionResource("", "v1", "configmaps"), namespaced = true)
        val PODS = ResourceRef(GroupVersionResource("", "v1", "pods"), namespaced = true)
        val DEPLOYMENTS = ResourceRef(GroupVersionResource("apps", "v1", "deployments"), namespaced = true)
        val REPLICA_SETS = ResourceRef(GroupVersionResource("apps", "v1", "replicasets"), namespaced = true)
        val SERVICE_ACCOUNTS = ResourceRef(GroupVersionResource("", "v1", "serviceaccounts"), namespaced = true)
        val ROLE_BINDINGS = ResourceRef(GroupVersionResource("rbac.authorization.k8s.io", "v1", "rolebindings"), namespaced = true)
        private val VERBS = setOf("get", "list", "watch", "create", "update", "patch", "delete")
        val CATALOG = KindCatalog(
            listOf(ResourceType(GroupVersionKind(GroupKind.CONFIG_MAP, "v1"), "configmaps", namespaced = true, verbs = VERBS)),
        )

        /** What [made] stores: quotes, a backslash, line breaks, a tab, non-ASCII, an emoji, U+2028, markup, empty, a control. */
        val MADE_DATA = mapOf(
            "quote" to "say \"hi\"",
            "path" to "a/b\\c",
            "lines" to "one\ntwo\tthree",
            "unicode" to "grüße é ✓ 🚀   end",
            "markup" to "</script><b>&amp;",
            "empty" to "",
            "control" to "\u0001",
        )

        /** `test` the old value first, so the server applies the patch only to the object the create made. */
        val JSON_PATCH = """[{"op":"test","path":"/data/quote","value":"say \"hi\""},""" +
            """{"op":"replace","path":"/data/unicode","value":"ünïcødé \"ok\""}]"""

        fun address(url: String): ServerAddress = (ServerAddress.parse(url) as ServerAddress.Parsed.Valid).address

        fun parse(json: String) = KubeObject(Json.parseToJsonElement(json.trimIndent()).jsonObject)

        /**
         * A ConfigMap as a user may paste it: pretty-printed, `kind` before `apiVersion`, `é` and `\/` escaped. The
         * channel parses it and renders it compact; kube-kmp sends the same rendering.
         */
        fun made(namespace: String) =
            """
            {
              "kind" : "ConfigMap",
              "apiVersion" : "v1",
              "metadata" : { "name" : "made", "namespace" : "$namespace", "labels" : { "app.kubernetes.io/name" : "a4" } },
              "data" : {
                "quote" : "say \"hi\"",
                "path" : "a\/b\\c",
                "lines" : "one\ntwo\tthree",
                "unicode" : "grüße é ✓ 🚀   end",
                "markup" : "</script><b>&amp;",
                "empty" : "",
                "control" : "\u0001"
              }
            }
            """.trimIndent()

        /** Integers in several fields; no replicas, so nothing is pulled or scheduled. */
        fun numbers(namespace: String) =
            """{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"numbers","namespace":"$namespace"},
            "spec":{"replicas":0,"revisionHistoryLimit":3,"progressDeadlineSeconds":600,"minReadySeconds":0,
            "selector":{"matchLabels":{"app":"numbers"}},"template":{"metadata":{"labels":{"app":"numbers"}},
            "spec":{"terminationGracePeriodSeconds":0,"containers":[{"name":"main","image":"busybox:1.36"}]}}}}"""

        fun patch(kind: GroupKind, namespace: String, name: String, type: PatchType, body: String) =
            ActionRequest(ActionVerb.PATCH, kind, namespace, listOf(name), patchType = type, body = body)

        fun phase(namespace: String, value: String) =
            patch(GroupKind.CONFIG_MAP, namespace, "target", PatchType.MERGE, """{"data":{"phase":"$value"}}""")

        fun label(namespace: String, value: String) = StandardFixtures.request(
            ActionVerb.LABEL,
            GroupKind.CONFIG_MAP,
            namespace,
            "target",
            StandardChange.Metadata(MetadataField.LABELS, mapOf("a4" to value), emptySet()),
        )

        fun configMap(name: String, namespace: String) =
            parse(
                """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"$name","namespace":"$namespace"},
            "data":{"phase":"start"}}""",
            )

        /** Two containers that say who they are. */
        fun duo(namespace: String) = parse(
            """
            {"apiVersion":"v1","kind":"Pod","metadata":{"name":"duo","namespace":"$namespace"},
             "spec":{"terminationGracePeriodSeconds":0,"containers":[
               {"name":"first","image":"busybox:1.37","imagePullPolicy":"IfNotPresent","command":["sleep","3600"],
                "env":[{"name":"WHO","value":"first"}]},
               {"name":"second","image":"busybox:1.37","imagePullPolicy":"IfNotPresent","command":["sleep","3600"],
                "env":[{"name":"WHO","value":"second"}]}]}}
            """,
        )

        /** busybox's `httpd` on port 8080, serving one page. */
        fun webServer(namespace: String) = parse(
            """
            {"apiVersion":"v1","kind":"Pod","metadata":{"name":"web","namespace":"$namespace"},
             "spec":{"terminationGracePeriodSeconds":0,"containers":[{"name":"app","image":"busybox:1.37",
               "imagePullPolicy":"IfNotPresent","ports":[{"name":"http","containerPort":8080}],
               "command":["sh","-c","echo hello-pf > /tmp/index.html && exec httpd -f -p 8080 -h /tmp"]}]}}
            """,
        )

        /** Calls waiting in the dispatcher of [engine], the OkHttp client kube-kmp's factory preconfigured (Ktor keeps it). */
        fun queuedCalls(engine: HttpClientEngine): Int {
            val config = engine.config
            val client = config.javaClass.getMethod("getPreconfigured").invoke(config) as OkHttpClient
            return client.dispatcher.queuedCallsCount()
        }
    }
}

/** A token the server does not know first; after its 401, [good], with [onRefresh] run in the refresh, as a lock may. */
private class Refreshing(private val good: String, private val onRefresh: suspend () -> Unit) : CredentialSource {
    val refreshes = AtomicInteger()

    /** The token the server does not know, until a renewal hands out [good], which the source keeps, as OIDC does. */
    @Volatile
    private var current: String = "pock8s-a4-unknown-token"

    override suspend fun credentials(): Credentials = Credentials.Bearer(Secret(current))

    override suspend fun onUnauthorized(rejected: Credentials): Credentials {
        refreshes.incrementAndGet()
        onRefresh()
        current = good
        return Credentials.Bearer(Secret(good))
    }
}

/**
 * A local HTTPS proxy in front of the cluster: holds the GETs of `slow-` objects until [release] (answered 404), answers
 * the next write with 429 when told ([throttleNext]), and forwards everything else to [upstream] with the client's
 * token, trusting the cluster's CA. Records every request it forwards or throttles.
 */
private class ForwardingProxy(private val upstream: String, caPem: String) : Dispatcher() {
    private val arrived = Collections.synchronizedList(ArrayList<Pair<String, String>>())
    val held = AtomicInteger()
    val throttled = AtomicInteger()
    private val throttle = AtomicInteger()
    private val retryAfter = AtomicInteger(1)

    @Volatile
    private var gate = CountDownLatch(0)

    private val client: OkHttpClient = run {
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(caPem.decodeCertificatePem()).build()
        OkHttpClient.Builder()
            .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .build()
    }

    fun hold() {
        held.set(0)
        gate = CountDownLatch(1)
    }

    fun release() = gate.countDown()

    fun throttleNext(retryAfterSeconds: Int) {
        throttled.set(0)
        retryAfter.set(retryAfterSeconds)
        throttle.set(1)
    }

    /** Every write that reached the proxy: the request line and its body. */
    fun writes(): List<Pair<String, String>> = synchronized(arrived) { arrived.filter { !it.first.startsWith("GET ") } }

    override fun close() {
        release()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    override fun dispatch(request: RecordedRequest): MockResponse {
        if (request.method == "GET" && "/slow-" in request.target) {
            val waiting = gate
            held.incrementAndGet()
            waiting.await(60, TimeUnit.SECONDS)
            return status(404, "NotFound")
        }
        val body = request.body?.toByteArray() ?: ByteArray(0)
        arrived += "${request.method} ${request.target}" to body.decodeToString()
        if (request.method != "GET" && throttle.getAndUpdate { (it - 1).coerceAtLeast(0) } > 0) {
            throttled.incrementAndGet()
            return MockResponse.Builder().code(429).addHeader("Retry-After", retryAfter.get().toString())
                .addHeader("Content-Type", "application/json").body(STATUS_429).build()
        }
        val type = request.headers["Content-Type"]?.toMediaTypeOrNull()
        val outgoing = Request.Builder().url(upstream + request.target)
            .method(request.method, if (request.method == "GET") null else body.toRequestBody(type))
        request.headers["Authorization"]?.let { outgoing.header("Authorization", it) }
        request.headers["Accept"]?.let { outgoing.header("Accept", it) }
        client.newCall(outgoing.build()).execute().use { answer ->
            return MockResponse.Builder().code(answer.code)
                .addHeader("Content-Type", answer.header("Content-Type") ?: "application/json")
                .body(answer.body.string())
                .build()
        }
    }

    private fun status(code: Int, reason: String) = MockResponse.Builder().code(code).addHeader("Content-Type", "application/json")
        .body("""{"kind":"Status","apiVersion":"v1","status":"Failure","reason":"$reason","code":$code}""").build()

    private companion object {
        const val STATUS_429 = """{"kind":"Status","apiVersion":"v1","status":"Failure","reason":"TooManyRequests","code":429}"""
    }
}
