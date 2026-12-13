package io.github.johnnycube.pock8s.domain.usecase.descriptor

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorRuntime
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull

/**
 * What a descriptor does for [kind] in [cluster]: the app-wide catalog joined with the cluster's discovery (0.5 design,
 * section 2). The kind must be served, and its preferred version must be one the descriptor names, if it names any.
 *
 * Nothing while discovery loads: a screen keeps the generic view without a notice until the kind is known. A kind the
 * cluster does not serve, a failed discovery and a session that cannot open give [KindComfort.None]: the generic view,
 * whose own state says what is wrong.
 */
@Inject
class ObserveKindComfort(
    private val sessions: ClusterSessions,
    private val runtime: DescriptorRuntime,
) {
    operator fun invoke(cluster: ClusterId, kind: GroupKind): Flow<KindComfort> =
        sessions.flowIn<KindComfort?>(cluster, { KindComfort.None }) { session ->
            combine(session.discovery.catalog(), runtime.catalog) { discovery, catalog ->
                when (discovery) {
                    DiscoveryState.Loading -> null
                    is DiscoveryState.Failed -> KindComfort.None
                    is DiscoveryState.Ready -> {
                        val served = discovery.catalog.find(kind)
                        if (served == null) KindComfort.None else catalog.comfortFor(kind, served.gvk.version)
                    }
                }
            }
        }.filterNotNull().distinctUntilChanged()
}
