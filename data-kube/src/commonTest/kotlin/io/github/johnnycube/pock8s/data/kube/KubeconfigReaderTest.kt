package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.CloudProvider
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.IssueSeverity
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigPreview
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode
import io.github.johnnycube.pock8s.domain.model.UnsupportedAuth
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KubeconfigReaderTest {
    private suspend fun preview(text: String): KubeconfigPreview {
        val reader = KubeKubeconfigReader(kotlin.coroutines.EmptyCoroutineContext)
        val result = reader.read(KubeconfigSource(SecretValue(text)))
        return assertIs<Outcome.Success<KubeconfigPreview>>(result).value
    }

    private suspend fun single(text: String): ContextPreview = preview(text).contexts.single()

    @Test
    fun k3sIsAClientCertificateBehindALoopbackAddress() = runTest {
        val context = single(GoldenKubeconfigs.K3S)
        assertEquals("default", context.contextName)
        assertEquals("https://127.0.0.1:6443", context.server)
        assertEquals(ServerScheme.HTTPS, context.serverAddress?.origin?.scheme)
        assertEquals(TlsPreviewMode.CUSTOM_CA, context.tls.mode)
        assertTrue(context.tls.caPem.orEmpty().startsWith("-----BEGIN CERTIFICATE-----"))
        assertEquals(AuthPreview.ClientCertificate, context.auth)
        val credential = assertIs<ImportedCredential.ClientCertificate>(context.credential)
        assertTrue(credential.certificatePem.contains("BEGIN CERTIFICATE"))
        assertTrue(credential.privateKeyPem.reveal().contains("BEGIN EC PRIVATE KEY"))
        assertEquals(listOf<ImportIssue>(ImportIssue.LoopbackServer("127.0.0.1")), context.issues)
    }

    @Test
    fun k3dPublishesOnTheUnspecifiedAddressWhichIsOnlyANote() = runTest {
        val context = single(GoldenKubeconfigs.K3D)
        assertEquals(listOf<ImportIssue>(ImportIssue.LoopbackServer("0.0.0.0")), context.issues)
        assertTrue(context.issues.all { it.severity == IssueSeverity.INFO })
        assertEquals(41245, context.serverAddress?.origin?.port)
    }

    @Test
    fun talosAndKubeadmImportWithoutFindings() = runTest {
        val talos = single(GoldenKubeconfigs.TALOS)
        assertEquals("default", talos.namespace)
        assertEquals(emptyList(), talos.issues)
        assertTrue(assertIs<ImportedCredential.ClientCertificate>(talos.credential).privateKeyPem.reveal().contains("BEGIN PRIVATE KEY"))
        val kubeadm = single(GoldenKubeconfigs.KUBEADM)
        assertEquals("kubernetes-admin@kubernetes", kubeadm.contextName)
        assertEquals("https://k8s-api.corp.example.com:6443", kubeadm.server)
        assertEquals(emptyList(), kubeadm.issues)
    }

    @Test
    fun cloudLoginsAreImportedWithoutACredential() = runTest {
        for ((text, provider) in listOf(
            GoldenKubeconfigs.EKS to CloudProvider.EKS,
            GoldenKubeconfigs.GKE to CloudProvider.GKE,
            GoldenKubeconfigs.AKS to CloudProvider.AKS,
        )) {
            val context = single(text)
            assertEquals(AuthPreview.Cloud(provider), context.auth)
            assertNull(context.credential)
            assertTrue(ImportIssue.AuthUnsupported(UnsupportedAuth.CloudLogin(provider)) in context.issues, "$provider")
            assertTrue(context.issues.none { it.severity == IssueSeverity.BLOCKING }, "$provider")
        }
    }

    @Test
    fun kubeloginBecomesAnOidcLoginWithItsClientSecret() = runTest {
        val context = single(GoldenKubeconfigs.KUBELOGIN)
        assertEquals(
            AuthPreview.Oidc("https://dex.example.org", "dex.example.org", "kubernetes", listOf("openid", "email", "groups"), false),
            context.auth,
        )
        val credential = assertIs<ImportedCredential.Oidc>(context.credential)
        assertEquals("ZXhhbXBsZS1hcHAtc2VjcmV0", credential.clientSecret?.reveal())
        assertNull(credential.refreshToken)
        assertEquals("team-a", context.namespace)
    }

    @Test
    fun legacyOidcTokensFormAnUnverifiedImport() = runTest {
        val context = single(GoldenKubeconfigs.LEGACY_OIDC)
        val auth = assertIs<AuthPreview.Oidc>(context.auth)
        assertTrue(auth.hasEmbeddedTokens)
        assertEquals("keycloak.example.com", auth.issuerHost)
        assertEquals(listOf<ImportIssue>(ImportIssue.EmbeddedOidcTokens), context.issues)
        val credential = assertIs<ImportedCredential.Oidc>(context.credential)
        assertTrue(credential.idToken != null && credential.refreshToken != null && credential.clientSecret != null)
    }

    @Test
    fun insecureModesProxiesAndFilesAreReported() = runTest {
        val text = """
            apiVersion: v1
            kind: Config
            clusters:
            - name: skip
              cluster:
                server: https://lab.example.com:6443
                insecure-skip-tls-verify: true
                proxy-url: http://user:secret@proxy.example.com:3128
            - name: http
              cluster:
                server: http://pi.local:8001
            - name: files
              cluster:
                server: https://files.example.com
                certificate-authority: /home/alice/.kube/ca.crt
            users:
            - name: token
              user:
                token: abc.def
            - name: anonymous
              user: {}
            - name: file-user
              user:
                client-certificate: /home/alice/.kube/client.crt
                client-key: /home/alice/.kube/client.key
            contexts:
            - name: skip
              context: {cluster: skip, user: token}
            - name: http-token
              context: {cluster: http, user: token}
            - name: http-anonymous
              context: {cluster: http, user: anonymous}
            - name: files
              context: {cluster: files, user: file-user}
        """.trimIndent()
        val contexts = preview(text).contexts.associateBy { it.contextName }
        val skip = contexts.getValue("skip")
        assertEquals(TlsPreviewMode.INSECURE_SKIP_VERIFY, skip.tls.mode)
        assertEquals(setOf(ImportIssue.InsecureSkipVerify, ImportIssue.ProxyUrl), skip.issues.toSet())
        assertEquals(TlsPreviewMode.PLAIN_HTTP, contexts.getValue("http-token").tls.mode)
        assertEquals(setOf(ImportIssue.PlainHttp, ImportIssue.CredentialsOverPlainHttp), contexts.getValue("http-token").issues.toSet())
        assertEquals(listOf<ImportIssue>(ImportIssue.PlainHttp), contexts.getValue("http-anonymous").issues)
        assertEquals(AuthPreview.Anonymous, contexts.getValue("http-anonymous").auth)
        val files = contexts.getValue("files").issues.toSet()
        assertEquals(
            setOf(
                ImportIssue.FileReference("certificate-authority"),
                ImportIssue.FileReference("client-certificate"),
                ImportIssue.FileReference("client-key"),
            ),
            files,
        )
        assertTrue(files.all { it.severity == IssueSeverity.BLOCKING })
    }

    @Test
    fun brokenEntriesBlockWithoutEchoingTheFile() = runTest {
        val text = """
            apiVersion: v1
            kind: Config
            clusters:
            - name: c
              cluster:
                server: https://admin:hunter2@lab.example.com
            - name: badca
              cluster:
                server: https://ok.example.com
                certificate-authority-data: bm90IGEgY2VydGlmaWNhdGU=
            users:
            - name: half
              user:
                client-certificate-data: ${Pem.certificate("half")}
            - name: impersonating
              user:
                token: t
                as: system:admin
            contexts:
            - name: userinfo
              context: {cluster: c, user: half}
            - name: badca
              context: {cluster: badca, user: impersonating, namespace: Not_Valid}
            - name: dangling
              context: {cluster: missing, user: impersonating}
        """.trimIndent()
        val contexts = preview(text).contexts.associateBy { it.contextName }
        val userinfo = contexts.getValue("userinfo")
        assertFalse("hunter2" in userinfo.server)
        assertNull(userinfo.serverAddress)
        assertTrue(userinfo.issues.any { it is ImportIssue.InvalidServerUrl })
        assertTrue(userinfo.issues.any { it is ImportIssue.InvalidCredential })
        val badCa = contexts.getValue("badca").issues.toSet()
        assertEquals(setOf(ImportIssue.InvalidCaData, ImportIssue.ImpersonationIgnored, ImportIssue.NamespaceDropped), badCa)
        assertTrue(ImportIssue.MissingEntry("missing") in contexts.getValue("dangling").issues)
    }

    @Test
    fun aPasteOfSeveralFilesListsEveryContextAndFlagsDuplicates() = runTest {
        val result = preview(GoldenKubeconfigs.K3S + "\n---\n" + GoldenKubeconfigs.TALOS + "\n---\n" + GoldenKubeconfigs.K3S)
        assertEquals(listOf("default", "admin@homelab", "default"), result.contexts.map { it.contextName })
        assertEquals(listOf<ImportIssue>(ImportIssue.DuplicateName("default")), result.fileIssues)
        assertTrue(result.contexts.filter { it.contextName == "default" }.all { ImportIssue.DuplicateName("default") in it.issues })
        assertEquals("default", result.currentContext)
    }

    @Test
    fun unreadableTextFailsWithoutItsContent() = runTest {
        val reader = KubeKubeconfigReader(kotlin.coroutines.EmptyCoroutineContext)
        val failure = reader.read(KubeconfigSource(SecretValue("token: s3cret\n  bad: [indent"))).failureOrNull()
        val invalid = assertIs<KubeFailure.InvalidKubeconfig>(failure)
        assertFalse("s3cret" in invalid.reason)
        assertIs<KubeFailure.InvalidKubeconfig>(reader.read(KubeconfigSource(SecretValue(""))).failureOrNull())
    }

    @Test
    fun loopbackAddressesAreRecognised() {
        listOf("127.0.0.1", "127.1.2.3", "localhost", "api.localhost", "0.0.0.0", "::1", "[::1]", "::").forEach {
            assertTrue(KubeKubeconfigReader.isLoopback(it), it)
        }
        listOf("192.0.2.50", "10.0.0.1", "lab.example.com", "fe80::1").forEach { assertFalse(KubeKubeconfigReader.isLoopback(it), it) }
    }
}
