package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.ClusterRules
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.ContextPreview
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentityOrigin
import io.github.johnnycube.pock8s.domain.model.ImportCandidate
import io.github.johnnycube.pock8s.domain.model.ImportDecision
import io.github.johnnycube.pock8s.domain.model.ImportIssue
import io.github.johnnycube.pock8s.domain.model.ImportRejection
import io.github.johnnycube.pock8s.domain.model.ImportResult
import io.github.johnnycube.pock8s.domain.model.ImportReview
import io.github.johnnycube.pock8s.domain.model.ImportedCredential
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TlsPreviewMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.model.UnsupportedAuth
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.IdGenerator
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Applies the decisions of the import review screen. Rules that hold whatever the screen sends:
 *
 * - every imported cluster starts with [WritePolicy.IMPORT_DEFAULT], whatever its name,
 * - insecure TLS and `http://` only with the matching opt-in, never on production, never with credentials over http,
 * - credentials go to the vault and nowhere else; a context whose vault or database write fails leaves nothing behind,
 * - an OIDC login is shared with another server only with explicit consent; tokens found in the file always form a
 *   separate identity and never overwrite an existing session,
 * - no network call: the CA is pinned on first connection by the session gate.
 */
@Inject
class ImportKubeconfig(
    private val clusters: ClusterRepository,
    private val identities: IdentityRepository,
    private val consent: IdentityConsentStore,
    private val vault: CredentialVault,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val log: SecurityLog,
) {
    private data class IdentityKey(val issuer: String, val clientId: String, val scopes: Set<String>)

    private class Batch(val names: MutableSet<String>, val newIdentities: MutableMap<IdentityKey, IdentityId> = mutableMapOf())

    suspend operator fun invoke(review: ImportReview, decisions: List<ImportDecision>): Outcome<ImportResult> {
        val chosen = decisions.mapNotNull { decision -> review.candidates.firstOrNull { it.context.contextName == decision.contextName } }
        if (chosen.any { it.context.credential != null } && vault.state.value == VaultState.Locked) {
            return Outcome.Failure(KubeFailure.VaultLocked)
        }
        val batch = Batch(clusters.observeAll().first().map { it.name.lowercase() }.toMutableSet())
        val imported = mutableListOf<ClusterId>()
        val rejected = linkedMapOf<String, ImportRejection>()
        for (decision in decisions) {
            val candidate = review.candidates.firstOrNull { it.context.contextName == decision.contextName }
            // Each cluster whole or not at all: a cancelled import ends before the next one. Half of one would leave a credential
            // in the vault that no cluster names, as the vault's own delete is cancelled with its caller.
            currentCoroutineContext().ensureActive()
            when (val step = withContext(NonCancellable) { importOne(candidate, decision, batch) }) {
                is Step.Imported -> imported += step.id
                is Step.Rejected -> rejected[decision.contextName] = step.rejection
            }
        }
        return Outcome.Success(ImportResult(imported, rejected))
    }

    private sealed interface Step {
        data class Imported(val id: ClusterId) : Step

        data class Rejected(val rejection: ImportRejection) : Step
    }

    private fun reject(rejection: ImportRejection): Step = Step.Rejected(rejection)

    private suspend fun importOne(candidate: ImportCandidate?, decision: ImportDecision, batch: Batch): Step {
        if (candidate == null) return reject(ImportRejection.UnknownContext)
        if (!candidate.importable) return reject(ImportRejection.Blocked(candidate.blockers))
        val missing = candidate.requiredOptIns - decision.optIns
        if (missing.isNotEmpty()) return reject(ImportRejection.OptInMissing(missing))
        val context = candidate.context
        val address = context.serverAddress ?: return reject(
            ImportRejection.Blocked(listOf(ImportIssue.InvalidServerUrl("invalid server URL"))),
        )

        val id = ClusterId(ids.newId())
        val now = clock.now()
        val endpoint = Endpoint(address, tlsFor(context, now))
        val plan = authPlan(id, context)
        val config = ClusterConfig(
            profile = ClusterProfile(id, decision.name.trim(), decision.code.trim(), decision.environment, WritePolicy.IMPORT_DEFAULT),
            endpoint = endpoint,
            auth = plan.auth,
            defaultNamespace = context.namespace,
            sourceContext = context.contextName,
            addedAt = now,
        )
        val violations = ClusterRules.violations(config).toMutableList()
        if (config.name.lowercase() in batch.names) violations += ClusterViolation.DUPLICATE_NAME
        if (violations.isNotEmpty()) return reject(ImportRejection.Invalid(violations))

        val written = mutableListOf<VaultRef>()
        // detekt: called inside NonCancellable, so a cancellation here is a store's own, and goes on once this is taken back.
        @Suppress("SuspendFunSwallowedCancellation")
        try {
            for ((ref, secret) in plan.secrets) {
                when (val put = vault.put(ref, secret)) {
                    is Outcome.Failure -> {
                        cleanUp(written)
                        return reject(ImportRejection.Failed(put.failure))
                    }
                    is Outcome.Success -> written += ref
                }
            }
            val finalAuth = attachIdentity(id, context, decision, endpoint, batch, written)
            clusters.save(config.copy(auth = finalAuth))
        } catch (cancellation: CancellationException) {
            cleanUp(written)
            throw cancellation
        } catch (failure: Exception) {
            cleanUp(written)
            return reject(ImportRejection.Failed(KubeFailure.Unexpected("Import failed: ${failure::class.simpleName}")))
        }
        batch.names += config.name.lowercase()
        log.record(SecurityEvent(now, SecurityEventKind.CLUSTER_IMPORTED, id, "context ${context.contextName}"))
        if (endpoint.tls.isInsecure) {
            log.record(SecurityEvent(now, SecurityEventKind.INSECURE_TLS_ACCEPTED, id, endpoint.tls::class.simpleName.orEmpty()))
        }
        return Step.Imported(id)
    }

    private suspend fun cleanUp(refs: List<VaultRef>) {
        refs.forEach { vault.delete(it) }
    }

    private class AuthPlan(val auth: AuthRef, val secrets: List<Pair<VaultRef, VaultSecret>> = emptyList())

    private fun authPlan(id: ClusterId, context: ContextPreview): AuthPlan = when (val auth = context.auth) {
        AuthPreview.Token -> {
            val token = (context.credential as? ImportedCredential.Token)?.token
            val ref = VaultRef.forCluster(id, VaultRef.Purpose.TOKEN)
            if (token == null) AuthPlan(AuthRef.Anonymous) else AuthPlan(AuthRef.Token(ref), listOf(ref to VaultSecret.BearerToken(token)))
        }
        AuthPreview.ClientCertificate -> {
            val credential = context.credential as? ImportedCredential.ClientCertificate
            val ref = VaultRef.forCluster(id, VaultRef.Purpose.CLIENT_CERTIFICATE)
            if (credential == null) {
                AuthPlan(AuthRef.Anonymous)
            } else {
                AuthPlan(
                    AuthRef.ClientCertificate(ref),
                    listOf(ref to VaultSecret.ClientCertificate(credential.certificatePem, credential.privateKeyPem)),
                )
            }
        }
        // Resolved in attachIdentity, after the cluster's own secrets are safely stored.
        is AuthPreview.Oidc -> AuthPlan(AuthRef.Anonymous)
        is AuthPreview.Cloud -> AuthPlan(AuthRef.Unsupported(UnsupportedAuth.CloudLogin(auth.provider)))
        is AuthPreview.UnsupportedExec -> AuthPlan(AuthRef.Unsupported(UnsupportedAuth.ExecPlugin(auth.command)))
        is AuthPreview.UnsupportedAuthProvider -> AuthPlan(AuthRef.Unsupported(UnsupportedAuth.AuthProvider(auth.name)))
        AuthPreview.BasicAuth -> AuthPlan(AuthRef.Unsupported(UnsupportedAuth.BasicAuth))
        AuthPreview.Anonymous -> AuthPlan(AuthRef.Anonymous)
    }

    private suspend fun attachIdentity(
        cluster: ClusterId,
        context: ContextPreview,
        decision: ImportDecision,
        endpoint: Endpoint,
        batch: Batch,
        written: MutableList<VaultRef>,
    ): AuthRef {
        val auth = context.auth as? AuthPreview.Oidc ?: return authPlan(cluster, context).auth
        val credential = context.credential as? ImportedCredential.Oidc
        val binding = ServerBinding(endpoint.origin)
        val key = IdentityKey(auth.issuer.trimEnd('/'), auth.clientId, auth.scopes.toSet())
        if (!auth.hasEmbeddedTokens && decision.shareIdentity) {
            val shared = batch.newIdentities[key]
                ?: identities.observeAll().first().firstOrNull {
                    it.origin == IdentityOrigin.LOGIN && it.sameSettingsAs(auth.issuer, auth.clientId, auth.scopes)
                }?.id
            if (shared != null) {
                consent.allow(shared, binding)
                log.record(SecurityEvent(clock.now(), SecurityEventKind.SERVER_CONSENT_GRANTED, cluster, endpoint.origin.toString()))
                return AuthRef.Oidc(shared)
            }
        }
        val identity = OidcIdentity(
            id = IdentityId(ids.newId()),
            issuer = auth.issuer,
            clientId = auth.clientId,
            scopes = auth.scopes,
            origin = if (auth.hasEmbeddedTokens) IdentityOrigin.IMPORTED_TOKENS else IdentityOrigin.LOGIN,
            hasClientSecret = credential?.clientSecret != null,
        )
        credential?.clientSecret?.let { secret ->
            putOrThrow(VaultRef.forIdentity(identity.id, VaultRef.Purpose.CLIENT_SECRET), VaultSecret.ClientSecret(secret), written)
        }
        if (auth.hasEmbeddedTokens && credential != null) {
            putOrThrow(
                VaultRef.forIdentity(identity.id, VaultRef.Purpose.OIDC_TOKENS),
                VaultSecret.OidcTokens(credential.refreshToken, credential.idToken),
                written,
            )
        }
        identities.save(identity)
        consent.allow(identity.id, binding)
        if (identity.origin == IdentityOrigin.LOGIN && key !in batch.newIdentities) batch.newIdentities[key] = identity.id
        return AuthRef.Oidc(identity.id)
    }

    private suspend fun putOrThrow(ref: VaultRef, secret: VaultSecret, written: MutableList<VaultRef>) {
        when (val put = vault.put(ref, secret)) {
            is Outcome.Failure -> throw IllegalStateException("vault write failed: ${put.failure::class.simpleName}")
            is Outcome.Success -> written += ref
        }
    }

    private fun tlsFor(context: ContextPreview, now: Instant): TlsMode = when (context.tls.mode) {
        TlsPreviewMode.SYSTEM_ROOTS -> TlsMode.Verified(TrustRoots.System, context.tls.serverName)
        TlsPreviewMode.CUSTOM_CA -> TlsMode.Verified(
            context.tls.caPem?.let { TrustRoots.CustomCa(it) } ?: TrustRoots.System,
            context.tls.serverName,
        )
        TlsPreviewMode.INSECURE_SKIP_VERIFY -> TlsMode.InsecureSkipVerify(now)
        TlsPreviewMode.PLAIN_HTTP -> TlsMode.PlainHttp(now)
    }
}
