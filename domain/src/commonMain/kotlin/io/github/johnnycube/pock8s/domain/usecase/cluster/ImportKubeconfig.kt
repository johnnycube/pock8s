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
import io.github.johnnycube.pock8s.domain.model.LoginSettings
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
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
 * - contexts with the same issuer, client and scopes use one login, and it goes to a further server only with the user's
 *   consent, given here or asked for before the first connection; tokens found in the file always form a separate identity
 *   and never overwrite an existing session,
 * - trust the user gives here is in the security log before it is stored, or not given,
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

    /**
     * [names] that are taken, also by what this import stored so far, and the settings of the logins its earlier contexts
     * asked for, stored or not: a later context with the same was reviewed as one that shares the login.
     */
    private class Batch(val names: MutableSet<String>, val logins: MutableSet<LoginSettings> = mutableSetOf())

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
            (candidate?.context?.auth as? AuthPreview.Oidc)?.takeUnless { it.hasEmbeddedTokens }?.let { batch.logins += it.settings }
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
        plan.rejection?.let { return reject(it) }
        val violations = ClusterRules.violations(config).toMutableList()
        if (config.name.lowercase() in batch.names) violations += ClusterViolation.DUPLICATE_NAME
        if (violations.isNotEmpty()) return reject(ImportRejection.Invalid(violations))
        ClusterRules.takenByTheDemo(config.name, config.profile.code)?.let { return reject(ImportRejection.Failed(it)) }

        val trust = buildList {
            val consent = plan.login.takeIf { it is ClusterStore.Login.Shared }?.binding
            consent?.let { add(SecurityEvent(now, SecurityEventKind.SERVER_CONSENT_GRANTED, id, it.origin.toString())) }
            endpoint.pin?.let { add(SecurityEvent(now, SecurityEventKind.CA_PINNED, id, "${it.display} (entered by hand)")) }
            endpoint.tls.acceptedInsecurity?.let { add(SecurityEvent(now, SecurityEventKind.INSECURE_TLS_ACCEPTED, id, it)) }
        }
        // Logged before it is stored, as GrantServerConsent and PinServerCa do: trust that cannot be logged is not given.
        if (!trust.all { log.tryRecord(it) }) {
            return reject(ImportRejection.Failed(KubeFailure.Unexpected("The change could not be written to the security log")))
        }
        val stored = store.store(config, plan.secrets, plan.login)
        if (stored is Outcome.Failure) return reject(ImportRejection.Failed(stored.failure))
        batch.names += config.name.lowercase()
        log.tryRecord(SecurityEvent(now, SecurityEventKind.CLUSTER_IMPORTED, id, "context ${context.contextName}"))
        return Step.Imported(id)
    }

    /** What the cluster's authentication needs stored; nothing is written yet. */
    private class AuthPlan(
        val auth: AuthRef,
        val secrets: Map<VaultRef, VaultSecret> = emptyMap(),
        val login: ClusterStore.Login? = null,
        val rejection: ImportRejection? = null,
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
        val known = if (auth.hasEmbeddedTokens) null else storedIdentity(auth)
        if (known != null && known.issuer != auth.issuer) {
            return AuthPlan(AuthRef.Oidc(known.id), rejection = ImportRejection.IssuerDiffers(known.issuer))
        }
        if (known != null) return sharedPlan(known, credential?.clientSecret, binding.takeIf { decision.shareIdentity })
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
        // The review asked for this server's consent when an earlier context was to share the login. That one was not stored,
        // but the answer holds: without it the gate asks.
        val asked = !auth.hasEmbeddedTokens && auth.settings in batch.logins
        val consent = binding.takeIf { !asked || decision.shareIdentity }
        return AuthPlan(AuthRef.Oidc(identity.id), secrets, ClusterStore.Login.New(identity, consent))
    }

    /**
     * The login with these settings that the app has, also from an earlier context: one with the issuer written the same way,
     * then one whose client secret is there, if any.
     */
    private suspend fun storedIdentity(auth: AuthPreview.Oidc): OidcIdentity? {
        val same = identities.observeAll().first()
            .filter { it.origin == IdentityOrigin.LOGIN && it.settings == auth.settings }
            .sortedByDescending { it.issuer == auth.issuer }
            .let { all -> all.filter { it.issuer == all.first().issuer } }
        val entries = if (same.any { it.hasClientSecret }) vault.refs() else emptySet()
        return same.firstOrNull { !it.hasClientSecret || VaultRef.forIdentity(it.id, VaultRef.Purpose.CLIENT_SECRET) in entries }
            ?: same.firstOrNull()
    }

    /**
     * The cluster logs in with [known]. A [clientSecret] fills one the vault has lost; another one is refused, as the provider
     * takes only one of them and the clusters that use the login must not lose theirs to an import. One that is lost and not
     * brought is refused too: the cluster could never log in.
     */
    private suspend fun sharedPlan(known: OidcIdentity, clientSecret: SecretValue?, consent: ServerBinding?): AuthPlan {
        val auth = AuthRef.Oidc(known.id)
        val login = ClusterStore.Login.Shared(known.id, consent)
        val ref = VaultRef.forIdentity(known.id, VaultRef.Purpose.CLIENT_SECRET)
        if (clientSecret == null) {
            // Only when the vault says so for certain: what it cannot tell now it may have after the next unlock.
            val lost = known.hasClientSecret && (vault.holds(ref) as? Outcome.Success)?.value == false
            return AuthPlan(auth, login = login, rejection = if (lost) ImportRejection.ClientSecretLost else null)
        }
        val differs = AuthPlan(auth, rejection = ImportRejection.ClientSecretDiffers)
        if (!known.hasClientSecret) return differs
        val given = VaultSecret.ClientSecret(clientSecret)
        return when (val held = vault.holds(ref)) {
            is Outcome.Failure -> AuthPlan(auth, rejection = ImportRejection.Failed(held.failure))
            is Outcome.Success -> when {
                !held.value -> AuthPlan(auth, mapOf(ref to given), login)
                (vault.get(ref) as? Outcome.Success)?.value == given -> AuthPlan(auth, login = login)
                else -> differs
            }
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
