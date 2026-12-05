package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.InsecureOptIn
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode

// Rules shared by the preview and the import, so the review screen and the import never disagree.

internal fun sendsCredentials(auth: AuthPreview): Boolean =
    auth == AuthPreview.Token || auth == AuthPreview.ClientCertificate || auth is AuthPreview.Oidc

internal fun sameSettings(a: AuthPreview.Oidc, b: AuthPreview.Oidc): Boolean =
    a.issuer.trimEnd('/') == b.issuer.trimEnd('/') && a.clientId == b.clientId && a.scopes.toSet() == b.scopes.toSet()

internal fun optInsFor(context: ContextPreview): Set<InsecureOptIn> = when (context.tls.mode) {
    TlsPreviewMode.INSECURE_SKIP_VERIFY -> setOf(InsecureOptIn.INSECURE_SKIP_VERIFY)
    TlsPreviewMode.PLAIN_HTTP -> setOf(InsecureOptIn.PLAIN_HTTP)
    else -> emptySet()
}
