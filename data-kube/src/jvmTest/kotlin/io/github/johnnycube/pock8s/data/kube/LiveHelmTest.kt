package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.HelmRevisionPage
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.HelmStoredRead
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Backlog M7-5, "decoding verified for Helm 3 and Helm 4 releases", the gateway's half against the throwaway k3d cluster
 * `pock8s-test` (`POCK8S_IT_KUBECONFIG`, as [LiveRevealTest] reaches it). Real helm binaries, `POCK8S_IT_HELM3` and
 * `POCK8S_IT_HELM4` (skipped when unset), install a small chart of this test's own (a ConfigMap, a Secret, notes) and
 * upgrade it once, each in a namespace of its own labelled for [KubectlAdmin.sweep]; the session then lists the storage
 * Secrets by their labels and reads the newest by one GET, as a service account that may read Secrets in that namespace
 * only. The payload it hands over is inflated here and must be the release helm wrote. The decoder's half runs on
 * fixtures of the same two helm versions (`data-helm`, `HelmReleaseDecoderTest`). Everything is uninstalled and deleted.
 * Every value is fake test data.
 */
class LiveHelmTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()
    private val admin = KubectlAdmin(path, CONTEXT)
    private val vault = FakeCredentialVault()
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

    @Test
    fun aReleaseOfHelm3IsListedAndReadBack() = live("POCK8S_IT_HELM3", "3")

    @Test
    fun aReleaseOfHelm4IsListedAndReadBack() = live("POCK8S_IT_HELM4", "4")

    private fun live(variable: String, major: String) = runBlocking<Unit> {
        withTimeout(6.minutes) {
            val helm = System.getenv(variable).orEmpty()
            assumeTrue("POCK8S_IT_KUBECONFIG is not set", path.isNotBlank() && File(path).isFile)
            assumeTrue("$variable is not set", helm.isNotBlank() && File(helm).canExecute())
            check(File(path).canonicalPath != File(System.getProperty("user.home"), ".kube/config").canonicalPath) {
                "never the default kubeconfig"
            }
            val namespace = "$SUITE-$major"
            val release = "demo$major"
            if (swept.compareAndSet(false, true)) admin.sweep(SUITE)
            admin.applyAny(
                """{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"$namespace","labels":{${KubectlAdmin.itLabel(SUITE)}}}}""",
            )
            closing += { admin.run("delete", "namespace", namespace, "--ignore-not-found", "--wait=false") }
            val chart = chart()
            val version = helm(helm, "version", "--short").trim()
            assertTrue(version.startsWith("v$major."), version)
            helm(helm, "install", release, chart.path, "--namespace", namespace, "--set", "auth.password=FAKE-live-helm-one", "--wait")
            closing += { helm(helm, "uninstall", release, "--namespace", namespace) }
            helm(helm, "upgrade", release, chart.path, "--namespace", namespace, "--set", "auth.password=FAKE-live-helm-two", "--wait")

            val session = session(namespace)
            val listed = assertIs<Outcome.Success<HelmRevisionPage>>(session.helm.revisions(namespace)).value
            assertEquals(
                listOf(1 to HelmStatus.SUPERSEDED, 2 to HelmStatus.DEPLOYED),
                listed.entries.map {
                    it.revision to it.status
                }.sortedBy { it.first },
            )
            assertTrue(listed.entries.all { it.release == release && it.namespace == namespace && it.modifiedAt != null }, "$listed")
            assertEquals(0, listed.unreadable)
            val history = (session.helm.revisions(namespace, release) as Outcome.Success).value
            assertEquals(2, history.entries.size)

            val stored = assertIs<HelmStoredRead.Stored>(session.helm.read(namespace, release, 2)).release
            val json = GZIPInputStream(Base64.Default.decode(checkNotNull(stored.payload.bytes())).inputStream()).use { it.readBytes() }
            val tree = Json.parseToJsonElement(json.decodeToString()).jsonObject
            assertEquals(release, tree.getValue("name").jsonPrimitive.content)
            assertEquals(namespace, tree.getValue("namespace").jsonPrimitive.content)
            assertEquals(2, tree.getValue("version").jsonPrimitive.int)
            assertContains(tree.getValue("manifest").jsonPrimitive.content, "kind: Secret")
            assertEquals(
                "FAKE-live-helm-two",
                tree.getValue("config").jsonObject.getValue("auth").jsonObject.getValue("password").jsonPrimitive.content,
            )
            if (major == "4") assertNotNull(tree["apply_method"], "Helm 4 writes how it applied")
            assertIs<HelmStoredRead.Failed>(session.helm.read(namespace, release, 3)).also { assertIs<KubeFailure.NotFound>(it.failure) }
        }
    }

    private suspend fun session(namespace: String): ManagedClusterSession {
        val (origin, caPem) = cluster()
        val name = "helm-reader"
        admin.applyAny("""{"apiVersion":"v1","kind":"ServiceAccount","metadata":{"name":"$name","namespace":"$namespace"}}""")
        admin.applyAny(
            """{"apiVersion":"$RBAC/v1","kind":"Role","metadata":{"name":"$name","namespace":"$namespace"},"rules":$READ_SECRETS}""",
        )
        admin.applyAny(
            """{"apiVersion":"$RBAC/v1","kind":"RoleBinding","metadata":{"name":"$name","namespace":"$namespace"},""" +
                """"roleRef":{"apiGroup":"$RBAC","kind":"Role","name":"$name"},""" +
                """"subjects":[{"kind":"ServiceAccount","name":"$name","namespace":"$namespace"}]}""",
        )
        val token = admin.token(namespace, name)
        val id = ClusterId("helm-$namespace")
        val tokenRef = VaultRef.forCluster(id, VaultRef.Purpose.TOKEN)
        vault.entries[tokenRef] = VaultSecret.BearerToken(SecretValue(token))
        val endpoint =
            Endpoint((ServerAddress.parse(origin) as ServerAddress.Parsed.Valid).address, TlsMode.Verified(TrustRoots.CustomCa(caPem)))
        val config = Fixtures.cluster(
            id.value,
            "lab-${id.value}",
            "LAB",
            Environment.LAB,
            WritePolicy.OPEN,
            endpoint,
            AuthRef.Token(tokenRef),
        )
        val session = gateway().sessionFactory.create(config)
        closing += { session.close() }
        return session
    }

    private fun gateway(): KubeGateway = TestWriteAuthority(sha256 = SHA256).let { authority ->
        KubeGateway.create(
            GatewayPorts(vault, FakeIdentityRepository(), FakeIdentityConsentStore(), FakeClusterRepository(), FakeLoginBrowser()),
            clientKeys = { _ -> Outcome.Failure(KubeFailure.Unexpected("no client key")) },
            channels = KubeWriteChannels.forTests(authority.guard),
            masking = KubeFixtures.editMasking(),
            reveals = authority.secretReveals,
        )
    }.also { gateway -> closing += { gateway.close() } }

    private suspend fun cluster(): Pair<String, String> {
        val reader = gateway().kubeconfigReader
        val preview = (reader.read(KubeconfigSource(SecretValue(File(path).readText()))) as Outcome.Success).value
        val context = preview.contexts.single { it.contextName == CONTEXT }
        return "https://127.0.0.1:${requireNotNull(context.serverAddress).origin.port}" to requireNotNull(context.tls.caPem)
    }

    /** The test's chart, written to a folder of its own that goes at the end. */
    private fun chart(): File {
        val dir = Files.createTempDirectory("pock8s-it-helm").toFile()
        closing += { dir.deleteRecursively() }
        val chart = dir.resolve("itdemo").apply { resolve("templates").mkdirs() }
        chart.resolve("Chart.yaml").writeText("apiVersion: v2\nname: itdemo\nversion: 0.1.0\nappVersion: \"1.0\"\n")
        chart.resolve("values.yaml").writeText("auth:\n  password: FAKE-chart-default\n")
        chart.resolve("templates/secret.yaml").writeText(
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: {{ .Release.Name }}-auth\n" +
                "stringData:\n  password: {{ .Values.auth.password | quote }}\n",
        )
        chart.resolve("templates/configmap.yaml").writeText(
            "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-config\ndata:\n  greeting: hello\n",
        )
        chart.resolve("templates/NOTES.txt").writeText("Installed {{ .Release.Name }}.\n")
        return chart
    }

    /**
     * Runs [helm] on the test's kubeconfig and context only, with its own folders for its configuration, cache and data, so
     * nothing of the user's helm setup is read or changed; [KubectlAdmin] checked that the context is on this computer.
     */
    private suspend fun helm(helm: String, vararg arguments: String): String = withContext(Dispatchers.IO) {
        val home = Files.createTempDirectory("pock8s-it-helm-home").toFile()
        try {
            val process = ProcessBuilder(listOf(helm, "--kubeconfig", path, "--kube-context", CONTEXT) + arguments).apply {
                environment().keys.removeAll { it.startsWith("HELM_") || it == "KUBECONFIG" }
                environment()["HELM_CONFIG_HOME"] = home.resolve("config").path
                environment()["HELM_CACHE_HOME"] = home.resolve("cache").path
                environment()["HELM_DATA_HOME"] = home.resolve("data").path
                redirectErrorStream(true)
            }.start()
            val output = process.inputStream.bufferedReader().readText()
            check(process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) { "helm ${arguments.first()} did not end" }
            check(process.exitValue() == 0) { "helm ${arguments.first()} failed: $output" }
            output
        } finally {
            home.deleteRecursively()
        }
    }

    private companion object {
        const val CONTEXT = "k3d-pock8s-test"
        const val TIMEOUT_SECONDS = 180L
        const val RBAC = "rbac.authorization.k8s.io"
        const val READ_SECRETS = """[{"apiGroups":[""],"resources":["secrets"],"verbs":["get","list","watch"]}]"""
        val SUITE = KubectlAdmin.suiteOf(System.getenv("POCK8S_IT_NAMESPACE_PREFIX").orEmpty().ifBlank { "pock8s-it-" } + "helm-")

        /** Whether this run swept what an earlier one left ([KubectlAdmin.sweep]), once, before its first namespace. */
        val swept = AtomicBoolean()
        val SHA256: (ByteArray) -> ByteArray = { MessageDigest.getInstance("SHA-256").digest(it) }
    }
}
