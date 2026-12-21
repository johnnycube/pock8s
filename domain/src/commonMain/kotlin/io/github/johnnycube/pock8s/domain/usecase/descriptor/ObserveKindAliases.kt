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

/**
 * The aliases descriptors give the kinds [cluster] serves (0.5 design, section 3: `ks` for a Flux Kustomization), for the
 * palette's kind index. Only a descriptor in use names a kind: a broken one, or one written for other versions than the
 * cluster serves, gives no alias, as it gives no column. The index lets a core kind win every clash and refuses aliases
 * that are palette words, so a descriptor cannot take over `po` or `ns`.
 */
@Inject
class ObserveKindAliases(
    private val sessions: ClusterSessions,
    private val runtime: DescriptorRuntime,
) {
    operator fun invoke(cluster: ClusterId): Flow<Map<GroupKind, Set<String>>> =
        sessions.flowIn(cluster, { emptyMap() }) { session ->
            combine(session.discovery.catalog(), runtime.catalog) { discovery, catalog ->
                val served = (discovery as? DiscoveryState.Ready)?.catalog ?: return@combine emptyMap()
                catalog.entries.mapNotNull { entry ->
                    val type = served.find(entry.kind) ?: return@mapNotNull null
                    if (entry.aliases.isEmpty() ||
                        catalog.comfortFor(entry.kind, type.gvk.version) !is KindComfort.Applied
                    ) {
                        return@mapNotNull null
                    }
                    entry.kind to entry.aliases.toSet()
                }.toMap()
            }
        }.distinctUntilChanged()
}
