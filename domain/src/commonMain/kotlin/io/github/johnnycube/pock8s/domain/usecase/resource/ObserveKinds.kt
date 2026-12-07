package io.github.johnnycube.pock8s.domain.usecase.resource

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.KindsState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.transformLatest

/**
 * Kinds for the kind picker, split by RBAC into listable and restricted (behind the counter row). One rules review
 * per namespace answers all kinds at once. For all namespaces no single review applies, and a failed or incomplete
 * review means unknown, which is shown as allowed: the server stays the authority and a 403 still shows inline.
 *
 * The review is the session's cached one (`AccessCache`), shared with the action checks and My Access, and the split
 * is made again whenever the cache is invalidated, so a 403 at runtime moves a kind behind the counter row. It is
 * also made again when the answer is due: while a kind is restricted the rules are asked again after the cache's
 * `denialTtl`, so a permission an admin has granted since shows without a 403, a refresh or a lock.
 *
 * A cluster-scoped kind (nodes, namespaces) is judged by the same namespace's rules. A "no" there is right: the
 * review includes what a ClusterRoleBinding grants. A "yes" may be wrong, when it comes from a Role bound in the
 * namespace, which never reaches a cluster-scoped kind; such a kind shows as listable and the server answers 403 in
 * its list. Unknown counts as allowed, and telling the two apart would cost one precise review per kind.
 */
@Inject
class ObserveKinds(private val sessions: ClusterSessions) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(cluster: ClusterId, namespace: NamespaceScope): Flow<KindsState> =
        sessions.flowIn<KindsState>(cluster, { KindsState.Failed(it) }) { session ->
            val discoveries = session.discovery.catalog().combine(session.accessCache.invalidations) { discovery, _ -> discovery }
            discoveries.transformLatest { discovery ->
                when (discovery) {
                    DiscoveryState.Loading -> emit(KindsState.Loading)
                    is DiscoveryState.Failed -> emit(KindsState.Failed(discovery.failure))
                    is DiscoveryState.Ready -> {
                        val cache = session.accessCache
                        val candidates = discovery.catalog.preferred.filter { it.canList }
                        val named = namespace as? NamespaceScope.Named
                        var maxAge = cache.ttl
                        do {
                            val rules = named?.let { (cache.rules(it.name, maxAge) as? Outcome.Success)?.value }
                            val restricted = if (named == null || rules == null) {
                                emptyList()
                            } else {
                                candidates.filter {
                                    rules.check(AccessQuery("list", it.group, it.plural), named.name) is AccessAnswer.Denied
                                }
                            }
                            emit(
                                KindsState.Ready(
                                    catalog = discovery.catalog,
                                    listable = candidates - restricted.toSet(),
                                    restricted = restricted,
                                    rulesKnown = rules != null && !rules.incomplete,
                                ),
                            )
                            // Nothing to ask again without a namespace. A denial is due sooner than a grant.
                            maxAge = if (restricted.isEmpty() && rules != null) cache.ttl else cache.denialTtl
                            if (named != null) delay(maxAge)
                        } while (named != null)
                    }
                }
            }
        }
}
