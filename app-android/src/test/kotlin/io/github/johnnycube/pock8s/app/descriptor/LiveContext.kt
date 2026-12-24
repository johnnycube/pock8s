package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.port.KubeconfigReader
import io.github.johnnycube.pock8s.domain.testing.LiveClusterGuard

/**
 * The context of the kubeconfig [path] as the app's own [reader] sees it, when [LiveClusterGuard] takes it; fails
 * otherwise. Read from the file only: nothing is sent to any server.
 */
internal suspend fun takeLiveContext(path: String, context: String, reader: KubeconfigReader): ContextPreview {
    var taken: ContextPreview? = null
    LiveClusterGuard.take(path, context) { text ->
        val read = reader.read(KubeconfigSource(SecretValue(text))) as? Outcome.Success
        taken = read?.value?.contexts?.singleOrNull { it.contextName == context }
        taken?.let(::target)
    }
    return checkNotNull(taken)
}

private fun target(context: ContextPreview): LiveClusterGuard.Target? {
    if (context.issues.any { it is ImportIssue.MissingEntry }) return null
    return LiveClusterGuard.Target(
        // A server the reader could not take, one with a user name in it for example, is none.
        server = if (context.serverAddress == null) "" else context.server,
        proxied = ImportIssue.ProxyUrl in context.issues,
        // What stands in the file itself; a login, a cloud's plugin and every other one go elsewhere for it.
        plugin = context.auth != AuthPreview.ClientCertificate && context.auth != AuthPreview.Token,
    )
}
