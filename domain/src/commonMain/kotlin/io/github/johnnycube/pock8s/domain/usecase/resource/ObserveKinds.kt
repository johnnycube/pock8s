package io.github.johnnycube.pock8s.domain.usecase.resource

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.KindsState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformLatest
import kotlin.coroutines.cancellation.CancellationException

/**
 * Kinds for the kind picker, split by RBAC into listable and restricted (behind the counter row). One rules review
 * per namespace answers all kinds at once. For all namespaces no single review applies, and a failed or incomplete
 * review means unknown, which is shown as allowed: the server stays the authority and a 403 still shows inline.
 */
@Inject
class ObserveKinds(private val sessions: ClusterSessions) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(cluster: ClusterId, namespace: NamespaceScope): Flow<KindsState> =
        sessions.flowIn<KindsState>(cluster, { KindsState.Failed(it) }) { session ->
            session.discovery.catalog().transformLatest { discovery ->
                when (discovery) {
                    DiscoveryState.Loading -> emit(KindsState.Loading)
                    is DiscoveryState.Failed -> emit(KindsState.Failed(discovery.failure))
                    is DiscoveryState.Ready -> {
                        val candidates = discovery.catalog.preferred.filter { it.canList }
                        val named = namespace as? NamespaceScope.Named
                        val rules = named?.let { rulesOrNull { session.access.rules(it.name) } }
                        val restricted = if (named == null || rules == null) {
                            emptyList()
                        } else {
                            candidates.filter { rules.check(AccessQuery("list", it.group, it.plural), named.name) is AccessAnswer.Denied }
                        }
                        emit(
                            KindsState.Ready(
                                catalog = discovery.catalog,
                                listable = candidates - restricted.toSet(),
                                restricted = restricted,
                                rulesKnown = rules != null && !rules.incomplete,
                            ),
                        )
                    }
                }
            }
        }

    private suspend fun rulesOrNull(review: suspend () -> AccessRules): AccessRules? = try {
        review()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }
}
