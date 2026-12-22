package io.github.johnnycube.pock8s.data.helm

import io.github.johnnycube.pock8s.domain.edit.DiffLine
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HelmDecoding
import io.github.johnnycube.pock8s.domain.model.HelmManifest
import io.github.johnnycube.pock8s.domain.model.HelmOwner
import io.github.johnnycube.pock8s.domain.model.HelmPayload
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.HelmValuesDecoding
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.SealFactory
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.HelmFixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.helm.DiffHelmRevisions
import io.github.johnnycube.pock8s.domain.usecase.helm.HelmRevisionDiff
import io.github.johnnycube.pock8s.domain.usecase.helm.ReadHelmRelease
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Backlog M7-5, step A11: what the Helm screens show, on releases real helm 3 and helm 4 binaries (`POCK8S_IT_HELM3`,
 * `POCK8S_IT_HELM4`) install and upgrade on a throwaway k3d cluster (`POCK8S_IT_KUBECONFIG`, context
 * `POCK8S_IT_HELM_CONTEXT` or else `k3d-pock8s-test`; only a `k3d-` context, never one of the owner's clusters). The
 * storage Secrets are read with kubectl, as the gateway's own live test reads them by
 * the API (`data-kube`, `LiveHelmTest`); this test decodes them with the app's decoder: the release, the values and the
 * chart's defaults as the bounded YAML, the notes, the Flux owner from the manifest's labels, and the diff of the two
 * revisions through `DiffHelmRevisions`. The seal here is the test's own (every `password:` line); the gateway's seal was
 * checked on helm's manifests in step A10. The release is uninstalled, its storage checked gone and the namespace deleted.
 * Every value is fake test data.
 */
class LiveHelmDecodeTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()
    private val context = System.getenv("POCK8S_IT_HELM_CONTEXT").orEmpty().ifBlank { "k3d-pock8s-test" }
    private val decoder = HelmReleaseDecoder(GzipInflate)

    @Test
    fun aReleaseOfHelm3ShowsAsTheScreensShowIt() = live("POCK8S_IT_HELM3", "3")

    @Test
    fun aReleaseOfHelm4ShowsAsTheScreensShowIt() = live("POCK8S_IT_HELM4", "4")

    private fun live(variable: String, major: String) = runBlocking {
        val helm = System.getenv(variable).orEmpty()
        assumeTrue("POCK8S_IT_KUBECONFIG is not set", path.isNotBlank() && File(path).isFile)
        assumeTrue("$variable is not set", helm.isNotBlank() && File(helm).canExecute())
        val default = File(System.getProperty("user.home"), ".kube/config").canonicalPath
        check(File(path).canonicalPath != default) { "never the default kubeconfig" }
        check(context.startsWith("k3d-pock8s-") && context !in REFUSED) { "never a cluster but a throwaway k3d one: $context" }
        val namespace = "pock8s-it-helm-screens-$major"
        val chart = chart()
        try {
            kubectl("delete", "namespace", namespace, "--ignore-not-found", "--wait=true")
            kubectl("create", "namespace", namespace)
            kubectl("label", "namespace", namespace, "pock8s-it=helm-screens")
            assertTrue(run(helm, "version", "--short").trim().startsWith("v$major."))
            run(helm, "install", RELEASE, chart.path, "-n", namespace, "--set", "auth.password=FAKE-live-one", "--wait")
            run(helm, "upgrade", RELEASE, chart.path, "-n", namespace, "--set", "auth.password=FAKE-live-two", "--set", "greeting=hi")

            val two = stored(namespace, 2)
            val release = assertIs<HelmDecoding.Decoded>(decoder.decode(HelmPayload(two))).release
            assertEquals(2, release.revision)
            assertEquals(HelmStatus.DEPLOYED, release.status)
            assertEquals("itdemo" to "0.1.0", release.chart.name to release.chart.version)
            assertContains(release.manifest, "kind: Secret")
            assertTrue(release.hasNotes && release.hasValues)
            assertEquals(HelmOwner.Flux("flux-system", "itdemo"), decoder.owner(HelmManifest.Sealed(release.manifest, 0)))

            val values = assertIs<HelmValuesDecoding.Decoded>(decoder.values(HelmPayload(two)))
            assertEquals("auth:\n  password: FAKE-live-two\ngreeting: hi\n", values.text)
            assertEquals("auth:\n  password: FAKE-chart-default\ngreeting: hello\nreplicas: 1\n", values.defaults)
            assertContains(values.notes, "Installed $RELEASE.")

            val diff = diff(namespace, stored(namespace, 1), two)
            val changed = diff.lines.filter { it is DiffLine.Removed || it is DiffLine.Added }.map { it.toString() }
            assertEquals(2, changed.size, "$changed")
            assertTrue(changed[0].contains("greeting: \"hello\"") && changed[1].contains("greeting: \"hi\""), "$changed")
            assertTrue(diff.lines.none { "FAKE-live" in it.toString() }, "no value of a Secret in the diff")

            run(helm, "uninstall", RELEASE, "-n", namespace, "--wait")
            val left = kubectl("get", "secrets", "-n", namespace, "-l", "owner=helm,name=$RELEASE", "-o", "name")
            assertEquals("", left.trim(), "the storage Secrets went with the release")
        } finally {
            runCatching { run(helm, "uninstall", RELEASE, "-n", namespace) }
            runCatching { kubectl("delete", "namespace", namespace, "--ignore-not-found", "--wait=false") }
            chart.parentFile.deleteRecursively()
        }
    }

    /** The two revisions as the screen compares them: each read and decoded, its `password:` values sealed, tokens alike. */
    private suspend fun diff(namespace: String, one: ByteArray, two: ByteArray): HelmRevisionDiff.Shown {
        val sessions = FakeClusterSessions()
        val cluster = ClusterId("pock8s-test")
        val session = sessions.session(cluster)
        session.helm.store(HelmFixtures.entry(RELEASE, 1, namespace, HelmStatus.SUPERSEDED), one)
        session.helm.store(HelmFixtures.entry(RELEASE, 2, namespace), two)
        var nonce = 0
        // The values of `password:` lines, sealed through the authority's factory as the gateway's seal does.
        session.manifests.sealing = { text, factory ->
            val own = (++nonce).toString(16).padStart(32, '0')
            val values = text.lines().filter { "password:" in it }.map { it.substringAfter("password:").trim() }
            var sealed = text
            values.forEachIndexed { index, value -> sealed = sealed.replace("password: $value", "password: ⟪masked:$own:$index⟫") }
            val seal = values.takeIf { it.isNotEmpty() }?.let { found ->
                factory.sealed(own, found.map { SealFactory.Value(ObjectPath.of("stringData", "password"), it, quoted = false) })
            }
            ManifestSealing.Sealed(sealed, seal)
        }
        val authority =
            TestWriteAuthority(sha256 = FakeSha256, clusters = FakeClusterRepository(listOf(Fixtures.cluster(id = cluster.value))))
        val read = ReadHelmRelease(sessions, decoder, authority.sealManifest(sessions))
        return assertIs<HelmRevisionDiff.Shown>(DiffHelmRevisions(read)(cluster, namespace, RELEASE, 1, 2))
    }

    /** Helm's text of one revision: the Secret's `release` with the API's base64 taken off. */
    private fun stored(namespace: String, revision: Int): ByteArray {
        val name = "sh.helm.release.v1.$RELEASE.v$revision"
        return Base64.Default.decode(kubectl("get", "secret", "-n", namespace, name, "-o", "jsonpath={.data.release}").trim())
    }

    private fun chart(): File {
        val chart = Files.createTempDirectory("pock8s-it-helm-screens").toFile().resolve("itdemo")
        chart.resolve("templates").mkdirs()
        chart.resolve("Chart.yaml").writeText("apiVersion: v2\nname: itdemo\nversion: 0.1.0\nappVersion: \"1.0\"\n")
        chart.resolve("values.yaml").writeText("auth:\n  password: FAKE-chart-default\ngreeting: hello\nreplicas: 1\n")
        val labels = "  labels:\n    helm.toolkit.fluxcd.io/name: itdemo\n    helm.toolkit.fluxcd.io/namespace: flux-system\n"
        chart.resolve("templates/secret.yaml").writeText(
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: {{ .Release.Name }}-auth\n$labels" +
                "stringData:\n  password: {{ .Values.auth.password | quote }}\n",
        )
        chart.resolve("templates/configmap.yaml").writeText(
            "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-config\n$labels" +
                "data:\n  greeting: {{ .Values.greeting | quote }}\n",
        )
        chart.resolve("templates/NOTES.txt").writeText("Installed {{ .Release.Name }}.\n")
        return chart
    }

    private fun kubectl(vararg arguments: String): String = run("kubectl", "--kubeconfig", path, "--context", context, *arguments)

    /** Runs [program]; helm on the test's kubeconfig and context only, with folders of its own, so no user setup is read. */
    private fun run(program: String, vararg arguments: String): String {
        val home = Files.createTempDirectory("pock8s-it-helm-home").toFile()
        try {
            val command = when (program) {
                "kubectl" -> listOf(program) + arguments
                else -> listOf(program, "--kubeconfig", path, "--kube-context", context) + arguments
            }
            val process = ProcessBuilder(command).apply {
                environment().keys.removeAll { it.startsWith("HELM_") || it == "KUBECONFIG" }
                environment()["HELM_CONFIG_HOME"] = home.resolve("config").path
                environment()["HELM_CACHE_HOME"] = home.resolve("cache").path
                environment()["HELM_DATA_HOME"] = home.resolve("data").path
                redirectErrorStream(true)
            }.start()
            val output = process.inputStream.bufferedReader().readText()
            check(process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) { "${arguments.first()} did not end" }
            check(process.exitValue() == 0) { "${arguments.first()} failed: $output" }
            return output
        } finally {
            home.deleteRecursively()
        }
    }

    private companion object {
        /** The owner's own k3d cluster: never touched, whatever the variable says. */
        val REFUSED = setOf("k3d-other")
        const val RELEASE = "itdemo"
        const val TIMEOUT_SECONDS = 180L
    }
}
