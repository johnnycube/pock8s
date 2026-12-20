package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.KubeEngines
import io.github.johnnycube.kubekmp.client.platformDefault
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.transport.JvmClientIdentity
import io.github.johnnycube.kubekmp.transport.NoCredentialSource
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.forward.PortForwardState
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecEnd
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.FieldDescription
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldPosition
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LogEvent
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.exec.ExecProgress
import io.github.johnnycube.pock8s.domain.usecase.exec.OpenExecSession
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardStart
import io.github.johnnycube.pock8s.domain.usecase.portforward.StartPortForward
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assume.assumeTrue
import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.X509KeyManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The gateway against a real cluster: the throwaway k3d cluster `pock8s-test`, named by `POCK8S_IT_KUBECONFIG`.
 * Skipped when the variable is unset. Only a context named for that cluster is ever used, so a default kubeconfig
 * pointed at by mistake cannot reach another cluster.
 *
 * Covers the import of k3d's kubeconfig, trust on first use, a client certificate session and a token session (a
 * service account with the `view` role, created and removed here), a pod list and a change seen by a live list, and
 * field descriptions from the server's OpenAPI v3 schemas for a Deployment and for a CRD with two versions
 * (`openapi/gadget-crd.json`, installed and removed here, beside a namespace named by `POCK8S_IT_NAMESPACE_PREFIX`),
 * and the previous log of a crash-looping pod.
 */
class LiveClusterTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()

    /** The admin's writes for setup and cleanup: only the write channel compiles against kube-kmp's writes (M4-5). */
    private val adminWrites = KubectlAdmin(path, CONTEXT)
    private val vault = FakeCredentialVault()
    private var keyManager: X509KeyManager? = null
    private val documents = StoredDocuments()

    /** The app's one write authority, as its graph gives the gateway and the gate the same guard. */
    private val verifier = FakeReauthProofVerifier()
    private val authority = TestWriteAuthority(verifier = verifier, sha256 = { MessageDigest.getInstance("SHA-256").digest(it) })
    private val gateway = KubeGateway.create(
        GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser(), documents),
        clientKeys = { _ -> keyManager?.let { Outcome.Success(ClientKeyManager("pock8s-it", it)) } ?: Outcome.Failure(MISSING) },
        channels = KubeWriteChannels.forTests(authority.guard),
        masking = KubeFixtures.editMasking(),
        reveals = authority.secretReveals,
    )

    @AfterTest
    fun tearDown() {
        runBlocking { gateway.close() }
    }

    private fun kubeconfig(): String {
        assumeTrue("POCK8S_IT_KUBECONFIG is not set", path.isNotBlank())
        val file = File(path)
        assumeTrue("POCK8S_IT_KUBECONFIG names no file", file.isFile)
        val home = System.getProperty("user.home")
        check(file.canonicalPath != File(home, ".kube/config").canonicalPath) { "never the default kubeconfig" }
        return file.readText()
    }

    private suspend fun context(text: String): ContextPreview {
        val preview = (gateway.kubeconfigReader.read(KubeconfigSource(SecretValue(text))) as Outcome.Success).value
        return preview.contexts.single { it.contextName == CONTEXT }
    }

    /** k3d publishes the API on 0.0.0.0; the computer running the test reaches it on 127.0.0.1, which is in its SANs. */
    private suspend fun pinnedEndpoint(context: ContextPreview): Endpoint {
        val address = requireNotNull(context.serverAddress)
        val local = (ServerAddress.parse("https://127.0.0.1:${address.origin.port}") as ServerAddress.Parsed.Valid).address
        val endpoint = Endpoint(local, TlsMode.Verified(TrustRoots.CustomCa(requireNotNull(context.tls.caPem))))
        val probed = when (val result = gateway.connectionProbe.probe(endpoint)) {
            is Outcome.Success -> result.value
            is Outcome.Failure -> fail("probe failed: ${result.failure}")
        }
        // k3s refuses anonymous /version, so the probe proves the pinned handshake and leaves the version empty.
        assertTrue(probed.serverVersion == null || probed.serverVersion.orEmpty().startsWith("v1."), probed.toString())
        return endpoint.withPin(probed.caFingerprint)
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

    private fun cluster(endpoint: Endpoint, auth: AuthRef): ClusterConfig = Fixtures.cluster(id = "it", endpoint = endpoint, auth = auth)

    @Test
    fun importsK3dAndListsPodsWithTheClientCertificate() = runBlocking<Unit> {
        val context = context(kubeconfig())
        assertTrue(context.issues.any { it is ImportIssue.LoopbackServer }, "k3d's address is flagged")
        keyManager = keyManagerOf(assertIs<ImportedCredential.ClientCertificate>(context.credential))
        val ref = VaultRef.forCluster(Fixtures.cluster(id = "it").id, VaultRef.Purpose.CLIENT_CERTIFICATE)
        val session = gateway.sessionFactory.create(cluster(pinnedEndpoint(context), AuthRef.ClientCertificate(ref)))
        try {
            val pods = withTimeout(30.seconds) {
                session.resources.watchTable(PODS, NamespaceScope.Named("kube-system"), Selectors.None).first { it is ListState.Ready }
            }
            assertTrue(assertIs<ListState.Ready>(pods).table.rows.isNotEmpty(), "k3s runs pods in kube-system")
        } finally {
            session.close()
        }
    }

    @Test
    fun aTokenSessionSeesAChangeInALiveList() = runBlocking<Unit> {
        val context = context(kubeconfig())
        val identity = keyManagerOf(assertIs<ImportedCredential.ClientCertificate>(context.credential))
        val endpoint = pinnedEndpoint(context)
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
        try {
            val token = serviceAccountToken(admin)
            val ref = VaultRef.forCluster(Fixtures.cluster(id = "it").id, VaultRef.Purpose.TOKEN)
            vault.entries[ref] = VaultSecret.BearerToken(SecretValue(token))
            val session = gateway.sessionFactory.create(cluster(endpoint, AuthRef.Token(ref)))
            try {
                assertEquals("user:system:serviceaccount:default:$NAME", session.access.identity().value.substringBefore(";"))
                val states = session.resources.watchTable(CONFIG_MAPS, NamespaceScope.Named("default"), Selectors.None)
                withTimeout(30.seconds) { states.first { it is ListState.Ready } }
                val name = "pock8s-it-${System.nanoTime()}"
                adminWrites.create(CONFIG_MAP_REF.inNamespace("default"), configMap(name))
                try {
                    withTimeout(10.seconds) {
                        states.first { state -> state is ListState.Ready && state.table.rows.any { it.ref.name == name } }
                    }
                } finally {
                    adminWrites.delete(CONFIG_MAP_REF.obj(name, "default"))
                }
            } finally {
                session.close()
            }
        } finally {
            cleanUp(admin)
            admin.close()
            engines.close()
        }
    }

    /**
     * What a user sees in the detail's description sheet, against the real server: a Deployment's fields through
     * references and list items, a map entry, ObjectMeta, and a CRD's fields in the version the session shows, with
     * what its schema states. Only the schemas of a document are stored.
     */
    @Test
    fun describesFieldsOfADeploymentAndOfACrdItInstalls() = runBlocking<Unit> {
        val context = context(kubeconfig())
        val identity = keyManagerOf(assertIs<ImportedCredential.ClientCertificate>(context.credential))
        keyManager = identity
        val endpoint = pinnedEndpoint(context)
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
        val namespace = System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "schemas"
        val ref = VaultRef.forCluster(Fixtures.cluster(id = "it").id, VaultRef.Purpose.CLIENT_CERTIFICATE)
        val config = cluster(endpoint, AuthRef.ClientCertificate(ref))
        try {
            ignoreConflict { adminWrites.create(NAMESPACES.clusterWide(), namespaceObject(namespace)) }
            val crd = Json.parseToJsonElement(OpenApiFixtures.text("gadget-crd.json")).jsonObject
            ignoreConflict { adminWrites.create(CRDS.clusterWide(), KubeObject(crd)) }
            ignoreConflict { adminWrites.create(DEPLOYMENTS.inNamespace(namespace), deployment(namespace)) }

            val session = gateway.sessionFactory.create(config)
            try {
                val image = session.described(DEPLOYMENT_KIND, "spec.template.spec.containers[].image")
                assertEquals("v1", image.gvk.version)
                assertEquals("string", image.type)
                assertTrue(image.description.orEmpty().startsWith("Container image name."), image.description)
                val replicas = session.described(DEPLOYMENT_KIND, "spec.replicas")
                assertEquals("integer" to "int32", replicas.type to replicas.format)
                val label = session.described(DEPLOYMENT_KIND, "metadata.labels.app")
                assertEquals(FieldPosition.MAP_ENTRY, label.position)
                assertTrue(session.described(DEPLOYMENT_KIND, "metadata.name").description.orEmpty().startsWith("Name must be unique"))
            } finally {
                session.close()
            }
            val stored = assertNotNull(documents.entries["/openapi/v3/apis/apps/v1"], "the document is stored by its path")
            assertTrue(stored.etag.orEmpty().isNotEmpty(), "and under the server's hash")
            val text = stored.body.decodeToString()
            assertTrue(text.startsWith("{\"components\":{\"schemas\":{"), text.take(40))
            assertFalse("\"paths\"" in text || "securitySchemes" in text, "nothing but schemas is stored")

            // The server publishes a new CRD's schema a moment after the CRD is established; a new session sees it.
            val size = withTimeout(60.seconds) {
                var found: FieldDescription? = null
                while (found == null) {
                    val attempt = gateway.sessionFactory.create(config)
                    try {
                        val answer = attempt.schema.field(GADGET_KIND, OpenApiFixtures.path("spec.size"))
                        found = ((answer as? Outcome.Success)?.value as? FieldLookup.Described)?.description
                    } finally {
                        attempt.close()
                    }
                    if (found == null) delay(POLL_MILLIS)
                }
                found
            }
            ignoreConflict { adminWrites.create(GADGETS.inNamespace(namespace), gadget(namespace)) }
            assertEquals("v1", size.gvk.version, "the version the session shows, not v1alpha1")
            assertEquals("Number of parts.", size.description)
            assertEquals(Triple("integer", "1", true), Triple(size.type, size.default, size.required))

            val session2 = gateway.sessionFactory.create(config)
            try {
                val mode = session2.described(GADGET_KIND, "spec.mode")
                assertEquals(listOf("Fast", "Careful"), mode.enumValues)
                assertEquals("\"Careful\"", mode.default)
                assertTrue(session2.described(GADGET_KIND, "spec.serial").immutable)
                assertTrue(session2.described(GADGET_KIND, "spec.port").intOrString)
                val parts = session2.described(GADGET_KIND, "spec.parts")
                assertEquals(Triple("[]object", "map", listOf("name")), Triple(parts.type, parts.listType, parts.listMapKeys))
                assertTrue(session2.described(GADGET_KIND, "metadata.name").description.orEmpty().startsWith("Name must be unique"))
                val free = assertIs<FieldLookup.NotInSchema>(session2.lookup(GADGET_KIND, "spec.config.anything"))
                assertEquals(OpenApiFixtures.path("spec.config") to true, free.nearest to free.nearestKeepsUnknownFields)
            } finally {
                session2.close()
            }
        } finally {
            for (target in listOf(CRDS.obj(GADGET_CRD), NAMESPACES.obj(namespace))) {
                try {
                    adminWrites.delete(target)
                } catch (_: KubeException.Api) {
                    // Already gone.
                }
            }
            admin.close()
            engines.close()
        }
    }

    /**
     * The kubelet's "unable to retrieve container logs" answer through the session's log port: a pod that keeps crashing,
     * whose previous log is either the whole log of the instance before or, right after each crash and for about as long
     * as the back-off, [LogFailure.PreviousNotAvailableYet]; never a line with the kubelet's text. Polls once a second
     * until both were seen, at most three minutes. The pod runs `busybox:1.37`, which k3d has cached, in its own
     * namespace (`POCK8S_IT_NAMESPACE_PREFIX`, then `logs`), deleted at the end.
     */
    @Test
    fun thePreviousLogOfACrashLoopingContainerIsTheWholeLogOrNotAvailableYet() = runBlocking<Unit> {
        val context = context(kubeconfig())
        val identity = keyManagerOf(assertIs<ImportedCredential.ClientCertificate>(context.credential))
        keyManager = identity
        val endpoint = pinnedEndpoint(context)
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
        val namespace = System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "logs"
        val ref = VaultRef.forCluster(Fixtures.cluster(id = "it").id, VaultRef.Purpose.CLIENT_CERTIFICATE)
        try {
            ignoreConflict { adminWrites.create(NAMESPACES.clusterWide(), namespaceObject(namespace)) }
            ignoreConflict { adminWrites.create(POD_REF.inNamespace(namespace), looper(namespace)) }
            withTimeout(2.minutes) {
                while (restarts(admin.get(POD_REF.obj("looper", namespace))) < 1) delay(POLL_MILLIS)
            }
            val session = gateway.sessionFactory.create(cluster(endpoint, AuthRef.ClientCertificate(ref)))
            try {
                val source = LogSource(namespace, "looper", "app")
                var whole = 0
                var notYet = 0
                withTimeout(3.minutes) {
                    while (whole == 0 || notYet == 0) {
                        val events = session.logs.stream(source, LogRequest(follow = false, previous = true)).toList()
                        val lines = events.filterIsInstance<LogEvent.Line>().map { it.line.text }
                        when (val failure = (events.last() as? LogEvent.Failed)?.failure) {
                            null -> {
                                assertEquals(listOf("starting", "database unreachable"), lines)
                                whole++
                            }
                            LogFailure.PreviousNotAvailableYet -> {
                                assertTrue(lines.isEmpty(), "the kubelet's text is no line")
                                notYet++
                            }
                            else -> fail("unexpected $failure")
                        }
                        delay(1.seconds)
                    }
                }
            } finally {
                session.close()
            }
        } finally {
            try {
                adminWrites.delete(NAMESPACES.obj(namespace))
            } catch (_: KubeException.Api) {
                // Already gone.
            }
            admin.close()
            engines.close()
        }
    }

    /**
     * Backlog M4-4 against the real API server: a production cluster outside its write window gets nothing, a dry run
     * inside it leaves the object, and the confirmed delete takes it, after the five seconds every delete waits. Works
     * in a namespace of its own (`POCK8S_IT_NAMESPACE_PREFIX`, then `writes`), deleted at the end.
     */
    @Test
    fun aProductionWriteGoesOutOnlyInsideTheWindowAndADryRunLeavesTheObject() = runBlocking<Unit> {
        val context = context(kubeconfig())
        val identity = keyManagerOf(assertIs<ImportedCredential.ClientCertificate>(context.credential))
        keyManager = identity
        val endpoint = pinnedEndpoint(context)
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
        val namespace = System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "writes"
        val ref = VaultRef.forCluster(ClusterId("it"), VaultRef.Purpose.CLIENT_CERTIFICATE)
        val prod = Fixtures.cluster(
            id = "it",
            name = "prod-it",
            code = "PRD",
            environment = Environment.PRODUCTION,
            writePolicy = WritePolicy.WRITE_WINDOW,
            endpoint = endpoint,
            auth = AuthRef.ClientCertificate(ref),
        )
        try {
            ignoreConflict { adminWrites.create(NAMESPACES.clusterWide(), namespaceObject(namespace)) }
            ignoreConflict { adminWrites.create(CONFIG_MAP_REF.inNamespace(namespace), objectOf("v1", "ConfigMap", "target", namespace)) }
            val session = gateway.sessionFactory.create(prod)
            try {
                val clusters = authority.clusters.also { it.save(prod) }
                val sessions = FakeClusterSessions().apply { session(prod.id).writes.delegate = session.writes }
                val log = FakeActionLogStore()
                val gate = authority.writeGate(clusters, sessions, log, Clock.System, SequentialIds())
                val delete = ActionRequest(ActionVerb.DELETE, GroupKind.CONFIG_MAP, namespace, listOf("target"))

                assertEquals(WriteProgress.RequiresWriteWindow, gate(prod.id, delete, Confirmation.Typed("target")).last())
                admin.get(CONFIG_MAP_REF.obj("target", namespace))

                authority.openWriteWindow(prod.id, verifier.issue(ReauthPurpose.OpenWriteWindow(prod.id)))
                val preview = authority.previewWrite(clusters, sessions, log, Clock.System, SequentialIds())
                assertEquals(WriteProgress.Finished(WriteResult.Accepted(pending = false)), preview(prod.id, delete))
                admin.get(CONFIG_MAP_REF.obj("target", namespace))

                assertEquals(
                    WriteProgress.Finished(WriteResult.Accepted(pending = false)),
                    gate(prod.id, delete, Confirmation.Typed("target")).last(),
                )
                val gone = runCatching { admin.get(CONFIG_MAP_REF.obj("target", namespace)) }.exceptionOrNull()
                assertEquals(404, (gone as? KubeException.Api)?.code)
                assertEquals(listOf(true, false, false), log.entries.map { it.dryRun })
                assertEquals(
                    listOf(ActionOutcome.SUCCEEDED, ActionOutcome.STARTED, ActionOutcome.SUCCEEDED),
                    log.entries.map {
                        it.outcome
                    },
                )
            } finally {
                session.close()
            }
        } finally {
            try {
                adminWrites.delete(NAMESPACES.obj(namespace))
            } catch (_: KubeException.Api) {
                // Already gone.
            }
            admin.close()
            engines.close()
        }
    }

    /**
     * Backlog M5-3 against the real API server: a shell in a production pod opens only inside the write window and with
     * the pod's name typed, runs `sh` (busybox has no bash), sees its size and a resize, and its exit code comes back.
     * The pod runs `busybox:1.37` in a namespace of its own (`POCK8S_IT_NAMESPACE_PREFIX`, then `exec`), deleted at the
     * end.
     */
    @Test
    fun aShellOpensOnlyInsideTheWindowAndReportsItsSizeAndExitCode() = runBlocking<Unit> {
        val context = context(kubeconfig())
        val identity = keyManagerOf(assertIs<ImportedCredential.ClientCertificate>(context.credential))
        keyManager = identity
        val endpoint = pinnedEndpoint(context)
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
        val namespace = System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "exec"
        val ref = VaultRef.forCluster(ClusterId("it"), VaultRef.Purpose.CLIENT_CERTIFICATE)
        val prod = Fixtures.cluster(
            id = "it",
            name = "prod-it",
            code = "PRD",
            environment = Environment.PRODUCTION,
            writePolicy = WritePolicy.WRITE_WINDOW,
            endpoint = endpoint,
            auth = AuthRef.ClientCertificate(ref),
        )
        try {
            ignoreConflict { adminWrites.create(NAMESPACES.clusterWide(), namespaceObject(namespace)) }
            ignoreConflict { adminWrites.create(POD_REF.inNamespace(namespace), sleeper(namespace)) }
            withTimeout(2.minutes) {
                while (admin.get(POD_REF.obj("sleeper", namespace)).string("status", "phase") != "Running") delay(POLL_MILLIS)
            }
            val session = gateway.sessionFactory.create(prod)
            val shellScope = CoroutineScope(SupervisorJob())
            try {
                val sessions = FakeClusterSessions().apply { session(prod.id).exec.delegate = session.exec }
                val log = FakeActionLogStore()
                authority.clusters.save(prod)
                val gate = authority.writeGate(authority.clusters, sessions, log, Clock.System, SequentialIds())
                val open = OpenExecSession(gate)
                val target = ExecTarget(ObjectRef(GroupKind.POD, namespace, "sleeper"), "app")
                val size = TerminalSize(91, 27)

                // On production the container's name confirms a shell, not the pod's.
                val typed = Confirmation.Typed("app")
                assertEquals(ExecProgress.RequiresWriteWindow, open(prod.id, target, size, typed, shellScope).last())
                authority.openWriteWindow(prod.id, verifier.issue(ReauthPurpose.OpenWriteWindow(prod.id)))
                assertIs<ExecProgress.Rejected>(open(prod.id, target, size, Confirmation.Sheet(held = true), shellScope).last())
                assertIs<ExecProgress.Rejected>(open(prod.id, target, size, Confirmation.Typed("sleeper"), shellScope).last())

                val shell = assertIs<ExecProgress.Running>(open(prod.id, target, size, typed, shellScope).last()).connection
                val output = StringBuilder()
                val reader = shellScope.launch { shell.output.collect { output.append(it.decodeToString()) } }
                // The size goes with the request, but the server may apply it a moment later.
                delay(1.seconds)
                shell.write("stty size; echo sum=\$((6*7))\r".encodeToByteArray())
                withTimeout(30.seconds) { while ("sum=42" !in output) delay(POLL_MILLIS) }
                assertTrue("27 91" in output, output.toString())
                shell.resize(TerminalSize(100, 30))
                delay(1.seconds)
                shell.write("stty size; exit 3\r".encodeToByteArray())
                assertEquals(ExecEnd.Exited(3), withTimeout(30.seconds) { shell.awaitEnd() })
                reader.join()
                assertTrue("30 100" in output, output.toString())
                assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.SUCCEEDED), log.entries.map { it.outcome })
            } finally {
                shellScope.cancel()
                session.close()
            }
        } finally {
            try {
                adminWrites.delete(NAMESPACES.obj(namespace))
            } catch (_: KubeException.Api) {
                // Already gone.
            }
            admin.close()
            engines.close()
        }
    }

    /**
     * Backlog M5-4 against the real API server: a forward to a production pod starts only inside the write window and
     * with the pod's port typed, listens on `127.0.0.1`, carries an HTTP request to busybox's `httpd` in the pod and its
     * answer back, runs on after the window closes and stops with the lock. The pod runs in a namespace of its own (`POCK8S_IT_NAMESPACE_PREFIX`,
     * then `pf`), deleted at the end.
     */
    @Test
    fun aForwardStartsOnlyInsideTheWindowCarriesHttpAndOutlivesTheWindow() = runBlocking<Unit> {
        val context = context(kubeconfig())
        val identity = keyManagerOf(assertIs<ImportedCredential.ClientCertificate>(context.credential))
        keyManager = identity
        val endpoint = pinnedEndpoint(context)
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
        val namespace = System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "pf"
        val ref = VaultRef.forCluster(ClusterId("it"), VaultRef.Purpose.CLIENT_CERTIFICATE)
        val prod = Fixtures.cluster(
            id = "it",
            name = "prod-it",
            code = "PRD",
            environment = Environment.PRODUCTION,
            writePolicy = WritePolicy.WRITE_WINDOW,
            endpoint = endpoint,
            auth = AuthRef.ClientCertificate(ref),
        )
        try {
            ignoreConflict { adminWrites.create(NAMESPACES.clusterWide(), namespaceObject(namespace)) }
            ignoreConflict { adminWrites.create(POD_REF.inNamespace(namespace), webServer(namespace)) }
            withTimeout(2.minutes) {
                while (admin.get(POD_REF.obj("web", namespace)).string("status", "phase") != "Running") delay(POLL_MILLIS)
            }
            val session = gateway.sessionFactory.create(prod)
            val registryScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                // The gateway's port claims with the authority's guard, so the gate is that authority's too.
                val window = authority.window
                authority.clusters.save(prod)
                val sessions = FakeClusterSessions().apply { session(prod.id).portForward.delegate = session.portForward }
                val log = FakeActionLogStore()
                val gate = authority.writeGate(authority.clusters, sessions, log, Clock.System, SequentialIds())
                val forwards = PortForwards(TimeSource.Monotonic, registryScope.coroutineContext)
                val start = StartPortForward(gate, forwards)
                val target = PortForwardTarget(ObjectRef(GroupKind.POD, namespace, "web"), 8080)

                // The port in the pod is what a production forward asks to type.
                val typed = Confirmation.Typed("8080")
                assertEquals(PortForwardStart.RequiresWriteWindow, start(prod.id, target, typed).last())
                authority.openWriteWindow(prod.id, verifier.issue(ReauthPurpose.OpenWriteWindow(prod.id)))
                assertIs<PortForwardStart.Rejected>(start(prod.id, target, Confirmation.Sheet(held = true)).last())

                val active = assertIs<PortForwardStart.Active>(withTimeout(1.minutes) { start(prod.id, target, typed).last() })
                suspend fun fetch(): String = withContext(Dispatchers.IO) {
                    Socket(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), active.localPort).use { socket ->
                        socket.soTimeout = 30_000
                        socket.getOutputStream().apply {
                            write("GET /index.html HTTP/1.0\r\n\r\n".encodeToByteArray())
                            flush()
                        }
                        socket.getInputStream().readBytes().decodeToString()
                    }
                }
                fetch().let { answer -> assertTrue("hello-pf" in answer, answer) }
                assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.SUCCEEDED), log.entries.map { it.outcome })

                // The window guards the start only: the forward runs on after it closes, and ends with the lock.
                window.close(prod.id)
                delay(2.seconds)
                fetch().let { answer -> assertTrue("hello-pf" in answer, answer) }
                // stopAll returns with the state final, also when the forward's own end settles it on another thread
                // (seen here on 10 December 2026 before PortForwards was fixed; PortForwardsStopTest makes that race certain).
                forwards.stopAll(PortForwardStopReason.LOCKED)
                assertEquals(
                    PortForwardState.Stopped(PortForwardStopReason.LOCKED, active.localPort),
                    forwards.entries.value.single { it.id == active.id }.state,
                )
            } finally {
                registryScope.cancel()
                session.close()
            }
        } finally {
            try {
                adminWrites.delete(NAMESPACES.obj(namespace))
            } catch (_: KubeException.Api) {
                // Already gone.
            }
            admin.close()
            engines.close()
        }
    }

    /** busybox's `httpd` on port 8080, serving one page: something to forward to. */
    private fun webServer(namespace: String) = KubeObject(
        Json.parseToJsonElement(
            """
            {"apiVersion":"v1","kind":"Pod","metadata":{"name":"web","namespace":"$namespace"},
             "spec":{"terminationGracePeriodSeconds":0,"containers":[{"name":"app","image":"busybox:1.37",
               "imagePullPolicy":"IfNotPresent","ports":[{"name":"http","containerPort":8080}],
               "command":["sh","-c","echo hello-pf > /tmp/index.html && exec httpd -f -p 8080 -h /tmp"]}]}}
            """.trimIndent(),
        ).jsonObject,
    )

    /** Sleeps for an hour: a running container to open a shell in. */
    private fun sleeper(namespace: String) = KubeObject(
        Json.parseToJsonElement(
            """
            {"apiVersion":"v1","kind":"Pod","metadata":{"name":"sleeper","namespace":"$namespace"},
             "spec":{"terminationGracePeriodSeconds":0,"containers":[{"name":"app","image":"busybox:1.37",
               "imagePullPolicy":"IfNotPresent","command":["sleep","3600"]}]}}
            """.trimIndent(),
        ).jsonObject,
    )

    private fun restarts(pod: KubeObject): Long =
        (pod.arrayAt("status", "containerStatuses")?.firstOrNull() as? JsonObject)?.get("restartCount")?.jsonPrimitive?.longOrNull ?: 0

    /** Runs four seconds, then crashes, again and again: the back-off grows, and so does the window after each crash. */
    private fun looper(namespace: String) = KubeObject(
        Json.parseToJsonElement(
            """
            {"apiVersion":"v1","kind":"Pod","metadata":{"name":"looper","namespace":"$namespace"},
             "spec":{"terminationGracePeriodSeconds":0,"containers":[{"name":"app","image":"busybox:1.37",
               "imagePullPolicy":"IfNotPresent",
               "command":["sh","-c","echo starting; sleep 4; echo 'database unreachable' >&2; exit 1"]}]}}
            """.trimIndent(),
        ).jsonObject,
    )

    private suspend fun ManagedClusterSession.lookup(kind: GroupKind, path: String): FieldLookup =
        assertIs<Outcome.Success<FieldLookup>>(schema.field(kind, OpenApiFixtures.path(path))).value

    private suspend fun ManagedClusterSession.described(kind: GroupKind, path: String): FieldDescription =
        assertIs<FieldLookup.Described>(lookup(kind, path), path).description

    private fun namespaceObject(name: String) = KubeObject(
        buildJsonObject {
            put("apiVersion", "v1")
            put("kind", "Namespace")
            putJsonObject("metadata") { put("name", name) }
        },
    )

    /** No replicas, so nothing is pulled or scheduled: the object is there to be described, not to run. */
    private fun deployment(namespace: String) = KubeObject(
        Json.parseToJsonElement(
            """
            {"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"gadget-maker","namespace":"$namespace"},
             "spec":{"replicas":0,"selector":{"matchLabels":{"app":"gadget-maker"}},
               "template":{"metadata":{"labels":{"app":"gadget-maker"}},"spec":{"containers":[{"name":"main","image":"busybox"}]}}}}
            """.trimIndent(),
        ).jsonObject,
    )

    private fun gadget(namespace: String) = KubeObject(
        Json.parseToJsonElement(
            """
            {"apiVersion":"${OpenApiFixtures.GADGET_GROUP}/v1","kind":"P02FieldsGadget",
             "metadata":{"name":"blue","namespace":"$namespace"},
             "spec":{"size":2,"serial":"A-1","config":{"anything":true}}}
            """.trimIndent(),
        ).jsonObject,
    )

    /** A service account with the `view` role and its long-lived token, created with the admin client. */
    private suspend fun serviceAccountToken(admin: KubeClient): String {
        ignoreConflict { adminWrites.create(SERVICE_ACCOUNTS.inNamespace("default"), objectOf("v1", "ServiceAccount", NAME, "default")) }
        ignoreConflict {
            adminWrites.create(
                CLUSTER_ROLE_BINDINGS.clusterWide(),
                KubeObject(
                    buildJsonObject {
                        put("apiVersion", "rbac.authorization.k8s.io/v1")
                        put("kind", "ClusterRoleBinding")
                        putJsonObject("metadata") { put("name", NAME) }
                        putJsonObject("roleRef") {
                            put("apiGroup", "rbac.authorization.k8s.io")
                            put("kind", "ClusterRole")
                            put("name", "view")
                        }
                        putJsonArray("subjects") {
                            add(
                                buildJsonObject {
                                    put("kind", "ServiceAccount")
                                    put("name", NAME)
                                    put("namespace", "default")
                                },
                            )
                        }
                    },
                ),
            )
        }
        ignoreConflict {
            adminWrites.create(
                SECRETS.inNamespace("default"),
                KubeObject(
                    buildJsonObject {
                        put("apiVersion", "v1")
                        put("kind", "Secret")
                        put("type", "kubernetes.io/service-account-token")
                        putJsonObject("metadata") {
                            put("name", NAME)
                            put("namespace", "default")
                            putJsonObject("annotations") { put("kubernetes.io/service-account.name", NAME) }
                        }
                    },
                ),
            )
        }
        // The token controller fills the Secret shortly after it is created.
        return withTimeout(30.seconds) {
            var token: String? = null
            while (token == null) {
                val data = admin.get(SECRETS.obj(NAME, "default")).raw["data"] as? JsonObject
                token = (data?.get("token") as? JsonPrimitive)?.content?.let { Base64.getDecoder().decode(it).decodeToString() }
                if (token == null) delay(POLL_MILLIS)
            }
            token
        }
    }

    private suspend fun cleanUp(admin: KubeClient) {
        for (target in listOf(SECRETS.obj(NAME, "default"), SERVICE_ACCOUNTS.obj(NAME, "default"), CLUSTER_ROLE_BINDINGS.obj(NAME))) {
            try {
                adminWrites.delete(target)
            } catch (_: KubeException.Api) {
                // Already gone.
            }
        }
    }

    private suspend fun ignoreConflict(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: KubeException.Api) {
            if (error.code != CONFLICT) throw error
        }
    }

    private fun objectOf(apiVersion: String, kind: String, name: String, namespace: String) = KubeObject(
        buildJsonObject {
            put("apiVersion", apiVersion)
            put("kind", kind)
            putJsonObject("metadata") {
                put("name", name)
                put("namespace", namespace)
            }
        },
    )

    private fun configMap(name: String) = KubeObject(
        objectOf("v1", "ConfigMap", name, "default").raw.let { raw ->
            JsonObject(raw + ("data" to buildJsonObject { put("written-by", "pock8s live test") }))
        },
    )

    private companion object {
        const val CONTEXT = "k3d-pock8s-test"
        const val NAME = "pock8s-it"
        const val CONFLICT = 409
        const val POLL_MILLIS = 500L
        val MISSING = io.github.johnnycube.pock8s.domain.model.KubeFailure.Unexpected("no client key")
        val VERBS = setOf("get", "list", "watch")
        val PODS = ResourceType(GroupVersionKind(GroupKind("", "Pod"), "v1"), "pods", namespaced = true, verbs = VERBS)
        val CONFIG_MAPS = ResourceType(GroupVersionKind(GroupKind("", "ConfigMap"), "v1"), "configmaps", namespaced = true, verbs = VERBS)
        val CONFIG_MAP_REF = ResourceRef(GroupVersionResource("", "v1", "configmaps"), namespaced = true)
        val SECRETS = ResourceRef(GroupVersionResource("", "v1", "secrets"), namespaced = true)
        val SERVICE_ACCOUNTS = ResourceRef(GroupVersionResource("", "v1", "serviceaccounts"), namespaced = true)
        val CLUSTER_ROLE_BINDINGS =
            ResourceRef(GroupVersionResource("rbac.authorization.k8s.io", "v1", "clusterrolebindings"), namespaced = false)
        val NAMESPACES = ResourceRef(GroupVersionResource("", "v1", "namespaces"), namespaced = false)
        val POD_REF = ResourceRef(GroupVersionResource("", "v1", "pods"), namespaced = true)
        val DEPLOYMENTS = ResourceRef(GroupVersionResource("apps", "v1", "deployments"), namespaced = true)
        val CRDS = ResourceRef(GroupVersionResource("apiextensions.k8s.io", "v1", "customresourcedefinitions"), namespaced = false)
        val GADGETS = ResourceRef(GroupVersionResource(OpenApiFixtures.GADGET_GROUP, "v1", "p02-fields-gadgets"), namespaced = true)
        const val GADGET_CRD = "p02-fields-gadgets.${OpenApiFixtures.GADGET_GROUP}"
        val DEPLOYMENT_KIND = GroupKind("apps", "Deployment")
        val GADGET_KIND = OpenApiFixtures.GADGET.groupKind
    }
}

/** What the gateway stores across sessions, kept in memory to be looked at. */
private class StoredDocuments : ApiDocumentCache {
    val entries: MutableMap<String, ApiDocument> = java.util.concurrent.ConcurrentHashMap()

    override suspend fun get(cluster: ClusterId, path: String): ApiDocument? = entries[path]

    override suspend fun put(cluster: ClusterId, path: String, etag: String?, body: ByteArray) {
        entries[path] = ApiDocument(etag, body)
    }
}
