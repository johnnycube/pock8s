package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.KubeEngines
import io.github.johnnycube.kubekmp.client.platformDefault
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.transport.JvmClientIdentity
import io.github.johnnycube.kubekmp.transport.NoCredentialSource
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.edit.ChangeOrigin
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.GuardDecision
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.EditPreparation
import io.github.johnnycube.pock8s.domain.model.EditProblem
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldOwner
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PreparedEdit
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.SessionRevisions
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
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
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.edit.ApplyEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.EditConflict
import io.github.johnnycube.pock8s.domain.usecase.edit.EditOpening
import io.github.johnnycube.pock8s.domain.usecase.edit.EditPreview
import io.github.johnnycube.pock8s.domain.usecase.edit.PreviewEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.RebaseOutcome
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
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
import java.net.URLDecoder
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.X509KeyManager
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * The YAML edit (M4-1 step A5) against the throwaway k3d cluster `pock8s-test` named by `POCK8S_IT_KUBECONFIG`, as the
 * other live tests reach it: skipped when the variable is unset, never the default kubeconfig, only the context of that
 * cluster, kubectl on the path for the setup ([KubectlAdmin]). Each test works in a namespace of its own,
 * `POCK8S_IT_NAMESPACE_PREFIX` (default `pock8s-it-`) plus `edit-` and its subject, deleted at the end; the admission
 * policies of the warning test are cluster-wide, carry the namespace in their name, bind to that namespace alone and are
 * deleted at the end too.
 *
 * Everything an edit does in the app runs here as the app runs it: the gateway's session (its edit port and its write
 * channel, on kube-kmp's client and OkHttp engine) under the domain's use cases (`OpenEdit`, `PrepareEdit`,
 * `PreviewEdit`, `ApplyEdit`, `ReadEditConflict`, `RebaseEdit`) and the guard's receipt. The session's server is a local
 * HTTPS proxy in front of the cluster ([CapturingProxy]), with a service account's token it passes on: it records every
 * write as it arrived, so a test sees the bytes the cluster got, and it can answer one write itself where the API server
 * gives no such answer on demand. Everything else it forwards, the server's `Warning` headers included, and the cluster
 * applies what gets through.
 *
 * The apply path (server-side apply with `pock8s`) has no screen yet (M4-8): its cases send through the same session's
 * write channel with tickets of the test's guard ([TestWriteAuthority.ticket]), and the guard's own decision for them is
 * asked separately. Every refusal has a control next to it that is sent and applied.
 */
class LiveEditTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()
    private val prefix = System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "edit-"

    private val adminWrites = KubectlAdmin(path, CONTEXT)
    private val vault = FakeCredentialVault()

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

    private fun live(block: suspend CoroutineScope.() -> Unit) = runBlocking<Unit> { withTimeout(5.minutes) { block() } }

    /** The cluster as a test reaches it: its address on this computer, its CA and an admin client that reads back. */
    private class Cluster(val origin: String, val caPem: String, val admin: KubeClient)

    /** Reads the kubeconfig and makes [namespace] with a service account `editor` bound to `edit` in it. */
    private suspend fun cluster(namespace: String): Pair<Cluster, String> {
        assumeTrue("POCK8S_IT_KUBECONFIG is not set", path.isNotBlank())
        val file = File(path)
        assumeTrue("POCK8S_IT_KUBECONFIG names no file", file.isFile)
        check(file.canonicalPath != File(System.getProperty("user.home"), ".kube/config").canonicalPath) { "never the default kubeconfig" }
        val reader = gatewayFor(TestWriteAuthority(sha256 = SHA256)).kubeconfigReader
        val preview = (reader.read(KubeconfigSource(SecretValue(file.readText()))) as Outcome.Success).value
        val context = preview.contexts.single { it.contextName == CONTEXT }
        val identity = keyManagerOf(assertIs<ImportedCredential.ClientCertificate>(context.credential))
        val caPem = requireNotNull(context.tls.caPem)
        // k3d publishes the API on 0.0.0.0; the computer running the test reaches it on 127.0.0.1, which is in its SANs.
        val origin = "https://127.0.0.1:${requireNotNull(context.serverAddress).origin.port}"
        val engines = KubeEngines.platformDefault()
        val admin = Connections(engines).client(
            Endpoint(address(origin), TlsMode.Verified(TrustRoots.CustomCa(caPem))),
            NoCredentialSource,
            identity = object : JvmClientIdentity {
                override val id: String = "pock8s-it-edit-admin"

                override fun keyManager(): X509KeyManager = identity
            },
        )
        closing += {
            admin.close()
            engines.close()
        }
        adminWrites.create(NAMESPACES.clusterWide(), parse("""{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"$namespace"}}"""))
        closing += { adminWrites.delete(NAMESPACES.obj(namespace)) }
        adminWrites.create(
            SERVICE_ACCOUNTS.inNamespace(namespace),
            parse("""{"apiVersion":"v1","kind":"ServiceAccount","metadata":{"name":"editor","namespace":"$namespace"}}"""),
        )
        adminWrites.create(
            ROLE_BINDINGS.inNamespace(namespace),
            parse(
                """{"apiVersion":"rbac.authorization.k8s.io/v1","kind":"RoleBinding","metadata":{"name":"editor","namespace":"$namespace"},
                "roleRef":{"apiGroup":"rbac.authorization.k8s.io","kind":"ClusterRole","name":"edit"},
                "subjects":[{"kind":"ServiceAccount","name":"editor","namespace":"$namespace"}]}""",
            ),
        )
        return Cluster(origin, caPem, admin) to adminWrites.token(namespace, "editor")
    }

    private fun gatewayFor(authority: TestWriteAuthority): KubeGateway = KubeGateway.create(
        GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser()),
        clientKeys = { _ -> Outcome.Failure(KubeFailure.Unexpected("no client key")) },
        channels = KubeWriteChannels.forTests(authority.guard),
        masking = KubeFixtures.editMasking(),
        reveals = authority.secretReveals,
    ).also { gateway -> closing += { gateway.close() } }

    /**
     * One namespace on the cluster, reached through a [CapturingProxy] by registrations with the service account's token,
     * and the edit pipeline of [authority] over the gateway's real sessions.
     */
    private inner class Rig(val namespace: String, val authority: TestWriteAuthority = TestWriteAuthority(sha256 = SHA256)) {
        lateinit var cluster: Cluster
        lateinit var proxy: CapturingProxy
        lateinit var endpoint: Endpoint
        private lateinit var token: String
        val gateway = gatewayFor(authority)
        val sessions = LiveSessions()
        val log = FakeActionLogStore()
        private val gate = authority.writeGate(authority.clusters, sessions, log, Clock.System, SequentialIds())
        private val previewWrite = authority.previewWrite(authority.clusters, sessions, log, Clock.System, SequentialIds())
        val openEdit = authority.openEdit(sessions)
        val prepareEdit = authority.prepareEdit(sessions)
        val previewEdit = PreviewEdit(previewWrite, PlanWrite(authority.clusters, authority.guard), authority.editFloors)
        val applyEdit = ApplyEdit(gate)
        val readConflict = authority.readEditConflict(sessions)
        val rebase = authority.rebaseEdit(sessions)

        suspend fun start(): Rig {
            val (reached, account) = cluster(namespace)
            cluster = reached
            token = account
            proxy = CapturingProxy(reached.origin, reached.caPem)
            val root = HeldCertificate.Builder().certificateAuthority(0).commonName("pock8s-a5-proxy-ca").ecdsa256().build()
            val leaf = HeldCertificate.Builder().commonName("127.0.0.1").addSubjectAlternativeName("127.0.0.1")
                .signedBy(root).ecdsa256().build()
            val server = MockWebServer().apply {
                useHttps(HandshakeCertificates.Builder().heldCertificate(leaf, root.certificate).build().sslSocketFactory())
                dispatcher = proxy
                start(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0)
            }
            closing += {
                server.close()
                proxy.close()
            }
            endpoint = Endpoint(address("https://127.0.0.1:${server.port}"), TlsMode.Verified(TrustRoots.CustomCa(root.certificatePem())))
            return this
        }

        /** A registration of the proxied server with the service account's token, saved and with a live session. */
        suspend fun register(id: String, environment: Environment = Environment.LAB): ClusterConfig {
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

        /** A session of this rig's gateway for a registration another rig saved. */
        suspend fun attach(config: ClusterConfig) {
            val session = gateway.sessionFactory.create(config)
            closing += { session.close() }
            sessions.put(config.id, session)
        }

        fun session(cluster: ClusterConfig): ManagedClusterSession = sessions.managed(cluster.id)

        suspend fun opened(cluster: ClusterConfig, ref: ObjectRef): EditBase =
            assertIs<EditOpening.Opened>(openEdit(cluster.id, ref), "open $ref").base

        suspend fun ready(cluster: ClusterConfig, base: EditBase, text: String): PreparedEdit =
            assertIs<EditPreparation.Ready>(prepareEdit(cluster.id, base, text), "prepare ${base.ref}").edit

        suspend fun preview(cluster: ClusterConfig, edit: PreparedEdit): EditPreview = previewEdit(cluster.id, edit)

        suspend fun previewed(cluster: ClusterConfig, edit: PreparedEdit): EditPreview.Ready {
            val preview = preview(cluster, edit)
            return assertIs<EditPreview.Ready>(preview, "dry run of ${edit.base.ref}: $preview")
        }

        /** The body the gateway's edit port renders for [text], which the dry run and the save must send as it is. */
        suspend fun body(cluster: ClusterConfig, base: EditBase, text: String): String =
            assertIs<Rendered.Body>((session(cluster).edits as KubeEditPort).rendered(base, text)).body

        suspend fun save(cluster: ClusterConfig, ready: EditPreview.Ready, confirmation: Confirmation = confirmed(ready)): WriteProgress =
            applyEdit(cluster.id, ready, confirmation).last()

        suspend fun saved(cluster: ClusterConfig, ready: EditPreview.Ready, confirmation: Confirmation = confirmed(ready)): WriteResult {
            val progress = save(cluster, ready, confirmation)
            return assertIs<WriteProgress.Finished>(progress, "save of ${ready.base.ref}: $progress").result
        }

        suspend fun conflict(cluster: ClusterConfig, edit: PreparedEdit): EditConflict = when (val read = readConflict(cluster.id, edit)) {
            is Outcome.Success -> read.value
            is Outcome.Failure -> fail("conflict of ${edit.base.ref}: ${read.failure}")
        }

        /** A request straight to the session's write channel, on a ticket of this guard: the apply path, which has no screen. */
        suspend fun sent(cluster: ClusterConfig, request: ActionRequest, dryRun: Boolean = false): WriteResult =
            session(cluster).writes.send(authority.ticket(cluster.id, request, dryRun))

        /** The digest the action log keeps for the [dryRun] row of the edit of [name], the last one. */
        fun loggedDigest(name: String, dryRun: Boolean): String {
            val row = log.entries.last { it.names == listOf(name) && it.dryRun == dryRun && it.verb == ActionVerb.UPDATE }
            return requireNotNull(Regex("sha256=([0-9a-f]{64})").find(row.detail.orEmpty())).groupValues[1]
        }

        suspend fun configMap(name: String, data: Map<String, String>, labels: Map<String, String> = emptyMap()) {
            adminWrites.create(CONFIG_MAPS.inNamespace(namespace), parse(configMapJson(namespace, name, data, labels)))
        }

        suspend fun data(name: String): Map<String, String> = cluster.admin.get(CONFIG_MAPS.obj(name, namespace)).stringMap("data")

        suspend fun version(name: String): String? = cluster.admin.get(CONFIG_MAPS.obj(name, namespace)).resourceVersion
    }

    private suspend fun rig(subject: String, authority: TestWriteAuthority = TestWriteAuthority(sha256 = SHA256)): Rig =
        Rig(prefix + subject, authority).start()

    /** The confirmation the friction of [ready] asks for, made as `ui-kit`'s `DiffConfirmation` makes it, with its receipt. */
    private fun confirmed(ready: EditPreview.Ready): Confirmation = when (val friction = ready.friction) {
        is Friction.DiffConfirm -> Confirmation.DiffAccepted(ready.receipt, held = friction.holdToConfirm)
        is Friction.TypedConfirmation -> Confirmation.Typed(friction.text, ready.receipt)
        else -> fail("an edit asks for the diff or the name, not $friction")
    }

    /**
     * A ConfigMap is edited, dry run and saved with update: the dry run and the save each reach the cluster as one
     * `PUT` whose body is byte for byte the body the edit port rendered, whose SHA-256 the action log keeps for that row,
     * with `fieldManager=pock8s`, `fieldValidation=Strict` and `dryRun=All` exactly on the dry run; the dry run stores
     * nothing, the save stores the edit, and `pock8s` (Update) owns the field afterwards. Then the same edit, still based
     * on the version before the save, is a stale conflict at its dry run (409), and the cluster keeps the saved value.
     */
    @Test
    fun anEditIsDryRunAndSavedAsExactlyTheConfirmedBytesThenAStaleOneIsAConflict() = live {
        val rig = rig("bytes")
        val lab = rig.register("itbytes")
        rig.configMap("settings", mapOf("mode" to "alpha", "greeting" to "grüße \"quoted\" ✓"))
        val ref = ObjectRef(GroupKind.CONFIG_MAP, rig.namespace, "settings")
        val base = rig.opened(lab, ref)
        val before = rig.version("settings")
        val text = base.text.replace("mode: alpha", "mode: beta")
        assertNotEquals(base.text, text)
        val expected = rig.body(lab, base, text)
        val ready = rig.previewed(lab, rig.ready(lab, base, text))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, ready.tier)
        assertEquals(Friction.DiffConfirm(holdToConfirm = false), ready.friction)
        val change = ready.diff.entries.singleOrNull() ?: fail("one change: ${ready.diff.entries}")
        assertEquals("data.mode", change.path.text)
        assertEquals(ChangeOrigin.YOURS, change.origin)
        assertEquals(FieldNode.Text("beta"), change.after)
        assertTrue(ready.fromServer, "the diff is the server's answer")
        assertEquals(before, rig.version("settings"), "the dry run stores nothing")

        val dryRun = rig.proxy.writes().singleOrNull() ?: fail("one write: ${rig.proxy.writes().map { "${it.method} ${it.path}" }}")
        assertEquals("PUT", dryRun.method)
        assertEquals("/api/v1/namespaces/${rig.namespace}/configmaps/settings", dryRun.path)
        assertEquals(
            listOf("dryRun" to "All", "fieldManager" to "pock8s", "fieldValidation" to "Strict"),
            dryRun.query.sortedBy { it.first },
        )
        assertEquals("application/json", dryRun.contentType?.substringBefore(';'))
        assertContentEquals(expected.encodeToByteArray(), dryRun.body, "the dry run sent the rendered body")
        assertEquals(hex(SHA256(dryRun.body)), rig.loggedDigest("settings", dryRun = true), "the bytes the permit and the log bind")

        assertIs<WriteResult.Accepted>(rig.saved(lab, ready))
        val save = rig.proxy.writes().last()
        assertEquals(2, rig.proxy.writes().size)
        assertEquals("PUT", save.method)
        assertEquals(listOf("fieldManager" to "pock8s", "fieldValidation" to "Strict"), save.query.sortedBy { it.first })
        assertContentEquals(dryRun.body, save.body, "the save sent exactly the bytes of the dry run the user confirmed")
        assertEquals(hex(SHA256(save.body)), rig.loggedDigest("settings", dryRun = false))
        assertEquals(mapOf("mode" to "beta", "greeting" to "grüße \"quoted\" ✓"), rig.data("settings"))
        val owners = rig.opened(lab, ref).ownership.ownersOf(ObjectPath.of("data", "mode"))
        assertTrue(owners.any { it.manager == "pock8s" && it.operation == "Update" }, "$owners")

        // The base still says the version before the save: the server refuses it as stale, already at the dry run.
        val stale = rig.preview(lab, rig.ready(lab, base, base.text.replace("mode: alpha", "mode: gamma")))
        assertEquals(EditPreview.Stale, stale)
        assertEquals(409, rig.proxy.writes().last().answered)
        assertEquals("beta", rig.data("settings")["mode"])
    }

    /**
     * The acceptance case of M4-1 against the cluster. A change by kubectl between the opening and the dry run is a stale
     * conflict at the dry run; the conflict view names kubectl as the owner of what it changed, the rebase keeps both
     * changes and saves after a new dry run. A change by kubectl between the dry run and the save is a stale 409 at the
     * save; their value wins by default (nothing left to save), and overwriting it needs T3: the diff alone is refused,
     * the typed name sends.
     */
    @Test
    fun aConcurrentChangeIsAConflictAtTheDryRunOrTheSaveAndRebasesOrOverwrites() = live {
        val rig = rig("conflict")
        val lab = rig.register("itconflict")
        rig.configMap("shared", mapOf("mine" to "one", "theirs" to "one"))
        val ref = ObjectRef(GroupKind.CONFIG_MAP, rig.namespace, "shared")
        val target = CONFIG_MAPS.obj("shared", rig.namespace)

        // Between the opening and the dry run.
        val base = rig.opened(lab, ref)
        adminWrites.patchMerge(target, """{"data":{"theirs":"two"}}""")
        val mine = rig.ready(lab, base, base.text.replace("mine: one", "mine: two"))
        assertEquals(EditPreview.Stale, rig.preview(lab, mine))
        assertEquals(409, rig.proxy.writes().last().answered, "the dry run was answered 409")
        val conflict = rig.conflict(lab, mine)
        val theirs = conflict.theirChanges.single()
        assertEquals("data.theirs", theirs.path.text)
        assertTrue(theirs.owners.any { it.manager == "kubectl-patch" }, "${theirs.owners}")
        assertTrue(conflict.overlaps.isEmpty())
        assertTrue(conflict.myChanges.single().clean)
        val rebased = assertIs<RebaseOutcome.Rebased>(rig.rebase(lab.id, conflict))
        assertFalse(rebased.keptMine)
        val again = rig.previewed(lab, rig.ready(lab, rebased.base, rebased.text))
        assertEquals(Friction.DiffConfirm(holdToConfirm = false), again.friction)
        assertIs<WriteResult.Accepted>(rig.saved(lab, again))
        assertEquals(mapOf("mine" to "two", "theirs" to "two"), rig.data("shared"))

        // Between the dry run and the save.
        val second = rig.opened(lab, ref)
        val edited = rig.ready(lab, second, second.text.replace("mine: two", "mine: three"))
        val previewed = rig.previewed(lab, edited)
        adminWrites.patchMerge(target, """{"data":{"mine":"nine"}}""")
        val refused = rig.saved(lab, previewed)
        val stalePut = rig.proxy.writes().last()
        assertEquals("PUT", stalePut.method)
        assertEquals(409, stalePut.answered, "the proxy saw the save answered 409")
        assertEquals(WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Stale)), refused.withoutAnswer())
        assertEquals("nine", rig.data("shared")["mine"], "the stale save changed nothing")
        val overlap = rig.conflict(lab, edited)
        assertEquals(listOf("data.mine"), overlap.overlaps.map { it.path.text })
        // Theirs by default: the merge is the object as it is, so there is nothing to save.
        val theirsWin = assertIs<RebaseOutcome.Rebased>(rig.rebase(lab.id, overlap))
        assertEquals(EditPreparation.Unchanged, rig.prepareEdit(lab.id, theirsWin.base, theirsWin.text))
        // Overwrite: mine on the overlap, T3, the name typed after a new dry run.
        val overwrite = assertIs<RebaseOutcome.Rebased>(rig.rebase(lab.id, overlap, overlap.keepingMine()))
        assertTrue(overwrite.keptMine)
        val typed = rig.previewed(lab, rig.ready(lab, overwrite.base, overwrite.text))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, typed.tier)
        val name = assertIs<Friction.TypedConfirmation>(typed.friction)
        assertEquals("shared", name.text)
        assertIs<WriteProgress.Rejected>(rig.save(lab, typed, Confirmation.DiffAccepted(typed.receipt, held = true)))
        assertEquals("nine", rig.data("shared")["mine"], "the diff alone does not overwrite")
        assertIs<WriteResult.Accepted>(rig.saved(lab, typed, Confirmation.Typed("shared", typed.receipt)))
        assertEquals(mapOf("mine" to "three", "theirs" to "two"), rig.data("shared"))
    }

    /**
     * A Deployment's image edited, and its strategy switched from Recreate to RollingUpdate: the diff shows the image and
     * the type as the user's changes, the rolling update's limits the server defaults as set by the server, and that a
     * rollout starts; afterwards `pock8s` (Update) owns the image.
     */
    @Test
    fun aDeploymentImageEditShowsTheServersDefaultsAndTheRolloutAndPock8sOwnsTheImage() = live {
        val rig = rig("deploy")
        val lab = rig.register("itdeploy")
        adminWrites.create(DEPLOYMENTS.inNamespace(rig.namespace), parse(deployment(rig.namespace)))
        val ref = ObjectRef(GroupKind.DEPLOYMENT, rig.namespace, "web")
        val base = rig.opened(lab, ref)
        val text = base.text.replace("image: busybox:1.36", "image: busybox:1.37").replace("type: Recreate", "type: RollingUpdate")
        val ready = rig.previewed(lab, rig.ready(lab, base, text))
        val image = ready.diff.entries.single { it.path.text.endsWith(".image") }
        assertEquals(ChangeOrigin.YOURS, image.origin)
        assertEquals(FieldNode.Text("busybox:1.37"), image.after)
        assertTrue(image.owners.any { it.manager == "kubectl-create" }, "the owner before the edit: ${image.owners}")
        assertEquals(ChangeOrigin.YOURS, ready.diff.entries.single { it.path.text == "spec.strategy.type" }.origin)
        // The server defaults the rolling update's limits that the edit did not write.
        val defaulted = ready.diff.entries.single { it.path.text == "spec.strategy.rollingUpdate" }
        assertEquals(ChangeOrigin.SERVER, defaulted.origin)
        assertEquals(null, defaulted.before)
        println("A5 evidence: deployment diff ${ready.diff.entries.map { "${it.path.text} ${it.origin} ${it.after}" }}")
        assertTrue(ready.diff.startsRollout, "the generation rises")
        assertIs<WriteResult.Accepted>(rig.saved(lab, ready))

        val after = rig.opened(lab, ref)
        assertEquals("busybox:1.37", rig.cluster.admin.get(DEPLOYMENTS.obj("web", rig.namespace)).raw.toString().let { raw ->
            Regex("\"image\":\"([^\"]+)\"").find(raw)?.groupValues?.get(1)
        })
        val owners = after.ownership.ownersOf(image.path)
        assertTrue(owners.any { it.manager == "pock8s" && it.operation == "Update" }, "$owners")
        assertFalse(owners.any { it.manager == "kubectl-create" }, "an update takes over what it changed: $owners")
    }

    /**
     * An object made with client-side `kubectl apply` carries `last-applied-configuration`, which the editor shows as a
     * masked token: after an edit of its data, the annotation on the cluster is unchanged byte for byte, and the data
     * holds the edit.
     */
    @Test
    fun aClientSideAppliedObjectKeepsItsLastAppliedAnnotationByteForByte() = live {
        val rig = rig("applied")
        val lab = rig.register("itapplied")
        adminWrites.apply(rig.namespace, configMapJson(rig.namespace, "applied", mapOf("level" to "low")))
        val target = CONFIG_MAPS.obj("applied", rig.namespace)
        val annotation = adminWrites.json(target).stringMap("metadata", "annotations")[LAST_APPLIED]
        assertTrue(!annotation.isNullOrEmpty())
        val base = rig.opened(lab, ObjectRef(GroupKind.CONFIG_MAP, rig.namespace, "applied"))
        assertFalse(annotation in base.text, "the annotation is masked in the editor")
        assertTrue(MARKER in base.text)
        val ready = rig.previewed(lab, rig.ready(lab, base, base.text.replace("level: low", "level: high")))
        assertEquals(listOf("data.level"), ready.diff.entries.map { it.path.text })
        assertIs<WriteResult.Accepted>(rig.saved(lab, ready))
        val after = adminWrites.json(target)
        assertEquals(annotation, after.stringMap("metadata", "annotations")[LAST_APPLIED])
        assertEquals("high", after.stringMap("data")["level"])
    }

    /**
     * A Secret's label edited (T3): its values reach neither the editor's text nor the answer, they go back to the
     * cluster unchanged (compared through `kubectl get -o json`), and a value typed where a masked one was, or
     * `stringData`, is refused before any dry run. The control is the label's save.
     */
    @Test
    fun aSecretEditKeepsItsValuesMaskedAndUnchanged() = live {
        val rig = rig("secret")
        val lab = rig.register("itsecret")
        adminWrites.create(SECRETS.inNamespace(rig.namespace), parse(secret(rig.namespace)))
        val target = SECRETS.obj("db", rig.namespace)
        val data = adminWrites.json(target).raw["data"]
        val base = rig.opened(lab, ObjectRef(GroupKind.SECRET, rig.namespace, "db"))
        for (value in listOf(PASSWORD, PASSWORD_B64, USER_B64)) assertFalse(value in base.text, "a value in the editor's text")
        assertTrue(MARKER in base.text)

        val ready = rig.previewed(lab, rig.ready(lab, base, base.text.replace("team: payments", "team: billing")))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, ready.tier)
        assertEquals("db", assertIs<Friction.TypedConfirmation>(ready.friction).text)
        assertEquals(listOf("metadata.labels.team"), ready.diff.entries.map { it.path.text })
        assertIs<FieldNode.Masked>(ready.stored.at("data", "password"), "the dry run's answer is masked")
        val saved = assertIs<WriteResult.Accepted>(rig.saved(lab, ready))
        val answer = requireNotNull(saved.answer)
        assertIs<FieldNode.Masked>(answer.content.at("data", "password"))
        assertIs<FieldNode.Masked>(answer.content.at("data", "user"))
        assertFalse(listOf(PASSWORD, PASSWORD_B64, USER_B64).any { it in answer.toString() || it in answer.content.toString() })
        val after = adminWrites.json(target)
        assertEquals(data, after.raw["data"], "the values went back unchanged")
        assertEquals("billing", after.labels["team"])
        assertTrue(rig.log.entries.none { "sha256=" in it.detail.orEmpty() }, "no digest of a Secret's body in the log")

        val opened = rig.opened(lab, ObjectRef(GroupKind.SECRET, rig.namespace, "db"))
        val token = requireNotNull(Regex("password: (\\S+)").find(opened.text)).groupValues[1]
        val typed = rig.prepareEdit(lab.id, opened, opened.text.replace("password: $token", "password: bmV3LXZhbHVl"))
        assertTrue(assertIs<EditPreparation.Invalid>(typed).problems.any { it.kind == EditProblem.Kind.MASKED_VALUE_SET }, "$typed")
        val stringData = rig.prepareEdit(lab.id, opened, opened.text.trimEnd() + "\nstringData:\n  other: clear-text\n")
        assertIs<EditPreparation.Invalid>(stringData, "$stringData")
        assertEquals(data, adminWrites.json(target).raw["data"])

        // A value changed by kubectl after the opening: the values are put back only from the object at the base's
        // version (S6), so the edit is a stale conflict before any dry run. Opened again, the same edit previews.
        val writes = rig.proxy.writes().size
        adminWrites.patchMerge(target, """{"data":{"password":"${Base64.encode("pock8s-it-rotated-value-9876".encodeToByteArray())}"}}""")
        val late = rig.prepareEdit(lab.id, opened, opened.text.replace("team: billing", "team: ops"))
        assertEquals(EditPreparation.Failed(KubeFailure.Conflict(ConflictReason.Stale)), late)
        assertEquals(writes, rig.proxy.writes().size, "nothing was sent")
        val reopened = rig.opened(lab, ObjectRef(GroupKind.SECRET, rig.namespace, "db"))
        val control = rig.previewed(lab, rig.ready(lab, reopened, reopened.text.replace("team: billing", "team: ops")))
        assertEquals(listOf("metadata.labels.team"), control.diff.entries.map { it.path.text })
    }

    /**
     * Admission policies with the Warn and Deny actions (ValidatingAdmissionPolicy, GA on the cluster's 1.37): a
     * ConfigMap edit that the Warn policy matches shows its warning on the dry run (the same edit without the key does
     * not); a Secret edit whose policy quotes `object.data.password` in its `messageExpression` shows the warning with the
     * value hidden, and when the Deny policy refuses with the value in its message, the refusal holds no value either.
     */
    @Test
    fun aPolicysWarningIsShownOnTheDryRunWithASecretsValueHidden() = live {
        val rig = rig("warn")
        val lab = rig.register("itwarn")
        val policies = listOf(
            policy("${rig.namespace}-cm", "configmaps", "!has(object.data) || !('warnme' in object.data)", "'pock8s-it: warnme is set'"),
            policy(
                "${rig.namespace}-quote", "secrets", "!has(object.metadata.labels) || !('quote' in object.metadata.labels)",
                "'pock8s-it quotes: ' + string(object.data.password) + ' end'",
            ),
            policy(
                "${rig.namespace}-deny", "secrets", "!has(object.metadata.labels) || !('deny' in object.metadata.labels)",
                "'pock8s-it denies: ' + string(object.data.password) + ' end'",
            ),
        )
        for ((name, body) in policies) {
            adminWrites.create(POLICIES.clusterWide(), parse(body))
            closing += { adminWrites.delete(POLICIES.obj(name)) }
            val action = if (name.endsWith("-deny")) "Deny" else "Warn"
            adminWrites.create(POLICY_BINDINGS.clusterWide(), parse(binding(name, action, rig.namespace)))
            closing += { adminWrites.delete(POLICY_BINDINGS.obj(name)) }
        }
        rig.configMap("settings", mapOf("plain" to "kept"))
        adminWrites.create(SECRETS.inNamespace(rig.namespace), parse(secret(rig.namespace)))

        val cmBase = rig.opened(lab, ObjectRef(GroupKind.CONFIG_MAP, rig.namespace, "settings"))
        val withKey = rig.ready(lab, cmBase, sibling(cmBase.text, "plain: kept", "warnme: \"1\""))
        // A policy takes effect once the API server has loaded it: the first dry run that warns.
        val warned = eventually("the policy's warning") { rig.previewed(lab, withKey).takeIf { ready -> ready.warnings.isNotEmpty() } }
        assertTrue(warned.warnings.single { "pock8s-it" in it }.endsWith("pock8s-it: warnme is set"), "${warned.warnings}")
        println("A5 evidence: configmap warning ${warned.warnings}")
        // The control runs once the policy is proven loaded: before, it would pass for no warning at all.
        val control = rig.previewed(lab, rig.ready(lab, cmBase, cmBase.text.replace("plain: kept", "plain: changed")))
        assertTrue(control.warnings.none { "pock8s-it" in it }, "${control.warnings}")

        val secretBase = rig.opened(lab, ObjectRef(GroupKind.SECRET, rig.namespace, "db"))
        val quoted = rig.ready(lab, secretBase, sibling(secretBase.text, "team: payments", "quote: \"yes\""))
        val quoting = eventually("the quoting policy's warning") { rig.previewed(lab, quoted).takeIf { it.warnings.isNotEmpty() } }
        val warning = quoting.warnings.single { "pock8s-it quotes" in it }
        assertTrue(PASSWORD !in warning && PASSWORD_B64 !in warning, "the value is hidden")
        assertTrue("⟪secret value hidden⟫" in warning, warning)
        assertTrue(warning.startsWith("pock8s-it quotes: ") || "pock8s-it quotes: " in warning, "the rest of the warning stays: $warning")
        val quotedBy = rig.proxy.warningsSeen().filter { "pock8s-it quotes" in it }
        println("A5 evidence: quoting warning as the channel gave it: $warning")
        val form = when {
            quotedBy.any { PASSWORD in it } -> "decoded"
            quotedBy.any { PASSWORD_B64 in it } -> "as base64"
            else -> "not at all"
        }
        println("A5 evidence: the cluster's header quoted the value $form")
        assertTrue(quotedBy.any { PASSWORD in it || PASSWORD_B64 in it }, "the cluster did quote the value")

        val denied = rig.ready(lab, secretBase, sibling(secretBase.text, "team: payments", "deny: \"yes\""))
        val refusal = eventually("the deny policy") { rig.preview(lab, denied).takeIf { it !is EditPreview.Ready } }
        val words = when (refusal) {
            is EditPreview.Invalid -> refusal.causes.joinToString { "${it.field} ${it.reason} ${it.message}" }
            is EditPreview.Refused -> (refusal.failure as? KubeFailure.Server)?.message.orEmpty() + " ${refusal.failure}"
            else -> fail("a refusal, not $refusal")
        }
        assertTrue(PASSWORD !in words && PASSWORD_B64 !in words, "no value in the refusal: $words")
        println("A5 evidence: deny refusal $refusal / $words")
        assertTrue(
            rig.proxy.writes().any { it.answered == 422 && (PASSWORD in it.answer || PASSWORD_B64 in it.answer) },
            "the cluster did quote the value in its refusal",
        )
    }

    /**
     * The server's refusals of a dry run, each next to the same edit without the fault, which previews: an unknown field
     * is a 400 of strict validation that names the field; an invalid key is a 422 whose causes name the field.
     */
    @Test
    fun anUnknownFieldAndAnInvalidValueAreRefusedAtTheDryRunWithTheFieldNamed() = live {
        val rig = rig("invalid")
        val lab = rig.register("itinvalid")
        rig.configMap("settings", mapOf("plain" to "kept"))
        val base = rig.opened(lab, ObjectRef(GroupKind.CONFIG_MAP, rig.namespace, "settings"))
        rig.previewed(lab, rig.ready(lab, base, base.text.replace("plain: kept", "plain: changed")))

        val unknown = rig.preview(lab, rig.ready(lab, base, base.text.trimEnd() + "\nsurplus: field\n"))
        val failure = assertIs<EditPreview.Refused>(unknown).failure
        val message = assertIs<KubeFailure.Server>(failure, "$failure").message.orEmpty()
        assertEquals(400, failure.code)
        assertTrue("surplus" in message, message)

        val invalid = rig.preview(lab, rig.ready(lab, base, sibling(base.text, "plain: kept", "\"bad key!\": x")))
        val causes = assertIs<EditPreview.Invalid>(invalid, "$invalid").causes
        assertTrue(causes.any { it.field.orEmpty().contains("bad key!") }, "$causes")
        assertEquals(mapOf("plain" to "kept"), rig.data("settings"))
        println("A5 evidence: unknown field 400: $message")
        println("A5 evidence: 422 causes: ${causes.joinToString { "${it.field}: ${it.reason}: ${it.message}" }}")
    }

    /**
     * Server-side apply with the field manager `pock8s`, the path of M4-8, sent through the channel. An apply of a field
     * kubectl created, and of one a second manager applied, is a field-manager conflict that names each owner and how it
     * wrote; the guard asks the typed name for the same apply with `force` (T3) and the diff for one without; the forced
     * apply takes the fields, which `pock8s` (Apply) then owns. Each apply of the existing object carries its current
     * `resourceVersion`, as a manifest's does: one without a version of an object that exists sends nothing (M4-8 design
     * 7.3). An apply carrying an old `resourceVersion` is stale; one of a new object, without a version, whose 409 names
     * no field (made by the proxy: the API server gives none on demand, and a wrong uid is a 422) offers nothing to force.
     * The apply path cannot be confirmed without a dry run's receipt, which only the edit's preview gives today.
     */
    @Test
    fun anApplyListsTheOwnersOfItsConflictsAndForceTakesThemAtT3() = live {
        val rig = rig("apply")
        val lab = rig.register("itapply")
        rig.configMap("owned", mapOf("created" to "kubectl"))
        adminWrites.serverSideApply(rig.namespace, configMapJson(rig.namespace, "owned", mapOf("other" to "theirs")), "pock8s-it-other")
        fun apply(data: String, force: Boolean = false, version: String? = null, name: String = "owned") = EditRequests.request(
            ActionVerb.APPLY, GroupKind.CONFIG_MAP, rig.namespace, name, force = force,
            body = """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"$name","namespace":"${rig.namespace}"""" +
                (version?.let { ""","resourceVersion":"$it"""" } ?: "") + """},"data":$data}""",
        )
        val writesBefore = rig.proxy.writes().size
        val unversioned = rig.sent(lab, apply("""{"created":"pock8s"}"""), dryRun = true)
        assertEquals(WriteResult.Failed(KubeFailure.Changed(ObjectRef(GroupKind.CONFIG_MAP, rig.namespace, "owned"))), unversioned)
        assertEquals(writesBefore, rig.proxy.writes().size, "an unversioned apply of an object that exists sends nothing")
        val taking = apply("""{"created":"pock8s","other":"pock8s"}""", version = rig.version("owned"))
        for (dryRun in listOf(true, false)) {
            val failed = assertIs<WriteResult.Failed>(rig.sent(lab, taking, dryRun))
            val owners = assertIs<ConflictReason.FieldManagers>(assertIs<KubeFailure.Conflict>(failed.failure).reason).fields
            assertEquals(
                setOf(
                    FieldManagerConflict(".data.created", "kubectl-create", "Update", null, "v1"),
                    FieldManagerConflict(".data.other", "pock8s-it-other", "Apply", null, null),
                ),
                owners.toSet(),
            )
        }
        assertEquals(mapOf("created" to "kubectl", "other" to "theirs"), rig.data("owned"))

        val asked = assertIs<GuardDecision.Proceed>(rig.authority.guard.decide(apply("{}", force = true), lab.id))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, asked.tier)
        assertEquals("owned", assertIs<Friction.TypedConfirmation>(asked.friction).text)
        val plain = assertIs<GuardDecision.Proceed>(rig.authority.guard.decide(apply("{}"), lab.id))
        assertEquals(Friction.DiffConfirm(holdToConfirm = false), plain.friction)
        // No confirmation of an apply without the receipt of its dry run.
        val forced = apply("""{"created":"pock8s","other":"pock8s"}""", force = true, version = rig.version("owned"))
        assertIs<WriteProgress.Rejected>(gateOf(rig).invoke(lab.id, forced, Confirmation.Typed("owned")).last())
        assertEquals(mapOf("created" to "kubectl", "other" to "theirs"), rig.data("owned"))

        assertIs<WriteResult.Accepted>(rig.sent(lab, forced, dryRun = true))
        assertEquals(mapOf("created" to "kubectl", "other" to "theirs"), rig.data("owned"), "the forced dry run stores nothing")
        val took = assertIs<WriteResult.Accepted>(rig.sent(lab, forced))
        assertEquals(mapOf("created" to "pock8s", "other" to "pock8s"), rig.data("owned"))
        assertEquals(listOf("dryRun" to "All", "fieldManager" to "pock8s", "fieldValidation" to "Strict", "force" to "true"),
            rig.proxy.writes().first { it.query.contains("force" to "true") }.query.sortedBy { it.first })
        assertEquals("application/apply-patch+yaml", rig.proxy.writes().last().contentType?.substringBefore(';'))
        assertContentEquals(forced.body!!.encodeToByteArray(), rig.proxy.writes().last().body, "the configuration as it is")
        val base = rig.opened(lab, ObjectRef(GroupKind.CONFIG_MAP, rig.namespace, "owned"))
        for (key in listOf("created", "other")) {
            val owners = base.ownership.ownersOf(ObjectPath.of("data", key))
            assertEquals(listOf("pock8s" to "Apply"), owners.map { it.manager to it.operation })
        }
        assertTrue(requireNotNull(took.answer).resourceVersion != null)

        val stale = rig.sent(lab, apply("""{"created":"again"}""", version = "1"), dryRun = true)
        assertEquals(WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Stale)), stale)
        rig.proxy.answerNextWrite(409, CONFLICT_WITHOUT_CAUSES)
        val unlisted = rig.sent(lab, apply("""{"created":"pock8s"}""", name = "fresh"), dryRun = true)
        assertEquals(WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Unlisted)), unlisted)
        // The controls: the same apply of the new object, forwarded, is accepted, and the versioned one of the existing
        // object too (pock8s owns both fields now).
        assertIs<WriteResult.Accepted>(rig.sent(lab, apply("""{"created":"pock8s"}""", name = "fresh"), dryRun = true))
        val again = apply("""{"created":"pock8s","other":"pock8s"}""", version = rig.version("owned"))
        assertIs<WriteResult.Accepted>(rig.sent(lab, again, dryRun = true))
    }

    /**
     * What may not be sent, each next to its control, which is: a body with a masked value's token (S7); a lab
     * registration's ticket on the production registration's port; the receipt of a second guard; the receipt of other
     * bytes; a receipt from before a lock. Nothing of the refused reaches the cluster.
     */
    @Test
    fun whatMayNotBeSentIsRefusedAndEachControlIsSent() = live {
        val rig = rig("refusals")
        val lab = rig.register("itrefusals")
        rig.configMap("target", mapOf("value" to "start"))
        val ref = ObjectRef(GroupKind.CONFIG_MAP, rig.namespace, "target")

        // A token in the body: refused by the channel, whatever made it; the restored body is sent.
        val base = rig.opened(lab, ref)
        val tokened = rig.body(lab, base, base.text).replace("\"start\"", "\"⟪masked:${"0".repeat(16)}:0⟫\"")
        val request = { body: String -> EditRequests.request(ActionVerb.UPDATE, GroupKind.CONFIG_MAP, rig.namespace, "target", body) }
        val writes = rig.proxy.writes().size
        assertEquals(WriteResult.TicketRefused, rig.sent(lab, request(tokened), dryRun = true))
        assertEquals(writes, rig.proxy.writes().size, "nothing reached the cluster")
        val restored = rig.body(lab, base, base.text.replace("value: start", "value: control"))
        assertIs<WriteResult.Accepted>(rig.sent(lab, request(restored), dryRun = true))
        assertEquals(writes + 1, rig.proxy.writes().size)

        // A lab ticket on the production registration's port: refused; on the lab's own port it is sent.
        val production = rig.register("itrefusalsprod", Environment.PRODUCTION)
        val labTicket = rig.authority.ticket(lab.id, request(restored), dryRun = true)
        assertEquals(WriteResult.TicketRefused, rig.session(production).writes.send(labTicket))
        assertEquals(writes + 1, rig.proxy.writes().size)
        assertIs<WriteResult.Accepted>(rig.session(lab).writes.send(rig.authority.ticket(lab.id, request(restored), dryRun = true)))
        // The production registration of the same server makes the lab's edits production's; a fresh rig below.

        val clean = rig("receipts")
        val lab2 = clean.register("itreceipts")
        clean.configMap("target", mapOf("value" to "start"))
        val ref2 = ObjectRef(GroupKind.CONFIG_MAP, clean.namespace, "target")
        val second = TestWriteAuthority(sha256 = SHA256, clusters = clean.authority.clusters)
        // A second write authority, whose own session of the same registration its channel sends for.
        val other = Rig(clean.namespace, second).apply { attach(lab2) }
        val base2 = clean.opened(lab2, ref2)
        val edit = clean.ready(lab2, base2, base2.text.replace("value: start", "value: first"))
        val mine = clean.previewed(lab2, edit)
        val otherBase = other.opened(lab2, ref2)
        val theirs = other.previewed(lab2, other.ready(lab2, otherBase, otherBase.text.replace("value: start", "value: first")))
        assertIs<WriteProgress.Rejected>(clean.save(lab2, mine, Confirmation.DiffAccepted(theirs.receipt)), "a second guard's receipt")
        val otherBytes = clean.previewed(lab2, clean.ready(lab2, base2, base2.text.replace("value: start", "value: other")))
        assertIs<WriteProgress.Rejected>(clean.save(lab2, mine, Confirmation.DiffAccepted(otherBytes.receipt)), "a receipt of other bytes")
        clean.authority.window.closeAll()
        assertIs<WriteProgress.Rejected>(clean.save(lab2, mine), "a receipt from before a lock")
        assertEquals("start", clean.data("target")["value"])
        val fresh = clean.previewed(lab2, edit)
        assertIs<WriteResult.Accepted>(clean.saved(lab2, fresh))
        assertEquals("first", clean.data("target")["value"])
    }

    /**
     * A production registration (M4-4): the edit opens and is checked without a write window, the dry run needs one,
     * and inside it the diff must be held; a tap is refused, the hold sends.
     */
    @Test
    fun onProductionTheDryRunNeedsTheWindowAndTheDiffIsHeld() = live {
        val verifier = FakeReauthProofVerifier()
        val rig = rig("production", TestWriteAuthority(verifier = verifier, sha256 = SHA256))
        val production = rig.register("itproduction", Environment.PRODUCTION)
        rig.configMap("target", mapOf("value" to "start"))
        val base = rig.opened(production, ObjectRef(GroupKind.CONFIG_MAP, rig.namespace, "target"))
        val edit = rig.ready(production, base, base.text.replace("value: start", "value: windowed"))
        assertEquals(EditPreview.RequiresWriteWindow, rig.preview(production, edit))
        assertTrue(rig.proxy.writes().isEmpty(), "no dry run outside the window")
        rig.authority.openWriteWindow(production.id, verifier.issue(ReauthPurpose.OpenWriteWindow(production.id)))
        val ready = rig.previewed(production, edit)
        assertEquals(Friction.DiffConfirm(holdToConfirm = true), ready.friction)
        assertIs<WriteProgress.Rejected>(rig.save(production, ready, Confirmation.DiffAccepted(ready.receipt, held = false)))
        assertEquals("start", rig.data("target")["value"])
        // The window closes between the dry run and the save: the held diff is refused and nothing is sent.
        val sent = rig.proxy.writes().size
        rig.authority.window.closeAll()
        assertIs<WriteProgress.RequiresWriteWindow>(rig.save(production, ready, Confirmation.DiffAccepted(ready.receipt, held = true)))
        assertEquals(sent, rig.proxy.writes().size, "nothing was sent after the window closed")
        assertEquals("start", rig.data("target")["value"])
        // Control: the window opened again and a new dry run, and the same hold is sent.
        rig.authority.openWriteWindow(production.id, verifier.issue(ReauthPurpose.OpenWriteWindow(production.id)))
        val reopened = rig.previewed(production, edit)
        assertIs<WriteResult.Accepted>(rig.saved(production, reopened, Confirmation.DiffAccepted(reopened.receipt, held = true)))
        assertEquals("windowed", rig.data("target")["value"])
    }

    private fun gateOf(rig: Rig) = rig.authority.writeGate(rig.authority.clusters, rig.sessions, rig.log, Clock.System, SequentialIds())

    private suspend fun <T : Any> eventually(what: String, probe: suspend () -> T?): T {
        repeat(ATTEMPTS) {
            probe()?.let { return it }
            delay(POLL_MILLIS)
        }
        fail("not seen: $what")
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
        const val POLL_MILLIS = 500L
        const val ATTEMPTS = 60
        const val MARKER = "⟪masked:"
        const val LAST_APPLIED = "kubectl.kubernetes.io/last-applied-configuration"
        const val PASSWORD = "pock8s-it-secret-value-0123456789"
        val PASSWORD_B64 = Base64.encode(PASSWORD.encodeToByteArray())
        val USER_B64 = Base64.encode("pock8s-it-user-name".encodeToByteArray())
        const val CONFLICT_WITHOUT_CAUSES =
            """{"kind":"Status","apiVersion":"v1","status":"Failure","message":"Operation cannot be fulfilled",""" +
                """"reason":"Conflict","code":409}"""
        val SHA256: (ByteArray) -> ByteArray = { MessageDigest.getInstance("SHA-256").digest(it) }
        val NAMESPACES = ResourceRef(GroupVersionResource("", "v1", "namespaces"), namespaced = false)
        val CONFIG_MAPS = ResourceRef(GroupVersionResource("", "v1", "configmaps"), namespaced = true)
        val SECRETS = ResourceRef(GroupVersionResource("", "v1", "secrets"), namespaced = true)
        val DEPLOYMENTS = ResourceRef(GroupVersionResource("apps", "v1", "deployments"), namespaced = true)
        val SERVICE_ACCOUNTS = ResourceRef(GroupVersionResource("", "v1", "serviceaccounts"), namespaced = true)
        val ROLE_BINDINGS = ResourceRef(GroupVersionResource("rbac.authorization.k8s.io", "v1", "rolebindings"), namespaced = true)
        val POLICIES =
            ResourceRef(GroupVersionResource("admissionregistration.k8s.io", "v1", "validatingadmissionpolicies"), namespaced = false)
        val POLICY_BINDINGS =
            ResourceRef(GroupVersionResource("admissionregistration.k8s.io", "v1", "validatingadmissionpolicybindings"), namespaced = false)

        fun address(url: String): ServerAddress = (ServerAddress.parse(url) as ServerAddress.Parsed.Valid).address

        fun parse(json: String) = KubeObject(Json.parseToJsonElement(json.trimIndent()).jsonObject)

        /** [text] with [line] added after the line that holds [after], at its indentation. */
        fun sibling(text: String, after: String, line: String): String {
            val found = text.lines().single { it.trimStart() == after }
            val indent = found.substring(0, found.length - found.trimStart().length)
            return text.replace(found, "$found\n$indent$line")
        }

        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        fun quoted(value: String) = JsonPrimitive(value).toString()

        fun configMapJson(namespace: String, name: String, data: Map<String, String>, labels: Map<String, String> = emptyMap()): String {
            val dataJson = data.entries.joinToString(",") { (key, value) -> "${quoted(key)}:${quoted(value)}" }
            val labelJson = labels.entries.joinToString(",") { (key, value) -> "${quoted(key)}:${quoted(value)}" }
            return """{"apiVersion":"v1","kind":"ConfigMap",""" +
                """"metadata":{"name":"$name","namespace":"$namespace","labels":{$labelJson}},"data":{$dataJson}}"""
        }

        fun secret(namespace: String) =
            """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"$namespace","labels":{"team":"payments"}},
            "type":"Opaque","data":{"password":"$PASSWORD_B64","user":"$USER_B64"}}"""

        /** Nothing is pulled or scheduled: no replicas. */
        fun deployment(namespace: String) =
            """{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"$namespace"},
            "spec":{"replicas":0,"strategy":{"type":"Recreate"},"selector":{"matchLabels":{"app":"web"}},
            "template":{"metadata":{"labels":{"app":"web"}},
            "spec":{"terminationGracePeriodSeconds":0,"containers":[{"name":"main","image":"busybox:1.36"}]}}}}"""

        /** A policy named [name] on [resource], failing [expression] with the [message] expression. */
        fun policy(name: String, resource: String, expression: String, message: String): Pair<String, String> = name to
            """{"apiVersion":"admissionregistration.k8s.io/v1","kind":"ValidatingAdmissionPolicy","metadata":{"name":"$name"},
            "spec":{"failurePolicy":"Fail","matchConstraints":{"resourceRules":[{"apiGroups":[""],"apiVersions":["v1"],
            "operations":["CREATE","UPDATE"],"resources":["$resource"]}]},
            "validations":[{"expression":${quoted(expression)},"messageExpression":${quoted(message)}}]}}"""

        fun binding(policy: String, action: String, namespace: String) =
            """{"apiVersion":"admissionregistration.k8s.io/v1","kind":"ValidatingAdmissionPolicyBinding","metadata":{"name":"$policy"},
            "spec":{"policyName":"$policy","validationActions":["$action"],
            "matchResources":{"namespaceSelector":{"matchLabels":{"kubernetes.io/metadata.name":"$namespace"}}}}}"""
    }
}

/** An update's or an apply's result without the server's answer, to compare refusals. */
private fun WriteResult.withoutAnswer(): WriteResult = if (this is WriteResult.Accepted) WriteResult.Accepted(pending) else this

/** The gateway's real sessions of the test's registrations, for the domain's use cases. Never closes, renews or locks. */
private class LiveSessions : ClusterSessions {
    private val sessions = mutableMapOf<ClusterId, ManagedClusterSession>()
    private val mutableLive = MutableStateFlow<List<ClusterSession>>(emptyList())
    override val live: StateFlow<List<ClusterSession>> = mutableLive
    override val current: StateFlow<ClusterSession?> = MutableStateFlow(null)
    override val revisions: StateFlow<SessionRevisions> = MutableStateFlow(SessionRevisions())

    fun put(id: ClusterId, session: ManagedClusterSession) {
        sessions[id] = session
        mutableLive.value = sessions.values.toList()
    }

    fun managed(id: ClusterId): ManagedClusterSession = sessions.getValue(id)

    override suspend fun open(id: ClusterId): Outcome<ClusterSession> =
        sessions[id]?.let { Outcome.Success(it) } ?: Outcome.Failure(KubeFailure.UnknownCluster(id))

    override suspend fun <T> glance(id: ClusterId, block: suspend (ClusterSession) -> T): Outcome<T> = when (val opened = open(id)) {
        is Outcome.Success -> Outcome.Success(block(opened.value))
        is Outcome.Failure -> opened
    }

    override suspend fun dispose(id: ClusterId) = Unit

    override suspend fun renew(ids: Collection<ClusterId>) = Unit

    override suspend fun disposeAll() = Unit

    override suspend fun resume() = Unit
}

/**
 * A local HTTPS proxy in front of the cluster: forwards every request with the client's token and `Accept`, trusting the
 * cluster's CA, and passes back the code, the body, the content type and every `Warning` header. Records every write as
 * it arrived ([writes]); answers the next write itself when told ([answerNextWrite]).
 */
private class CapturingProxy(private val upstream: String, caPem: String) : Dispatcher() {
    class Write(
        val method: String,
        val path: String,
        val query: List<Pair<String, String>>,
        val contentType: String?,
        val body: ByteArray,
        val answered: Int,
        val answer: String,
    )

    private val arrived = Collections.synchronizedList(ArrayList<Write>())
    private val REVIEWS = listOf("/apis/authorization.k8s.io/", "/apis/authentication.k8s.io/")
    private val warnings = Collections.synchronizedList(ArrayList<String>())
    private val canned = AtomicReference<Pair<Int, String>?>(null)

    private val client: OkHttpClient = run {
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(caPem.decodeCertificatePem()).build()
        OkHttpClient.Builder()
            .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .build()
    }

    /**
     * The writes that reached the proxy, without the reviews the session asks (who am I, what may I do): a `POST` of a
     * review stores nothing.
     */
    fun writes(): List<Write> = synchronized(arrived) { arrived.filter { REVIEWS.none(it.path::startsWith) } }

    /** Every `Warning` header the cluster sent, as it sent it: the test's view of what the channel must scrub. */
    fun warningsSeen(): List<String> = synchronized(warnings) { warnings.toList() }

    fun answerNextWrite(code: Int, status: String) = canned.set(code to status)

    override fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val body = request.body?.toByteArray() ?: ByteArray(0)
        val target = request.target
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.map {
            URLDecoder.decode(it.substringBefore('='), Charsets.UTF_8) to URLDecoder.decode(it.substringAfter('=', ""), Charsets.UTF_8)
        }
        val write = request.method != "GET"
        if (write) {
            canned.getAndSet(null)?.let { (code, status) ->
                arrived += Write(request.method, path, query, request.headers["Content-Type"], body, code, status)
                return MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(status).build()
            }
        }
        val type = request.headers["Content-Type"]?.toMediaTypeOrNull()
        val outgoing = Request.Builder().url(upstream + target)
            .method(request.method, if (request.method == "GET") null else body.toRequestBody(type))
        request.headers["Authorization"]?.let { outgoing.header("Authorization", it) }
        request.headers["Accept"]?.let { outgoing.header("Accept", it) }
        client.newCall(outgoing.build()).execute().use { answer ->
            val text = answer.body.string()
            val response = MockResponse.Builder().code(answer.code)
                .addHeader("Content-Type", answer.header("Content-Type") ?: "application/json")
                .body(text)
            for (warning in answer.headers("Warning")) {
                warnings += warning
                response.addHeader("Warning", warning)
            }
            if (write) arrived += Write(request.method, path, query, request.headers["Content-Type"], body, answer.code, text)
            return response.build()
        }
    }
}
