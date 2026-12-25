package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.auth.http.LoopbackRedirectReceiver
import io.github.johnnycube.kubekmp.transport.EngineFactory
import io.github.johnnycube.kubekmp.transport.OkHttpEngineFactory
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LogEvent
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.LoginStage
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ProbeResult
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttpEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import java.net.InetAddress
import java.security.MessageDigest
import java.security.PrivateKey
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.X509KeyManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val VERSION = """{"major":"1","minor":"33","gitVersion":"v1.33.4+k3s1"}"""
private const val ALLOWED = """{"apiVersion":"authorization.k8s.io/v1","kind":"SelfSubjectAccessReview","status":{"allowed":true}}"""
private const val UNAUTHORIZED = """{"kind":"Status","apiVersion":"v1","status":"Failure","message":"Unauthorized",""" +
    """"reason":"Unauthorized","code":401}"""

private fun ca(name: String): HeldCertificate = HeldCertificate.Builder().certificateAuthority(1).commonName(name).ecdsa256().build()

private fun leaf(issuer: HeldCertificate, name: String): HeldCertificate =
    HeldCertificate.Builder().commonName(name).addSubjectAlternativeName(name).signedBy(issuer).ecdsa256().build()

/** Computed independently of the gateway: SHA-256 over the DER SubjectPublicKeyInfo. */
private fun pinOf(certificate: HeldCertificate): CaFingerprint =
    CaFingerprint(MessageDigest.getInstance("SHA-256").digest(certificate.certificate.publicKey.encoded).toHexString())

/** An EC key no provider can use: its signature fails inside the handshake. */
private object RefusedKey : PrivateKey {
    private fun readResolve(): Any = RefusedKey

    override fun getAlgorithm(): String = "EC"

    override fun getFormat(): String? = null

    override fun getEncoded(): ByteArray? = null
}

/**
 * The gateway against a local TLS server with real certificates: the trust-on-first-use probe, token and client
 * certificate sessions, and the OIDC wiring up to the point where a provider would be needed.
 */
class GatewayTlsTest {
    private val root = ca("cluster-ca")
    private val otherRoot = ca("other-ca")
    private val servers = ArrayList<MockWebServer>()
    private val vault = FakeCredentialVault()
    private val identities = FakeIdentityRepository()
    private val consent = FakeIdentityConsentStore()
    private val clusters = FakeClusterRepository()
    private val browser = FakeLoginBrowser()
    private var clientKey: HeldCertificate? = null

    /** Set, the client's key refuses to sign, as a Keystore key whose authentication ran out does. */
    private var clientKeyFailure: KubeFailure? = null

    /** The threads that asked the key why it does not sign. */
    private val askedOn = CopyOnWriteArrayList<Thread>()
    private val gateway = KubeGateway.create(
        GatewayPorts(vault, identities, consent, clusters, browser),
        clientKeys = { ref ->
            val key = clientKey ?: return@create Outcome.Failure(KubeFailure.NotFound(null))
            val keyManager = HandshakeCertificates.Builder().heldCertificate(key).build().keyManager
            val signs = object : X509KeyManager by keyManager {
                override fun getPrivateKey(alias: String?): PrivateKey? =
                    if (clientKeyFailure == null) keyManager.getPrivateKey(alias) else RefusedKey
            }
            Outcome.Success(
                ClientKeyManager("client-${ref.value}", signs) {
                    askedOn += Thread.currentThread()
                    clientKeyFailure
                },
            )
        },
        channels = KubeWriteChannels.forTests(TestWriteAuthority().guard),
        masking = KubeFixtures.editMasking(),
        reveals = TestWriteAuthority().secretReveals,
    )

    @AfterTest
    fun tearDown() {
        runBlocking { gateway.close() }
        servers.forEach { it.close() }
    }

    private fun server(issuer: HeldCertificate = root, clientCa: HeldCertificate? = null): MockWebServer {
        val handshake = HandshakeCertificates.Builder()
            .heldCertificate(leaf(issuer, "localhost"), issuer.certificate)
            .apply { clientCa?.let { addTrustedCertificate(it.certificate) } }
            .build()
        val server = MockWebServer()
        server.useHttps(handshake.sslSocketFactory())
        if (clientCa != null) server.requireClientAuth()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        servers += server
        return server
    }

    private fun MockWebServer.answer(body: String) =
        enqueue(MockResponse.Builder().body(body).addHeader("Content-Type", "application/json").build())

    private fun endpoint(server: MockWebServer, tls: TlsMode = TlsMode.Verified(TrustRoots.CustomCa(root.certificatePem()))): Endpoint =
        Fixtures.endpoint("https://localhost:${server.port}", tls)

    private fun pinned(server: MockWebServer, pin: CaFingerprint = pinOf(root)): Endpoint =
        endpoint(server, TlsMode.Verified(TrustRoots.CustomCa(root.certificatePem()), pin = pin))

    @Test
    fun theProbeLearnsTheCaFingerprintWithoutSendingCredentials() = runBlocking<Unit> {
        val server = server()
        server.answer(VERSION)
        val result = gateway.connectionProbe.probe(endpoint(server))
        assertEquals(Outcome.Success(ProbeResult(pinOf(root), "v1.33.4+k3s1")), result)
        val request = server.takeRequest()
        assertEquals("/version", request.url.encodedPath)
        assertNull(request.headers["Authorization"])
    }

    /** k3s and many hardened clusters answer an anonymous `/version` with 401; the pinned handshake still held. */
    @Test
    fun theProbeAcceptsAServerThatRefusesAnonymousVersion() = runBlocking<Unit> {
        val server = server()
        server.enqueue(MockResponse.Builder().code(401).body(UNAUTHORIZED).addHeader("Content-Type", "application/json").build())
        val result = gateway.connectionProbe.probe(endpoint(server))
        assertEquals(Outcome.Success(ProbeResult(pinOf(root), null)), result)
        assertNull(server.takeRequest().headers["Authorization"])
    }

    @Test
    fun theProbeReportsAChangedCaAgainstThePin() = runBlocking<Unit> {
        val server = server(otherRoot)
        val tls = TlsMode.Verified(TrustRoots.CustomCa(otherRoot.certificatePem()), pin = pinOf(root))
        val result = gateway.connectionProbe.probe(endpoint(server, tls))
        assertEquals(Outcome.Failure(KubeFailure.CaChanged(pinOf(root), pinOf(otherRoot))), result)
    }

    @Test
    fun theProbeNeverPinsAChainThatDoesNotVerify() = runBlocking<Unit> {
        val server = server(otherRoot)
        val failure = gateway.connectionProbe.probe(endpoint(server)).failureOrNull()
        assertIs<KubeFailure.TlsUntrusted>(failure)
        assertNull(failure.presented)
        val system = gateway.connectionProbe.probe(endpoint(server, TlsMode.Verified(TrustRoots.System))).failureOrNull()
        assertIs<KubeFailure.TlsUntrusted>(system)
    }

    @Test
    fun anInsecureClusterIsProbedWithoutAFingerprint() = runBlocking<Unit> {
        val server = server(otherRoot)
        server.answer(VERSION)
        val result = gateway.connectionProbe.probe(endpoint(server, TlsMode.InsecureSkipVerify(Instant.parse("2026-12-01T00:00:00Z"))))
        assertEquals(Outcome.Success(ProbeResult(null, "v1.33.4+k3s1")), result)
    }

    @Test
    fun aTokenSessionSendsTheTokenFromTheVault() = runBlocking<Unit> {
        val server = server()
        server.answer(ALLOWED)
        val ref = VaultRef.forCluster(Fixtures.cluster().id, VaultRef.Purpose.TOKEN)
        vault.entries[ref] = VaultSecret.BearerToken(SecretValue("token-from-vault"))
        val session = gateway.sessionFactory.create(Fixtures.cluster(endpoint = pinned(server), auth = AuthRef.Token(ref)))
        try {
            assertTrue(session.access.canI("team-a", AccessQuery("list", "", "pods")))
            val request = server.takeRequest()
            assertEquals("Bearer token-from-vault", request.headers["Authorization"])
            assertEquals("/apis/authorization.k8s.io/v1/selfsubjectaccessreviews", request.url.encodedPath)
        } finally {
            session.close()
        }
    }

    @Test
    fun aLockedVaultFailsTheRequestNotTheSession() = runBlocking<Unit> {
        val server = server()
        val ref = VaultRef.forCluster(Fixtures.cluster().id, VaultRef.Purpose.TOKEN)
        vault.lock()
        val session = gateway.sessionFactory.create(Fixtures.cluster(endpoint = pinned(server), auth = AuthRef.Token(ref)))
        val failure = assertFailsWith<KubeFailureException> { session.access.canI("team-a", AccessQuery("list", "", "pods")) }
        assertEquals(KubeFailure.VaultLocked, failure.failure)
        session.close()
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aClientCertificateSessionPresentsTheKeystoreIdentity() = runBlocking<Unit> {
        val clientCa = ca("client-ca")
        clientKey = HeldCertificate.Builder().commonName("system:admin").signedBy(clientCa).ecdsa256().build()
        val server = server(clientCa = clientCa)
        server.answer(ALLOWED)
        val ref = VaultRef.forCluster(Fixtures.cluster().id, VaultRef.Purpose.CLIENT_CERTIFICATE)
        val session = gateway.sessionFactory.create(Fixtures.cluster(endpoint = pinned(server), auth = AuthRef.ClientCertificate(ref)))
        try {
            assertTrue(session.access.canI(null, AccessQuery("list", "", "nodes")))
            val request = server.takeRequest()
            assertEquals("CN=system:admin", assertNotNull(request.handshake).peerPrincipal?.name)
            assertNull(request.headers["Authorization"])
        } finally {
            session.close()
        }
    }

    private suspend fun failureOf(cluster: ClusterConfig): KubeFailure {
        val session = gateway.sessionFactory.create(cluster)
        try {
            return assertFailsWith<KubeFailureException> { session.access.canI(null, AccessQuery("list", "", "nodes")) }.failure
        } finally {
            session.close()
        }
    }

    /** Regression: after 15 minutes the key does not sign, and the app told the user not to trust the server. */
    @Test
    fun aClientKeyThatNeedsAuthenticationIsNoUntrustedServer() = runBlocking<Unit> {
        val clientCa = ca("client-ca")
        clientKey = HeldCertificate.Builder().commonName("system:admin").signedBy(clientCa).ecdsa256().build()
        val server = server(clientCa = clientCa)
        val ref = VaultRef.forCluster(Fixtures.cluster().id, VaultRef.Purpose.CLIENT_CERTIFICATE)
        val cluster = Fixtures.cluster(endpoint = pinned(server), auth = AuthRef.ClientCertificate(ref))
        clientKeyFailure = KubeFailure.ClientKeyNeedsAuthentication
        assertEquals(KubeFailure.ClientKeyNeedsAuthentication, failureOf(cluster))

        // The prompt passed: a new session gets through.
        clientKeyFailure = null
        server.answer(ALLOWED)
        val session = gateway.sessionFactory.create(cluster)
        assertTrue(session.access.canI(null, AccessQuery("list", "", "nodes")))
        session.close()

        // A key that signs leaves a server that really is another one what it is.
        val stranger = server(otherRoot, clientCa)
        assertIs<KubeFailure.TlsUntrusted>(failureOf(cluster.copy(endpoint = pinned(stranger))))
    }

    /**
     * The key's answer takes the Keystore a moment, and several calls of a screen fail at once: whichever port asks, the
     * thread it was called on, often the main one, does not wait for it.
     */
    @Test
    fun noPortAsksTheClientKeyOnItsCallersThread() = runBlocking<Unit> {
        val clientCa = ca("client-ca")
        clientKey = HeldCertificate.Builder().commonName("system:admin").signedBy(clientCa).ecdsa256().build()
        clientKeyFailure = KubeFailure.ClientKeyNeedsAuthentication
        val server = server(clientCa = clientCa)
        val ref = VaultRef.forCluster(Fixtures.cluster().id, VaultRef.Purpose.CLIENT_CERTIFICATE)
        val session = gateway.sessionFactory.create(Fixtures.cluster(endpoint = pinned(server), auth = AuthRef.ClientCertificate(ref)))
        val source = LogSource("team-a", "web", "app")
        try {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { main ->
                withContext(main) {
                    val caller = Thread.currentThread()
                    val ports = mapOf<String, suspend () -> Unit>(
                        "access" to
                            { assertFailsWith<KubeFailureException> { session.access.canI(null, AccessQuery("list", "", "nodes")) } },
                        "who am I" to { session.access.subject() },
                        "logs" to { session.logs.stream(source, LogRequest(follow = false)).first { it is LogEvent.Failed } },
                        "discovery" to { session.discovery.refresh() },
                        "summary" to { session.summary.serverVersion() },
                    )
                    for ((port, call) in ports) {
                        askedOn.clear()
                        call()
                        assertTrue(askedOn.isNotEmpty(), port)
                        assertTrue(caller !in askedOn, port)
                    }
                }
            }
        } finally {
            session.close()
        }
    }

    /** After a reset of the vault the cluster is still there; its missing credential is no missing object. */
    @Test
    fun aMissingVaultEntryIsAMissingCredential() = runBlocking<Unit> {
        val server = server()
        val id = Fixtures.cluster().id
        val token = AuthRef.Token(VaultRef.forCluster(id, VaultRef.Purpose.TOKEN))
        assertEquals(KubeFailure.CredentialMissing, failureOf(Fixtures.cluster(endpoint = pinned(server), auth = token)))
        val certificate = AuthRef.ClientCertificate(VaultRef.forCluster(id, VaultRef.Purpose.CLIENT_CERTIFICATE))
        assertEquals(KubeFailure.CredentialMissing, failureOf(Fixtures.cluster(endpoint = pinned(server), auth = certificate)))
        assertEquals(0, server.requestCount)
    }

    private val identity = OidcIdentity(IdentityId("ops"), "https://127.0.0.1:1/realms/ops", "kubernetes", listOf("openid"))

    private fun oidcCluster(endpoint: Endpoint): ClusterConfig = Fixtures.cluster(endpoint = endpoint, auth = AuthRef.Oidc(identity.id))

    @Test
    fun anOidcClusterAsksForConsentThenForALoginAndSendsNothing() = runBlocking<Unit> {
        identities.save(identity)
        val server = server()
        val cluster = oidcCluster(pinned(server))
        clusters.save(cluster)
        val session = gateway.sessionFactory.create(cluster)
        try {
            val consentNeeded = assertFailsWith<KubeFailureException> { session.access.canI(null, AccessQuery("list", "", "pods")) }
            assertEquals(KubeFailure.ConsentRequired(identity.id, cluster.endpoint.origin, 0), consentNeeded.failure)
            consent.allow(identity.id, ServerBinding.of(cluster.endpoint))
            val loginNeeded = assertFailsWith<KubeFailureException> { session.access.canI(null, AccessQuery("list", "", "pods")) }
            assertEquals(KubeFailure.LoginRequired(identity.id), loginNeeded.failure)
            assertEquals(IdentitySession.LoginRequired, gateway.oidcLogin.session(identity.id).first())
            assertEquals(0, server.requestCount)
        } finally {
            session.close()
        }
    }

    @Test
    fun anOidcLoginIsNeverSentToAnUnpinnedServer() = runBlocking<Unit> {
        identities.save(identity)
        val server = server()
        val session = gateway.sessionFactory.create(oidcCluster(endpoint(server)))
        val failure = assertFailsWith<KubeFailureException> { session.access.canI(null, AccessQuery("list", "", "pods")) }
        assertEquals(KubeFailure.TlsUntrusted(notPinnedYet = true), failure.failure)
        assertEquals(0, server.requestCount)
        session.close()
    }

    @Test
    fun anIdentitySessionFollowsTheVault() = runBlocking<Unit> {
        identities.save(identity)
        val login = gateway.oidcLogin
        assertEquals(IdentitySession.LoggedOut, login.session(identity.id).first())
        val expiresAt = Instant.parse("2026-12-05T11:00:00Z")
        vault.entries[VaultTokenStore.ref(identity.id)] =
            VaultSecret.OidcTokens(SecretValue("refresh"), SecretValue("id"), expiresAt = expiresAt)
        assertEquals(IdentitySession.Active(expiresAt), login.session(identity.id).first())
        assertEquals(Outcome.Success(Unit), login.logout(identity.id))
        assertTrue(VaultTokenStore.ref(identity.id) !in vault.entries)
        assertEquals(IdentitySession.LoggedOut, login.session(identity.id).first())
    }

    @Test
    fun aLoginWhoseProviderCannotBeReachedFailsBeforeTheBrowserOpens() = runBlocking<Unit> {
        val failure = gateway.oidcLogin.login(identity, RedirectStyle.LOOPBACK, OidcRuntime.LONGEST_WAIT).failureOrNull()
        assertEquals(KubeFailure.LoginFailed(LoginStage.PROVIDER), failure)
        assertEquals(emptyList(), browser.opened)
    }

    private fun tokenCluster(server: MockWebServer): ClusterConfig {
        val ref = VaultRef.forCluster(Fixtures.cluster().id, VaultRef.Purpose.TOKEN)
        vault.entries[ref] = VaultSecret.BearerToken(SecretValue("token-from-vault"))
        return Fixtures.cluster(endpoint = pinned(server), auth = AuthRef.Token(ref))
    }

    private suspend fun askOnce(cluster: ClusterConfig) {
        val session = gateway.sessionFactory.create(cluster)
        try {
            assertTrue(session.access.canI("team-a", AccessQuery("list", "", "pods")))
        } finally {
            session.close()
        }
    }

    /** What the lock has to undo: a closed session leaves its TLS connection in the pool for the cluster's next session. */
    @Test
    fun withoutALockTheNextSessionReusesThePooledConnection() = runBlocking<Unit> {
        val server = server()
        repeat(2) { server.answer(ALLOWED) }
        val cluster = tokenCluster(server)
        askOnce(cluster)
        askOnce(cluster)
        assertEquals(listOf(0, 0), List(2) { server.takeRequest().connectionIndex })
    }

    @Test
    fun aLockClosesThePooledConnectionsSoTheNextSessionOpensANewOne() = runBlocking<Unit> {
        val server = server()
        repeat(2) { server.answer(ALLOWED) }
        val cluster = tokenCluster(server)
        askOnce(cluster)
        gateway.connectionPool.closeAll()
        askOnce(cluster)
        assertEquals(listOf(0, 1), List(2) { server.takeRequest().connectionIndex })
    }

    /**
     * The eviction above, followed to the socket: the engine the lock closed drops its connection once its last call has
     * ended, here at once. Read through OkHttp's pool, which the engine shares with every client it builds.
     */
    @Test
    fun theConnectionOfAClosedEngineReallyCloses() = runBlocking<Unit> {
        val created = mutableListOf<HttpClientEngine>()
        val engines = GatewayEngines(EngineFactory { spec -> OkHttpEngineFactory().create(spec).also { created += it } }, plainHttp = null)
        val own = KubeGateway(
            engines = engines,
            ports = GatewayPorts(vault, identities, consent, clusters, browser),
            identities = ClientIdentitySource.None,
            receivers = LoopbackRedirectReceiver.factory(timeout = OidcRuntime.LONGEST_WAIT),
            clock = Clock.System,
            context = Dispatchers.Default,
            channels = KubeWriteChannels.forTests(TestWriteAuthority().guard),
            masking = KubeFixtures.editMasking(),
            reveals = TestWriteAuthority().secretReveals,
        )
        try {
            val server = server()
            server.answer(ALLOWED)
            val cluster = tokenCluster(server)
            val session = own.sessionFactory.create(cluster)
            assertTrue(session.access.canI("team-a", AccessQuery("list", "", "pods")))
            session.close()
            val pool = (created.single() as OkHttpEngine).config.preconfigured!!.connectionPool
            assertEquals(1, pool.connectionCount(), "the closed session left its connection in the pool")

            own.connectionPool.closeAll()

            withTimeout(5.seconds) { while (pool.connectionCount() > 0) delay(20) }
        } finally {
            own.close()
        }
    }

    /**
     * Characterisation, not a test of this change: a call in flight at the lock ends with the session (the library's
     * client cancels it on close), it does not wait for the server's answer.
     */
    @Test
    fun aCallInFlightEndsWhenTheLockClosesItsSession() = runBlocking<Unit> {
        val server = server()
        server.enqueue(
            MockResponse.Builder().body(VERSION).addHeader("Content-Type", "application/json").headersDelay(30, TimeUnit.SECONDS).build(),
        )
        val session = gateway.sessionFactory.create(tokenCluster(server))
        val call = async(Dispatchers.IO) { session.summary.serverVersion() }
        withContext(Dispatchers.IO) { server.takeRequest() }
        session.close()
        gateway.connectionPool.closeAll()
        val result = withTimeout(5.seconds) { call.await() }
        assertIs<Outcome.Failure>(result)
    }
}
