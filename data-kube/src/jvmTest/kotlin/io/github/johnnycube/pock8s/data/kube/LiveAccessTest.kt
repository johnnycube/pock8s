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
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessListing
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assume.assumeTrue
import java.io.File
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.X509KeyManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.seconds

/**
 * Backlog M1-7 and M4-3: what the app believes about three roles is what `kubectl auth can-i` says about them, on a
 * real API server. Runs against the throwaway k3d cluster named by `POCK8S_IT_KUBECONFIG` and needs `kubectl` on the
 * path; skipped without either. Only the context of that cluster is ever used.
 *
 * The three roles are those of `AccessRoles` in domain-testing:
 * - cluster-admin: the cluster's own admin certificate,
 * - viewer: a service account bound to the built-in `view` ClusterRole in one namespace,
 * - scaler: a service account with partial verbs (reads pods and deployments, scales, reads one ConfigMap by name,
 *   no logs).
 *
 * A fourth account, `granular`, holds the rules that are easy to get wrong: permissions granted by `resourceNames`,
 * and the wildcards around a subresource (`pods/STAR` and `STAR/STAR` grant nothing, `STAR/scale` grants every scale;
 * STAR stands for the asterisk, which cannot be written next to a slash in this comment).
 *
 * The app uses the accounts' tokens. kubectl runs as the cluster admin and is given, word for word, the command the
 * app offers to copy for the denial: it carries the subject (`--as`, `--as-group`), so this is also the proof that
 * the copied command answers for the user and not for the admin who pastes it.
 *
 * Everything it creates lives in one namespace (`POCK8S_IT_NAMESPACE_PREFIX`, default `pock8s-it-`, then `roles`),
 * which is deleted at the end.
 *
 * Not run in CI: there is no cluster there, so the test is skipped. It is run by hand against the throwaway k3d
 * cluster (CONTRIBUTING.md, "Build and test").
 */
class LiveAccessTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()

    /** The admin's writes for setup and cleanup: only the write channel compiles against kube-kmp's writes (M4-5). */
    private val adminWrites = KubectlAdmin(path, CONTEXT)
    private val namespace = System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "roles"
    private val vault = FakeCredentialVault()
    private var keyManager: X509KeyManager? = null
    private val gateway = KubeGateway.create(
        GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser()),
        clientKeys = { _ -> keyManager?.let { Outcome.Success(ClientKeyManager("pock8s-it", it)) } ?: Outcome.Failure(MISSING) },
        channels = KubeWriteChannels.forTests(TestWriteAuthority().guard),
        masking = KubeFixtures.editMasking(),
        reveals = TestWriteAuthority().secretReveals,
    )

    @AfterTest
    fun tearDown() {
        runBlocking { gateway.close() }
    }

    @Test
    fun threeRolesMatchKubectlAuthCanI() = runBlocking<Unit> {
        val text = kubeconfig()
        assumeTrue("kubectl is not on the path", kubectl("version", "--client").exit == 0)
        val context = (gateway.kubeconfigReader.read(KubeconfigSource(SecretValue(text))) as Outcome.Success).value
            .contexts.single { it.contextName == CONTEXT }
        val certificate = assertIs<ImportedCredential.ClientCertificate>(context.credential)
        val adminKeys = keyManagerOf(certificate)
        keyManager = adminKeys
        val endpoint = pinnedEndpoint(context)
        val engines = KubeEngines.platformDefault()
        val admin = Connections(engines).client(
            endpoint,
            NoCredentialSource,
            identity = object : JvmClientIdentity {
                override val id: String = "pock8s-it-admin"

                override fun keyManager(): X509KeyManager = adminKeys
            },
            pin = endpoint.pin?.let { setOf(Connections.fingerprint(it)) },
        )
        try {
            setUp(admin)
            val adminRef = VaultRef.forCluster(Fixtures.cluster(id = "it-admin").id, VaultRef.Purpose.CLIENT_CERTIFICATE)
            val adminConfig = Fixtures.cluster(id = "it-admin", endpoint = endpoint, auth = AuthRef.ClientCertificate(adminRef))
            compare("cluster-admin", gateway.sessionFactory.create(adminConfig), account = null, QUESTIONS)
            for (account in listOf(VIEWER, SCALER, GRANULAR)) {
                val ref = VaultRef.forCluster(Fixtures.cluster(id = "it-$account").id, VaultRef.Purpose.TOKEN)
                vault.entries[ref] = VaultSecret.BearerToken(SecretValue(token(admin, account)))
                val config = Fixtures.cluster(id = "it-$account", endpoint = endpoint, auth = AuthRef.Token(ref))
                val questions = if (account == GRANULAR) GRANULAR_QUESTIONS else QUESTIONS
                compare(account, gateway.sessionFactory.create(config), account, questions)
            }
        } finally {
            try {
                adminWrites.delete(NAMESPACES.obj(namespace))
            } catch (_: KubeException.Api) {
                // Never created, or already gone.
            }
            admin.close()
            engines.close()
        }
    }

    /**
     * The listing and single answers of the app's session against kubectl's. kubectl is the cluster admin throughout
     * and runs the command the app would put on the clipboard, so every comparison also checks its `--as` flags.
     */
    private suspend fun compare(role: String, session: ManagedClusterSession, account: String?, questions: List<Question>) {
        try {
            val subject = session.access.subject() ?: fail("$role: the server names the session")
            if (account != null) {
                assertEquals("system:serviceaccount:$namespace:$account", subject.username, role)
                // A service account needs no group flags: the server adds its groups to the impersonation.
                assertEquals("kubectl auth can-i --list -n $namespace --as=${subject.username}", AccessListing.kubectl(namespace, subject))
            }

            val rules = (session.accessCache.rules(namespace) as? Outcome.Success)?.value ?: fail("$role: the rules review failed")
            assertEquals(false, rules.incomplete, "$role: k3s lists every rule")
            val ours = AccessListing.of(rules).map { row ->
                Line(row.resource, row.nonResourceUrl.orEmpty(), row.resourceName.orEmpty(), row.verbs.toSet())
            }
            val listing = AccessListing.kubectl(namespace, subject) ?: fail("$role: no command to copy for the listing")
            val listed = copied(listing)
            assertEquals(0, listed.exit, "$role: ${listed.error}")
            val theirs = parseListing(listed.output)
            assertTrue(theirs.size > 3, "$role: kubectl listed rules")
            assertEquals(theirs.toSet(), ours.toSet(), "$role: the same lines as $listing")
            // kubectl repeats a URL that two roles grant; apart from that the order is the same.
            assertEquals(theirs.distinct(), ours, "$role: in kubectl's order")

            for (question in questions) {
                val ns = if (question.namespaced) namespace else null
                val answer = session.accessCache.answer(ns, question.query)
                val ours = when (answer) {
                    AccessAnswer.Allowed -> "yes"
                    is AccessAnswer.Denied -> "no"
                    AccessAnswer.Unknown -> "unknown"
                }
                val command = question.query.asKubectl(ns, subject) ?: fail("$role: no command for ${question.query}")
                // What a disabled action puts on the clipboard is this very line.
                if (answer is AccessAnswer.Denied) assertEquals(command, answer.missing.kubectl(), role)
                val theirs = copied(command).output.trim().lineSequence().lastOrNull().orEmpty()
                assertEquals(question.expected ?: theirs, ours, "$role: $command")
                if (question.expected == null) assertTrue(theirs == "yes" || theirs == "no", "$role: $command said '$theirs'")
            }
        } finally {
            session.close()
        }
    }

    /** Runs a command the app offers to copy, as the cluster admin of the test's kubeconfig. */
    private fun copied(command: String): Ran {
        check(command.startsWith("kubectl ")) { command }
        return kubectl(*command.removePrefix("kubectl ").split(' ').toTypedArray())
    }

    /**
     * [expected] is set where the app deliberately differs from kubectl: the log of a workload's pods, whose names are
     * not known, is "unknown" when a rule grants logs by name, while kubectl without a name says no.
     */
    private class Question(val namespaced: Boolean, val query: AccessQuery, val expected: String? = null)

    private data class Line(val resource: String, val url: String, val name: String, val verbs: Set<String>)

    /** The columns of `kubectl auth can-i --list` start where their headers do. */
    private fun parseListing(output: String): List<Line> {
        val lines = output.lines().filter { it.isNotBlank() }
        val header = lines.first()
        val starts = listOf("Resources", "Non-Resource URLs", "Resource Names", "Verbs").map { header.indexOf(it) }
        check(starts.none { it < 0 }) { "unexpected header: $header" }
        fun list(cell: String) = cell.trim().removePrefix("[").removeSuffix("]").split(' ').filter { it.isNotEmpty() }
        return lines.drop(1).map { line ->
            val padded = line.padEnd(starts.last())
            Line(
                resource = padded.substring(starts[0], starts[1]).trim(),
                url = list(padded.substring(starts[1], starts[2])).singleOrNull().orEmpty(),
                name = list(padded.substring(starts[2], starts[3])).singleOrNull().orEmpty(),
                verbs = list(padded.substring(starts[3])).toSet(),
            )
        }
    }

    private class Ran(val exit: Int, val output: String, val error: String)

    /** The admin's guard, once, before the first kubectl call: the context must name a cluster on this computer. */
    private val onThisComputer: Unit by lazy { KubectlAdmin.requireLoopback(File(path).readText(), CONTEXT) }

    /** Always with the test's kubeconfig and context, so no other cluster can be asked by mistake. */
    private fun kubectl(vararg arguments: String): Ran = try {
        onThisComputer
        val process = ProcessBuilder(listOf("kubectl", "--kubeconfig", path, "--context", CONTEXT) + arguments).start()
        val output = process.inputStream.bufferedReader().readText()
        val error = process.errorStream.bufferedReader().readText()
        if (!process.waitFor(KUBECTL_TIMEOUT_SECONDS, TimeUnit.SECONDS)) process.destroyForcibly()
        Ran(process.exitValue(), output, error)
    } catch (error: java.io.IOException) {
        Ran(-1, "", error.message.orEmpty())
    }

    private suspend fun setUp(admin: KubeClient) {
        val ns = manifest("""{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"$namespace"}}""")
        ignoreConflict { adminWrites.create(NAMESPACES.clusterWide(), ns) }
        for (account in listOf(VIEWER, SCALER, GRANULAR)) {
            create(admin, SERVICE_ACCOUNTS, """{"apiVersion":"v1","kind":"ServiceAccount","metadata":{"name":"$account"}}""")
            create(
                admin,
                SECRETS,
                """{"apiVersion":"v1","kind":"Secret","type":"kubernetes.io/service-account-token",
                    "metadata":{"name":"$account-token","annotations":{"kubernetes.io/service-account.name":"$account"}}}""",
            )
        }
        create(
            admin,
            ROLES,
            """{"apiVersion":"rbac.authorization.k8s.io/v1","kind":"Role","metadata":{"name":"$SCALER"},"rules":[
                {"apiGroups":[""],"resources":["pods"],"verbs":["get","list","watch"]},
                {"apiGroups":["apps"],"resources":["deployments"],"verbs":["get","list","watch"]},
                {"apiGroups":["apps"],"resources":["deployments/scale"],"verbs":["get","patch"]},
                {"apiGroups":[""],"resources":["configmaps"],"resourceNames":["app-config"],"verbs":["get"]}]}""",
        )
        create(
            admin,
            ROLES,
            """{"apiVersion":"rbac.authorization.k8s.io/v1","kind":"Role","metadata":{"name":"$GRANULAR"},"rules":[
                {"apiGroups":[""],"resources":["configmaps"],"resourceNames":["app-config"],"verbs":["get","delete","patch"]},
                {"apiGroups":[""],"resources":["pods/log"],"resourceNames":["db-0"],"verbs":["get"]},
                {"apiGroups":[""],"resources":["pods/*"],"verbs":["get"]},
                {"apiGroups":["apps"],"resources":["*/scale"],"verbs":["get","patch"]},
                {"apiGroups":[""],"resources":["*/*"],"verbs":["deletecollection"]}]}""",
        )
        create(admin, ROLE_BINDINGS, binding(VIEWER, "ClusterRole", "view"))
        create(admin, ROLE_BINDINGS, binding(SCALER, "Role", SCALER))
        create(admin, ROLE_BINDINGS, binding(GRANULAR, "Role", GRANULAR))
    }

    private fun binding(account: String, roleKind: String, role: String) =
        """{"apiVersion":"rbac.authorization.k8s.io/v1","kind":"RoleBinding","metadata":{"name":"$account"},
            "roleRef":{"apiGroup":"rbac.authorization.k8s.io","kind":"$roleKind","name":"$role"},
            "subjects":[{"kind":"ServiceAccount","name":"$account","namespace":"$namespace"}]}"""

    private suspend fun create(admin: KubeClient, type: ResourceRef, json: String) {
        ignoreConflict { adminWrites.create(type.inNamespace(namespace), manifest(json)) }
    }

    private fun manifest(json: String) = KubeObject(Json.parseToJsonElement(json).jsonObject)

    /** The token controller fills the Secret shortly after it is created. */
    private suspend fun token(admin: KubeClient, account: String): String = withTimeout(30.seconds) {
        var token: String? = null
        while (token == null) {
            val data = admin.get(SECRETS.obj("$account-token", namespace)).raw["data"] as? JsonObject
            token = (data?.get("token") as? JsonPrimitive)?.content?.let { Base64.getDecoder().decode(it).decodeToString() }
            if (token == null) delay(POLL_MILLIS)
        }
        token
    }

    private suspend fun ignoreConflict(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: KubeException.Api) {
            if (error.code != CONFLICT) throw error
        }
    }

    private fun kubeconfig(): String {
        assumeTrue("POCK8S_IT_KUBECONFIG is not set", path.isNotBlank())
        val file = File(path)
        assumeTrue("POCK8S_IT_KUBECONFIG names no file", file.isFile)
        check(file.canonicalPath != File(System.getProperty("user.home"), ".kube/config").canonicalPath) { "never the default kubeconfig" }
        return file.readText()
    }

    /** k3d publishes the API on 0.0.0.0; the computer running the test reaches it on 127.0.0.1, which is in its SANs. */
    private suspend fun pinnedEndpoint(context: ContextPreview): Endpoint {
        val address = requireNotNull(context.serverAddress)
        val local = (ServerAddress.parse("https://127.0.0.1:${address.origin.port}") as ServerAddress.Parsed.Valid).address
        val endpoint = Endpoint(local, TlsMode.Verified(TrustRoots.CustomCa(requireNotNull(context.tls.caPem))))
        return when (val result = gateway.connectionProbe.probe(endpoint)) {
            is Outcome.Success -> endpoint.withPin(result.value.caFingerprint)
            is Outcome.Failure -> fail("probe failed: ${result.failure}")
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
        const val VIEWER = "viewer"
        const val SCALER = "scaler"
        const val GRANULAR = "granular"
        const val CONFLICT = 409
        const val POLL_MILLIS = 500L
        const val KUBECTL_TIMEOUT_SECONDS = 30L
        val MISSING = io.github.johnnycube.pock8s.domain.model.KubeFailure.Unexpected("no client key")
        val NAMESPACES = ResourceRef(GroupVersionResource("", "v1", "namespaces"), namespaced = false)
        val SECRETS = ResourceRef(GroupVersionResource("", "v1", "secrets"), namespaced = true)
        val SERVICE_ACCOUNTS = ResourceRef(GroupVersionResource("", "v1", "serviceaccounts"), namespaced = true)
        val ROLES = ResourceRef(GroupVersionResource("rbac.authorization.k8s.io", "v1", "roles"), namespaced = true)
        val ROLE_BINDINGS = ResourceRef(GroupVersionResource("rbac.authorization.k8s.io", "v1", "rolebindings"), namespaced = true)

        private val CONFIG_MAPS = Fixtures.pods.copy(gvk = Fixtures.gvk("", "v1", "ConfigMap"), plural = "configmaps")
        private val STATEFUL_SETS = Fixtures.deployments.copy(gvk = Fixtures.gvk("apps", "v1", "StatefulSet"), plural = "statefulsets")

        /** In the test namespace, or across the cluster (`-A`), which only a precise review can answer. */
        val QUESTIONS: List<Question> = listOf(
            Question(true, AccessQuery("list", "", "pods")),
            Question(true, ActionPermissions.LOGS),
            Question(true, ActionPermissions.logs(ObjectRef(GroupKind.POD, "any", "api-1"))),
            Question(true, AccessQuery("patch", "apps", "deployments", subresource = "scale")),
            Question(true, ActionPermissions.of(ActionVerb.SCALE, Fixtures.deployments, "api")),
            Question(true, AccessQuery("patch", "apps", "deployments")),
            Question(true, ActionPermissions.of(ActionVerb.DELETE, Fixtures.deployments, "api")),
            Question(true, AccessQuery("list", "", "secrets")),
            Question(true, AccessQuery("list", "", "configmaps")),
            Question(true, AccessQuery("get", "", "configmaps", name = "app-config")),
            Question(false, AccessQuery("list", "", "nodes")),
            Question(false, AccessQuery("get", "", "nodes", name = "k3d-pock8s-test-server-0")),
            Question(false, AccessQuery("list", "", "pods")),
        )

        /** What the object actions of the app ask, against the rules of the `granular` role. */
        val GRANULAR_QUESTIONS: List<Question> = listOf(
            // Granted by name: the named object and no other, and not the collection.
            Question(true, ActionPermissions.of(ActionVerb.DELETE, CONFIG_MAPS, "app-config")),
            Question(true, ActionPermissions.of(ActionVerb.PATCH, CONFIG_MAPS, "app-config")),
            Question(true, ActionPermissions.of(ActionVerb.DELETE, CONFIG_MAPS, "other")),
            Question(true, AccessQuery("delete", "", "configmaps")),
            Question(true, AccessQuery("list", "", "configmaps")),
            Question(true, ActionPermissions.logs(ObjectRef(GroupKind.POD, "any", "db-0"))),
            Question(true, ActionPermissions.logs(ObjectRef(GroupKind.POD, "any", "web-1"))),
            Question(true, ActionPermissions.LOGS),
            Question(true, ActionPermissions.logs(ObjectRef(GroupKind.DEPLOYMENT, "any", "db")), expected = "unknown"),
            // `pods/STAR` is no pattern in RBAC: it grants no subresource of pods.
            Question(true, AccessQuery("get", "", "pods", subresource = "status")),
            Question(true, AccessQuery("get", "", "pods", subresource = "exec")),
            Question(true, AccessQuery("get", "", "pods")),
            // `STAR/scale` is one: the scale of every resource of the group.
            Question(true, ActionPermissions.of(ActionVerb.SCALE, Fixtures.deployments, "api")),
            Question(true, ActionPermissions.of(ActionVerb.SCALE, STATEFUL_SETS, "db")),
            Question(true, AccessQuery("patch", "apps", "deployments")),
            Question(true, AccessQuery("patch", "", "replicationcontrollers", subresource = "scale")),
            // `STAR/STAR` grants nothing either.
            Question(true, AccessQuery("deletecollection", "", "pods")),
            Question(true, AccessQuery("deletecollection", "", "pods", subresource = "status")),
            Question(true, AccessQuery("deletecollection", "", "configmaps")),
            Question(false, AccessQuery("list", "", "nodes")),
        )
    }
}
