package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterOpenMatch
import io.github.johnnycube.pock8s.domain.model.OpenClusterRequest
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import kotlinx.coroutines.flow.first

/**
 * The registered clusters another app's request names (spec, "Open from another app"). Origins only, both sides read by
 * the same rules: https, the host in lower case without a trailing dot, IPv6 by value, a missing port 443. A cluster
 * whose server has a base path matches by its origin, but never opens without the user's choice. The demo cluster has no
 * server, so no request names it, whatever address its row holds.
 */
@Inject
class FindClustersByServer(private val clusters: ClusterRepository) {
    suspend operator fun invoke(request: OpenClusterRequest): ClusterOpenMatch {
        if (request.isEmpty) return ClusterOpenMatch.NothingAsked
        val matches = clusters.observeAll().first().filter { cluster ->
            !cluster.id.isDemo && request.servers.any { it.matches(cluster.endpoint.server) }
        }
        val only = matches.singleOrNull()
        return when {
            matches.isEmpty() -> ClusterOpenMatch.None(request.servers)
            only != null && only.endpoint.server.basePath.isEmpty() -> ClusterOpenMatch.One(only)
            else -> ClusterOpenMatch.Several(request.servers, matches)
        }
    }
}
