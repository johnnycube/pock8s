package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.tryRecord
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeconfigSource
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.KubeconfigReader
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlin.time.Clock

/**
 * Gives a token or client certificate cluster its credential again after the vault lost it
 * ([KubeFailure.CredentialMissing]). Everything else of the cluster stays: its server, its CA pin, its settings.
 *
 * - The credential comes from a kubeconfig, of which only a context of this very server (address and base path) and of the
 *   same kind of credential counts. The file changes nothing else: not the address, the CA or the TLS mode.
 * - The context the cluster was imported from is taken without a question. Any other one, a single one too, may belong to
 *   another user with other rights, so the caller asks by its name. The security log names the context that was taken.
 * - A credential that is still there is never replaced: only a missing one is added.
 * - A token can be typed in too. An OIDC cluster logs in instead, and a cluster over http has no credential.
 */
@Inject
class RestoreCredential(
    private val clusters: ClusterRepository,
    private val reader: KubeconfigReader,
    private val store: ClusterStore,
    private val sessions: ClusterSessions,
    private val clock: Clock,
    private val log: SecurityLog,
) {
    sealed interface Result {
        data object Restored : Result

        /** The kubeconfig has no context for this server with this kind of credential. */
        data object NoMatch : Result

        /** The kubeconfig has these contexts for the server, one or more, and none is the one the cluster came from. */
        data class Choose(val contexts: List<String>) : Result

        /** The vault still holds the cluster's credential; nothing was changed. */
        data object StillThere : Result

        data class Failed(val failure: KubeFailure) : Result
    }

    /** [context]: the user's choice after [Result.Choose]. */
    suspend fun fromKubeconfig(cluster: ClusterId, source: KubeconfigSource, context: String? = null): Result = result {
        val config = clusters.find(cluster) ?: return Result.Failed(KubeFailure.UnknownCluster(cluster))
        val found = when (val read = reader.read(source)) {
            is Outcome.Failure -> return Result.Failed(read.failure)
            is Outcome.Success -> read.value.contexts.mapNotNull { preview ->
                secretFor(config, preview)?.let { preview.contextName to it }
            }
        }
        val chosen = found.firstOrNull { it.first == (context ?: config.sourceContext) }
        when {
            chosen != null -> put(config, chosen.second, from = ", context ${chosen.first}")
            found.isEmpty() || context != null -> Result.NoMatch
            else -> Result.Choose(found.map { it.first })
        }
    }

    suspend fun token(cluster: ClusterId, token: SecretValue): Result = result {
        val config = clusters.find(cluster) ?: return Result.Failed(KubeFailure.UnknownCluster(cluster))
        if (config.auth is AuthRef.Token) put(config, VaultSecret.BearerToken(token), from = ", entered by hand") else Result.NoMatch
    }

    private fun secretFor(config: ClusterConfig, context: ContextPreview): VaultSecret? {
        if (context.serverAddress != config.endpoint.server) return null
        val credential = context.credential
        return when (config.auth) {
            is AuthRef.Token -> (credential as? ImportedCredential.Token)?.let { VaultSecret.BearerToken(it.token) }
            is AuthRef.ClientCertificate -> (credential as? ImportedCredential.ClientCertificate)?.let {
                VaultSecret.ClientCertificate(it.certificatePem, it.privateKeyPem)
            }
            else -> null
        }
    }

    private suspend fun put(config: ClusterConfig, secret: VaultSecret, from: String): Result {
        if (config.endpoint.tls is TlsMode.PlainHttp) return Result.Failed(KubeFailure.Unexpected("Credentials are never sent over http"))
        val ref = refOf(config.auth) ?: return Result.NoMatch
        when (val stored = store.putMissingCredential(config.id, ref, secret)) {
            is Outcome.Failure -> return Result.Failed(stored.failure)
            is Outcome.Success -> if (!stored.value) return Result.StillThere
        }
        val kind = if (secret is VaultSecret.BearerToken) "token" else "client certificate"
        log.tryRecord(SecurityEvent(clock.now(), SecurityEventKind.CREDENTIAL_ADDED, config.id, kind + from))
        beyondStorage(StepSentences.RECONNECT) { sessions.renew(listOf(config.id), resolved = true) }
        return Result.Restored
    }

    private fun refOf(auth: AuthRef): VaultRef? = when (auth) {
        is AuthRef.Token -> auth.vault
        is AuthRef.ClientCertificate -> auth.vault
        else -> null
    }

    private suspend inline fun result(block: () -> Result): Result =
        when (val outcome = caught(saving = true) { Outcome.Success(block()) }) {
            is Outcome.Failure -> Result.Failed(outcome.failure)
            is Outcome.Success -> outcome.value
        }
}
