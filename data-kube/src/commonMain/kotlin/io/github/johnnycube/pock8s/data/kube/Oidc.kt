package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.auth.http.AppLinkRedirects
import io.github.johnnycube.kubekmp.auth.http.KtorOidcClient
import io.github.johnnycube.kubekmp.auth.http.LoginResult
import io.github.johnnycube.kubekmp.auth.http.OidcClientSettings
import io.github.johnnycube.kubekmp.auth.http.OidcCredentialSource
import io.github.johnnycube.kubekmp.auth.http.OidcHttpException
import io.github.johnnycube.kubekmp.auth.http.OidcHttpProblem
import io.github.johnnycube.kubekmp.auth.http.OidcLoginFlow
import io.github.johnnycube.kubekmp.auth.http.OidcOperation
import io.github.johnnycube.kubekmp.auth.http.RedirectPortUnavailableException
import io.github.johnnycube.kubekmp.auth.http.RedirectReceiver
import io.github.johnnycube.kubekmp.auth.http.RedirectReceiverFactory
import io.github.johnnycube.kubekmp.auth.http.RedirectTimeoutException
import io.github.johnnycube.kubekmp.auth.http.ServerAllowListStore
import io.github.johnnycube.kubekmp.auth.oidc.CallbackResult
import io.github.johnnycube.kubekmp.auth.oidc.EpochClock
import io.github.johnnycube.kubekmp.auth.oidc.IdTokenClaims
import io.github.johnnycube.kubekmp.auth.oidc.OidcSessionRegistry
import io.github.johnnycube.kubekmp.auth.oidc.ServerAllowList
import io.github.johnnycube.kubekmp.auth.oidc.TokenEndpointTimeoutException
import io.github.johnnycube.kubekmp.auth.oidc.TokenSet
import io.github.johnnycube.kubekmp.auth.oidc.TokenStore
import io.github.johnnycube.kubekmp.core.CredentialProblem
import io.github.johnnycube.kubekmp.core.Secret
import io.github.johnnycube.kubekmp.crypto.PlatformCrypto
import io.github.johnnycube.kubekmp.transport.CredentialSource
import io.github.johnnycube.kubekmp.transport.Credentials
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.IdentitySession
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LoginStage
import io.github.johnnycube.pock8s.domain.model.OidcIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RedirectStyle
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.ServerAddress
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.port.LoginBrowser
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import io.github.johnnycube.pock8s.domain.port.TokenRefreshes
import io.github.johnnycube.pock8s.domain.session.PendingLogins
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.TimeSource
import io.github.johnnycube.kubekmp.auth.oidc.OidcIdentity as LibraryIdentity
import io.github.johnnycube.kubekmp.core.ServerOrigin as LibraryOrigin

/**
 * The library's sessions are keyed by [LibraryIdentity.key], the vault and the consent store by [IdentityId]. This
 * remembers which domain identity a key belongs to; every path that hands an identity to the library registers it
 * first.
 *
 * A key names one [IdentityId] and no other. The library makes its key of issuer, client and scopes, so two identities with
 * the same settings would share a session, and the tokens of one would be stored under and sent for the other. The app keeps
 * one identity per settings (spec, "OIDC session rules", rule 10); this holds also while it has two, as versions up to 0.4.0
 * stored them, by giving every identity the discriminator the library has for imported tokens.
 */
internal class IdentityKeys {
    private val ids = MutableStateFlow<Map<String, IdentityId>>(emptyMap())

    /** The library identity of [identity]. Throws [IllegalArgumentException] for settings the library rejects. */
    fun register(identity: OidcIdentity): LibraryIdentity {
        val library = LibraryIdentity(identity.issuer, identity.clientId, identity.scopes.toSet()).imported(sessionId(identity.id))
        ids.update { it + (library.key to identity.id) }
        return library
    }

    fun idOf(key: String): IdentityId? = ids.value[key]

    companion object {
        /** A value the library accepts (16 to 128 of `[A-Za-z0-9_-]`) that differs for every identity id. */
        fun sessionId(id: IdentityId): String =
            id.value.encodeToByteArray().joinToString("") { (it.toInt() and BYTE_MASK).toString(HEX).padStart(2, '0') }
                .padEnd(MIN_SESSION_ID, '_').take(MAX_SESSION_ID)

        private const val BYTE_MASK = 0xff
        private const val HEX = 16
        private const val MIN_SESSION_ID = 16
        private const val MAX_SESSION_ID = 128
    }
}

/**
 * What the identities' sessions look like to the domain. The library keeps its session state private, so this is
 * derived from what passes through: the vault entry, and "login required" answers seen by the clusters' requests.
 */
internal class SessionStates {
    private val version = MutableStateFlow(0L)
    private val loginRequired = MutableStateFlow<Set<IdentityId>>(emptySet())

    val changes: Flow<Pair<Long, Set<IdentityId>>> = combine(version, loginRequired) { v, ids -> v to ids }

    fun changed() = version.update { it + 1 }

    fun loginRequired(id: IdentityId) = loginRequired.update { it + id }

    fun loggedIn(id: IdentityId) {
        loginRequired.update { it - id }
        changed()
    }

    fun isLoginRequired(id: IdentityId): Boolean = id in loginRequired.value
}

/**
 * The library's [TokenStore] on the [CredentialVault], under the identity's `OIDC_TOKENS` ref. Every field of a
 * [TokenSet] is persisted, so a restart resumes the session. Vault failures are thrown as [KubeFailureException];
 * the library turns them into "credentials unavailable", and the cluster's request reports the vault failure.
 *
 * The entry also keeps the account a login named ([rememberAccount]); the library knows nothing of it, so a refresh
 * carries it over from the stored entry.
 *
 * From the start of a lock nothing is read ([RefreshGate.checkReadable]), while a refresh already sent still stores its
 * tokens; every save and clear tells [gate] that the refresh of its key, if one was in flight, has landed.
 */
internal class VaultTokenStore(
    private val vault: CredentialVault,
    private val keys: IdentityKeys,
    private val states: SessionStates,
    private val gate: RefreshGate,
) : TokenStore {
    override suspend fun load(identityKey: String): TokenSet? {
        gate.checkReadable()
        val id = keys.idOf(identityKey) ?: return null
        return when (val stored = vault.get(ref(id))) {
            is Outcome.Success -> (stored.value as? VaultSecret.OidcTokens)?.let(::tokenSet)
            is Outcome.Failure -> if (stored.failure is KubeFailure.NotFound) null else throw KubeFailureException(stored.failure)
        }
    }

    override suspend fun save(identityKey: String, tokens: TokenSet) {
        try {
            store(identityKey, tokens)
        } finally {
            gate.settled(identityKey)
        }
    }

    private suspend fun store(identityKey: String, tokens: TokenSet) {
        val id = keys.idOf(identityKey) ?: throw KubeFailureException(KubeFailure.Unexpected("unknown identity"))
        val account = (vault.get(ref(id)) as? Outcome.Success)?.let { (it.value as? VaultSecret.OidcTokens)?.account }
        val secret = VaultSecret.OidcTokens(
            refreshToken = tokens.refreshToken?.let { SecretValue(it.reveal()) },
            idToken = tokens.idToken?.let { SecretValue(it.reveal()) },
            accessToken = tokens.accessToken?.let { SecretValue(it.reveal()) },
            expiresAt = Instant.fromEpochSeconds(tokens.expiresAtEpochSeconds),
            obtainedAt = Instant.fromEpochSeconds(tokens.obtainedAtEpochSeconds),
            needsReauthentication = tokens.needsReauthentication,
            account = account,
        )
        when (val saved = vault.put(ref(id), secret)) {
            is Outcome.Success -> states.changed()
            is Outcome.Failure -> throw KubeFailureException(saved.failure)
        }
    }

    /**
     * Stores who logged in as [id] next to the tokens the login just saved. Best effort: the login has succeeded, and
     * a vault that cannot take the name only costs the consent screen the account.
     */
    suspend fun rememberAccount(id: IdentityId, account: String) {
        val stored = (vault.get(ref(id)) as? Outcome.Success)?.value as? VaultSecret.OidcTokens ?: return
        if (stored.account == account) return
        if (vault.put(ref(id), stored.copy(account = account)) is Outcome.Success) states.changed()
    }

    override suspend fun clear(identityKey: String) {
        try {
            val id = keys.idOf(identityKey) ?: return
            vault.delete(ref(id))
            states.changed()
        } finally {
            gate.settled(identityKey)
        }
    }

    companion object {
        fun ref(id: IdentityId): VaultRef = VaultRef.forIdentity(id, VaultRef.Purpose.OIDC_TOKENS)

        /** The session a stored entry stands for, with the account its login named. */
        fun session(tokens: VaultSecret.OidcTokens): IdentitySession = when {
            tokens.needsReauthentication -> IdentitySession.LoginRequired
            tokens.refreshToken == null && tokens.idToken == null -> IdentitySession.LoggedOut
            else -> IdentitySession.Active(
                tokens.expiresAt ?: tokenSet(tokens).expiresAtEpochSeconds.takeIf { it > 0 }?.let(Instant::fromEpochSeconds),
                tokens.account,
            )
        }

        /**
         * Tokens imported from a kubeconfig carry no times: the expiry is the ID token's `exp` (zero, so expired, when
         * it has none) and the issue time unknown (zero), which lets the library refresh at once.
         */
        fun tokenSet(stored: VaultSecret.OidcTokens): TokenSet {
            val idToken = stored.idToken?.let { Secret(it.reveal()) }
            val obtainedAt = stored.obtainedAt?.epochSeconds ?: 0L
            val expiresAt = stored.expiresAt?.epochSeconds ?: idToken?.let(IdTokenClaims::decode)?.expiresAt ?: 0L
            return TokenSet(
                idToken = idToken,
                refreshToken = stored.refreshToken?.let { Secret(it.reveal()) },
                obtainedAtEpochSeconds = obtainedAt,
                // The library refuses an expiry before the issue time; a token that ends as it was issued has expired too.
                expiresAtEpochSeconds = maxOf(expiresAt, obtainedAt),
                accessToken = stored.accessToken?.let { Secret(it.reveal()) },
                needsReauthentication = stored.needsReauthentication,
            )
        }
    }
}

/**
 * The library's per-identity server allow-list on the domain's [IdentityConsentStore], so the consent screen and the
 * library's check before every token read the same list.
 */
internal class ConsentAllowLists(private val consent: IdentityConsentStore, private val keys: IdentityKeys) : ServerAllowListStore {
    override suspend fun load(identityKey: String): ServerAllowList {
        val id = keys.idOf(identityKey) ?: return ServerAllowList(identityKey)
        return ServerAllowList(identityKey, consent.allowed(id).map(::libraryOrigin))
    }

    override suspend fun save(list: ServerAllowList) {
        val id = keys.idOf(list.identityKey) ?: return
        val current = consent.allowed(id)
        val wanted = list.servers.map { ServerBinding(domainOrigin(it), it.caSpkiSha256?.let(::CaFingerprint)) }
        wanted.filterNot { it in current }.forEach { consent.allow(id, it) }
        current.filter { binding -> wanted.none { it.origin == binding.origin } }.forEach { consent.revoke(id, it.origin) }
    }

    companion object {
        fun libraryOrigin(binding: ServerBinding): LibraryOrigin =
            libraryOrigin(binding.origin, binding.caFingerprint)

        fun libraryOrigin(origin: ServerOrigin, pin: CaFingerprint?): LibraryOrigin =
            LibraryOrigin.of(origin.scheme.name.lowercase(), origin.host, origin.port, pin?.sha256Hex)

        fun domainOrigin(origin: LibraryOrigin): ServerOrigin =
            ServerOrigin(if (origin.isHttps) ServerScheme.HTTPS else ServerScheme.HTTP, origin.host, origin.port)
    }
}

/** The last credential failure of one session, read by [KubeFailures] to name the failure precisely. */
internal class CredentialFailures {
    @Volatile
    var last: KubeFailure? = null
}

/**
 * Wraps the library's [OidcCredentialSource] to remember why it gave no token: the transport only says "login
 * required" or "unavailable", while the screens need to know whether to show the login, the consent screen or the
 * lock screen. Passes every answer through unchanged.
 */
internal class RecordingCredentialSource(
    private val delegate: CredentialSource,
    private val identity: IdentityId,
    private val failures: CredentialFailures,
    private val states: SessionStates,
    /** Why a refresh that ended with this did not reach the provider, when Android blocks the local network, else null. */
    private val blockedProvider: suspend (cause: Throwable?) -> KubeFailure.LocalNetworkDenied? = { null },
    /** The consent failure when the cluster's server is not on the identity's allow-list, else null. */
    private val consentFailure: suspend () -> KubeFailure.ConsentRequired?,
) : CredentialSource {
    override suspend fun credentials(): Credentials = record(delegate.credentials())

    override suspend fun onUnauthorized(rejected: Credentials): Credentials = record(delegate.onUnauthorized(rejected))

    private suspend fun record(credentials: Credentials): Credentials {
        failures.last = when (credentials) {
            is Credentials.LoginRequired -> loginRequired(credentials.problem)
            // Only a provider that did not answer is a connection to wait for. A login that cannot be read is none: it is
            // named in the library's words, which are fixed.
            is Credentials.Unavailable -> (credentials.cause as? KubeFailureException)?.failure
                ?: blockedProvider(credentials.cause)
                ?: KubeFailures.unavailable(credentials.problem)
                ?: KubeFailure.Unexpected(credentials.reason)
            is Credentials.Bearer, Credentials.None -> null
        }
        return credentials
    }

    /** The library says whether the server or the session is the reason; only a session that ended marks the identity. */
    private suspend fun loginRequired(problem: CredentialProblem): KubeFailure = when (problem) {
        CredentialProblem.SERVER_NOT_CONFIRMED, CredentialProblem.CA_CHANGED -> consentOrNull() ?: KubeFailure.LoginRequired(identity)
        CredentialProblem.NO_SESSION, CredentialProblem.SESSION_EXPIRED, CredentialProblem.REAUTHENTICATION_REQUIRED,
        CredentialProblem.ID_TOKEN_REJECTED,
        -> sessionEnded()
        // No reason, or one that is not of a login: the allow-list tells the two apart.
        CredentialProblem.UNSPECIFIED, CredentialProblem.CA_NOT_VERIFIED, CredentialProblem.NOT_HTTPS, CredentialProblem.STORE_LOCKED,
        CredentialProblem.PROVIDER_UNREACHABLE, CredentialProblem.MALFORMED_TOKEN,
        -> consentOrNull() ?: sessionEnded()
    }

    private fun sessionEnded(): KubeFailure = KubeFailure.LoginRequired(identity).also { states.loginRequired(identity) }

    private suspend fun consentOrNull(): KubeFailure? = try {
        consentFailure()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }

    override fun toString(): String = "RecordingCredentialSource($delegate)"
}

/**
 * Everything OIDC in the gateway: one HTTP client and one session registry per process (the library's rule), the
 * login flow, the domain's [OidcLogin] port and the credential sources of clusters that use an identity.
 *
 * Each login redirects as the cluster it starts from says (spec, "OIDC session rules", rule 2): to the loopback receiver
 * kubelogin uses (`http://localhost:8000`, then `:18000`), the default, or to the app link [appLinks], whose callbacks
 * the app's link activity hands in through [KubeGateway.receiveLoginRedirect].
 */
internal class OidcRuntime(
    engines: io.github.johnnycube.kubekmp.client.KubeEngines,
    private val vault: CredentialVault,
    private val identities: IdentityRepository,
    private val consent: IdentityConsentStore,
    private val clusters: ClusterRepository,
    private val browser: LoginBrowser,
    private val checkLocalNetwork: CheckLocalNetwork,
    private val receivers: RedirectReceiverFactory,
    private val appLinks: AppLinkRedirects,
    clock: Clock,
    scope: CoroutineScope,
    /** Monotonic time for a login's limit. */
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    private val keys = IdentityKeys()
    private val states = SessionStates()
    private val epoch = EpochClock { clock.now().epochSeconds }
    private val http = KtorOidcClient(engines.tls, settings = { identity -> settingsFor(identity) })
    private val gate = RefreshGate()
    private val tokens = VaultTokenStore(vault, keys, states, gate)
    private val registry = OidcSessionRegistry(tokens, gate.endpoint(http), epoch, scope, revocation = http)
    private val flow = OidcLoginFlow(http, registry, PlatformCrypto.secureRandom, PlatformCrypto.sha256, epoch)
    private val allowLists = ConsentAllowLists(consent, keys)

    val login: OidcLogin = object : OidcLogin {
        override fun session(identity: IdentityId): Flow<IdentitySession> = combine(vault.state, states.changes) { state, _ -> state }
            .mapNotNull { state -> if (state == VaultState.Locked) null else sessionOf(identity) }
            .distinctUntilChanged()

        override suspend fun login(identity: OidcIdentity, redirect: RedirectStyle, limit: Duration): Outcome<Unit> =
            this@OidcRuntime.login(identity, redirect, limit)

        override suspend fun logout(identity: IdentityId): Outcome<Unit> = this@OidcRuntime.logout(identity)
    }

    /** For the app lock: stops the refreshes and waits for those in flight. */
    val refreshes: TokenRefreshes get() = gate

    /** For the session factory: the credential source of a cluster that authenticates as [identity]. */
    val credentials: OidcCredentials = OidcCredentials { identity, config, failures -> source(identity, config, failures) }

    private suspend fun source(id: IdentityId, config: ClusterConfig, failures: CredentialFailures): Outcome<CredentialSource> {
        val identity = identities.find(id) ?: return Outcome.Failure(KubeFailure.Unexpected("Unknown identity"))
        val pin = config.endpoint.pin
        // The library refuses to send a login to a server whose CA is not verified and pinned; say so up front.
        if (config.endpoint.tls !is TlsMode.Verified) {
            return Outcome.Failure(KubeFailure.PolicyViolation(listOf(ClusterViolation.LOGIN_NEEDS_VERIFIED_TLS)))
        }
        if (pin == null) return Outcome.Failure(KubeFailure.TlsUntrusted(notPinnedYet = true))
        val library = registered(identity) ?: return Outcome.Failure(KubeFailure.Unexpected("The identity's settings are not valid"))
        val server = ConsentAllowLists.libraryOrigin(config.endpoint.origin, pin)
        val source = OidcCredentialSource(registry.session(library), server, allowLists)
        return Outcome.Success(
            RecordingCredentialSource(source, id, failures, states, { blockedProvider(library, it) }) { consentFailure(id, config) },
        )
    }

    /**
     * On Android 17 a provider on the local network cannot be reached without the permission, and that looks like a timeout.
     * [error] of a request to it is checked against the issuer's origin, and against the token endpoint's once discovery has
     * named it, as that may be another host. Null for every other error, and for a provider that is not blocked.
     */
    private suspend fun blockedProvider(identity: LibraryIdentity, error: Throwable?): KubeFailure.LocalNetworkDenied? {
        val request = error as? OidcHttpException
        val unreached = error is TokenEndpointTimeoutException ||
            request?.problem == OidcHttpProblem.TRANSPORT ||
            request?.problem == OidcHttpProblem.TIMEOUT
        if (!unreached) return null
        blocked(identity.issuer)?.let { return it }
        if (request == null || request.operation == OidcOperation.DISCOVERY) return null
        // From the cache: the request that failed had read it.
        val endpoint = try {
            http.discover(identity).tokenEndpoint
        } catch (_: OidcHttpException) {
            return null
        }
        return blocked(endpoint)
    }

    private suspend fun blocked(url: String): KubeFailure.LocalNetworkDenied? =
        (ServerAddress.parse(url) as? ServerAddress.Parsed.Valid)?.let { checkLocalNetwork(it.address.origin) }

    private suspend fun consentFailure(id: IdentityId, config: ClusterConfig): KubeFailure.ConsentRequired? {
        if (consent.allowed(id).any { it.covers(config.endpoint) }) return null
        val others = clusters.observeAll().first().count { it.id != config.id && (it.auth as? AuthRef.Oidc)?.identity == id }
        return KubeFailure.ConsentRequired(id, config.endpoint.origin, others)
    }

    private suspend fun login(identity: OidcIdentity, redirect: RedirectStyle, limit: Duration): Outcome<Unit> {
        val library = registered(identity) ?: return Outcome.Failure(KubeFailure.Unexpected("The identity's settings are not valid"))
        if (identity.hasClientSecret) {
            val secret = vault.get(VaultRef.forIdentity(identity.id, VaultRef.Purpose.CLIENT_SECRET))
            // Said before the browser opens: without it the provider refuses the code at the very end.
            if (secret is Outcome.Failure && secret.failure is KubeFailure.NotFound) {
                return Outcome.Failure(KubeFailure.LoginFailed(LoginStage.NO_CLIENT_SECRET))
            }
        }
        val started = timeSource.markNow()
        val left = { limit - started.elapsedNow() }
        val receiving = when (redirect) {
            RedirectStyle.LOOPBACK -> receivers
            RedirectStyle.APP_LINK -> appLinks
        }
        return try {
            val result = flow.login(
                library,
                RedirectReceiverFactory { LimitedReceiver(receiving.open(), limit, left) },
                beforeExchange = { readyToExchange(left(), limit) },
                openBrowser = { url ->
                    when (val opened = browser.open(url)) {
                        is Outcome.Success -> Unit
                        is Outcome.Failure -> throw KubeFailureException(opened.failure)
                    }
                },
            )
            when (result) {
                is LoginResult.Success -> {
                    tokens.rememberAccount(identity.id, result.loggedIn.displayName)
                    states.loggedIn(identity.id)
                    Outcome.Success(Unit)
                }
                is LoginResult.ProviderError -> Outcome.Failure(providerError(result.error))
                is LoginResult.CallbackRejected -> Outcome.Failure(KubeFailure.LoginFailed(LoginStage.REDIRECT_REJECTED))
                is LoginResult.IdTokenRejected -> Outcome.Failure(KubeFailure.LoginFailed(LoginStage.TOKENS_REJECTED))
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Outcome.Failure(blockedProvider(library, error) ?: loginFailure(error, redirect, limit))
        }
    }

    /**
     * Hands a URL the app was opened with to the logins waiting for the app link. Untrusted: [AppLinkRedirects.deliver]
     * passes only URLs at exactly the redirect URI, each login checks its one state before anything else, and true
     * means a login took the URL as its answer.
     */
    fun receiveAppLink(callbackUri: String): Boolean = appLinks.deliver(callbackUri)

    /**
     * Holds the code until it can be exchanged and stored: the user is back in the app or has not left it yet, as
     * [LoginBrowser.awaitReturn] reports it, because Android blocks the app's network while the browser covers it (the
     * first login, typed at the provider, takes longer than the few seconds Android allows; the second, through the
     * provider's session, did not), and the vault is unlocked, because the tokens go
     * straight into it and a lock while the user was away must keep them out until the unlock. Both within what is [left] of
     * the login's [limit], which also bounds the app lock's exception for a pending login; after that nothing is exchanged.
     * A lock that has begun counts as locked, though the vault may still wait for a refresh in flight ([RefreshGate]).
     */
    private suspend fun readyToExchange(left: Duration, limit: Duration) {
        val ready = withTimeoutOrNull(left) {
            browser.awaitReturn()
            combine(vault.state, gate.open) { state, open -> state != VaultState.Locked && open }.first { it }
        }
        if (ready == null) {
            val locked = vault.state.value == VaultState.Locked || gate.isStopped
            throw KubeFailureException(
                if (locked) KubeFailure.VaultLocked else KubeFailure.LoginFailed(LoginStage.NOT_RETURNED, limit = limit),
            )
        }
    }

    private suspend fun logout(id: IdentityId): Outcome<Unit> {
        val identity = identities.find(id)
        val library = identity?.let(::registered)
        val cleared = try {
            // Clears the vault entry, then revokes: best effort, the local session is gone either way, which is what the user
            // asked for.
            library?.let { registry.session(it).logout() } != null
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            false
        }
        // Only then: after a revocation that took its time, the entry may already be that of the next login.
        if (!cleared) vault.delete(VaultTokenStore.ref(id))
        states.loggedIn(id)
        return Outcome.Success(Unit)
    }

    private suspend fun sessionOf(id: IdentityId): IdentitySession? {
        if (states.isLoginRequired(id)) return IdentitySession.LoginRequired
        return when (val stored = vault.get(VaultTokenStore.ref(id))) {
            is Outcome.Success -> (stored.value as? VaultSecret.OidcTokens)?.let(VaultTokenStore::session) ?: IdentitySession.LoggedOut
            is Outcome.Failure -> if (stored.failure is KubeFailure.NotFound) IdentitySession.LoggedOut else null
        }
    }

    private fun registered(identity: OidcIdentity): io.github.johnnycube.kubekmp.auth.oidc.OidcIdentity? = try {
        keys.register(identity)
    } catch (_: IllegalArgumentException) {
        null
    }

    /** The client secret of a confidential client, from the vault. Providers are verified against the system roots. */
    private suspend fun settingsFor(identity: io.github.johnnycube.kubekmp.auth.oidc.OidcIdentity): OidcClientSettings {
        val id = keys.idOf(identity.key) ?: return OidcClientSettings()
        if (identities.find(id)?.hasClientSecret != true) return OidcClientSettings()
        return when (val stored = vault.get(VaultRef.forIdentity(id, VaultRef.Purpose.CLIENT_SECRET))) {
            is Outcome.Success ->
                OidcClientSettings(clientSecret = (stored.value as? VaultSecret.ClientSecret)?.value?.let { Secret(it.reveal()) })
            is Outcome.Failure -> throw KubeFailureException(stored.failure)
        }
    }

    companion object {
        /**
         * How long the receivers of the redirect wait at the most, whatever a login was given: their time is set when they
         * are made, once for the process. The limit of the login itself ends the wait before ([LimitedReceiver]).
         */
        val LONGEST_WAIT: Duration = PendingLogins.LONGEST_EVER

        fun providerError(error: String): KubeFailure = when (error) {
            "access_denied" -> KubeFailure.AuthenticationCancelled
            // The error code is a fixed OAuth token, never provider prose.
            else -> KubeFailure.LoginFailed(LoginStage.PROVIDER_REFUSED, error)
        }

        /** The stage a thrown login failure stopped at. Discovery runs before the browser opens, the exchange after it. */
        fun loginFailure(error: Exception, redirect: RedirectStyle, limit: Duration): KubeFailure = when (error) {
            is KubeFailureException -> error.failure
            is RedirectTimeoutException -> KubeFailure.LoginFailed(
                if (redirect == RedirectStyle.APP_LINK) LoginStage.NO_APP_LINK else LoginStage.NO_REDIRECT,
                limit = limit,
            )
            is RedirectPortUnavailableException -> KubeFailure.LoginFailed(LoginStage.LISTENER)
            is OidcHttpException -> when {
                error.operation == OidcOperation.DISCOVERY -> KubeFailure.LoginFailed(LoginStage.PROVIDER)
                error.problem == OidcHttpProblem.OAUTH_ERROR -> KubeFailure.LoginFailed(LoginStage.EXCHANGE_REFUSED, error.oauthError)
                error.problem == OidcHttpProblem.TRANSPORT || error.problem == OidcHttpProblem.TIMEOUT ->
                    KubeFailure.LoginFailed(LoginStage.EXCHANGE_UNREACHABLE)
                else -> KubeFailure.Unexpected("The identity provider sent an unexpected answer")
            }
            else -> KubeFailure.Unexpected("The login failed")
        }
    }
}

/**
 * A receiver that waits for the redirect only as long as the login has [left] of its [limit]. Only this wait is cut: the
 * code exchange that may follow is never ended by the clock, since a provider's answer that is on its way would be lost.
 */
private class LimitedReceiver(
    private val receiver: RedirectReceiver,
    private val limit: Duration,
    private val left: () -> Duration,
) : RedirectReceiver by receiver {
    override suspend fun awaitCallback(validate: (callbackUri: String) -> CallbackResult): CallbackResult =
        withTimeoutOrNull(left()) { receiver.awaitCallback(validate) } ?: throw RedirectTimeoutException(limit)
}
