package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.InsecureOptIn
import io.github.johnnycube.pock8s.domain.model.IssueSeverity
import io.github.johnnycube.pock8s.domain.model.LoginSettings
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode

// Rules shared by the preview and the import, so the review screen and the import never disagree.

internal fun sendsCredentials(auth: AuthPreview): Boolean =
    auth == AuthPreview.Token || auth == AuthPreview.ClientCertificate || auth is AuthPreview.Oidc

internal val AuthPreview.Oidc.settings: LoginSettings get() = LoginSettings.of(issuer, clientId, scopes)

/**
 * The insecure mode the user accepted, as the security log names it: fixed words, the ones debug builds wrote from the class
 * names, as R8 renames the classes in the release.
 */
internal val TlsMode.acceptedInsecurity: String?
    get() = when (this) {
        is TlsMode.Verified -> null
        is TlsMode.InsecureSkipVerify -> "InsecureSkipVerify"
        is TlsMode.PlainHttp -> "PlainHttp"
    }

internal fun optInsFor(context: ContextPreview): Set<InsecureOptIn> = when (context.tls.mode) {
    TlsPreviewMode.INSECURE_SKIP_VERIFY -> setOf(InsecureOptIn.INSECURE_SKIP_VERIFY)
    TlsPreviewMode.PLAIN_HTTP -> setOf(InsecureOptIn.PLAIN_HTTP)
    else -> emptySet()
}

/** What keeps a context out of the import. The reader's blocking findings plus the domain's own rules. */
internal fun blockersOf(context: ContextPreview): List<ImportIssue> = buildList {
    addAll(context.issues.filter { it.severity == IssueSeverity.BLOCKING })
    if (context.serverAddress == null && none { it is ImportIssue.InvalidServerUrl }) {
        add(ImportIssue.InvalidServerUrl("invalid server URL"))
    }
    if (context.tls.mode == TlsPreviewMode.PLAIN_HTTP && sendsCredentials(context.auth)) add(ImportIssue.CredentialsOverPlainHttp)
    val auth = context.auth
    if (context.tls.mode == TlsPreviewMode.INSECURE_SKIP_VERIFY && auth is AuthPreview.Oidc) add(ImportIssue.LoginNeedsVerifiedTls)
    if (auth is AuthPreview.Oidc && !auth.issuer.startsWith("https://") && ImportIssue.IssuerNotHttps !in this) {
        add(ImportIssue.IssuerNotHttps)
    }
}.distinct()
