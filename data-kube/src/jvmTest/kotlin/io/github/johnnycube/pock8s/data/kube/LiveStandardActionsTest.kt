package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.KubeEngines
import io.github.johnnycube.kubekmp.client.ListOptions
import io.github.johnnycube.kubekmp.client.Patch
import io.github.johnnycube.kubekmp.client.listAll
import io.github.johnnycube.kubekmp.client.platformDefault
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.transport.JvmClientIdentity
import io.github.johnnycube.kubekmp.transport.NoCredentialSource
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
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
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.StandardFixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.write.ActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.write.PrepareAction
import io.github.johnnycube.pock8s.domain.usecase.write.WriteGate
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assume.assumeTrue
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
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

/**
 * Each standard action (spec, "The standard actions") through the gate and the gateway against the throwaway k3d
 * cluster `pock8s-test` named by `POCK8S_IT_KUBECONFIG`, as `LiveClusterTest` reaches it: skipped when the variable is
 * unset, never the default kubeconfig, only the context of that cluster. The objects live in a namespace named by
 * `POCK8S_IT_NAMESPACE_PREFIX` (default `pock8s-it-`) plus `actions`, removed at the end; the node is uncordoned in
 * any case. The admin client only sets up, reads back and cleans up: every action goes out through [WriteGate].
 */
class LiveStandardActionsTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()

    /** The admin's writes for setup and cleanup: only the write channel compiles against kube-kmp's writes (M4-5). */
    private val adminWrites = KubectlAdmin(path, CONTEXT)
    private var keyManager: X509KeyManager? = null

    /** The app's one write authority, as its graph gives the gateway and the gate the same guard. */
    private val authority = TestWriteAuthority(sha256 = { MessageDigest.getInstance("SHA-256").digest(it) })
    private val gateway = KubeGateway.create(
        GatewayPorts(
            FakeCredentialVault(),
            FakeIdentityRepository(),
            FakeIdentityConsentStore(),
            FakeClusterRepository(),
            FakeLoginBrowser(),
        ),
        clientKeys = { _ -> keyManager?.let { Outcome.Success(ClientKeyManager("pock8s-it", it)) } ?: Outcome.Failure(MISSING) },
        channels = KubeWriteChannels.forTests(authority.guard),
        masking = KubeFixtures.editMasking(),
        reveals = authority.secretReveals,
    )
    private val namespace = System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "actions"

    @AfterTest
    fun tearDown() {
        runBlocking { gateway.close() }
    }

    /** The cluster, an admin client to arrange and read back, and the gate the app uses on a lab cluster. */
    private class Live(
        val admin: KubeClient,
        val session: ManagedClusterSession,
        val cluster: ClusterConfig,
        authority: TestWriteAuthority,
    ) {
        val log = FakeActionLogStore()
        private val clusters = authority.clusters.also { runBlocking { it.save(cluster) } }
        private val sessions = FakeClusterSessions().apply { session(cluster.id).writes.delegate = session.writes }
        private val gate = authority.writeGate(clusters, sessions, log, Clock.System, SequentialIds())
        private val preview = authority.previewWrite(clusters, sessions, log, Clock.System, SequentialIds())
        private val prepare = PrepareAction(sessions, Clock.System, SequentialIds())

        /**
         * A delete as the domain builds it from what it read (M4-2 review M2): the object's uid, no owner, no
         * finalizers. The adapter reads the live object again before it sends.
         */
        suspend fun readDelete(ref: ObjectRef, uid: String, propagation: Propagation): ActionRequest {
            sessions.session(cluster.id).resources.obj(ref).value = ObjectState.Ready(ObjectDetail(ref, uid, null))
            val prepared = prepare(cluster.id, ref, StandardAction.DELETE, ActionInput.DeleteWith(propagation))
            return assertIs<ActionPreparation.Ready>(prepared).request
        }

        suspend fun send(request: ActionRequest, confirmation: Confirmation): WriteResult =
            assertIs<WriteProgress.Finished>(gate(cluster.id, request, confirmation).last()).result

        suspend fun dryRun(request: ActionRequest): WriteResult = assertIs<WriteProgress.Finished>(preview(cluster.id, request)).result
    }

    private fun live(block: suspend Live.() -> Unit) = runBlocking<Unit> {
        withTimeout(5.minutes) {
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
            val ref = VaultRef.forCluster(ClusterId("it"), VaultRef.Purpose.CLIENT_CERTIFICATE)
            val cluster = Fixtures.cluster(
                id = "it",
                name = "lab-it",
                code = "LAB",
                environment = Environment.LAB,
                writePolicy = WritePolicy.OPEN,
                endpoint = endpoint,
                auth = AuthRef.ClientCertificate(ref),
            )
            try {
                val space = parse("""{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"$namespace"}}""")
                ignoreConflict { adminWrites.create(NAMESPACES.clusterWide(), space) }
                val session = gateway.sessionFactory.create(cluster)
                try {
                    Live(admin, session, cluster, authority).block()
                } finally {
                    session.close()
                }
            } finally {
                try {
                    adminWrites.delete(NAMESPACES.obj(namespace))
                    awaitGone(admin)
                } catch (_: KubeException.Api) {
                    // Already gone.
                }
                admin.close()
                engines.close()
            }
        }
    }

    /**
     * Waits until the namespace is gone, not only terminating: every test makes it again, and a write into a namespace
     * that is being deleted is refused with 403 ("unable to create new content ... because it is being terminated").
     */
    private suspend fun awaitGone(admin: KubeClient) {
        withTimeoutOrNull(2.minutes) {
            while (true) {
                try {
                    admin.get(NAMESPACES.obj(namespace))
                } catch (e: KubeException.Api) {
                    if (e.isNotFound) return@withTimeoutOrNull
                    throw e
                }
                delay(500)
            }
        }
    }

    @Test
    fun scaleRestartPauseResumeAndUndoADeployment() = live {
        ignoreConflict { adminWrites.create(DEPLOYMENTS.inNamespace(namespace), deployment("web", "busybox:1.36")) }
        val web = ObjectRef(GroupKind.DEPLOYMENT, namespace, "web")
        val uid = requireNotNull(admin.get(DEPLOYMENTS.obj("web", namespace)).uid)

        val scale = ActionRequest(
            ActionVerb.SCALE,
            GroupKind.DEPLOYMENT,
            namespace,
            listOf("web"),
            subresource = "scale",
            patchType = PatchType.MERGE,
            body = """{"spec":{"replicas":0}}""",
            replicas = 0,
        )
        assertEquals(WriteResult.Accepted(), send(scale, Confirmation.Implicit()))
        assertEquals(0L, admin.get(DEPLOYMENTS.obj("web", namespace)).long("spec", "replicas"))

        val restart = deploymentAction(ActionVerb.RESTART, StandardChange.Restart("2026-12-08T10:00:00Z"))
        assertEquals(WriteResult.Accepted(), send(restart, Confirmation.Implicit()))
        val restarted = admin.get(DEPLOYMENTS.obj("web", namespace))
        val templateAnnotations = restarted.stringMap("spec", "template", "metadata", "annotations")
        assertEquals("2026-12-08T10:00:00Z", templateAnnotations["kubectl.kubernetes.io/restartedAt"])

        val pause = deploymentAction(ActionVerb.PAUSE_ROLLOUT, StandardChange.Paused(true))
        assertEquals(WriteResult.Accepted(), send(pause, Confirmation.Implicit()))
        assertEquals(true, admin.get(DEPLOYMENTS.obj("web", namespace)).boolean("spec", "paused"))
        // As kubectl (M4-2 review L1): a paused rollout is not restarted, the adapter reads it first and sends nothing.
        val pausedRestart = deploymentAction(ActionVerb.RESTART, StandardChange.Restart("2026-12-08T11:00:00Z"))
        assertEquals(WriteResult.Failed(KubeFailure.Changed(web)), send(pausedRestart, Confirmation.Implicit()))
        val resume = deploymentAction(ActionVerb.RESUME_ROLLOUT, StandardChange.Paused(false))
        assertEquals(WriteResult.Accepted(), send(resume, Confirmation.Implicit()))
        assertNull(admin.get(DEPLOYMENTS.obj("web", namespace)).boolean("spec", "paused"), "kubectl's resume drops the field")

        // A second image makes a later revision; the history then names both, newest first, and undo goes back.
        adminWrites.patch(
            DEPLOYMENTS.obj("web", namespace),
            Patch.StrategicMerge(
                """{"spec":{"template":{"spec":{"containers":[{"name":"main","image":"busybox:1.37"}]}}}}""",
            ),
        )
        val history = eventually("two revisions") {
            val revisions = (session.resources.rolloutHistory(web) as? Outcome.Success)?.value
            revisions?.takeIf { it.size >= 2 && it.first().current }
        }
        val previous = history.first { !it.current }
        val undo = deploymentAction(ActionVerb.UNDO_ROLLOUT, StandardChange.UndoTo(previous.revision, previous.replicaSet, uid))
        assertEquals(WriteResult.Accepted(), dryRun(undo))
        assertEquals(WriteResult.Accepted(), send(undo, Confirmation.Sheet(held = false)))
        val undone = admin.get(DEPLOYMENTS.obj("web", namespace))
        assertEquals(previous.images, listOfNotNull(firstImage(undone)))
        // The second op of kubectl's undo: the revision's change cause is back, the revision bookkeeping the server's.
        assertEquals(previous.changeCause, undone.annotations["kubernetes.io/change-cause"])
        assertTrue(undone.annotations["deployment.kubernetes.io/revision"] != null, "${undone.annotations}")
    }

    @Test
    fun cordonAndUncordonANode() = live {
        val node = requireNotNull(admin.listAll(NODES.clusterWide(), ListOptions()).items.first().name)
        val cordon = StandardFixtures.request(ActionVerb.CORDON, GroupKind.NODE, null, node, StandardChange.Unschedulable(true))
        val uncordon = StandardFixtures.request(ActionVerb.UNCORDON, GroupKind.NODE, null, node, StandardChange.Unschedulable(false))
        try {
            assertEquals(WriteResult.Accepted(), send(cordon, Confirmation.Implicit()))
            assertEquals(true, admin.get(NODES.obj(node)).boolean("spec", "unschedulable"))
            assertEquals(WriteResult.Accepted(), send(uncordon, Confirmation.Implicit()))
            assertNull(admin.get(NODES.obj(node)).boolean("spec", "unschedulable"))
        } finally {
            // The cluster is shared by the other live tests: never leave its node cordoned.
            adminWrites.patch(NODES.obj(node), Patch.StrategicMerge("""{"spec":{"unschedulable":null}}"""))
        }
    }

    @Test
    fun suspendResumeAndRunACronJob() = live {
        ignoreConflict { adminWrites.create(CRON_JOBS.inNamespace(namespace), cronJob()) }
        val uid = requireNotNull(admin.get(CRON_JOBS.obj("nightly", namespace)).uid)
        val resume =
            StandardFixtures.request(ActionVerb.RESUME, GroupKind.CRON_JOB, namespace, "nightly", StandardChange.Suspended(false))
        val suspended = StandardFixtures.request(
            ActionVerb.SUSPEND,
            GroupKind.CRON_JOB,
            namespace,
            "nightly",
            StandardChange.Suspended(true),
        )
        assertEquals(WriteResult.Accepted(), send(resume, Confirmation.Implicit()))
        assertEquals(false, admin.get(CRON_JOBS.obj("nightly", namespace)).boolean("spec", "suspend"))
        assertEquals(WriteResult.Accepted(), send(suspended, Confirmation.Implicit()))
        assertEquals(true, admin.get(CRON_JOBS.obj("nightly", namespace)).boolean("spec", "suspend"))

        val run = StandardFixtures.request(
            ActionVerb.RUN_NOW,
            GroupKind.CRON_JOB,
            namespace,
            "nightly",
            StandardChange.RunJob("nightly-manual-it001", uid),
        )
        assertEquals(WriteResult.Accepted(), dryRun(run))
        assertTrue(runCatching { admin.get(JOBS.obj("nightly-manual-it001", namespace)) }.isFailure, "a dry run creates nothing")
        assertEquals(WriteResult.Accepted(), send(run, Confirmation.Sheet(held = false)))
        val job = admin.get(JOBS.obj("nightly-manual-it001", namespace))
        assertEquals("manual", job.annotations["cronjob.kubernetes.io/instantiate"])
        assertEquals(uid, job.controller?.uid)
        // As kubectl's `create job` (M4-2 review M3): no blockOwnerDeletion, which needs `cronjobs/finalizers`.
        assertFalse("blockOwnerDeletion" in job.element("metadata", "ownerReferences").toString())
    }

    @Test
    fun editLabelsAndAnnotationsThenDeleteInTheForeground() = live {
        ignoreConflict { adminWrites.create(DEPLOYMENTS.inNamespace(namespace), deployment("gone", "busybox:1.36")) }
        val gone = { verb: ActionVerb, change: StandardChange ->
            StandardFixtures.request(verb, GroupKind.DEPLOYMENT, namespace, "gone", change)
        }
        val labels = StandardChange.Metadata(MetadataField.LABELS, mapOf("tier" to "web"), emptySet())
        val annotations = StandardChange.Metadata(MetadataField.ANNOTATIONS, mapOf("note" to "a = b"), emptySet())
        assertEquals(WriteResult.Accepted(), send(gone(ActionVerb.LABEL, labels), Confirmation.Sheet(held = false)))
        assertEquals(WriteResult.Accepted(), send(gone(ActionVerb.ANNOTATE, annotations), Confirmation.Sheet(held = false)))
        val removed = StandardChange.Metadata(MetadataField.LABELS, emptyMap(), setOf("tier"))
        assertEquals(WriteResult.Accepted(), send(gone(ActionVerb.LABEL, removed), Confirmation.Sheet(held = false)))
        val edited = admin.get(DEPLOYMENTS.obj("gone", namespace))
        assertEquals("a = b", edited.annotations["note"])
        assertTrue("tier" !in edited.labels, "${edited.labels}")

        val uid = requireNotNull(edited.uid)
        val goneRef = ObjectRef(GroupKind.DEPLOYMENT, namespace, "gone")
        val delete = readDelete(goneRef, uid, Propagation.FOREGROUND)
        assertIs<WriteResult.Accepted>(dryRun(delete))
        admin.get(DEPLOYMENTS.obj("gone", namespace))
        // Read for another object of the same name: the adapter reads it again and sends nothing (the server would
        // refuse it as well, the uid is a precondition).
        val stale = readDelete(goneRef, "00000000-0000-0000-0000-000000000000", Propagation.FOREGROUND)
        assertEquals(WriteResult.Failed(KubeFailure.Changed(goneRef)), send(stale, Confirmation.Typed("gone")))
        assertIs<WriteResult.Accepted>(send(delete, Confirmation.Typed("gone")))
        eventually("the Deployment and its ReplicaSets are gone") {
            val left = admin.listAll(REPLICA_SETS.inNamespace(namespace), ListOptions()).items.filter { it.controller?.uid == uid }
            val still = runCatching { admin.get(DEPLOYMENTS.obj("gone", namespace)) }.isSuccess
            Unit.takeIf { left.isEmpty() && !still }
        }
    }

    private fun deploymentAction(verb: ActionVerb, change: StandardChange) =
        StandardFixtures.request(verb, GroupKind.DEPLOYMENT, namespace, "web", change)

    private suspend fun <T : Any> eventually(what: String, probe: suspend () -> T?): T {
        repeat(ATTEMPTS) {
            probe()?.let { return it }
            delay(POLL_MILLIS)
        }
        fail("not seen: $what")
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

    private suspend fun pinnedEndpoint(context: ContextPreview): Endpoint {
        val address = requireNotNull(context.serverAddress)
        val local = (ServerAddress.parse("https://127.0.0.1:${address.origin.port}") as ServerAddress.Parsed.Valid).address
        val endpoint = Endpoint(local, TlsMode.Verified(TrustRoots.CustomCa(requireNotNull(context.tls.caPem))))
        val probed = when (val result = gateway.connectionProbe.probe(endpoint)) {
            is Outcome.Success -> result.value
            is Outcome.Failure -> fail("probe failed: ${result.failure}")
        }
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

    private suspend fun ignoreConflict(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: KubeException.Api) {
            if (error.code != CONFLICT) throw error
        }
    }

    private fun parse(json: String) = KubeObject(Json.parseToJsonElement(json.trimIndent()).jsonObject)

    /** No replicas, so nothing is pulled or scheduled; the controller still records a ReplicaSet per template. */
    private fun deployment(name: String, image: String) = parse(
        """
        {"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"$name","namespace":"$namespace"},
         "spec":{"replicas":0,"selector":{"matchLabels":{"app":"$name"}},
           "template":{"metadata":{"labels":{"app":"$name"}},"spec":{"containers":[{"name":"main","image":"$image"}]}}}}
        """,
    )

    /** Suspended and scheduled once a year, so only "run now" starts it. */
    private fun cronJob() = parse(
        """
        {"apiVersion":"batch/v1","kind":"CronJob","metadata":{"name":"nightly","namespace":"$namespace"},
         "spec":{"schedule":"0 3 1 1 *","suspend":true,"jobTemplate":{"spec":{"template":{"spec":{"restartPolicy":"Never",
           "containers":[{"name":"run","image":"busybox:1.37","imagePullPolicy":"IfNotPresent","command":["true"]}]}}}}}}
        """,
    )

    private fun firstImage(obj: KubeObject): String? =
        (obj.arrayAt("spec", "template", "spec", "containers")?.firstOrNull() as? JsonObject)
            ?.get("image")?.let { (it as? JsonPrimitive)?.content }

    private companion object {
        const val CONTEXT = "k3d-pock8s-test"
        const val CONFLICT = 409
        const val POLL_MILLIS = 500L
        const val ATTEMPTS = 120
        val MISSING = io.github.johnnycube.pock8s.domain.model.KubeFailure.Unexpected("no client key")
        val NAMESPACES = ResourceRef(GroupVersionResource("", "v1", "namespaces"), namespaced = false)
        val NODES = ResourceRef(GroupVersionResource("", "v1", "nodes"), namespaced = false)
        val DEPLOYMENTS = ResourceRef(GroupVersionResource("apps", "v1", "deployments"), namespaced = true)
        val REPLICA_SETS = ResourceRef(GroupVersionResource("apps", "v1", "replicasets"), namespaced = true)
        val CRON_JOBS = ResourceRef(GroupVersionResource("batch", "v1", "cronjobs"), namespaced = true)
        val JOBS = ResourceRef(GroupVersionResource("batch", "v1", "jobs"), namespaced = true)
    }
}
