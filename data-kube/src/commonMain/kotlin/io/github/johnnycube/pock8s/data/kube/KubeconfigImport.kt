package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.config.CloudLogin
import io.github.johnnycube.kubekmp.config.ContextReport
import io.github.johnnycube.kubekmp.config.CredentialPlan
import io.github.johnnycube.kubekmp.config.FileField
import io.github.johnnycube.kubekmp.config.FindingCode
import io.github.johnnycube.kubekmp.config.ImportReport
import io.github.johnnycube.kubekmp.config.Kubeconfig
import io.github.johnnycube.kubekmp.config.KubeconfigException
import io.github.johnnycube.kubekmp.config.RejectionReason
import io.github.johnnycube.kubekmp.core.WebUrl
import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.CloudProvider
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigPreview
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsPreview
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode
import io.github.johnnycube.pock8s.domain.model.UnsupportedAuth
import io.github.johnnycube.pock8s.domain.port.KubeconfigReader
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.io.encoding.Base64
import io.github.johnnycube.kubekmp.config.TlsMode as ReportTlsMode

/**
 * Reads a kubeconfig with the library's parser and import report and states the facts in domain terms. Severity is the
 * domain's decision ([ImportIssue.severity]), so this maps every finding code and adds nothing of its own except one
 * note the library cannot know is relevant: a loopback server address, which a phone can never reach.
 *
 * A paste of several files (`cat a.yaml b.yaml`) is read document by document and its contexts are listed together;
 * a context name used twice is a duplicate the user must resolve. Parsing runs on [context], off the main thread.
 * Secrets move from the library's types into [SecretValue]s; the decoded private key bytes are wiped right after.
 */
internal class KubeKubeconfigReader(private val context: CoroutineContext) : KubeconfigReader {
    override suspend fun read(source: KubeconfigSource): Outcome<KubeconfigPreview> = withContext(context) {
        val configs = try {
            Kubeconfig.fromYamlAll(source.content.reveal())
        } catch (error: KubeconfigException) {
            return@withContext Outcome.Failure(KubeFailure.InvalidKubeconfig(describe(error)))
        }
        if (configs.isEmpty()) return@withContext Outcome.Failure(KubeFailure.InvalidKubeconfig("the text holds no kubeconfig"))
        val fileIssues = mutableListOf<ImportIssue>()
        val contexts = configs.flatMap { config ->
            val report = ImportReport.of(config)
            fileIssues += report.skippedEntries.map(ImportIssue::SkippedEntry)
            val credentials = HashMap<CredentialPlan, ImportedCredential?>()
            try {
                report.contexts.map { context -> preview(config, context, credentials) }
            } finally {
                report.credentials.values.forEach { plan -> (plan as? CredentialPlan.ClientCertificate)?.privateKey?.wipe() }
            }
        }
        val duplicates = contexts.groupingBy { it.contextName }.eachCount().filterValues { it > 1 }.keys
        fileIssues += duplicates.map(ImportIssue::DuplicateName)
        val marked = contexts.map { context ->
            val name = context.contextName
            if (name !in duplicates) context else context.copy(issues = context.issues + ImportIssue.DuplicateName(name))
        }
        Outcome.Success(KubeconfigPreview(marked, configs.firstNotNullOfOrNull { it.currentContext }, fileIssues))
    }

    private fun preview(
        config: Kubeconfig,
        report: ContextReport,
        credentials: MutableMap<CredentialPlan, ImportedCredential?>,
    ): ContextPreview {
        val cluster = config.cluster(report.clusterName)
        val raw = cluster?.server.orEmpty()
        val parsed = report.server?.let { ServerAddress.parse(it.url) }
        val issues = buildList {
            report.findings.forEach { finding -> addAll(issues(finding.code, finding.field, report)) }
            if (parsed is ServerAddress.Parsed.Invalid) add(ImportIssue.InvalidServerUrl(parsed.reason))
            report.server?.origin?.host?.takeIf(::isLoopback)?.let { add(ImportIssue.LoopbackServer(it)) }
        }.distinct()
        return ContextPreview(
            contextName = report.contextName,
            clusterName = report.clusterName,
            userName = report.userName,
            server = report.server?.url ?: displayable(raw),
            serverAddress = (parsed as? ServerAddress.Parsed.Valid)?.address,
            namespace = report.namespace,
            tls = TlsPreview(
                mode = tlsMode(report.tls),
                caPem = cluster?.certificateAuthorityData?.takeIf { report.tls == ReportTlsMode.CUSTOM_CA }?.let(::decodePem),
                serverName = report.tlsServerName,
            ),
            auth = auth(report),
            credential = credentials.getOrPut(report.credential) { credential(report.credential) },
            issues = issues,
        )
    }

    private fun issues(code: FindingCode, field: String, report: ContextReport): List<ImportIssue> = when (code) {
        FindingCode.CLUSTER_NOT_FOUND -> listOf(ImportIssue.MissingEntry(report.clusterName))
        FindingCode.USER_NOT_FOUND -> listOf(ImportIssue.MissingEntry(report.userName.orEmpty()))
        FindingCode.SERVER_URL_INVALID -> listOf(ImportIssue.InvalidServerUrl("not a valid http or https address"))
        FindingCode.SERVER_URL_HAS_USER_INFO -> listOf(ImportIssue.InvalidServerUrl("contains a user name or password"))
        FindingCode.SERVER_URL_HAS_QUERY -> listOf(ImportIssue.InvalidServerUrl("contains a query"))
        FindingCode.SERVER_URL_HAS_FRAGMENT -> listOf(ImportIssue.InvalidServerUrl("contains a fragment"))
        FindingCode.SKIP_VERIFY_WITH_CA -> listOf(ImportIssue.SkipVerifyWithCa)
        FindingCode.CA_DATA_INVALID -> listOf(ImportIssue.InvalidCaData)
        FindingCode.TLS_SERVER_NAME_INVALID -> listOf(ImportIssue.InvalidTlsServerName)
        FindingCode.PLAINTEXT_HTTP -> listOf(ImportIssue.PlainHttp)
        FindingCode.INSECURE_SKIP_TLS_VERIFY -> listOf(ImportIssue.InsecureSkipVerify)
        FindingCode.FILE_NOT_READ -> listOf(ImportIssue.FileReference(field.substringAfter('.')))
        FindingCode.CLOUD_LOGIN_REQUIRED, FindingCode.EXEC_PLUGIN_UNSUPPORTED, FindingCode.AUTH_PROVIDER_UNSUPPORTED,
        FindingCode.BASIC_AUTH_UNSUPPORTED,
        -> listOfNotNull(unsupported(report.credential)?.let(ImportIssue::AuthUnsupported))
        FindingCode.CREDENTIAL_INVALID -> listOf(rejected(report.credential))
        FindingCode.PROXY_URL_UNSUPPORTED -> listOf(ImportIssue.ProxyUrl)
        FindingCode.CREDENTIALS_WITHHELD_OVER_HTTP -> listOf(ImportIssue.CredentialsOverPlainHttp)
        FindingCode.IMPERSONATION_UNSUPPORTED -> listOf(ImportIssue.ImpersonationIgnored)
        FindingCode.IMPORTED_SESSION_UNVERIFIED -> listOf(ImportIssue.EmbeddedOidcTokens)
        FindingCode.NAMESPACE_INVALID -> listOf(ImportIssue.NamespaceDropped)
        FindingCode.CLOUD_PARAMETER_DROPPED -> listOf(ImportIssue.CloudParameterDropped(field.substringAfter('.')))
    }

    private fun rejected(plan: CredentialPlan): ImportIssue = when ((plan as? CredentialPlan.Rejected)?.reason) {
        RejectionReason.INVALID_ISSUER_URL -> ImportIssue.IssuerNotHttps
        RejectionReason.INVALID_CERTIFICATE_DATA -> ImportIssue.InvalidCredential("the client certificate is not a PEM certificate")
        RejectionReason.INVALID_KEY_DATA -> ImportIssue.InvalidCredential("the client key is not a PEM private key")
        RejectionReason.INCOMPLETE_CLIENT_CERTIFICATE ->
            ImportIssue.InvalidCredential("the client certificate and its key must both be given")
        null -> ImportIssue.InvalidCredential("the credential is not valid")
    }

    private fun unsupported(plan: CredentialPlan): UnsupportedAuth? = when (plan) {
        is CredentialPlan.UnsupportedUntilCloudLogin -> UnsupportedAuth.CloudLogin(provider(plan.cloud))
        is CredentialPlan.UnsupportedExec -> UnsupportedAuth.ExecPlugin(commandName(plan.command))
        is CredentialPlan.UnsupportedAuthProvider -> UnsupportedAuth.AuthProvider(plan.name)
        CredentialPlan.BasicAuthUnsupported -> UnsupportedAuth.BasicAuth
        else -> null
    }

    private fun auth(report: ContextReport): AuthPreview = when (val plan = report.credential) {
        is CredentialPlan.StaticToken -> AuthPreview.Token
        is CredentialPlan.ClientCertificate -> AuthPreview.ClientCertificate
        is CredentialPlan.Oidc -> oidc(plan, report.issuerHost, embeddedTokens = false)
        is CredentialPlan.ImportedOidcSession -> oidc(plan.oidc, report.issuerHost, embeddedTokens = true)
        is CredentialPlan.UnsupportedUntilCloudLogin -> AuthPreview.Cloud(provider(plan.cloud))
        is CredentialPlan.NeedsFiles ->
            if (plan.references.any { it.field == FileField.TOKEN_FILE }) AuthPreview.Token else AuthPreview.ClientCertificate
        is CredentialPlan.UnsupportedExec -> AuthPreview.UnsupportedExec(commandName(plan.command))
        is CredentialPlan.UnsupportedAuthProvider -> AuthPreview.UnsupportedAuthProvider(plan.name)
        CredentialPlan.BasicAuthUnsupported -> AuthPreview.BasicAuth
        is CredentialPlan.Rejected -> when (plan.reason) {
            RejectionReason.INVALID_ISSUER_URL -> AuthPreview.Anonymous
            else -> AuthPreview.ClientCertificate
        }
        CredentialPlan.Anonymous -> AuthPreview.Anonymous
    }

    private fun oidc(plan: CredentialPlan.Oidc, issuerHost: String?, embeddedTokens: Boolean): AuthPreview.Oidc = AuthPreview.Oidc(
        issuer = plan.issuerUrl,
        issuerHost = issuerHost ?: WebUrl.parseOrNull(plan.issuerUrl)?.host.orEmpty(),
        clientId = plan.clientId,
        // The library always asks for `openid`; saying so keeps identities with and without it in the file equal.
        scopes = (listOf(OPENID) + plan.extraScopes).distinct(),
        hasEmbeddedTokens = embeddedTokens,
    )

    private fun credential(plan: CredentialPlan): ImportedCredential? = when (plan) {
        is CredentialPlan.StaticToken -> ImportedCredential.Token(SecretValue(plan.token.reveal()))
        is CredentialPlan.ClientCertificate ->
            ImportedCredential.ClientCertificate(plan.certificatePem, SecretValue(plan.privateKey.pemBytes().decodeToString()))
        is CredentialPlan.Oidc -> plan.clientSecret?.let { ImportedCredential.Oidc(SecretValue(it.reveal()), null, null) }
        is CredentialPlan.ImportedOidcSession -> ImportedCredential.Oidc(
            clientSecret = plan.oidc.clientSecret?.let { SecretValue(it.reveal()) },
            refreshToken = plan.refreshToken?.let { SecretValue(it.reveal()) },
            idToken = plan.idToken?.let { SecretValue(it.reveal()) },
        )
        else -> null
    }

    private fun tlsMode(mode: ReportTlsMode): TlsPreviewMode = when (mode) {
        ReportTlsMode.CUSTOM_CA, ReportTlsMode.CUSTOM_CA_FILE -> TlsPreviewMode.CUSTOM_CA
        ReportTlsMode.SYSTEM_ROOTS, ReportTlsMode.INVALID -> TlsPreviewMode.SYSTEM_ROOTS
        ReportTlsMode.INSECURE_SKIP_VERIFY -> TlsPreviewMode.INSECURE_SKIP_VERIFY
        ReportTlsMode.PLAINTEXT_HTTP -> TlsPreviewMode.PLAIN_HTTP
    }

    private fun provider(cloud: CloudLogin): CloudProvider = when (cloud) {
        is CloudLogin.Eks -> CloudProvider.EKS
        is CloudLogin.Gke -> CloudProvider.GKE
        is CloudLogin.Aks -> CloudProvider.AKS
    }

    /** Only the file name: the path says where tools live on someone's computer and is no help on a phone. */
    private fun commandName(command: String): String = command.substringAfterLast('/').substringAfterLast('\\')

    private fun decodePem(data: String): String? = try {
        BASE64.decode(data.filterNot { it == '\n' || it == '\r' || it == ' ' }).decodeToString()
    } catch (_: IllegalArgumentException) {
        null
    }

    /** An address the library rejected, shown without anything that could be a password. */
    private fun displayable(raw: String): String {
        val schemeEnd = raw.indexOf("://")
        val authorityStart = if (schemeEnd < 0) 0 else schemeEnd + 3
        val at = raw.indexOf('@', authorityStart)
        val pathStart = raw.indexOfAny(charArrayOf('/', '?', '#'), authorityStart).let { if (it < 0) raw.length else it }
        val withoutUserInfo = if (at in authorityStart until pathStart) raw.substring(0, authorityStart) + raw.substring(at + 1) else raw
        return withoutUserInfo.substringBefore('?').substringBefore('#').take(MAX_DISPLAY)
    }

    private fun describe(error: KubeconfigException): String = buildString {
        append(error.problem.name.lowercase().replace('_', ' '))
        error.location?.let { append(" at ").append(it) }
        error.detail?.let { append(": ").append(it) }
    }

    companion object {
        private const val OPENID = "openid"
        private const val MAX_DISPLAY = 200
        private val BASE64 = Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)

        /**
         * Loopback and unspecified addresses as kubeconfigs write them. `0.0.0.0` is what k3d and kind publish the API
         * on; it means "this computer" to the tool that wrote it.
         */
        fun isLoopback(host: String): Boolean {
            val bare = host.removePrefix("[").removeSuffix("]").lowercase()
            return bare == "localhost" || bare.endsWith(".localhost") || bare == "0.0.0.0" || bare == "::" || bare == "::1" ||
                bare.startsWith("127.") || bare == "0:0:0:0:0:0:0:1" || bare == "0:0:0:0:0:0:0:0"
        }
    }
}
