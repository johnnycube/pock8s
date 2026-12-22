package io.github.johnnycube.pock8s.domain.usecase.helm

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HelmLimits
import io.github.johnnycube.pock8s.domain.model.HelmReleaseList
import io.github.johnnycube.pock8s.domain.model.HelmReleaseSummary
import io.github.johnnycube.pock8s.domain.model.HelmRevisionEntry
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * The Helm releases of [namespace] (all namespaces when null) on a cluster (M7-5): from the labels
 * of Helm's storage Secrets only, one metadata list, no value read. Each release shows its newest revision; one whose
 * revisions may go on past a cut page says so.
 */
@Inject
class ListHelmReleases(private val sessions: ClusterSessions) {
    suspend operator fun invoke(cluster: ClusterId, namespace: String?): Outcome<HelmReleaseList> {
        if (namespace != null && !HelmLimits.isNamespace(namespace)) return Outcome.Failure(KubeFailure.InvalidName(namespace))
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return opened
        }
        val page = when (val listed = session.helm.revisions(namespace)) {
            is Outcome.Success -> listed.value
            is Outcome.Failure -> {
                (listed.failure as? KubeFailure.Forbidden)?.let { session.accessCache.invalidate(it.namespace) }
                return listed
            }
        }
        val releases = page.entries
            .groupBy { it.namespace to it.release }
            .map { (_, revisions) ->
                val latest = revisions.maxBy { it.revision }
                HelmReleaseSummary(latest, revisions.size, mayBeIncomplete = page.more && mayGoOn(latest, page.last))
            }
            .sortedWith(compareBy({ it.namespace }, { it.name }))
        return Outcome.Success(HelmReleaseList(releases, page.unreadable, page.more))
    }

    /**
     * Whether [release]'s storage Secrets may go on after [last], the last Secret of a cut page. The server lists by namespace,
     * then by name as bytes; a release's names are `sh.helm.release.v1.<release>.v<digits>`, so it may have more exactly when
     * [last] is in its namespace and starts with that prefix (`.v10` sorts before `.v2`, so even its newest may be missing).
     * Another release of the page has all its names before [last]. Without [last], every release may.
     */
    private fun mayGoOn(release: HelmRevisionEntry, last: ObjectRef?): Boolean =
        last == null || (last.namespace == release.namespace && last.name.startsWith("${HelmLimits.SECRET_PREFIX}${release.release}.v"))
}
