package io.github.johnnycube.pock8s.domain.usecase.helm

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HelmLimits
import io.github.johnnycube.pock8s.domain.model.HelmRevisionPage
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/**
 * The revisions of one release, newest first (M7-5, `helm history`): from the labels of its storage Secrets only. What a
 * revision's chart and description were needs its decoding ([ReadHelmRelease]).
 */
@Inject
class ReadHelmHistory(private val sessions: ClusterSessions) {
    suspend operator fun invoke(cluster: ClusterId, namespace: String, release: String): Outcome<HelmRevisionPage> {
        if (!HelmLimits.isNamespace(namespace)) return Outcome.Failure(KubeFailure.InvalidName(namespace))
        if (!HelmLimits.isReleaseName(release)) return Outcome.Failure(KubeFailure.InvalidName(release))
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return opened
        }
        return when (val listed = session.helm.revisions(namespace, release)) {
            is Outcome.Failure -> {
                (listed.failure as? KubeFailure.Forbidden)?.let { session.accessCache.invalidate(it.namespace) }
                listed
            }
            is Outcome.Success -> {
                val page = listed.value
                // The selector asked for this release only; a server that answered more is not believed for the others,
                // nor for a revision it gives twice: the revision is in the Secret's name.
                val own = page.entries.filter { it.namespace == namespace && it.release == release }.distinctBy { it.revision }
                Outcome.Success(
                    page.copy(
                        entries = own.sortedByDescending { it.revision },
                        unreadable = page.unreadable + page.entries.size - own.size,
                    ),
                )
            }
        }
    }
}
