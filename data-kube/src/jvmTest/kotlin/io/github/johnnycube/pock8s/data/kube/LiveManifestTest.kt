package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PreparedManifest
import io.github.johnnycube.pock8s.domain.model.SealedValues
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.ServerFieldsRemoved
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.testing.EditRequests
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.StandardFixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.edit.ApplyEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.EditOpening
import io.github.johnnycube.pock8s.domain.usecase.edit.EditPreview
import io.github.johnnycube.pock8s.domain.usecase.edit.PreviewEdit
import io.github.johnnycube.pock8s.domain.usecase.manifest.ApplyManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.LeaveFieldsToOwners
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestApplying
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestPreview
import io.github.johnnycube.pock8s.domain.usecase.manifest.PreviewManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.RemoveServerFields
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Protocol
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assume.assumeTrue
import java.io.File
import java.net.InetAddress
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * The apply of a manifest (M4-8 step A5) against the throwaway k3d cluster `pock8s-test` named by `POCK8S_IT_KUBECONFIG`,
 * as the other live tests reach it: skipped when the variable is unset, never the default kubeconfig, only the context of
 * that cluster, kubectl on the path for the setup ([KubectlAdmin]). Each test works in namespaces of its own,
 * `POCK8S_IT_NAMESPACE_PREFIX` (default `pock8s-it-`) plus `mf-` and its subject, deleted at the end with every
 * cluster-scoped object it made (policies, bindings, a webhook configuration, CRDs, cluster role bindings), each named
 * after its namespace.
 *
 * The app's pipeline runs as in the app: the gateway's sessions (the manifest port, the edit port, the write channel, on
 * kube-kmp's client and OkHttp engine) under the domain's use cases (`ReadManifest`, `PrepareManifest`,
 * `PreviewManifest`, `ForceManifest`, `LeaveFieldsToOwners`, `ApplyManifest`) and the guard's receipt. The sessions' server
 * is a [CapturingProxy] in front of the cluster with a service account's token: it records what reached the cluster, can
 * drop an answer, and can run a step between the channel's read and its apply.
 *
 * The refusals each test meets are printed as `A5 evidence:` lines with the server's text as the proxy saw it, and each
 * refusal has a control next to it that passes. The webhook test needs `POCK8S_IT_WEBHOOK_HOST`, an address of this
 * computer that the cluster's API server reaches (for k3d, the gateway of its docker network, `172.26.0.1` on one
 * laptop); it serves the webhook from this test there and is skipped without it.
 */
class LiveManifestTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()
    private val prefix = "$SUITE-"
    private val webhookHost = System.getenv("POCK8S_IT_WEBHOOK_HOST").orEmpty()

    private val admin = KubectlAdmin(path, CONTEXT)
    private val vault = FakeCredentialVault()

    /** What each test made, undone in reverse at the end. */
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

    private fun live(block: suspend CoroutineScope.() -> Unit) = runBlocking<Unit> { withTimeout(6.minutes) { block() } }

    /** The cluster's address on this computer and its CA, read from the test's kubeconfig. */
    private suspend fun cluster(): Pair<String, String> {
        assumeTrue("POCK8S_IT_KUBECONFIG is not set", path.isNotBlank())
        val file = File(path)
        assumeTrue("POCK8S_IT_KUBECONFIG names no file", file.isFile)
        check(file.canonicalPath != File(System.getProperty("user.home"), ".kube/config").canonicalPath) { "never the default kubeconfig" }
        val reader = gatewayFor(TestWriteAuthority(sha256 = SHA256)).kubeconfigReader
        val preview = (reader.read(KubeconfigSource(SecretValue(file.readText()))) as Outcome.Success).value
        val context = preview.contexts.single { it.contextName == CONTEXT }
        // k3d publishes the API on 0.0.0.0; this computer reaches it on 127.0.0.1, which is in its SANs.
        return "https://127.0.0.1:${requireNotNull(context.serverAddress).origin.port}" to requireNotNull(context.tls.caPem)
    }

    private fun gatewayFor(authority: TestWriteAuthority): KubeGateway = KubeGateway.create(
        GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser()),
        clientKeys = { _ -> Outcome.Failure(KubeFailure.Unexpected("no client key")) },
        channels = KubeWriteChannels.forTests(authority.guard),
        masking = KubeFixtures.editMasking(),
        reveals = authority.secretReveals,
    ).also { gateway -> closing += { gateway.close() } }

    /** One namespace on the cluster, reached through a [CapturingProxy], and the apply pipeline over the gateway's sessions. */
    private inner class Rig(val namespace: String, val authority: TestWriteAuthority, private val http1: Boolean) {
        lateinit var proxy: CapturingProxy
        private lateinit var endpoint: Endpoint
        val gateway = gatewayFor(authority)
        val sessions = LiveSessions()
        val log = FakeActionLogStore()
        val gate = authority.writeGate(authority.clusters, sessions, log, Clock.System, SequentialIds())
        val previewWrite = authority.previewWrite(authority.clusters, sessions, log, Clock.System, SequentialIds())
        private val plan = PlanWrite(authority.clusters, authority.guard)
        private val readManifest = authority.readManifest(sessions)
        private val sealManifest = authority.sealManifest(sessions)
        private val prepareManifest = authority.prepareManifest(sessions)
        private val previewManifest = PreviewManifest(previewWrite, plan)
        val forceManifest = authority.forceManifest(previewWrite, plan)
        private val applyManifest = ApplyManifest(gate, sessions)
        val leave = LeaveFieldsToOwners(sessions)
        val removeServerFields = RemoveServerFields(sessions)
        val openEdit = authority.openEdit(sessions)
        val prepareEdit = authority.prepareEdit(sessions)
        val previewEdit = PreviewEdit(previewWrite, plan, authority.editFloors)
        val applyEdit = ApplyEdit(gate)

        suspend fun start(): Rig {
            val (origin, caPem) = cluster()
            if (swept.compareAndSet(false, true)) admin.sweep(SUITE)
            namespace(namespace)
            proxy = CapturingProxy(origin, caPem)
            val root = HeldCertificate.Builder().certificateAuthority(0).commonName("pock8s-a5-proxy-ca").ecdsa256().build()
            val leaf = HeldCertificate.Builder().commonName("127.0.0.1").addSubjectAlternativeName("127.0.0.1")
                .signedBy(root).ecdsa256().build()
            val server = MockWebServer().apply {
                useHttps(HandshakeCertificates.Builder().heldCertificate(leaf, root.certificate).build().sslSocketFactory())
                dispatcher = proxy
                if (http1) protocols = listOf(Protocol.HTTP_1_1)
                start(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0)
            }
            closing += {
                server.close()
                proxy.close()
            }
            endpoint = Endpoint(address("https://127.0.0.1:${server.port}"), TlsMode.Verified(TrustRoots.CustomCa(root.certificatePem())))
            return this
        }

        /** A namespace of this rig's, deleted at the end. */
        suspend fun namespace(name: String, labels: Map<String, String> = emptyMap()) {
            admin.applyAny(
                """{"apiVersion":"v1","kind":"Namespace",""" +
                    """"metadata":{"name":"$name","labels":${json(labels + (KubectlAdmin.IT_LABEL to SUITE))}}}""",
            )
            closing += { admin.run("delete", "namespace", name, "--ignore-not-found", "--wait=false") }
        }

        /**
         * A service account [name] of this namespace with [rules] in a Role of its own, or bound to the cluster role
         * [clusterRole] in this namespace (`cluster-admin` cluster-wide, for the tests that write cluster-scoped kinds),
         * and a token of it.
         */
        suspend fun account(name: String, rules: String? = null, clusterRole: String? = null): String {
            admin.applyAny("""{"apiVersion":"v1","kind":"ServiceAccount","metadata":{"name":"$name","namespace":"$namespace"}}""")
            val subject = """[{"kind":"ServiceAccount","name":"$name","namespace":"$namespace"}]"""
            if (rules != null) {
                admin.applyAny(
                    """{"apiVersion":"$RBAC/v1","kind":"Role","metadata":{"name":"$name","namespace":"$namespace"},"rules":$rules}""",
                )
                admin.applyAny(
                    """{"apiVersion":"$RBAC/v1","kind":"RoleBinding","metadata":{"name":"$name","namespace":"$namespace"},""" +
                        """"roleRef":{"apiGroup":"$RBAC","kind":"Role","name":"$name"},"subjects":$subject}""",
                )
            }
            if (clusterRole == CLUSTER_ADMIN) {
                val binding = "$namespace-$name"
                admin.applyAny(
                    """{"apiVersion":"$RBAC/v1","kind":"ClusterRoleBinding",""" +
                        """"metadata":{"name":"$binding","labels":{${KubectlAdmin.itLabel(SUITE)}}},""" +
                        """"roleRef":{"apiGroup":"$RBAC","kind":"ClusterRole","name":"$clusterRole"},"subjects":$subject}""",
                )
                closing += { admin.run("delete", "clusterrolebinding", binding, "--ignore-not-found") }
            } else if (clusterRole != null) {
                admin.applyAny(
                    """{"apiVersion":"$RBAC/v1","kind":"RoleBinding","metadata":{"name":"$name-$clusterRole","namespace":"$namespace"},""" +
                        """"roleRef":{"apiGroup":"$RBAC","kind":"ClusterRole","name":"$clusterRole"},"subjects":$subject}""",
                )
            }
            return admin.token(namespace, name)
        }

        /** A Lab (or production) registration of the proxied server with [token], saved and with a live session. */
        suspend fun register(id: String, token: String, environment: Environment = Environment.LAB): ClusterConfig {
            val tokenRef = VaultRef.forCluster(ClusterId(id), VaultRef.Purpose.TOKEN)
            vault.entries[tokenRef] = VaultSecret.BearerToken(SecretValue(token))
            val config = if (environment == Environment.PRODUCTION) {
                Fixtures.cluster(id, "prod-$id", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW, endpoint, AuthRef.Token(tokenRef))
            } else {
                Fixtures.cluster(id, "lab-$id", "LAB", Environment.LAB, WritePolicy.OPEN, endpoint, AuthRef.Token(tokenRef))
            }
            authority.clusters.save(config)
            val session = gateway.sessionFactory.create(config)
            closing += { session.close() }
            sessions.put(config.id, session)
            return config
        }

        suspend fun read(cluster: ClusterConfig, text: String, default: String? = namespace): ManifestReading =
            assertIs<Outcome.Success<ManifestReading>>(readManifest(cluster.id, text, default), "read").value

        /**
         * [text] as the apply screen takes it in (M4-8 A6): its Secrets' values sealed, then read with the seal. Fails when
         * a value of [values] is still in the sealed text or a document's, naming it by its place in [values] only.
         */
        suspend fun sealed(cluster: ClusterConfig, text: String, values: List<String>): ManifestReading {
            val sealing = assertIs<Outcome.Success<ManifestSealing>>(sealManifest(cluster.id, text), "seal").value
            val sealed = assertIs<ManifestSealing.Sealed>(sealing, "sealed")
            val reading = assertIs<Outcome.Success<ManifestReading>>(
                readManifest(cluster.id, sealed.text, namespace, sealed.sealed),
                "read",
            ).value
            val texts = listOf(sealed.text) + reading.documents.map { it.text } + reading.documents.map { "$it" } + "$reading"
            values.forEachIndexed { index, value -> assertTrue(texts.none { value in it }, "entered value $index in a text") }
            return reading
        }

        /** [text] sealed as the apply screen takes it in, without reading it: the text with tokens, and its seal. */
        suspend fun sealing(cluster: ClusterConfig, text: String): ManifestSealing.Sealed =
            assertIs<ManifestSealing.Sealed>(
                assertIs<Outcome.Success<ManifestSealing>>(sealManifest(cluster.id, text), "seal").value,
                "sealed",
            )

        /** [text], which holds the tokens of [seal], read with it, as the screen reads its editor's text. */
        suspend fun readSealed(cluster: ClusterConfig, text: String, seal: SealedValues?): ManifestReading =
            assertIs<Outcome.Success<ManifestReading>>(readManifest(cluster.id, text, namespace, seal), "read").value

        suspend fun prepare(cluster: ClusterConfig, document: ManifestDocument): ManifestPreparation = prepareManifest(cluster.id, document)

        suspend fun prepared(cluster: ClusterConfig, document: ManifestDocument): PreparedManifest {
            val prepared = prepare(cluster, document)
            return assertIs<ManifestPreparation.Ready>(prepared, "prepare ${document.target}: $prepared").manifest
        }

        /** The one document of [text], prepared. */
        suspend fun single(cluster: ClusterConfig, text: String): PreparedManifest =
            prepared(cluster, read(cluster, text).documents.single())

        suspend fun preview(cluster: ClusterConfig, manifest: PreparedManifest): ManifestPreview = previewManifest(cluster.id, manifest)

        suspend fun ready(cluster: ClusterConfig, manifest: PreparedManifest): ManifestPreview.Ready {
            val preview = preview(cluster, manifest)
            return assertIs<ManifestPreview.Ready>(preview, "dry run of ${manifest.ref}: $preview")
        }

        suspend fun apply(
            cluster: ClusterConfig,
            ready: ManifestPreview.Ready,
            confirmation: Confirmation = confirmed(ready),
        ): ManifestApplying = applyManifest(cluster.id, ready, confirmation).last()

        /** The digest the action log keeps for the [dryRun] apply of [name], the last one. */
        fun loggedDigest(name: String, dryRun: Boolean): String {
            val row = log.entries.last {
                it.names == listOf(name) && it.dryRun == dryRun && it.verb == ActionVerb.APPLY && "sha256=" in it.detail.orEmpty()
            }
            return requireNotNull(Regex("sha256=([0-9a-f]{64})").find(row.detail.orEmpty())).groupValues[1]
        }

        /** The writes that reached the cluster since [from], the applies only (no reviews). */
        fun patchesSince(from: Int): List<CapturingProxy.Write> = proxy.writes().drop(from).filter { it.method == "PATCH" }

        suspend fun data(name: String): Map<String, String> = admin.json(CONFIG_MAPS.obj(name, namespace)).stringMap("data")

        /** `manager (operation)` of each entry of [name]'s `managedFields` that holds the data key [key]. */
        suspend fun owners(name: String, key: String): List<String> {
            val ran = admin.run("get", "configmap", name, "--namespace", namespace, "-o", "json", "--show-managed-fields")
            val entries = (KubeObject.parse(ran.output).raw["metadata"] as JsonObject)["managedFields"] as JsonArray
            return entries.map { it as JsonObject }.filter { "\"f:$key\"" in it["fieldsV1"].toString() }
                .map { "${(it["manager"] as JsonPrimitive).content} (${(it["operation"] as JsonPrimitive).content})" }
        }
    }

    /**
     * The rig of the test [subject]. With [http1] the proxy speaks HTTP/1.1 only: its dropped answer
     * ([CapturingProxy.dropNextWriteAnswer]) closes the connection, which over HTTP/2 left the stream answered.
     */
    private suspend fun rig(
        subject: String,
        authority: TestWriteAuthority = TestWriteAuthority(sha256 = SHA256),
        http1: Boolean = false,
    ): Rig = Rig(prefix + subject, authority, http1).start()

    /** The confirmation the friction of [ready] asks for, made as `ui-kit`'s `DiffConfirmation` makes it, with its receipt. */
    private fun confirmed(ready: EditPreview.Ready): Confirmation = when (val friction = ready.friction) {
        is Friction.DiffConfirm -> Confirmation.DiffAccepted(ready.receipt, held = friction.holdToConfirm)
        is Friction.TypedConfirmation -> Confirmation.Typed(friction.text, ready.receipt)
        else -> fail("an edit asks for the diff or the name, not $friction")
    }

    private fun confirmed(ready: ManifestPreview.Ready): Confirmation = when (val friction = ready.friction) {
        is Friction.DiffConfirm -> Confirmation.DiffAccepted(ready.receipt, held = friction.holdToConfirm)
        is Friction.TypedConfirmation -> Confirmation.Typed(friction.text, ready.receipt)
        else -> fail("an apply asks for the diff or the name, not $friction")
    }

    /**
     * Design 11.2 live cases 1 and 2. A new ConfigMap: the dry run and the apply reach the cluster as one server-side apply
     * each, of the same bytes, whose SHA-256 the action log keeps for each row, without a `resourceVersion`, after the
     * channel's read of the object; the server answers the apply that creates with 201. `pock8s` (Apply) owns its fields.
     * Then the same manifest with one key changed and one dropped: an existing object, its `resourceVersion` in the body,
     * the diff names both, the dropped key is pruned, the server answers 200.
     */
    @Test
    fun aNewThenAnExistingObjectAreDryRunAndAppliedAsTheBytesTheLogHashes() = live {
        val rig = rig("bytes")
        val lab = rig.register("mfbytes", rig.account("editor", clusterRole = "edit"))
        val text = configMap("settings", data = mapOf("keep" to "one", "drop" to "two", "change" to "grüße \"three\""))
        val manifest = rig.single(lab, text)
        assertTrue(manifest.isNew)
        val ready = rig.ready(lab, manifest)
        assertEquals(Friction.DiffConfirm(holdToConfirm = false), ready.friction)
        val paths = ready.diff.entries.map { it.path.dotted() }
        assertEquals(setOf("data.keep", "data.drop", "data.change"), paths.filter { it.startsWith("data.") }.toSet())
        val dryRun = rig.proxy.writes().single()
        assertEquals("PATCH", dryRun.method)
        assertEquals("/api/v1/namespaces/${rig.namespace}/configmaps/settings", dryRun.path)
        val query = dryRun.query.sortedBy { it.first }
        assertEquals(listOf("dryRun" to "All", "fieldManager" to "pock8s", "fieldValidation" to "Strict"), query)
        assertEquals("application/apply-patch+yaml", dryRun.contentType?.substringBefore(';'))
        assertEquals(null, metadataOf(dryRun.body)["resourceVersion"], "a new object's body has no version")
        assertEquals(hex(SHA256(dryRun.body)), rig.loggedDigest("settings", dryRun = true))
        val read = "GET /api/v1/namespaces/${rig.namespace}/configmaps/settings"
        val requests = rig.proxy.requests()
        val sentAt = requests.indexOfLast { it.startsWith("PATCH ") }
        assertTrue(requests.indexOf(read) in 0 until sentAt, "the channel read before the dry run: $requests")

        val applied = assertIs<ManifestApplying.Applied>(rig.apply(lab, ready))
        assertFalse(applied.appearedSincePreview)
        val send = rig.proxy.writes().last()
        assertEquals(2, rig.proxy.writes().size)
        assertEquals(listOf("fieldManager" to "pock8s", "fieldValidation" to "Strict"), send.query.sortedBy { it.first })
        assertContentEquals(dryRun.body, send.body, "the apply sent exactly the bytes of the dry run")
        assertEquals(hex(SHA256(send.body)), rig.loggedDigest("settings", dryRun = false))
        println("A5 evidence: a server-side apply that creates is answered ${send.answered}")
        assertEquals(201, send.answered)
        assertEquals(mapOf("keep" to "one", "drop" to "two", "change" to "grüße \"three\""), rig.data("settings"))
        assertEquals(listOf("pock8s (Apply)"), rig.owners("settings", "keep"))

        val second = configMap("settings", data = mapOf("keep" to "one", "change" to "four"))
        val existing = rig.single(lab, second)
        assertFalse(existing.isNew)
        val version = admin.json(CONFIG_MAPS.obj("settings", rig.namespace)).resourceVersion
        val changed = rig.ready(lab, existing)
        assertEquals(setOf("data.change", "data.drop"), changed.diff.entries.map { it.path.dotted() }.toSet())
        assertEquals(null, changed.diff.entries.single { it.path.dotted() == "data.drop" }.after, "the diff says the key goes")
        val versioned = rig.proxy.writes().last()
        assertEquals(JsonPrimitive(version), metadataOf(versioned.body)["resourceVersion"])
        assertIs<ManifestApplying.Applied>(rig.apply(lab, changed))
        assertContentEquals(versioned.body, rig.proxy.writes().last().body)
        assertEquals(200, rig.proxy.writes().last().answered)
        assertEquals(mapOf("keep" to "one", "change" to "four"), rig.data("settings"), "the dropped key was pruned")
    }

    /**
     * Design 11.2 live case 3. kubectl created one key (`kubectl-create`, Update) and a second manager applied another
     * (`pock8s-it-other`, Apply). The dry run of a manifest that sets both is a field-manager conflict that names each
     * field and owner, every field named (the API server's 409 names each one); Leave takes both out of the text and the
     * new dry run passes, their values stay theirs. Force runs its own dry run with `force=true`, at T3: the diff alone is
     * refused, the typed name sends, and `pock8s` owns the fields after.
     */
    @Test
    fun aFieldManagerConflictNamesItsOwnersAndLeaveOrForceResolvesIt() = live {
        val rig = rig("conflict")
        val lab = rig.register("mfconflict", rig.account("editor", clusterRole = "edit"))
        admin.create(CONFIG_MAPS.inNamespace(rig.namespace), parse(configMapJson(rig.namespace, "owned", mapOf("created" to "kubectl"))))
        admin.serverSideApply(rig.namespace, configMapJson(rig.namespace, "owned", mapOf("other" to "theirs")), "pock8s-it-other")
        val text = configMap("owned", data = mapOf("created" to "mine", "other" to "mine", "own" to "mine"))
        val conflict = assertIs<ManifestPreview.Conflict>(rig.preview(lab, rig.single(lab, text))).conflict
        println("A5 evidence: field-manager conflict ${rig.proxy.writes().last().answered}: ${rig.proxy.writes().last().answer}")
        println("A5 evidence: the conflict as the app holds it: ${conflict.owned}")
        val owners = conflict.owned.map { it.field to it.manager }.toSet()
        assertEquals(setOf(".data.created" to "kubectl-create", ".data.other" to "pock8s-it-other"), owners)

        val left = assertIs<Outcome.Success<io.github.johnnycube.pock8s.domain.model.FieldsLeft>>(rig.leave(lab.id, conflict)).value
        assertTrue(left.unplaced.isEmpty(), "${left.unplaced}")
        assertFalse("created:" in left.text || "other:" in left.text, left.text)
        val afterLeave = rig.ready(lab, rig.single(lab, left.text))
        assertIs<ManifestApplying.Applied>(rig.apply(lab, afterLeave))
        assertEquals(mapOf("created" to "kubectl", "other" to "theirs", "own" to "mine"), rig.data("owned"))

        val taking = configMap("owned", data = mapOf("created" to "forced", "other" to "forced", "own" to "mine"))
        val second = assertIs<ManifestPreview.Conflict>(rig.preview(lab, rig.single(lab, taking))).conflict
        val forced = assertIs<ManifestPreview.Ready>(rig.forceManifest(lab.id, second))
        assertTrue(forced.forced)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, forced.tier)
        assertEquals("owned", assertIs<Friction.TypedConfirmation>(forced.friction).text)
        assertEquals(second.owned.toSet(), forced.takesOver.toSet())
        assertEquals("true", rig.proxy.writes().last().query.toMap()["force"], "Force ran its own dry run with force")
        val tapped = assertIs<ManifestApplying.Ended>(rig.apply(lab, forced, Confirmation.DiffAccepted(forced.receipt, held = true)))
        assertIs<WriteProgress.Rejected>(tapped.progress)
        assertEquals("kubectl", rig.data("owned")["created"], "the diff alone does not force")
        assertIs<ManifestApplying.Applied>(rig.apply(lab, forced, Confirmation.Typed("owned", forced.receipt)))
        assertEquals("true", rig.proxy.writes().last().query.toMap()["force"])
        assertEquals(mapOf("created" to "forced", "other" to "forced", "own" to "mine"), rig.data("owned"))
        for (key in listOf("created", "other")) assertEquals(listOf("pock8s (Apply)"), rig.owners("owned", key))
    }

    /**
     * Design 11.2 live cases 4 and 5. Stale: a client-side `kubectl apply` changes the object between the review and the
     * confirmation; the apply is a stale 409 and changes nothing; a new review applies. Exists now: an object created by
     * kubectl after the manifest was prepared is found by the channel's read, at the dry run and at the apply, and
     * nothing is sent. Appeared since the preview: one created between the channel's read and its apply (made by the
     * proxy as the read's answer passes) is applied over, and the answer's managers say so; the server answers 200.
     */
    @Test
    fun aStaleApplyChangesNothingAndANewObjectThatAppearsIsNeverTakenUnseen() = live {
        val rig = rig("stale")
        val lab = rig.register("mfstale", rig.account("editor", clusterRole = "edit"))
        assertIs<ManifestApplying.Applied>(rig.apply(lab, rig.ready(lab, rig.single(lab, configMap("shared", data = mapOf("a" to "1"))))))
        val reviewed = rig.ready(lab, rig.single(lab, configMap("shared", data = mapOf("a" to "2"))))
        admin.apply(rig.namespace, configMapJson(rig.namespace, "shared", mapOf("b" to "kubectl")))
        assertEquals(ManifestApplying.Stale, rig.apply(lab, reviewed))
        assertEquals(409, rig.proxy.writes().last().answered)
        println("A5 evidence: stale apply ${rig.proxy.writes().last().answer}")
        assertEquals(mapOf("a" to "1", "b" to "kubectl"), rig.data("shared"))
        assertIs<ManifestApplying.Applied>(rig.apply(lab, rig.ready(lab, rig.single(lab, configMap("shared", data = mapOf("a" to "2"))))))
        assertEquals(mapOf("a" to "2", "b" to "kubectl"), rig.data("shared"))

        // Exists now, at the dry run and at the apply.
        val early = rig.single(lab, configMap("early", data = mapOf("mine" to "1")))
        admin.create(CONFIG_MAPS.inNamespace(rig.namespace), parse(configMapJson(rig.namespace, "early", mapOf("theirs" to "1"))))
        var writes = rig.proxy.writes().size
        assertEquals(ManifestPreview.ExistsNow, rig.preview(lab, early))
        assertTrue(rig.patchesSince(writes).isEmpty(), "nothing was sent")
        val late = rig.ready(lab, rig.single(lab, configMap("late", data = mapOf("mine" to "1"))))
        admin.create(CONFIG_MAPS.inNamespace(rig.namespace), parse(configMapJson(rig.namespace, "late", mapOf("theirs" to "1"))))
        writes = rig.proxy.writes().size
        assertEquals(ManifestApplying.ExistsNow, rig.apply(lab, late))
        assertTrue(rig.patchesSince(writes).isEmpty(), "nothing was sent")
        assertEquals(mapOf("theirs" to "1"), rig.data("late"))

        // Appeared between the channel's read and its apply.
        val racing = rig.ready(lab, rig.single(lab, configMap("racer", data = mapOf("mine" to "1"))))
        rig.proxy.afterNextGet("/api/v1/namespaces/${rig.namespace}/configmaps/racer") {
            val theirs = parse(configMapJson(rig.namespace, "racer", mapOf("theirs" to "1")))
            runBlocking { admin.create(CONFIG_MAPS.inNamespace(rig.namespace), theirs) }
        }
        val raced = assertIs<ManifestApplying.Applied>(rig.apply(lab, racing))
        assertTrue(raced.appearedSincePreview, "the answer names kubectl-create beside pock8s")
        assertEquals(200, rig.proxy.writes().last().answered)
        assertEquals(mapOf("theirs" to "1", "mine" to "1"), rig.data("racer"))
    }

    /**
     * Design 11.2 live cases 6 and 11, with a service account bound to `cluster-admin`. A Namespace and a ConfigMap in it,
     * in one text: the ConfigMap's dry run before the Namespace exists names the namespace as missing (the server's 404
     * names `namespaces`), and the document says which document makes it; after the Namespace is applied, it passes.
     * A CRD and a custom resource of it: the custom resource's kind is unknown until the CRD is applied; then discovery
     * refreshes, the text is read again, and it applies. Both are deleted after and are gone.
     */
    @Test
    fun aNamespaceBeforeItsObjectAndACrdBeforeItsCustomResource() = live {
        val rig = rig("order")
        val root = rig.register("mforder", rig.account("root", clusterRole = CLUSTER_ADMIN))
        val made = "${rig.namespace}-ns"
        closing += { admin.run("delete", "namespace", made, "--ignore-not-found", "--wait=false") }
        val text = """
            |apiVersion: v1
            |kind: Namespace
            |metadata:
            |  name: $made
            |  labels:
            |    ${KubectlAdmin.IT_LABEL}: $SUITE
            |---
            |${configMap("inside", made, mapOf("a" to "1"))}
        """.trimMargin()
        val documents = rig.read(root, text).documents
        assertEquals(0, documents[1].namespaceDocument)
        val early = rig.preview(root, rig.prepared(root, documents[1]))
        assertEquals(ManifestPreview.Refused(KubeFailure.NotFound(ObjectRef(GroupKind.NAMESPACE, null, made))), early)
        println("A5 evidence: apply into a missing namespace: ${rig.proxy.writes().last().answered} ${rig.proxy.writes().last().answer}")
        assertIs<ManifestApplying.Applied>(rig.apply(root, rig.ready(root, rig.prepared(root, documents[0]))))
        assertIs<ManifestApplying.Applied>(rig.apply(root, rig.ready(root, rig.prepared(root, documents[1]))))

        val crd = "widgets.$GROUP"
        closing += { admin.run("delete", "customresourcedefinition", crd, "--ignore-not-found") }
        val definition = """
            |${crdYaml("widgets", "Widget")}
            |---
            |apiVersion: $GROUP/v1
            |kind: Widget
            |metadata:
            |  name: first
            |spec:
            |  size: 3
        """.trimMargin()
        val before = rig.read(root, definition).documents
        assertFalse(before[1].ready, "the kind is not served yet: ${before[1].problems}")
        val defined = rig.ready(root, rig.prepared(root, before[0]))
        println("A5 evidence: a CRD's review: $defined, tier ${defined.tier}, control ${defined.control}")
        assertIs<ManifestApplying.Applied>(rig.apply(root, defined))
        val served = eventually("the custom resource's kind") { rig.read(root, definition).documents[1].takeIf { it.ready } }
        assertIs<ManifestApplying.Applied>(rig.apply(root, rig.ready(root, rig.prepared(root, served))))
        assertEquals(0, admin.run("get", "widgets.$GROUP", "first", "--namespace", rig.namespace).exit)
        assertEquals(0, admin.run("delete", "widgets.$GROUP", "first", "--namespace", rig.namespace, "--wait=true").exit)
        assertEquals(0, admin.run("delete", "customresourcedefinition", crd, "--wait=true").exit)
        assertTrue("NotFound" in admin.run("get", "customresourcedefinition", crd).error, "the CRD is gone")
    }

    /**
     * Design 11.2 live case 7 and A5's table of real texts, the policies. ValidatingAdmissionPolicies with the reasons
     * Forbidden (403) and Invalid (422) on ConfigMaps, and Forbidden on a custom resource of a group with hyphens, are
     * refusals by admission control, with the policy and binding named; a policy without a binding refuses nothing; the
     * reason Unauthorized is refused by the API server when the policy is created, so no policy can answer 401. The
     * controls pass. A ValidatingAdmissionPolicy applied from a manifest is a cluster-scoped control kind at T3 with its notice.
     */
    @Test
    fun admissionPoliciesRefuseAsAdmissionControlOnCoreKindsAndCustomResources() = live {
        val rig = rig("policy")
        val crd = "gadgets.$GROUP"
        closing += { admin.run("delete", "customresourcedefinition", crd, "--ignore-not-found") }
        admin.applyAny(Json.parseToJsonElement(crdJson("gadgets", "Gadget")).toString())
        assertEquals(0, admin.run("wait", "--for", "condition=established", "customresourcedefinition/$crd", "--timeout=60s").exit)
        for (reason in listOf("Forbidden", "Invalid")) policy(rig.namespace, reason.lowercase(), reason, bound = true)
        policy(rig.namespace, "unbound", "Forbidden", bound = false)
        policy(rig.namespace, "warned", "Forbidden", bound = true, action = "Warn")
        val unauthorizedPolicy = policyJson("${rig.namespace}-unauthorized", "unauthorized", "Unauthorized")
        val unauthorized = admin.run("apply", "-f", "-", input = unauthorizedPolicy)
        closing += { admin.run("delete", "validatingadmissionpolicy", "${rig.namespace}-unauthorized", "--ignore-not-found") }
        println("A5 evidence: a policy with reason Unauthorized: exit ${unauthorized.exit}: ${unauthorized.error.trim()}")
        assertTrue("Unsupported value: \"Unauthorized\"" in unauthorized.error, unauthorized.error)
        val root = rig.register("mfpolicy", rig.account("root", clusterRole = CLUSTER_ADMIN))

        suspend fun refusal(text: String): KubeFailure.AdmissionDenied = eventually("the policy's refusal") {
            (rig.preview(root, rig.single(root, text)) as? ManifestPreview.Refused)?.failure as? KubeFailure.AdmissionDenied
        }
        for ((label, code) in listOf("forbidden" to 403, "invalid" to 422)) {
            val denied = refusal(configMap("c-$label", labels = mapOf(label to "x")))
            println("A5 evidence: policy $label on a ConfigMap: ${denied.code} ${denied.message}")
            assertEquals(code, denied.code)
            assertTrue(denied.byWebhookOrPolicy)
            assertEquals(
                "configmaps \"c-$label\" is forbidden: ValidatingAdmissionPolicy '${rig.namespace}-$label' with binding " +
                    "'${rig.namespace}-$label' denied request: pock8s-it $label says no",
                denied.message,
            )
        }
        val gadget = refusal(gadgetYaml("g1", mapOf("forbidden" to "x")))
        println("A5 evidence: policy forbidden on a custom resource: ${gadget.code} ${gadget.message}")
        assertEquals(403, gadget.code)
        assertTrue(gadget.message.startsWith("gadgets.$GROUP \"g1\" is forbidden: ValidatingAdmissionPolicy '"), gadget.message)
        assertTrue(gadget.byWebhookOrPolicy)
        // The controls: the same objects without the labels, and the label of the policy without a binding.
        rig.ready(root, rig.single(root, configMap("c-plain")))
        rig.ready(root, rig.single(root, configMap("c-unbound", labels = mapOf("unbound" to "x"))))
        rig.ready(root, rig.single(root, gadgetYaml("g1", emptyMap())))
        // A policy's Warn: the review of a later object shows its warning, and the dry run passes. Waited for like the
        // other policies: the API server takes a new policy and its binding in a moment.
        val warned = eventually("the policy's warning") {
            rig.ready(root, rig.single(root, configMap("c-warned", labels = mapOf("warned" to "x"))))
                .takeIf { ready -> ready.warnings.any { "'${rig.namespace}-warned'" in it && "pock8s-it warned says no" in it } }
        }
        println("A5 evidence: a policy's Warn: ${warned.warnings}")

        // A policy from a manifest: a cluster-scoped control kind, T3, the name typed.
        val name = "${rig.namespace}-from-manifest"
        closing += { admin.run("delete", "validatingadmissionpolicy", name, "--ignore-not-found") }
        val fromManifest = rig.ready(root, rig.single(root, Json.parseToJsonElement(policyJson(name, "never", "Forbidden")).toString()))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, fromManifest.tier)
        assertEquals(name, assertIs<Friction.TypedConfirmation>(fromManifest.friction).text)
        assertNotNull(fromManifest.control)
        assertIs<ManifestApplying.Applied>(rig.apply(root, fromManifest))
    }

    /**
     * A5's table of real texts, the cluster's own admission plugins and the API server's own answers. A LimitRange, Pod
     * Security in a restricted namespace, a ResourceQuota and a namespace being terminated refuse with 403 in their own
     * words: the cluster's refusal, never admission control's and never a missing permission. The API server's own 422
     * names the field; its 422 of an existing Secret (through the edit) keeps the field path and hides the words.
     */
    @Test
    fun theClustersOwnAdmissionRefusesAsTheClusterAndItsOwn422NamesTheField() = live {
        val rig = rig("cluster")
        val root = rig.register("mfcluster", rig.account("root", clusterRole = CLUSTER_ADMIN))
        suspend fun refused(text: String, namespace: String = rig.namespace): KubeFailure {
            val preview = rig.preview(root, rig.prepared(root, rig.read(root, text, namespace).documents.single()))
            return assertIs<ManifestPreview.Refused>(preview, "$preview").failure
        }
        fun clusters(failure: KubeFailure, what: String): KubeFailure.AdmissionDenied {
            val denied = assertIs<KubeFailure.AdmissionDenied>(failure, "$what: $failure")
            println("A5 evidence: $what: ${denied.code} ${denied.message}")
            assertEquals(403, denied.code)
            assertFalse(denied.byWebhookOrPolicy, what)
            return denied
        }
        admin.applyAny(
            """{"apiVersion":"v1","kind":"LimitRange","metadata":{"name":"limits","namespace":"${rig.namespace}"},""" +
                """"spec":{"limits":[{"type":"Container","max":{"cpu":"100m"}}]}}""",
        )
        clusters(refused(pod("big", cpu = "1")), "LimitRange")
        rig.ready(root, rig.single(root, pod("small", cpu = "50m")))
        assertEquals(0, admin.run("label", "namespace", rig.namespace, "pod-security.kubernetes.io/enforce=restricted").exit)
        val podSecurity = clusters(refused(pod("small", cpu = "50m")), "PodSecurity")
        assertTrue(podSecurity.message.startsWith("pods \"small\" is forbidden: violates PodSecurity \"restricted:latest\": "))
        admin.applyAny(
            """{"apiVersion":"v1","kind":"ResourceQuota","metadata":{"name":"quota","namespace":"${rig.namespace}"},""" +
                """"spec":{"hard":{"configmaps":"1"}}}""",
        )
        eventually("the quota counted") {
            val used = admin.run("get", "resourcequota", "quota", "-n", rig.namespace, "-o", "jsonpath={.status.used.configmaps}")
            used.output.takeIf { it == "1" }
        }
        val quota = clusters(refused(configMap("over")), "ResourceQuota")
        assertTrue(quota.message.startsWith("configmaps \"over\" is forbidden: exceeded quota: quota, "), quota.message)

        val gone = "${rig.namespace}-gone"
        rig.namespace(gone)
        admin.applyAny(
            """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"held","namespace":"$gone","finalizers":["$GROUP/hold"]}}""",
        )
        closing += { admin.run("patch", "configmap", "held", "-n", gone, "--type", "merge", "-p", """{"metadata":{"finalizers":null}}""") }
        assertEquals(0, admin.run("delete", "namespace", gone, "--wait=false").exit)
        val terminating = eventually("the namespace terminating") {
            val late = rig.prepared(root, rig.read(root, configMap("late"), gone).documents.single())
            (rig.preview(root, late) as? ManifestPreview.Refused)?.failure
        }
        val ending = clusters(terminating, "terminating namespace")
        val words = ending.message.substringAfter("is forbidden: ")
        assertEquals("unable to create new content in namespace $gone because it is being terminated", words)
        assertEquals(listOf("NamespaceTerminating" to "metadata.namespace"), ending.causes.map { it.reason to it.field })

        // The API server's own 422: a ConfigMap's key, and a Secret's label through the edit (a Secret that exists).
        val invalid = rig.preview(root, rig.single(root, configMap("keys", data = mapOf("bad key!" to "x"))))
        println("A5 evidence: the API server's own 422: ${rig.proxy.writes().last().answer}")
        assertEquals(listOf("data[bad key!]"), assertIs<ManifestPreview.Invalid>(invalid, "$invalid").causes.map { it.field })
        admin.create(SECRETS.inNamespace(rig.namespace), parse(secretJson(rig.namespace)))
        val base = assertIs<EditOpening.Opened>(rig.openEdit(root.id, ObjectRef(GroupKind.SECRET, rig.namespace, "db"))).base
        val badLabel = base.text.replace("team: payments", "team: payments\n    \"bad key!\": x")
        val edit = assertIs<EditPreparation.Ready>(rig.prepareEdit(root.id, base, badLabel)).edit
        val secretInvalid = assertIs<EditPreview.Invalid>(rig.previewEdit(root.id, edit))
        println("A5 evidence: the API server's own 422 of a Secret: ${rig.proxy.writes().last().answer.take(200)}")
        assertTrue(rig.proxy.writes().last().answer.contains("\"message\":\"Secret \\\"db\\\" is invalid: "), "the 422's beginning")
        assertEquals(listOf("metadata.labels"), secretInvalid.causes.map { it.field }.distinct())
        assertTrue(secretInvalid.causes.none { PASSWORD in "$it" })
    }

    /**
     * A5's table of real texts, RBAC. A service account that may patch ConfigMaps but not create them: a manifest's new
     * ConfigMap needs `create` (the API server checks it once the apply turns out to create). One that may write Roles
     * and RoleBindings: a Role that grants more than it holds needs `escalate`, a binding to `admin` needs `bind` on it.
     * Impersonation of the service account by the admin gives RBAC the same words. An owner reference with
     * `blockOwnerDeletion` passes on k3s, which does not enable the OwnerReferencesPermissionEnforcement plugin.
     */
    @Test
    fun rbacRefusalsReadAsTheMissingPermissionTheServerChecked() = live {
        val rig = rig("rbac")
        val rules = """[{"apiGroups":[""],"resources":["configmaps"],"verbs":["get","list","watch","patch","update"]},""" +
            """{"apiGroups":["$RBAC"],"resources":["roles","rolebindings"],"verbs":["get","list","watch","create","patch","update"]}]"""
        val limited = rig.register("mfrbac", rig.account("limited", rules))
        admin.create(CONFIG_MAPS.inNamespace(rig.namespace), parse(configMapJson(rig.namespace, "owner", mapOf("a" to "1"))))
        admin.create(CONFIG_MAPS.inNamespace(rig.namespace), parse(configMapJson(rig.namespace, "parent", mapOf("a" to "1"))))
        fun forbidden(preview: ManifestPreview, what: String): KubeFailure.Forbidden {
            val failure = assertIs<KubeFailure.Forbidden>(assertIs<ManifestPreview.Refused>(preview, "$what: $preview").failure, what)
            println("A5 evidence: RBAC $what: ${rig.proxy.writes().last().answer}")
            return failure
        }
        suspend fun missing(text: String, what: String) = forbidden(rig.preview(limited, rig.single(limited, text)), what).query

        val create = missing(configMap("fresh"), "a new ConfigMap without create")
        assertEquals(listOf("create", "", "configmaps", null), listOf(create.verb, create.group, create.resource, create.name))
        rig.ready(limited, rig.single(limited, configMap("owner", labels = mapOf("x" to "y"))))

        val role = """{"apiVersion":"$RBAC/v1","kind":"Role","metadata":{"name":"more"},""" +
            """"rules":[{"apiGroups":[""],"resources":["secrets"],"verbs":["delete"]}]}"""
        val escalate = missing(role, "a Role granting more than held")
        assertEquals(listOf("escalate", RBAC, "roles", "more"), listOf(escalate.verb, escalate.group, escalate.resource, escalate.name))
        val binding = """{"apiVersion":"$RBAC/v1","kind":"RoleBinding","metadata":{"name":"wide"},""" +
            """"roleRef":{"apiGroup":"$RBAC","kind":"ClusterRole","name":"admin"},""" +
            """"subjects":[{"kind":"ServiceAccount","name":"limited","namespace":"${rig.namespace}"}]}"""
        val bind = missing(binding, "a RoleBinding to admin without bind")
        assertEquals(listOf("bind", RBAC, "clusterroles", "admin"), listOf(bind.verb, bind.group, bind.resource, bind.name))
        // The controls: a Role and a binding within what the account holds.
        val small = """{"apiVersion":"$RBAC/v1","kind":"Role","metadata":{"name":"small"},""" +
            """"rules":[{"apiGroups":[""],"resources":["configmaps"],"verbs":["get"]}]}"""
        rig.ready(limited, rig.single(limited, small))

        val user = "system:serviceaccount:${rig.namespace}:limited"
        val impersonated = admin.run("--as", user, "create", "configmap", "fresh", "-n", rig.namespace, "--dry-run=server")
        println("A5 evidence: the same refusal for the admin impersonating the account: ${impersonated.error.trim()}")
        assertTrue("User \"$user\" cannot create resource \"configmaps\"" in impersonated.error, impersonated.error)

        val parent = assertNotNull(admin.json(CONFIG_MAPS.obj("parent", rig.namespace)).uid)
        val owned = """{"apiVersion":"v1","kind":"ConfigMap",""" +
            """"metadata":{"name":"owner","namespace":"${rig.namespace}","labels":{"x":"y"},""" +
            """"ownerReferences":[{"apiVersion":"v1","kind":"ConfigMap","name":"parent","uid":"$parent","blockOwnerDeletion":true}]}}"""
        val blocking = rig.preview(limited, rig.single(limited, owned))
        println("A5 evidence: blockOwnerDeletion without update on configmaps/finalizers: $blocking")
        assertIs<ManifestPreview.Ready>(blocking, "k3s does not enable OwnerReferencesPermissionEnforcement")
    }

    /**
     * Design A5 item 6 (A4b re-review): a service account that may read Secrets and nothing more. The label (a standard
     * action), the edit (update), the apply of a manifest and the delete of an EXISTING Secret each read as the missing
     * permission with its verb, at the dry run and at the send; no text of the server and no value of the Secret is in
     * any result, failure, preview or action log row.
     */
    @Test
    fun aSecretTheAccountMayOnlyReadIsAMissingPermissionWithoutAnyValue() = live {
        val rig = rig("secret")
        val reader = rig.register(
            "mfsecret",
            rig.account("reader", """[{"apiGroups":[""],"resources":["secrets"],"verbs":["get","list","watch"]}]"""),
        )
        admin.create(SECRETS.inNamespace(rig.namespace), parse(secretJson(rig.namespace)))
        val seen = mutableListOf<Any?>()
        fun verbOf(result: WriteResult, what: String): String {
            seen += result
            val failure = assertIs<KubeFailure.Forbidden>(assertIs<WriteResult.Failed>(result, "$what: $result").failure, what)
            assertEquals(listOf("", "secrets", rig.namespace), listOf(failure.query.group, failure.query.resource, failure.namespace))
            return failure.query.verb
        }
        suspend fun sent(request: ActionRequest): WriteResult {
            val plan = assertIs<WritePlan.Ready>(PlanWrite(rig.authority.clusters, rig.authority.guard)(reader.id, request))
            val confirmation = when (val friction = plan.friction) {
                is Friction.ConfirmSheet -> Confirmation.Sheet(held = friction.holdToConfirm)
                is Friction.TypedConfirmation -> Confirmation.Typed(friction.text)
                else -> fail("$friction")
            }
            return assertIs<WriteProgress.Finished>(rig.gate(reader.id, request, confirmation).last()).result
        }
        suspend fun dryRun(request: ActionRequest): WriteResult =
            assertIs<WriteProgress.Finished>(rig.previewWrite(reader.id, request)).result

        val label = StandardFixtures.request(
            ActionVerb.LABEL,
            GroupKind.SECRET,
            rig.namespace,
            "db",
            StandardChange.Metadata(MetadataField.LABELS, mapOf("tier" to "x"), emptySet()),
        )
        assertEquals("patch", verbOf(dryRun(label), "label, dry run"))
        assertEquals("patch", verbOf(sent(label), "label"))
        val delete = StandardFixtures.request(ActionVerb.DELETE, GroupKind.SECRET, rig.namespace, "db", null)
        assertEquals("delete", verbOf(dryRun(delete), "delete, dry run"))
        assertEquals("delete", verbOf(sent(delete), "delete"))

        val base = assertIs<EditOpening.Opened>(rig.openEdit(reader.id, ObjectRef(GroupKind.SECRET, rig.namespace, "db"))).base
        val edited = base.text.replace("team: payments", "team: billing")
        val edit = assertIs<EditPreparation.Ready>(rig.prepareEdit(reader.id, base, edited)).edit
        val editPreview = assertIs<EditPreview.Refused>(rig.previewEdit(reader.id, edit))
        seen += editPreview
        assertEquals("update", assertIs<KubeFailure.Forbidden>(editPreview.failure).query.verb)
        val body = assertIs<Rendered.Body>((rig.sessions.managed(reader.id).edits as KubeEditPort).rendered(base, edited)).body
        val update = EditRequests.request(ActionVerb.UPDATE, GroupKind.SECRET, rig.namespace, "db", body)
        assertEquals("update", verbOf(rig.sessions.managed(reader.id).writes.send(rig.authority.ticket(reader.id, update)), "update"))

        val manifest = rig.single(reader, """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","labels":{"team":"billing"}}}""")
        val applyPreview = rig.preview(reader, manifest)
        seen += applyPreview
        assertEquals("patch", assertIs<KubeFailure.Forbidden>(assertIs<ManifestPreview.Refused>(applyPreview).failure).query.verb)
        val version = admin.json(SECRETS.obj("db", rig.namespace)).resourceVersion
        val applyBody = """{"apiVersion":"v1","kind":"Secret",""" +
            """"metadata":{"name":"db","namespace":"${rig.namespace}","resourceVersion":"$version",""" +
            """"labels":{"team":"billing"}}}"""
        val apply = EditRequests.request(ActionVerb.APPLY, GroupKind.SECRET, rig.namespace, "db", applyBody)
        assertEquals("patch", verbOf(rig.sessions.managed(reader.id).writes.send(rig.authority.ticket(reader.id, apply)), "apply"))

        // The texts themselves, not toString, which hides the server's words (B1 review).
        val results = seen.flatMap(::textsOf)
        val rows = rig.log.entries.flatMap(::textsOf)
        // A failure names what got through by a label, never the stored value itself.
        val server = listOf("cannot", "is forbidden").map { "'$it'" to it }
        for ((label, value) in STORED + server + ("'system:serviceaccount'" to "system:serviceaccount")) {
            assertTrue(results.none { value in it }, "$label in a result")
        }
        for ((label, value) in STORED + server) assertTrue(rows.none { value in it }, "$label in the action log")
        assertTrue(rig.log.entries.any { it.detail == "FORBIDDEN" }, "${rig.log.entries.map { it.detail }}")
        assertEquals("payments", admin.json(SECRETS.obj("db", rig.namespace)).labels["team"], "nothing changed")
    }

    /**
     * B1, a follow-up of A5's live run: a ValidatingAdmissionPolicy on the UPDATE of Secrets whose `messageExpression`
     * quotes `oldObject.data.password`, the value the cluster stores. Its label `quote` refuses at the dry run, its label
     * `quote-at-send` only at the send (`request.dryRun`), so both are seen. The edit and the apply of a manifest of the
     * EXISTING Secret are refused by admission control with the policy's fixed prefix and nothing more: neither the value
     * nor the policy's words are in a result, a preview or an action log row, whose detail is `ADMISSION_DENIED_403`. The
     * API server did quote the value in its answer (printed as evidence by its form, never the value), and the Secret
     * stays as it was.
     */
    @Test
    fun aPolicyThatQuotesTheStoredSecretIsShownByItsPrefixAlone() = live {
        val rig = rig("quote")
        val editor = rig.register("mfquote", rig.account("editor", clusterRole = "edit"))
        admin.create(SECRETS.inNamespace(rig.namespace), parse(secretJson(rig.namespace)))
        val name = "${rig.namespace}-quote"
        val words = "pock8s-it old was"
        val refuses = "!has(object.metadata.labels) || (!('quote' in object.metadata.labels) && " +
            "((has(request.dryRun) && request.dryRun) || !('quote-at-send' in object.metadata.labels)))"
        policy(
            rig.namespace,
            "quote",
            "Forbidden",
            bound = true,
            body = """{"apiVersion":"admissionregistration.k8s.io/v1","kind":"ValidatingAdmissionPolicy",""" +
                """"metadata":{"name":"$name","labels":{${KubectlAdmin.itLabel(SUITE)}}},""" +
                """"spec":{"failurePolicy":"Fail","matchConstraints":{"resourceRules":[{"apiGroups":[""],"apiVersions":["v1"],""" +
                """"operations":["UPDATE"],"resources":["secrets"]}]},""" +
                """"validations":[{"expression":${JsonPrimitive(refuses)},""" +
                """"messageExpression":${JsonPrimitive("'$words ' + string(oldObject.data.password) + ' end'")},""" +
                """"reason":"Forbidden"}]}}""",
        )
        val prefix = "ValidatingAdmissionPolicy '$name' with binding '$name' denied request:"
        val seen = mutableListOf<Any?>()
        fun hidden(failure: KubeFailure?, what: String) {
            seen += failure
            val denied = assertIs<KubeFailure.AdmissionDenied>(failure, "$what: $failure")
            // Evidence by length and digest: the message is checked below, and printed it could hold the value.
            val digest = hex(SHA256(denied.message.encodeToByteArray())).take(16)
            val length = denied.message.length
            println("B1 evidence: $what: ${denied.code}, a message of $length chars (sha256 $digest), ${denied.causes.size} causes")
            assertEquals(403, denied.code, what)
            assertTrue(denied.byWebhookOrPolicy, what)
            // Exactly the fixed prefix and the note that the rest is hidden: none of the policy's words, no value.
            // Compared, never printed: a failure would print the leak (its length and digest are above).
            assertTrue(denied.message == "$prefix $HIDDEN_MESSAGE", "$what: the message is not exactly the fixed prefix and the note")
            for (cause in denied.causes) {
                for (text in listOfNotNull(cause.field, cause.message)) {
                    assertTrue(PASSWORD !in text && PASSWORD_B64 !in text && words !in text, "$what: a cause holds the server's words")
                }
            }
        }
        fun labelled(text: String, label: String) = text.replace("team: payments", "team: payments\n    $label: \"yes\"")
        val ref = ObjectRef(GroupKind.SECRET, rig.namespace, "db")

        // The edit: refused at the dry run once the API server has loaded the policy; then refused at the send.
        val base = assertIs<EditOpening.Opened>(rig.openEdit(editor.id, ref)).base
        val atDryRun = assertIs<EditPreparation.Ready>(rig.prepareEdit(editor.id, base, labelled(base.text, "quote"))).edit
        val refused = eventually("the policy") { rig.previewEdit(editor.id, atDryRun) as? EditPreview.Refused }
        seen += refused
        hidden(refused.failure, "edit, dry run")
        val atSend = assertIs<EditPreparation.Ready>(rig.prepareEdit(editor.id, base, labelled(base.text, "quote-at-send"))).edit
        val ready = assertIs<EditPreview.Ready>(rig.previewEdit(editor.id, atSend), "the dry run passes")
        seen += ready
        val saved = assertIs<WriteProgress.Finished>(rig.applyEdit(editor.id, ready, confirmed(ready)).last()).result
        seen += saved
        hidden(assertIs<WriteResult.Failed>(saved, "edit: $saved").failure, "edit")

        // The apply of a manifest: the same, at the dry run and at the send.
        val manifest = { label: String ->
            """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","labels":{"team":"payments","$label":"yes"}}}"""
        }
        val applyPreview = rig.preview(editor, rig.single(editor, manifest("quote")))
        seen += applyPreview
        hidden(assertIs<ManifestPreview.Refused>(applyPreview, "$applyPreview").failure, "apply, dry run")
        val applyReady = rig.ready(editor, rig.single(editor, manifest("quote-at-send")))
        seen += applyReady
        val applied = assertIs<ManifestApplying.Ended>(rig.apply(editor, applyReady))
        seen += applied
        hidden(assertIs<WriteResult.Failed>(assertIs<WriteProgress.Finished>(applied.progress).result).failure, "apply")

        val quoting = rig.proxy.writes().filter { it.answered == 403 && words in it.answer }
        val form = when {
            quoting.any { PASSWORD in it.answer } -> "decoded"
            quoting.any { PASSWORD_B64 in it.answer } -> "as base64"
            else -> "not at all"
        }
        println("B1 evidence: ${quoting.size} answers of the policy; they quoted the stored value $form")
        assertEquals(4, quoting.size, "the policy answered the edit's and the apply's dry run and send")
        assertTrue(quoting.all { PASSWORD in it.answer || PASSWORD_B64 in it.answer }, "the cluster did quote the value")
        // The texts themselves, not toString, which hides the server's words (B1 review).
        val results = seen.flatMap(::textsOf)
        val rows = rig.log.entries.flatMap(::textsOf)
        // A failure names what got through by a label, never the stored value itself.
        for ((label, value) in STORED + listOf("the policy's words" to words, "' end'" to " end")) {
            assertTrue(results.none { value in it }, "$label in a result, a preview or a failure")
            assertTrue(rows.none { value in it }, "$label in the action log")
        }
        val details = rig.log.entries.filter { it.names == listOf("db") }.mapNotNull { it.detail }
        assertEquals(4, details.count { it.startsWith("ADMISSION_DENIED_403") }, "$details")
        val stored = admin.json(SECRETS.obj("db", rig.namespace))
        assertEquals(mapOf("team" to "payments"), stored.labels, "nothing changed")
    }

    /**
     * Design 11.2 live case 10 (M4-8 A6). A Secret in a manifest, its values sealed when the text came in: a new Secret
     * with `data` and `stringData`, applied and then changed, and the existing Secret `db` that kubectl created, whose
     * value the text changes: a field manager's conflict, then Force with the typed name. The dry run and the apply send
     * the same bytes, and the action log keeps no hash of them; the cluster holds exactly the entered values, compared by
     * their SHA-256 and never printed, not even in a failure's message; no text of a reading, preview, conflict, result or action log row holds one.
     */
    @Test
    fun aManifestsSecretIsAppliedWithTheValuesEnteredAndNoTextHoldsThem() = live {
        val rig = rig("sealed")
        val lab = rig.register("mfsealed", rig.account("editor", clusterRole = "edit"))
        admin.create(SECRETS.inNamespace(rig.namespace), parse(secretJson(rig.namespace)))
        val token = "pock8s-it-FAKE-sealed-token-4711"
        val password = "pock8s-it-FAKE-sealed-password-0815"
        val changed = "pock8s-it-FAKE-sealed-changed-1234"
        val taken = "pock8s-it-FAKE-sealed-taken-over-99"
        // A6 review, item 8: values whose exact bytes a trim or a fold would change, and a Secret's copy and list item.
        val newline = "pock8s-it-FAKE-sealed-newline-77\n"
        val blockLines = listOf("pock8s-it-FAKE-sealed-block-line-1", "pock8s-it-FAKE-sealed-block-line-2")
        val block = blockLines.joinToString("\n", postfix = "\n")
        val copied = "pock8s-it-FAKE-sealed-annotation-55"
        val listed = "pock8s-it-FAKE-sealed-listed-31"
        val entered = (listOf(token, password, changed, taken, newline.trimEnd(), copied, listed) + blockLines)
            .flatMap { listOf(it, Base64.encode(it.encodeToByteArray())) } +
            listOf(newline, block).map { Base64.encode(it.encodeToByteArray()) }
        val seen = mutableListOf<Any?>()
        fun secret(name: String, data: Map<String, String>, stringData: Map<String, String>) = buildString {
            append("apiVersion: v1\nkind: Secret\nmetadata:\n  name: $name\ntype: Opaque\n")
            if (data.isNotEmpty()) append("data:\n").append(entries(data.mapValues { Base64.encode(it.value.encodeToByteArray()) }, "  "))
            if (stringData.isNotEmpty()) append("stringData:\n").append(entries(stringData, "  "))
        }
        suspend fun stored(name: String): Map<String, String> = admin.json(SECRETS.obj(name, rig.namespace)).stringMap("data")
            .mapValues { hex(SHA256(Base64.decode(it.value))) }
        fun hashed(values: Map<String, String>) = values.mapValues { hex(SHA256(it.value.encodeToByteArray())) }
        suspend fun prepared(text: String) = rig.prepared(lab, rig.sealed(lab, text, entered).documents.single())

        // A new Secret: one value under data, one under stringData.
        val fresh = prepared(secret("fresh", data = mapOf("password" to password), stringData = mapOf("token" to token)))
        assertTrue(fresh.isNew)
        val ready = rig.ready(lab, fresh)
        seen += ready
        val dryRun = rig.proxy.writes().last()
        val applied = rig.apply(lab, ready)
        seen += applied
        assertIs<ManifestApplying.Applied>(applied)
        val sent = rig.proxy.writes().last()
        assertContentEquals(dryRun.body, sent.body, "the apply sent exactly the bytes of the dry run")
        val freshRows = rig.log.entries.filter { it.names == listOf("fresh") }
        assertTrue(freshRows.any { it.dryRun } && freshRows.any { !it.dryRun }, "the dry run and the apply are logged")
        assertTrue(freshRows.none { "sha256=" in it.detail.orEmpty() }, "no hash is logged for a Secret")
        assertTrue(hashed(mapOf("password" to password, "token" to token)) == stored("fresh"), "the cluster holds the entered values")

        // The same Secret, changed: an existing object; the diff names the value, never shows it.
        val change = rig.ready(lab, prepared(secret("fresh", data = mapOf("password" to password), stringData = mapOf("token" to changed))))
        seen += change
        assertTrue(change.diff.entries.any { it.path.dotted().startsWith("data.token") }, "the diff names the changed value")
        seen += rig.apply(lab, change)
        assertTrue(hashed(mapOf("password" to password, "token" to changed)) == stored("fresh"), "the cluster holds the entered values")

        // The Secret kubectl created: its value is kubectl's, so the apply is a conflict; Force with the name takes it.
        val conflict = rig.preview(lab, prepared(secret("db", data = mapOf("password" to taken), stringData = emptyMap())))
        seen += conflict
        val owned = assertIs<ManifestPreview.Conflict>(conflict, "$conflict").conflict
        assertEquals(setOf(".data.password" to "kubectl-create"), owned.owned.map { it.field to it.manager }.toSet())
        val forced = assertIs<ManifestPreview.Ready>(rig.forceManifest(lab.id, owned))
        seen += forced
        val forceDryRun = rig.proxy.writes().last()
        val took = rig.apply(lab, forced, Confirmation.Typed("db", forced.receipt))
        seen += took
        assertIs<ManifestApplying.Applied>(took)
        assertContentEquals(forceDryRun.body, rig.proxy.writes().last().body, "Force sent the bytes of its dry run")
        assertTrue(hex(SHA256(taken.encodeToByteArray())) == stored("db")["password"], "the cluster holds the entered value")

        // The values sent are exactly the values entered: a quoted value with an escaped line break, a block scalar.
        val exactText = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: exact\ntype: Opaque\nstringData:\n" +
            "  newline: \"${newline.trimEnd()}\\n\"\n  block: |\n" + blockLines.joinToString("") { "    $it\n" }
        val exact = rig.ready(lab, prepared(exactText))
        seen += exact
        seen += assertIs<ManifestApplying.Applied>(rig.apply(lab, exact))
        assertTrue(hashed(mapOf("newline" to newline, "block" to block)) == stored("exact"), "the bytes stored are the bytes entered")

        // The last-applied copy is sealed with the values; "Remove the server's fields" takes it out with its token, and
        // the Secret goes without it.
        val lastApplied = """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"annotated"},"stringData":{"token":"$copied"}}"""
        val annotatedText = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: annotated\n  annotations:\n" +
            "    kubectl.kubernetes.io/last-applied-configuration: '$lastApplied'\ntype: Opaque\nstringData:\n  token: $copied\n"
        val annotated = rig.sealing(lab, annotatedText)
        assertTrue(entered.none { it in annotated.text }, "the copy is sealed too")
        val before = rig.readSealed(lab, annotated.text, annotated.sealed).documents.single()
        assertTrue(before.problems.any { it.kind == ManifestProblem.Kind.SERVER_FIELD }, "${before.problems}")
        val removed = assertIs<Outcome.Success<ServerFieldsRemoved>>(rig.removeServerFields(lab.id, annotated.text)).value
        assertTrue(entered.none { it in removed.text })
        val after = rig.readSealed(lab, removed.text, annotated.sealed).documents.single()
        val cleaned = rig.ready(lab, rig.prepared(lab, after))
        seen += cleaned
        seen += assertIs<ManifestApplying.Applied>(rig.apply(lab, cleaned))
        assertTrue(hashed(mapOf("token" to copied)) == stored("annotated"), "the cluster holds the entered values")
        val annotations = admin.json(SECRETS.obj("annotated", rig.namespace)).raw["metadata"]?.jsonObject?.get("annotations")?.jsonObject
        assertTrue(annotations == null || "kubectl.kubernetes.io/last-applied-configuration" !in annotations, "no copy stored")

        // A Secret inside a v1 List: sealed as any other, applied with its value.
        val listText = "apiVersion: v1\nkind: List\nitems:\n- apiVersion: v1\n  kind: Secret\n  metadata:\n    name: listed\n" +
            "  type: Opaque\n  stringData:\n    token: $listed\n"
        val item = rig.ready(lab, prepared(listText))
        seen += item
        seen += assertIs<ManifestApplying.Applied>(rig.apply(lab, item))
        assertTrue(hashed(mapOf("token" to listed)) == stored("listed"), "the cluster holds the entered values")

        val results = seen.flatMap(::textsOf)
        val rows = rig.log.entries.flatMap(::textsOf)
        entered.forEachIndexed { index, value ->
            assertTrue(results.none { value in it }, "entered value $index in a preview, conflict or result")
            assertTrue(rows.none { value in it }, "entered value $index in the action log")
        }
        println("A6 evidence: ${rig.log.entries.size} action log rows, ${results.size} result texts, no entered value in any")
    }

    /**
     * Design A5 item 7. The channel's read before an apply of a new object needs `get`: an account that may read, create
     * and patch ConfigMaps prepares a new one, loses `get`, and its dry run is refused as a missing `get` with nothing
     * sent. A namespace written right that does not exist is named as missing (the server's 404 names `namespaces`), one
     * written wrong is a problem of the text, before any request.
     */
    @Test
    fun theChannelsReadNeedsGetAndAMissingNamespaceIsNamed() = live {
        val rig = rig("get")
        val writer = rig.register(
            "mfget",
            rig.account("writer", """[{"apiGroups":[""],"resources":["configmaps"],"verbs":["get","create","patch"]}]"""),
        )
        val fresh = rig.single(writer, configMap("fresh"))
        admin.applyAny(
            """{"apiVersion":"$RBAC/v1","kind":"Role","metadata":{"name":"writer","namespace":"${rig.namespace}"},""" +
                """"rules":[{"apiGroups":[""],"resources":["configmaps"],"verbs":["create","patch"]}]}""",
        )
        val writes = rig.proxy.writes().size
        val refused = eventually("get is gone") {
            (rig.preview(writer, fresh) as? ManifestPreview.Refused)?.failure as? KubeFailure.Forbidden
        }
        assertEquals(listOf("get", "configmaps", "fresh"), listOf(refused.query.verb, refused.query.resource, refused.query.name))
        assertTrue(rig.patchesSince(writes).isEmpty(), "nothing was sent")

        val root = rig.register("mfgetroot", rig.account("root", clusterRole = CLUSTER_ADMIN))
        val absent = "${rig.namespace}-absent"
        val missing = rig.preview(root, rig.prepared(root, rig.read(root, configMap("lost"), absent).documents.single()))
        assertEquals(ManifestPreview.Refused(KubeFailure.NotFound(ObjectRef(GroupKind.NAMESPACE, null, absent))), missing)
        // A namespace in the text that no namespace can have: the read takes it, its preparation refuses it, before any
        // request (kube-kmp checks every namespace it puts in a path).
        val before = rig.proxy.requests().size
        val wrong = rig.prepare(root, rig.read(root, configMap("lost", "Bad_Namespace")).documents.single())
        println("A5 evidence: a namespace written wrong: $wrong")
        assertEquals(ManifestPreparation.Failed(KubeFailure.InvalidName("must be a DNS-1123 label")), wrong)
        assertEquals(before, rig.proxy.requests().size, "no request")
    }

    /**
     * Design A5 item 8. The answer of an apply is lost (the proxy closes the connection after the cluster applied it): the
     * outcome is unknown and nothing is sent again; the object was applied. The same for the dry run: it did not finish.
     * And for a CRD, whose kind is then refreshed as after an applied one.
     */
    @Test
    fun anApplyWhoseAnswerIsLostIsUnknownAndNotSentAgain() = live {
        val rig = rig("lost", http1 = true)
        val lab = rig.register("mflost", rig.account("editor", clusterRole = "edit"))
        val manifest = rig.single(lab, configMap("lost", data = mapOf("a" to "1")))
        var writes = rig.proxy.writes().size
        rig.proxy.dropNextWriteAnswer()
        val unfinished = assertIs<ManifestPreview.NotFinished>(rig.preview(lab, manifest))
        println("A5 evidence: a dry run whose answer is lost: $unfinished")
        assertEquals(1, rig.patchesSince(writes).size)
        val ready = rig.ready(lab, manifest)
        writes = rig.proxy.writes().size
        rig.proxy.dropNextWriteAnswer()
        val ended = assertIs<ManifestApplying.Ended>(rig.apply(lab, ready))
        val result = assertIs<WriteResult.Unknown>(assertIs<WriteProgress.Finished>(ended.progress).result)
        println("A5 evidence: an apply whose answer is lost: $result")
        assertEquals(UnknownReason.CONNECTION_LOST, result.reason)
        assertEquals(1, rig.patchesSince(writes).size, "sent once")
        assertEquals(mapOf("a" to "1"), rig.data("lost"), "the cluster applied it")

        // A CRD whose answer is lost: unknown, sent once, and its kind becomes known as after an applied one (pock8s
        // refreshes discovery for the name after either), so its custom resource can be read again and checked.
        val root = rig.register("mflostroot", rig.account("root", clusterRole = CLUSTER_ADMIN))
        val crd = "sprockets.$GROUP"
        closing += { admin.run("delete", "customresourcedefinition", crd, "--ignore-not-found") }
        val text = crdJson("sprockets", "Sprocket") + "\n---\n" +
            """{"apiVersion":"$GROUP/v1","kind":"Sprocket","metadata":{"name":"first"},"spec":{"size":1}}"""
        val documents = rig.read(root, text).documents
        assertFalse(documents[1].ready, "${documents[1].problems}")
        val defined = rig.ready(root, rig.prepared(root, documents[0]))
        writes = rig.proxy.writes().size
        rig.proxy.dropNextWriteAnswer()
        val lostDefinition = assertIs<ManifestApplying.Ended>(rig.apply(root, defined))
        val definitionResult = assertIs<WriteProgress.Finished>(lostDefinition.progress).result
        assertEquals(WriteResult.Unknown(UnknownReason.CONNECTION_LOST), definitionResult)
        assertEquals(1, rig.patchesSince(writes).size, "sent once")
        val served = eventually("the custom resource's kind after an unknown outcome") {
            rig.read(root, text).documents[1].takeIf { it.ready }
        }
        assertEquals("first", served.target?.name)
    }

    /**
     * Design 11.2 live case 8. A production registration: the dry run needs the write window, and nothing reaches the
     * cluster before it is open; inside it a ConfigMap's diff must be held (a tap is refused, nothing is sent), and a
     * ValidatingAdmissionPolicy, a kind that controls the cluster, needs its name typed.
     */
    @Test
    fun onProductionTheDryRunNeedsTheWindowAHeldDiffAndATypedName() = live {
        val verifier = FakeReauthProofVerifier()
        val rig = rig("production", TestWriteAuthority(verifier = verifier, sha256 = SHA256))
        val production = rig.register("mfproduction", rig.account("root", clusterRole = CLUSTER_ADMIN), Environment.PRODUCTION)
        val manifest = rig.single(production, configMap("windowed", data = mapOf("a" to "1")))
        assertEquals(ManifestPreview.RequiresWriteWindow, rig.preview(production, manifest))
        assertTrue(rig.proxy.writes().isEmpty(), "no dry run outside the window")
        rig.authority.openWriteWindow(production.id, verifier.issue(ReauthPurpose.OpenWriteWindow(production.id)))
        val ready = rig.ready(production, manifest)
        assertEquals(Friction.DiffConfirm(holdToConfirm = true), ready.friction)
        val sent = rig.proxy.writes().size
        val tapped = assertIs<ManifestApplying.Ended>(rig.apply(production, ready, Confirmation.DiffAccepted(ready.receipt, held = false)))
        assertIs<WriteProgress.Rejected>(tapped.progress)
        assertEquals(sent, rig.proxy.writes().size, "a tap sends nothing")
        assertIs<ManifestApplying.Applied>(rig.apply(production, ready, Confirmation.DiffAccepted(ready.receipt, held = true)))
        assertEquals(mapOf("a" to "1"), rig.data("windowed"))

        val name = "${rig.namespace}-typed"
        closing += { admin.run("delete", "validatingadmissionpolicy", name, "--ignore-not-found") }
        val policy = rig.ready(production, rig.single(production, policyJson(name, "never", "Forbidden")))
        assertEquals(name, assertIs<Friction.TypedConfirmation>(policy.friction).text)
        val held = assertIs<ManifestApplying.Ended>(rig.apply(production, policy, Confirmation.DiffAccepted(policy.receipt, held = true)))
        assertIs<WriteProgress.Rejected>(held.progress)
        assertIs<ManifestApplying.Applied>(rig.apply(production, policy, Confirmation.Typed(name, policy.receipt)))
    }

    /**
     * Design 11.2 live case 9. A kind the cluster does not serve, and kinds the cluster serves without `patch` (a
     * TokenReview, a SelfSubjectAccessReview), are problems of the text: nothing reaches the cluster.
     */
    @Test
    fun anUnknownKindAndAKindWithoutPatchAreRefusedBeforeAnyRequest() = live {
        val rig = rig("kinds")
        val lab = rig.register("mfkinds", rig.account("editor", clusterRole = "edit"))
        val text = """
            |apiVersion: $GROUP/v1
            |kind: Doohickey
            |metadata:
            |  name: unknown
            |---
            |apiVersion: authentication.k8s.io/v1
            |kind: TokenReview
            |metadata:
            |  name: review
            |spec:
            |  token: not-a-token
            |---
            |apiVersion: authorization.k8s.io/v1
            |kind: SelfSubjectAccessReview
            |metadata:
            |  name: access
            |spec:
            |  resourceAttributes:
            |    verb: get
            |    resource: pods
        """.trimMargin()
        val documents = rig.read(lab, text).documents
        for (document in documents) {
            println("A5 evidence: ${document.apiVersion} ${document.target}: ${document.problems.map { it.kind }}")
            assertFalse(document.ready, "$document")
        }
        assertTrue(rig.proxy.writes().isEmpty(), "nothing was sent: ${rig.proxy.writes().map { it.path }}")
    }

    /**
     * A5's table of real texts, the webhook (`POCK8S_IT_WEBHOOK_HOST`). A ValidatingWebhookConfiguration of this namespace
     * calls a webhook this test serves, which denies by the object's label with the code it names. Every 4xx is one
     * refusal by admission control with the webhook named: 403, 409 (never a field-manager conflict, so no Force), 422,
     * 400 "without explanation", and 401 (kube-kmp reads a 401 as a rejected credential; the channel tells it as the
     * webhook's, and with a token there is one call). A 500 from the webhook, and an unreachable webhook with
     * `failurePolicy: Fail`, leave the outcome open: unknown, sent once.
     */
    @Test
    fun aWebhooksRefusalIsAdmissionControlsWhateverItsCodeAndItsFailureStaysUnknown() = live {
        assumeTrue("POCK8S_IT_WEBHOOK_HOST is not set", webhookHost.isNotBlank())
        val rig = rig("webhook")
        val lab = rig.register("mfwebhook", rig.account("editor", clusterRole = "edit"))
        val hook = Webhook()
        val root = HeldCertificate.Builder().certificateAuthority(0).commonName("pock8s-a5-webhook-ca").ecdsa256().build()
        val leaf = HeldCertificate.Builder().commonName(webhookHost).addSubjectAlternativeName(webhookHost)
            .signedBy(root).ecdsa256().build()
        val server = MockWebServer().apply {
            useHttps(HandshakeCertificates.Builder().heldCertificate(leaf, root.certificate).build().sslSocketFactory())
            dispatcher = hook
            start(InetAddress.getByName(webhookHost), 0)
        }
        closing += { server.close() }
        val caBundle = Base64.encode(root.certificatePem().encodeToByteArray())
        val name = "${rig.namespace}-webhook"
        closing += { admin.run("delete", "validatingwebhookconfiguration", name, "--ignore-not-found") }
        admin.applyAny(webhookJson(name, rig.namespace, "https://$webhookHost:${server.port}/validate", caBundle, down = false))

        suspend fun denied(mode: String): ManifestPreview =
            rig.preview(lab, rig.single(lab, configMap("hooked-$mode", labels = mapOf(LABEL to mode))))
        eventually("the webhook") { denied("code403").takeIf { it !is ManifestPreview.Ready } }
        val webhook = "admission webhook \"probe.$GROUP\" denied the request"
        for (code in listOf(403, 409, 422, 401, 400)) {
            val writes = rig.proxy.writes().size
            val calls = hook.calls.get()
            val preview = denied("code$code")
            println("A5 evidence: webhook $code: $preview / ${rig.proxy.writes().last().answer}")
            val failure = assertIs<KubeFailure.AdmissionDenied>(assertIs<ManifestPreview.Refused>(preview, "$code: $preview").failure)
            assertEquals(
                KubeFailure.AdmissionDenied(code, "$webhook: pock8s-it webhook says no with code$code", byWebhookOrPolicy = true),
                failure,
            )
            assertEquals(1, rig.patchesSince(writes).size, "sent once")
            assertEquals(1, hook.calls.get() - calls, "the webhook was asked once")
        }
        val silent = assertIs<KubeFailure.AdmissionDenied>(assertIs<ManifestPreview.Refused>(denied("silent")).failure)
        assertEquals(KubeFailure.AdmissionDenied(400, "$webhook without explanation", byWebhookOrPolicy = true), silent)
        val failing = assertIs<ManifestPreview.NotFinished>(denied("code500"))
        assertEquals(WriteResult.Unknown(UnknownReason.SERVER_ERROR), failing.result)
        // The control: no label, no refusal.
        rig.ready(lab, rig.single(lab, configMap("hooked-plain")))

        // Reviewed while the webhook answers, applied while it cannot be reached: unknown, sent once.
        val ready = rig.ready(lab, rig.single(lab, configMap("hooked-down", labels = mapOf(DOWN to "yes"))))
        admin.applyAny(webhookJson(name, rig.namespace, "https://$webhookHost:${server.port}/validate", caBundle, down = true))
        eventually("the webhook down") {
            val probe = rig.single(lab, configMap("probe-down", labels = mapOf(DOWN to "yes")))
            rig.preview(lab, probe).takeIf { it is ManifestPreview.NotFinished }
        }
        val writes = rig.proxy.writes().size
        val calls = hook.calls.get()
        val ended = assertIs<ManifestApplying.Ended>(rig.apply(lab, ready))
        println("A5 evidence: webhook unreachable: ${rig.proxy.writes().last().answered} ${rig.proxy.writes().last().answer}")
        assertEquals(WriteResult.Unknown(UnknownReason.SERVER_ERROR), (ended.progress as WriteProgress.Finished).result)
        assertEquals(1, rig.patchesSince(writes).size, "sent once")
        assertTrue(hook.calls.get() - calls <= 1, "the reachable webhook was asked at most once")
        assertEquals(1, admin.run("get", "configmap", "hooked-down", "-n", rig.namespace).exit, "nothing was stored")
    }

    /** A webhook that denies an object whose label [LABEL] names a mode: `code<n>` with that code, `silent` without a message. */
    private class Webhook : Dispatcher() {
        val calls = AtomicInteger()

        override fun dispatch(request: RecordedRequest): MockResponse {
            calls.incrementAndGet()
            val review = Json.parseToJsonElement(request.body?.utf8().orEmpty()).jsonObject
            val asked = review["request"] as JsonObject
            val labels = ((asked["object"] as? JsonObject)?.get("metadata") as? JsonObject)?.get("labels") as? JsonObject
            val mode = (labels?.get(LABEL) as? JsonPrimitive)?.content
            val uid = asked["uid"].toString()
            val answer = when {
                mode == "silent" -> """{"uid":$uid,"allowed":false}"""
                mode != null && mode.startsWith("code") ->
                    """{"uid":$uid,"allowed":false,""" +
                        """"status":{"code":${mode.removePrefix("code")},"message":"pock8s-it webhook says no with $mode"}}"""
                else -> """{"uid":$uid,"allowed":true}"""
            }
            return MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                .body("""{"apiVersion":"admission.k8s.io/v1","kind":"AdmissionReview","response":$answer}""").build()
        }
    }

    private suspend fun policy(
        namespace: String,
        label: String,
        reason: String,
        bound: Boolean,
        action: String = "Deny",
        body: String = policyJson("$namespace-$label", label, reason),
    ) {
        val name = "$namespace-$label"
        admin.applyAny(body)
        closing += { admin.run("delete", "validatingadmissionpolicy", name, "--ignore-not-found") }
        if (!bound) return
        admin.applyAny(
            """{"apiVersion":"admissionregistration.k8s.io/v1","kind":"ValidatingAdmissionPolicyBinding",""" +
                """"metadata":{"name":"$name","labels":{${KubectlAdmin.itLabel(SUITE)}}},""" +
                """"spec":{"policyName":"$name","validationActions":["$action"],""" +
                """"matchResources":{"namespaceSelector":{"matchLabels":{"kubernetes.io/metadata.name":"$namespace"}}}}}""",
        )
        closing += { admin.run("delete", "validatingadmissionpolicybinding", name, "--ignore-not-found") }
    }

    private suspend fun <T : Any> eventually(what: String, probe: suspend () -> T?): T {
        repeat(ATTEMPTS) {
            probe()?.let { return it }
            delay(POLL_MILLIS)
        }
        fail("not seen: $what")
    }

    private companion object {
        const val CONTEXT = "k3d-pock8s-test"

        /** The suite's label value and namespace prefix (`pock8s-it-mf`), which everything it makes carries. */
        val SUITE = KubectlAdmin.suiteOf(System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "mf-")

        /** Whether this run swept what an earlier one left ([KubectlAdmin.sweep]), once, before its first rig. */
        val swept = AtomicBoolean()
        const val POLL_MILLIS = 500L
        const val ATTEMPTS = 60
        const val RBAC = "rbac.authorization.k8s.io"
        const val CLUSTER_ADMIN = "cluster-admin"
        const val GROUP = "pock8s-it-mf.example"
        const val LABEL = "pock8s-it-webhook"
        const val DOWN = "pock8s-it-down"
        const val PASSWORD = "pock8s-it-secret-value-0123456789"

        /** The write channel's note for the rest of a refusal of a Secret that exists (`SecretValues.HIDDEN_MESSAGE`). */
        const val HIDDEN_MESSAGE = "(message hidden: it may quote the Secret's stored values)"
        val PASSWORD_B64 = Base64.encode(PASSWORD.encodeToByteArray())

        /** The stored value, plain and in base64, as a leak check names them (after [PASSWORD_B64], which it reads). */
        val STORED = listOf("the stored value" to PASSWORD, "the stored value in base64" to PASSWORD_B64)

        val SHA256: (ByteArray) -> ByteArray = { MessageDigest.getInstance("SHA-256").digest(it) }
        val CONFIG_MAPS = ResourceRef(GroupVersionResource("", "v1", "configmaps"), namespaced = true)
        val SECRETS = ResourceRef(GroupVersionResource("", "v1", "secrets"), namespaced = true)

        fun address(url: String): ServerAddress = (ServerAddress.parse(url) as ServerAddress.Parsed.Valid).address

        fun parse(json: String) = KubeObject(Json.parseToJsonElement(json.trimIndent()).jsonObject)

        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        fun json(map: Map<String, String>): String =
            map.entries.joinToString(",", "{", "}") { (k, v) -> "${JsonPrimitive(k)}:${JsonPrimitive(v)}" }

        fun metadataOf(body: ByteArray): JsonObject = Json.parseToJsonElement(body.decodeToString()).jsonObject["metadata"] as JsonObject

        /** A ConfigMap as a user writes it, in YAML; its namespace only when [namespace] names one. */
        fun configMap(
            name: String,
            namespace: String? = null,
            data: Map<String, String> = emptyMap(),
            labels: Map<String, String> = emptyMap(),
        ) = buildString {
            append("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: $name\n")
            namespace?.let { append("  namespace: $it\n") }
            if (labels.isNotEmpty()) append("  labels:\n").append(entries(labels, "    "))
            if (data.isNotEmpty()) append("data:\n").append(entries(data, "  "))
        }.trimEnd()

        /** [map] as YAML lines, each key and value a JSON string, indented by [indent]. */
        fun entries(map: Map<String, String>, indent: String): String =
            map.entries.joinToString("") { (k, v) -> "$indent${JsonPrimitive(k)}: ${JsonPrimitive(v)}\n" }

        fun configMapJson(namespace: String, name: String, data: Map<String, String>) =
            """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"$name","namespace":"$namespace"},"data":${json(data)}}"""

        fun secretJson(namespace: String) =
            """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"$namespace","labels":{"team":"payments"}},""" +
                """"type":"Opaque","data":{"password":"$PASSWORD_B64"}}"""

        /** A pod that schedules nothing it needs (no node runs it in a dry run), asking [cpu] as its limit. */
        fun pod(name: String, cpu: String) =
            """{"apiVersion":"v1","kind":"Pod","metadata":{"name":"$name"},"spec":{"containers":[{"name":"main","image":"busybox:1.36",""" +
                """"resources":{"limits":{"cpu":"$cpu"}}}]}}"""

        fun crdJson(plural: String, kind: String) =
            """{"apiVersion":"apiextensions.k8s.io/v1","kind":"CustomResourceDefinition",""" +
                """"metadata":{"name":"$plural.$GROUP","labels":{${KubectlAdmin.itLabel(SUITE)}}},""" +
                """"spec":{"group":"$GROUP","scope":"Namespaced",""" +
                """"names":{"plural":"$plural","singular":"${kind.lowercase()}","kind":"$kind"},""" +
                """"versions":[{"name":"v1","served":true,"storage":true,"schema":{"openAPIV3Schema":{"type":"object",""" +
                """"properties":{"spec":{"type":"object","properties":{"size":{"type":"integer"}}}}}}}]}}"""

        fun crdYaml(plural: String, kind: String) = crdJson(plural, kind)

        fun gadgetYaml(name: String, labels: Map<String, String>) =
            """{"apiVersion":"$GROUP/v1","kind":"Gadget","metadata":{"name":"$name","labels":${json(labels)}},"spec":{"size":1}}"""

        /** The CEL expression that holds for an object without the label [label]. */
        fun unlabelled(label: String) = "!has(object.metadata.labels) || !('$label' in object.metadata.labels)"

        /** A policy that refuses ConfigMaps and Gadgets labelled [label] with [reason]. */
        fun policyJson(name: String, label: String, reason: String) =
            """{"apiVersion":"admissionregistration.k8s.io/v1","kind":"ValidatingAdmissionPolicy",""" +
                """"metadata":{"name":"$name","labels":{${KubectlAdmin.itLabel(SUITE)}}},""" +
                """"spec":{"failurePolicy":"Fail","matchConstraints":{"resourceRules":[{"apiGroups":["","$GROUP"],"apiVersions":["*"],""" +
                """"operations":["CREATE","UPDATE"],"resources":["configmaps","gadgets"]}]},""" +
                """"validations":[{"expression":${JsonPrimitive(unlabelled(label))},""" +
                """"message":"pock8s-it $label says no","reason":"$reason"}]}}"""

        /**
         * The webhook configuration of [namespace]'s ConfigMaps: `probe` at [url]; with [down], a second one at a port
         * nobody listens on, for objects labelled [DOWN].
         */
        fun webhookJson(name: String, namespace: String, url: String, caBundle: String, down: Boolean): String {
            fun hook(hookName: String, at: String, selector: String) =
                """{"name":"$hookName.$GROUP","admissionReviewVersions":["v1"],"sideEffects":"None","failurePolicy":"Fail",""" +
                    """"timeoutSeconds":5,"clientConfig":{"url":"$at","caBundle":"$caBundle"},""" +
                    """"namespaceSelector":{"matchLabels":{"kubernetes.io/metadata.name":"$namespace"}},$selector""" +
                    """"rules":[{"apiGroups":[""],"apiVersions":["v1"],"operations":["CREATE","UPDATE"],"resources":["configmaps"]}]}"""
            val hooks = listOfNotNull(
                hook("probe", url, ""),
                if (down) {
                    hook("down", url.replace(Regex(":[0-9]+/"), ":1/"), """"objectSelector":{"matchLabels":{"$DOWN":"yes"}},""")
                } else {
                    null
                },
            )
            return """{"apiVersion":"admissionregistration.k8s.io/v1","kind":"ValidatingWebhookConfiguration",""" +
                """"metadata":{"name":"$name","labels":{${KubectlAdmin.itLabel(SUITE)}}},""" +
                """"webhooks":[${hooks.joinToString(",")}]}"""
        }

        /** `data.keep` for the path of the key `keep` of `data`. */
        fun ObjectPath.dotted(): String = steps.joinToString(".") { (it as? ObjectPath.Step.Key)?.name ?: "$it" }
    }
}
