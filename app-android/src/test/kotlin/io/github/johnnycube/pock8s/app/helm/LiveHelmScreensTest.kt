package io.github.johnnycube.pock8s.app.helm

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.app.descriptor.LiveClusterGuard
import io.github.johnnycube.pock8s.data.helm.HelmDecoders
import io.github.johnnycube.pock8s.data.kube.ClientKeyManager
import io.github.johnnycube.pock8s.data.kube.EditMasking
import io.github.johnnycube.pock8s.data.kube.GatewayPorts
import io.github.johnnycube.pock8s.data.kube.KubeGateway
import io.github.johnnycube.pock8s.data.kube.create
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.data.vault.PemKeys
import io.github.johnnycube.pock8s.domain.edit.DiffLine
import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.HelmManifest
import io.github.johnnycube.pock8s.domain.model.HelmOwner
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.SecureRandomBytes
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityRepository
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeLoginBrowser
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.helm.DiffHelmRevisions
import io.github.johnnycube.pock8s.domain.usecase.helm.ListHelmReleases
import io.github.johnnycube.pock8s.domain.usecase.helm.ReadHelmHistory
import io.github.johnnycube.pock8s.domain.usecase.helm.ReadHelmRelease
import io.github.johnnycube.pock8s.domain.usecase.helm.RevealHelmValues
import io.github.johnnycube.pock8s.domain.usecase.reveal.RequestSecretReveal
import io.github.johnnycube.pock8s.feature.helm.HelmChartCell
import io.github.johnnycube.pock8s.feature.helm.HelmDiffState
import io.github.johnnycube.pock8s.feature.helm.HelmHistoryState
import io.github.johnnycube.pock8s.feature.helm.HelmListArgs
import io.github.johnnycube.pock8s.feature.helm.HelmListIntent
import io.github.johnnycube.pock8s.feature.helm.HelmListPhase
import io.github.johnnycube.pock8s.feature.helm.HelmReadState
import io.github.johnnycube.pock8s.feature.helm.HelmReleaseArgs
import io.github.johnnycube.pock8s.feature.helm.HelmReleaseIntent
import io.github.johnnycube.pock8s.feature.helm.HelmRevealPhase
import io.github.johnnycube.pock8s.feature.helm.HelmRowKey
import io.github.johnnycube.pock8s.feature.helm.HelmTab
import io.github.johnnycube.pock8s.feature.helm.HelmUseCases
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.X509KeyManager
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The Helm screens' data against the helm CLI (backlog M7-5, step A11), end to end: real helm 3 and helm 4 binaries
 * (`POCK8S_IT_HELM3`, `POCK8S_IT_HELM4`, each skipped when unset) install a small chart of this test's own and upgrade it
 * once on a throwaway k3d cluster (`POCK8S_IT_KUBECONFIG`, never the default one, and `POCK8S_IT_HELM_CONTEXT`, which
 * [LiveClusterGuard] must take). Then the app's own pieces, as its graph wires them, read the release: the real gateway, the
 * real decoder, the real seal and the reveal of the storage Secret, driven through the list's and the release's ViewModels.
 * What the screens hold is checked against `helm list`, `helm history`, `helm get manifest`, `helm get values`,
 * `helm get notes` and `helm show values`. Only the verification of the reveal is a fake, since there is no person here.
 * The release is uninstalled and the namespace deleted. Every value is fake test data.
 */
class LiveHelmScreensTest {
    private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()
    private val context = System.getenv("POCK8S_IT_HELM_CONTEXT").orEmpty()
    private val sha256 = Sha256 { MessageDigest.getInstance("SHA-256").digest(it) }
    private var keyManager: X509KeyManager? = null

    @Test
    fun theScreensOfAHelm3ReleaseShowWhatHelmSays() = live("POCK8S_IT_HELM3", "3")

    @Test
    fun theScreensOfAHelm4ReleaseShowWhatHelmSays() = live("POCK8S_IT_HELM4", "4")

    private fun live(variable: String, major: String) = runBlocking<Unit> {
        val helm = System.getenv(variable).orEmpty()
        assumeTrue("POCK8S_IT_KUBECONFIG and POCK8S_IT_HELM_CONTEXT are not set", path.isNotBlank() && context.isNotBlank())
        assumeTrue("$variable is not set", helm.isNotBlank() && File(helm).canExecute())
        val file = File(path)
        assumeTrue("POCK8S_IT_KUBECONFIG names no file", file.isFile)
        check(file.canonicalPath != File(System.getProperty("user.home"), ".kube/config").canonicalPath) { "never the default kubeconfig" }
        // By name before anything is read or run: neither kubectl nor helm is ever pointed at one of the owner's clusters.
        LiveClusterGuard.refusal(context, "")?.let { error("refused: $it") }
        val time = TestTime()
        val verifier = FakeReauthProofVerifier(time)
        val config = Fixtures.cluster(
            id = "it",
            name = "lab-it",
            code = "LAB",
            environment = Environment.LAB,
            writePolicy = WritePolicy.OPEN,
            auth = AuthRef.ClientCertificate(VaultRef.forCluster(ClusterId("it"), VaultRef.Purpose.CLIENT_CERTIFICATE)),
        )
        val clusters = FakeClusterRepository(listOf(config))
        val authority = TestWriteAuthority(time, verifier, sha256, clusters)
        val random = SecureRandomBytes { count -> ByteArray(count).also(java.security.SecureRandom()::nextBytes) }
        val gateway = KubeGateway.create(
            GatewayPorts(
                FakeCredentialVault(),
                FakeIdentityRepository(),
                FakeIdentityConsentStore(),
                FakeClusterRepository(),
                FakeLoginBrowser(),
            ),
            clientKeys = { _ -> keyManager?.let { Outcome.Success(ClientKeyManager("pock8s-it", it)) } ?: Outcome.Failure(MISSING) },
            channels = KubeWriteChannels.forTests(authority.guard),
            masking = EditMasking(MaskFingerprints(sha256, random), random),
            reveals = authority.secretReveals,
        )
        val namespace = "$PREFIX$major"
        val chart = chart()
        try {
            withTimeout(6.minutes) {
                val preview = preview(gateway, file.readText())
                // And by the server the context names, whatever its name says.
                LiveClusterGuard.refusal(context, requireNotNull(preview.serverAddress).origin.host)?.let { error("refused: $it") }
                keyManager = keyManagerOf(assertIs<ImportedCredential.ClientCertificate>(preview.credential))
                val cluster = config.copy(endpoint = pinnedEndpoint(gateway, preview))
                clusters.save(cluster)
                try {
                    kubectl("delete", "namespace", namespace, "--ignore-not-found", "--wait=true")
                    kubectl("create", "namespace", namespace)
                    kubectl("label", "namespace", namespace, "pock8s-it=helm-screens")
                    assertTrue(helm(helm, "version", "--short").trim().startsWith("v$major."))
                    helm(helm, "install", RELEASE, chart.path, "-n", namespace, "--set", "auth.password=FAKE-live-one", "--wait")
                    val upgrade = listOf("--set", "auth.password=FAKE-live-two", "--set", "greeting=hi")
                    helm(helm, "upgrade", RELEASE, chart.path, "-n", namespace, *upgrade.toTypedArray())
                    val session = gateway.sessionFactory.create(cluster)
                    try {
                        screens(helm, namespace, chart, cluster.id, session, authority, verifier, time)
                    } finally {
                        session.close()
                    }
                } finally {
                    runCatching { helm(helm, "uninstall", RELEASE, "-n", namespace) }
                    runCatching { kubectl("delete", "namespace", namespace, "--ignore-not-found", "--wait=false") }
                }
            }
        } finally {
            gateway.close()
            chart.parentFile.deleteRecursively()
        }
    }

    private suspend fun screens(
        helm: String,
        namespace: String,
        chart: File,
        id: ClusterId,
        session: ClusterSession,
        authority: TestWriteAuthority,
        verifier: FakeReauthProofVerifier,
        time: TestTime,
    ) {
        val fakes = FakeClusterSessions()
        // The real session for every read: the list, the history, the release, the seal and the reveal.
        val sessions = object : ClusterSessions by fakes {
            override suspend fun open(id: ClusterId): Outcome<ClusterSession> = Outcome.Success(session)
        }
        val decoder = HelmDecoders.jvm()
        val read = ReadHelmRelease(sessions, decoder, authority.sealManifest(sessions))
        val useCases = HelmUseCases(
            ListHelmReleases(sessions),
            ReadHelmHistory(sessions),
            read,
            DiffHelmRevisions(read),
            RequestSecretReveal({ purpose -> Outcome.Success(verifier.issue(purpose)) }, authority.openSecretReveal),
            RevealHelmValues(authority.revealSecretValue(sessions, FakeSecurityLog(), time), decoder),
            RequestLocalNetworkAccess(FakeLocalNetworkAccess(), sessions, authority.clusters, FakeIdentityRepository()),
        )
        val navigator = PlainNavigator()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // helm list: the release's row.
            val listed = Json.parseToJsonElement(helm(helm, "list", "-n", namespace, "-o", "json")).jsonArray.single().jsonObject
            val list = useCases.listViewModel(
                HelmListArgs(id, NamespaceScope.Named(namespace)),
                navigator,
                Clock.System,
                emptyFlow(),
                scope,
            )
            val shown = list.state.await("the list") { it.phase == HelmListPhase.Ready }.releases.single()
            assertEquals(listed.text("name") to listed.text("namespace"), shown.name to shown.namespace)
            assertEquals(listed.text("revision").toInt(), shown.latest.revision)
            assertEquals(listed.text("status"), shown.latest.status.word)
            assertEquals(2, shown.revisions)
            assertEquals(false, shown.mayBeIncomplete)
            // The Secret's modifiedAt against helm's update time: the same moment, give or take the write.
            val modified = assertNotNull(shown.latest.modifiedAt)
            assertTrue(abs(modified - epochOf(listed.text("updated"))) <= CLOCK_SLACK_SECONDS, "$modified vs ${listed.text("updated")}")
            // The row drawn reads its chart only after Show charts: helm list's CHART and APP VERSION.
            val row = HelmRowKey.of(shown)
            list.onIntent(HelmListIntent.RowShown(row))
            assertTrue(row !in list.state.value.charts, "no chart is read before the user asks")
            list.onIntent(HelmListIntent.ShowCharts)
            val cell = list.state.await("the row's chart") { it.charts[row] is HelmChartCell.Read }.charts[row]
            val drawn = assertIs<HelmChartCell.Read>(cell).chart
            assertEquals(listed.text("chart") to listed.text("app_version"), "${drawn.name}-${drawn.version}" to drawn.appVersion)

            // helm history: every revision with its status.
            val history = Json.parseToJsonElement(helm(helm, "history", RELEASE, "-n", namespace, "-o", "json")).jsonArray.map {
                it.jsonObject
            }
            val release = useCases.releaseViewModel(
                HelmReleaseArgs(id, namespace, RELEASE),
                navigator,
                SavedStateHandle(),
                Clock.System,
                emptyFlow(),
                Dispatchers.Default,
                scope,
                emptyFlow(),
            )
            val ready = release.state.await("the release") { it.history is HelmHistoryState.Ready && it.read !is HelmReadState.Loading }
            assertEquals(
                history.map { it.text("revision").toInt() to it.text("status") }.sortedByDescending { it.first },
                ready.entries.map { it.revision to it.status.word },
            )

            // The overview against helm list and helm history.
            val detail = assertIs<HelmReadState.Read>(ready.read).release
            val newest = history.single { it.text("revision").toInt() == 2 }
            assertEquals(2, detail.entry.revision)
            assertEquals(listed.text("chart"), "${detail.chart.name}-${detail.chart.version}")
            assertEquals(listed.text("app_version"), detail.chart.appVersion)
            assertEquals(newest.text("description"), detail.description)
            assertEquals("helm rollback '$RELEASE' 2 --namespace '$namespace'", detail.rollbackCommand)
            assertEquals(HelmOwner.Flux("flux-system", "itdemo"), detail.owner)
            assertTrue(detail.hasValues && detail.hasNotes)
            release.onIntent(HelmReleaseIntent.OpenOwner)
            assertEquals(Route.Detail(id, HelmOwner.Flux("flux-system", "itdemo").ref), navigator.stack.value.top)
            navigator.back()

            // The manifest against helm get manifest: every line but a Secret's value as helm rendered it, no value in clear.
            val sealed = assertIs<HelmManifest.Sealed>(detail.manifest)
            val manifest = helm(helm, "get", "manifest", RELEASE, "-n", namespace)
            assertTrue(sealed.sealedValues >= 1, "the Secret's value is sealed")
            assertTrue("FAKE-live" !in sealed.text, "no value of a Secret in the manifest")
            assertInOrder(manifest.lines().filter { it.isNotBlank() && "password:" !in it }, sealed.text.lines())

            // Nothing of the values before the reveal; then the values, notes and defaults as helm prints them.
            assertEquals(HelmRevealPhase.Closed, release.state.value.reveal.phase)
            assertNull(release.state.value.reveal.values)
            release.onIntent(HelmReleaseIntent.SelectTab(HelmTab.VALUES))
            release.onIntent(HelmReleaseIntent.ShowValues)
            val revealed = assertNotNull(release.state.await("the reveal") { it.reveal.open }.reveal.values)
            assertEquals(helm(helm, "get", "values", RELEASE, "-n", namespace, "-o", "yaml"), revealed.text())
            assertEquals(
                helm(helm, "get", "notes", RELEASE, "-n", namespace).removePrefix("NOTES:\n").trimEnd(),
                revealed.notes()?.trimEnd(),
            )
            // helm show values prints the chart's values.yaml and a line break of its own after it.
            assertEquals(helm(helm, "show", "values", chart.path).removeSuffix("\n"), revealed.defaults())
            release.onIntent(HelmReleaseIntent.HideValues)
            release.state.await("the reveal closed") { it.reveal.phase == HelmRevealPhase.Closed }
            assertNull(revealed.text(), "the values are wiped when the reveal ends")

            // The diff of the two revisions against the lines helm's two manifests differ in, Secrets sealed on both sides.
            release.onIntent(HelmReleaseIntent.DiffWithPrevious(2))
            val diff = assertIs<HelmDiffState.Shown>(release.state.await("the diff") { it.diff is HelmDiffState.Shown }.diff).diff
            val one = helm(helm, "get", "manifest", RELEASE, "-n", namespace, "--revision", "1").lines().filter { "password:" !in it }
            val two = manifest.lines().filter { "password:" !in it }
            assertEquals((one - two.toSet()).filter { it.isNotBlank() }, diff.lines.filterIsInstance<DiffLine.Removed>().map { it.text })
            assertEquals((two - one.toSet()).filter { it.isNotBlank() }, diff.lines.filterIsInstance<DiffLine.Added>().map { it.text })
            assertTrue(diff.lines.none { "FAKE-live" in it.toString() }, "no value of a Secret in the diff")
        } finally {
            scope.cancel()
        }
    }

    /** [expected] appear in [actual] in the same order, each as a whole line. */
    private fun assertInOrder(expected: List<String>, actual: List<String>) {
        var at = 0
        for (line in expected) {
            val found = actual.subList(at, actual.size).indexOf(line)
            if (found < 0) fail("not in the sealed manifest after line $at: $line")
            at += found + 1
        }
    }

    private suspend fun <T> StateFlow<T>.await(what: String, ready: (T) -> Boolean): T =
        withTimeout(60.seconds) { first(ready) } ?: fail("not seen: $what")

    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

    /** helm's `updated` (`2026-12-22 15:04:05.123456789 +0000 UTC`, printed in UTC here) as Unix seconds. */
    private fun epochOf(updated: String): Long = LocalDateTime.parse(updated.take(19).replace(' ', 'T')).toEpochSecond(ZoneOffset.UTC)

    private fun chart(): File {
        val chart = Files.createTempDirectory("pock8s-it-helm-app").toFile().resolve("itdemo")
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

    /** `kubectl` on the test's kubeconfig and context only, never another. */
    private fun kubectl(vararg arguments: String): String = run(listOf("kubectl", "--kubeconfig", path, "--context", context) + arguments)

    /** [helm] on the test's kubeconfig and context only, with folders of its own, so no user setup is read or changed. */
    private fun helm(helm: String, vararg arguments: String): String {
        val home = Files.createTempDirectory("pock8s-it-helm-home").toFile()
        try {
            return run(listOf(helm, "--kubeconfig", path, "--kube-context", context) + arguments, home)
        } finally {
            home.deleteRecursively()
        }
    }

    private fun run(command: List<String>, home: File? = null): String {
        val process = ProcessBuilder(command).apply {
            environment().keys.removeAll { it.startsWith("HELM_") || it == "KUBECONFIG" }
            environment()["TZ"] = "UTC"
            if (home != null) {
                environment()["HELM_CONFIG_HOME"] = home.resolve("config").path
                environment()["HELM_CACHE_HOME"] = home.resolve("cache").path
                environment()["HELM_DATA_HOME"] = home.resolve("data").path
            }
        }.start()
        val output = process.inputStream.bufferedReader().readText()
        val errors = process.errorStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) { "${command[1]} did not end" }
        check(process.exitValue() == 0) { "${command.first()} ${command.drop(5).joinToString(" ")} failed: $errors" }
        return output
    }

    private suspend fun preview(gateway: KubeGateway, text: String): ContextPreview {
        val read = (gateway.kubeconfigReader.read(KubeconfigSource(SecretValue(text))) as Outcome.Success).value
        return read.contexts.single { it.contextName == context }
    }

    private suspend fun pinnedEndpoint(gateway: KubeGateway, context: ContextPreview): Endpoint {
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
        val chain = PemKeys.certificates(credential.certificatePem)
        val key = PemKeys.privateKey(credential.privateKeyPem.reveal())
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("client", key, CharArray(0), chain.toTypedArray())
        }
        val factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, CharArray(0)) }
        return factory.keyManagers.filterIsInstance<X509KeyManager>().single()
    }

    /** A back stack and nothing else: the release's owner link drills into it. */
    private class PlainNavigator : Navigator {
        private val mutable = MutableStateFlow(DrillStack(Route.Home))
        override val stack: StateFlow<DrillStack> = mutable

        override fun navigate(route: Route) {
            mutable.value = DrillStack(route)
        }

        override fun drill(route: Route) {
            mutable.value = mutable.value.push(route)
        }

        override fun back(): Boolean = mutable.value.canPop.also { mutable.value = mutable.value.pop() }

        override fun setLabelFilter(list: Route.ResourceList, selector: LabelSelector?) {
            mutable.value = mutable.value.withLabelFilter(list, selector)
        }

        override fun reset(root: Route) {
            mutable.value = DrillStack(root)
        }
    }

    private companion object {
        const val RELEASE = "itdemo"
        const val PREFIX = "pock8s-it-helm-app-"
        const val TIMEOUT_SECONDS = 180L
        const val CLOCK_SLACK_SECONDS = 30L
        val MISSING = io.github.johnnycube.pock8s.domain.model.KubeFailure.Unexpected("no client key")
    }
}
