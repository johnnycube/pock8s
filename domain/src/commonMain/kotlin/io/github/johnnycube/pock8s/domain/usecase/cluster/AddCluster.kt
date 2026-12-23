package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.ClusterDraft
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.DraftCredential
import io.github.johnnycube.pock8s.domain.model.DraftTls
import io.github.johnnycube.pock8s.domain.model.ImportCandidate
import io.github.johnnycube.pock8s.domain.model.ImportDecision
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportResult
import io.github.johnnycube.pock8s.domain.model.ImportReview
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.TlsPreview
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode

/**
 * Adds a cluster typed in by hand. The draft becomes a one-context review and goes through [ImportKubeconfig], so the
 * manual path keeps every import rule: write window by default, homelab opt-ins never on production, no credentials
 * over `http://`, secrets to the vault only, cleanup on failure. Choosing skip-verify or `http://` in the form is the
 * explicit opt-in. A pin typed in is set at once, without a probe: the user got it out of band. It goes into the row in the
 * same step as the cluster, and a new login's consent is bound to it there, so a failing save leaves neither the cluster
 * without its pin nor a consent for a cluster that is not stored.
 *
 * Returns the import's result, so the screen shows a rejection exactly as the import review does.
 */
@Inject
class AddCluster(private val import: ImportKubeconfig) {
    suspend operator fun invoke(draft: ClusterDraft): Outcome<ImportResult> = caught("Adding the cluster") {
        val context = contextOf(draft)
        val name = draft.name.trim()
        val candidate = ImportCandidate(
            context = context,
            suggestedName = name,
            suggestedCode = draft.code.trim(),
            suggestedEnvironment = draft.environment,
            blockers = blockersOf(context),
            requiredOptIns = optInsFor(context),
        )
        val decision = ImportDecision(context.contextName, name, draft.code.trim(), draft.environment, optIns = candidate.requiredOptIns)
        return import.typedIn(ImportReview(listOf(candidate), emptyList()), decision, (draft.tls as? DraftTls.Verified)?.pin)
    }

    private fun contextOf(draft: ClusterDraft): ContextPreview {
        val issues = mutableListOf<ImportIssue>()
        val address = when (val parsed = ServerAddress.parse(draft.server)) {
            is ServerAddress.Parsed.Valid -> parsed.address
            is ServerAddress.Parsed.Invalid -> null.also { issues += ImportIssue.InvalidServerUrl(parsed.reason) }
        }
        val tls = when (val choice = draft.tls) {
            is DraftTls.Verified -> TlsPreview(
                mode = if (choice.caPem.isNullOrBlank()) TlsPreviewMode.SYSTEM_ROOTS else TlsPreviewMode.CUSTOM_CA,
                caPem = choice.caPem?.takeIf { it.isNotBlank() }?.trim(),
                serverName = choice.serverName?.trim()?.takeIf { it.isNotEmpty() },
            )
            DraftTls.InsecureSkipVerify -> TlsPreview(TlsPreviewMode.INSECURE_SKIP_VERIFY).also { issues += ImportIssue.InsecureSkipVerify }
            DraftTls.PlainHttp -> TlsPreview(TlsPreviewMode.PLAIN_HTTP).also { issues += ImportIssue.PlainHttp }
        }
        val (auth, credential) = credentialOf(draft.credential, issues)
        return ContextPreview(
            contextName = draft.name.trim(),
            clusterName = draft.name.trim(),
            userName = null,
            server = draft.server.trim(),
            serverAddress = address,
            namespace = draft.namespace?.trim()?.takeIf { it.isNotEmpty() },
            tls = tls,
            auth = auth,
            credential = credential,
            issues = issues,
        )
    }

    private fun credentialOf(credential: DraftCredential, issues: MutableList<ImportIssue>): Pair<AuthPreview, ImportedCredential?> =
        when (credential) {
            DraftCredential.None -> AuthPreview.Anonymous to null
            is DraftCredential.Token -> {
                if (credential.token.reveal().isBlank()) issues += ImportIssue.InvalidCredential("empty token")
                AuthPreview.Token to ImportedCredential.Token(SecretValue(credential.token.reveal().trim()))
            }
            is DraftCredential.ClientCertificate -> {
                if (credential.certificatePem.isBlank() || credential.privateKeyPem.reveal().isBlank()) {
                    issues += ImportIssue.InvalidCredential("client certificate or key missing")
                }
                AuthPreview.ClientCertificate to ImportedCredential.ClientCertificate(
                    credential.certificatePem.trim(),
                    credential.privateKeyPem,
                )
            }
            is DraftCredential.Oidc -> {
                val issuer = credential.issuer.trim()
                if (credential.clientId.isBlank()) issues += ImportIssue.InvalidCredential("client id missing")
                val scopes = credential.scopes.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                val preview = AuthPreview.Oidc(
                    issuer = issuer,
                    issuerHost = issuer.substringAfter("://").substringBefore('/'),
                    clientId = credential.clientId.trim(),
                    scopes = scopes,
                    hasEmbeddedTokens = false,
                )
                preview to credential.clientSecret?.let { ImportedCredential.Oidc(clientSecret = it, refreshToken = null, idToken = null) }
            }
        }
}
