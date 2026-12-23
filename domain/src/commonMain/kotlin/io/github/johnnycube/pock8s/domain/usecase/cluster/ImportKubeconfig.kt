package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.tryRecord
import io.github.johnnycube.pock8s.domain.model.AuthPreview
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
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
 * - credentials go to the vault and nowhere else; a context whose vault or database write fails leaves nothing behind
 *   ([ClusterStore]), and no later context uses its identity,
 * - an OIDC login is shared with another server only with explicit consent; tokens found in the file always form a
 *   separate identity and never overwrite an existing session,
 * - no network call: the CA is pinned on first connection by the session gate.
 */
@Inject
class ImportKubeconfig(
    private val clusters: ClusterRepository,
    private val identities: IdentityRepository,
    private val vault: CredentialVault,
    private val store: ClusterStore,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val log: SecurityLog,
) {
    /** Whether the import stores through [store]; for the app's graph test. */
    fun storesThrough(store: ClusterStore): Boolean = this.store === store

    /** What this import stored so far: the names that are taken, and the logins a later context may share. */
    private class Batch(val names: MutableSet<String>) {
        private val logins = mutableListOf<OidcIdentity>()

        fun add(identity: OidcIdentity) {
            if (identity.origin == IdentityOrigin.LOGIN) logins += identity
        }

        fun find(auth: AuthPreview.Oidc): IdentityId? =
            logins.firstOrNull { it.sameSettingsAs(auth.issuer, auth.clientId, auth.scopes) }?.id
    }

    suspend operator fun invoke(review: ImportReview, decisions: List<ImportDecision>): Outcome<ImportResult> =
        run(review, decisions, typed = null)

    /**
     * The one context of a cluster typed in by hand ([AddCluster]): no source context, as there is nothing to import again,
     * and [pin], the CA pin the user typed, in the row that [ClusterStore.store] writes, with a new login's consent bound to
     * it. So the cluster is never stored without its pin, and the pin never without its cluster.
     */
    internal suspend fun typedIn(review: ImportReview, decision: ImportDecision, pin: CaFingerprint?): Outcome<ImportResult> =
        run(review, listOf(decision), Typed(pin))

    /** What a cluster typed in by hand differs in. */
    private class Typed(val pin: CaFingerprint?)

    private suspend fun run(review: ImportReview, decisions: List<ImportDecision>, typed: Typed?): Outcome<ImportResult> {
        val chosen = decisions.mapNotNull { decision -> review.candidates.firstOrNull { it.context.contextName == decision.contextName } }
        if (chosen.any { it.context.credential != null } && vault.state.value == VaultState.Locked) {
            return Outcome.Failure(KubeFailure.VaultLocked)
        }
        val batch = try {
            Batch(clusters.observeAll().first().map { it.name.lowercase() }.toMutableSet())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            return Outcome.Failure(KubeFailure.LocalData(saving = true))
        }
        val imported = mutableListOf<ClusterId>()
        val rejected = linkedMapOf<String, ImportRejection>()
        for (decision in decisions) {
            val candidate = review.candidates.firstOrNull { it.context.contextName == decision.contextName }
            // Each cluster whole or not at all: a cancelled import ends before the next one. Half of one would leave a credential
            // in the vault that no cluster names, as the vault's own delete is cancelled with its caller.
            currentCoroutineContext().ensureActive()
            when (val step = withContext(NonCancellable) { importOne(candidate, decision, batch, typed) }) {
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

    private suspend fun importOne(candidate: ImportCandidate?, decision: ImportDecision, batch: Batch, typed: Typed?): Step {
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
        val endpoint = Endpoint(address, tlsFor(context, now)).let { if (typed?.pin == null) it else it.withPin(typed.pin) }

        // detekt: called inside NonCancellable, so a cancellation here is a store's own, and goes on.
        @Suppress("SuspendFunSwallowedCancellation")
        val plan = try {
            authPlan(id, context, decision, endpoint, batch)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            return reject(ImportRejection.Failed(KubeFailure.LocalData(saving = true)))
        }
        val config = ClusterConfig(
            profile = ClusterProfile(id, decision.name.trim(), decision.code.trim(), decision.environment, WritePolicy.IMPORT_DEFAULT),
            endpoint = endpoint,
            auth = plan.auth,
            defaultNamespace = context.namespace,
            sourceContext = if (typed == null) context.contextName else null,
            addedAt = now,
        )
        val violations = ClusterRules.violations(config).toMutableList()
        if (config.name.lowercase() in batch.names) violations += ClusterViolation.DUPLICATE_NAME
        if (violations.isNotEmpty()) return reject(ImportRejection.Invalid(violations))

        val stored = store.store(config, plan.secrets, plan.login)
        if (stored is Outcome.Failure) return reject(ImportRejection.Failed(stored.failure))
        batch.names += config.name.lowercase()
        when (val login = plan.login) {
            // Only now: no later context may use an identity that was taken back.
            is ClusterStore.Login.New -> batch.add(login.identity)
            is ClusterStore.Login.Shared ->
                log.tryRecord(SecurityEvent(now, SecurityEventKind.SERVER_CONSENT_GRANTED, id, endpoint.origin.toString()))
            null -> Unit
        }
        log.tryRecord(SecurityEvent(now, SecurityEventKind.CLUSTER_IMPORTED, id, "context ${context.contextName}"))
        endpoint.pin?.let { pin -> log.tryRecord(SecurityEvent(now, SecurityEventKind.CA_PINNED, id, "${pin.display} (entered by hand)")) }
        if (endpoint.tls.isInsecure) {
            log.tryRecord(SecurityEvent(now, SecurityEventKind.INSECURE_TLS_ACCEPTED, id, insecureWord(endpoint.tls)))
        }
        return Step.Imported(id)
    }

    /** What the cluster's authentication needs stored; nothing is written yet. */
    private class AuthPlan(
        val auth: AuthRef,
        val secrets: Map<VaultRef, VaultSecret> = emptyMap(),
        val login: ClusterStore.Login? = null,
    )

    private suspend fun authPlan(
        id: ClusterId,
        context: ContextPreview,
        decision: ImportDecision,
        endpoint: Endpoint,
        batch: Batch,
    ): AuthPlan = when (val auth = context.auth) {
        AuthPreview.Token -> {
            val token = (context.credential as? ImportedCredential.Token)?.token
            val ref = VaultRef.forCluster(id, VaultRef.Purpose.TOKEN)
            if (token == null) AuthPlan(AuthRef.Anonymous) else AuthPlan(AuthRef.Token(ref), mapOf(ref to VaultSecret.BearerToken(token)))
        }
        AuthPreview.ClientCertificate -> {
            val credential = context.credential as? ImportedCredential.ClientCertificate
            val ref = VaultRef.forCluster(id, VaultRef.Purpose.CLIENT_CERTIFICATE)
            if (credential == null) {
                AuthPlan(AuthRef.Anonymous)
            } else {
                AuthPlan(
                    AuthRef.ClientCertificate(ref),
                    mapOf(ref to VaultSecret.ClientCertificate(credential.certificatePem, credential.privateKeyPem)),
                )
            }
        }
        is AuthPreview.Oidc -> oidcPlan(
            auth,
            context.credential as? ImportedCredential.Oidc,
            decision,
            ServerBinding.of(endpoint),
            batch,
        )
        is AuthPreview.Cloud -> AuthPlan(AuthRef.Unsupported(UnsupportedAuth.CloudLogin(auth.provider)))
        is AuthPreview.UnsupportedExec -> AuthPlan(AuthRef.Unsupported(UnsupportedAuth.ExecPlugin(auth.command)))
        is AuthPreview.UnsupportedAuthProvider -> AuthPlan(AuthRef.Unsupported(UnsupportedAuth.AuthProvider(auth.name)))
        AuthPreview.BasicAuth -> AuthPlan(AuthRef.Unsupported(UnsupportedAuth.BasicAuth))
        AuthPreview.Anonymous -> AuthPlan(AuthRef.Anonymous)
    }

    private suspend fun oidcPlan(
        auth: AuthPreview.Oidc,
        credential: ImportedCredential.Oidc?,
        decision: ImportDecision,
        binding: ServerBinding,
        batch: Batch,
    ): AuthPlan {
        if (!auth.hasEmbeddedTokens && decision.shareIdentity) {
            val shared = batch.find(auth) ?: storedIdentity(auth)
            if (shared != null) return AuthPlan(AuthRef.Oidc(shared), login = ClusterStore.Login.Shared(shared, binding))
        }
        val identity = OidcIdentity(
            id = IdentityId(ids.newId()),
            issuer = auth.issuer,
            clientId = auth.clientId,
            scopes = auth.scopes,
            origin = if (auth.hasEmbeddedTokens) IdentityOrigin.IMPORTED_TOKENS else IdentityOrigin.LOGIN,
            hasClientSecret = credential?.clientSecret != null,
        )
        val secrets = buildMap {
            credential?.clientSecret?.let {
                put(VaultRef.forIdentity(identity.id, VaultRef.Purpose.CLIENT_SECRET), VaultSecret.ClientSecret(it))
            }
            if (auth.hasEmbeddedTokens && credential != null) {
                val tokens = VaultSecret.OidcTokens(credential.refreshToken, credential.idToken)
                put(VaultRef.forIdentity(identity.id, VaultRef.Purpose.OIDC_TOKENS), tokens)
            }
        }
        return AuthPlan(AuthRef.Oidc(identity.id), secrets, ClusterStore.Login.New(identity, binding))
    }

    /** A login with these settings that the app has. Not one whose client secret is gone, as a failed import left it up to 0.4.0. */
    private suspend fun storedIdentity(auth: AuthPreview.Oidc): IdentityId? {
        val same = identities.observeAll().first().filter {
            it.origin == IdentityOrigin.LOGIN && it.sameSettingsAs(auth.issuer, auth.clientId, auth.scopes)
        }
        val entries = if (same.any { it.hasClientSecret }) vault.refs() else emptySet()
        return same.firstOrNull { !it.hasClientSecret || VaultRef.forIdentity(it.id, VaultRef.Purpose.CLIENT_SECRET) in entries }?.id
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

    /**
     * The security log's word for an insecure TLS mode: fixed words, the ones debug builds wrote from the class names,
     * since R8 renames the classes in the release.
     */
    private fun insecureWord(tls: TlsMode): String = when (tls) {
        is TlsMode.InsecureSkipVerify -> "InsecureSkipVerify"
        is TlsMode.PlainHttp -> "PlainHttp"
        is TlsMode.Verified -> "Verified"
    }
}
