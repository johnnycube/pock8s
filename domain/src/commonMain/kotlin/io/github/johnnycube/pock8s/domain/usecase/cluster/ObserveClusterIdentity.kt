package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterIdentity
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * The OIDC identity of a cluster for the login and consent screens; null for clusters that do not use OIDC. The consent
 * store has no flow, so the allow-list is read whenever the cluster, the identity or the session changes; a screen that
 * grants consent collects again.
 */
@Inject
class ObserveClusterIdentity(
    private val clusters: ClusterRepository,
    private val identities: IdentityRepository,
    private val consent: IdentityConsentStore,
    private val oidc: OidcLogin,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(id: ClusterId): Flow<ClusterIdentity?> = clusters.observeAll()
        .map { all -> all.firstOrNull { it.id == id }?.let { config -> config to all.count { it.id != id && it.auth == config.auth } } }
        .distinctUntilChanged()
        .flatMapLatest { found ->
            val (config, others) = found ?: return@flatMapLatest flowOf(null)
            val auth = config.auth as? AuthRef.Oidc ?: return@flatMapLatest flowOf(null)
            val identity = identities.observeAll().map { all -> all.firstOrNull { it.id == auth.identity } }.distinctUntilChanged()
            combine(identity, oidc.session(auth.identity)) { identity, session ->
                identity?.let {
                    ClusterIdentity(
                        cluster = id,
                        identity = it,
                        session = session,
                        server = config.endpoint.origin,
                        pin = config.endpoint.pin,
                        serverAllowed = consent.allowed(it.id).any { binding -> binding.covers(config.endpoint) },
                        otherClusters = others,
                        redirect = config.loginRedirect,
                    )
                }
            }
        }
}
