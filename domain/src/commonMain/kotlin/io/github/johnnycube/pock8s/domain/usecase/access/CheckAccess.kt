package io.github.johnnycube.pock8s.domain.usecase.access

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery

/**
 * Answers one permission question for the UI, from the cache of the cluster's session: the rules review of the
 * namespace when it can tell, one precise review otherwise. A null [namespace] asks about cluster scope or all
 * namespaces.
 *
 * Comfort only. A cluster whose session cannot open (locked, login required) answers unknown, and unknown keeps an
 * action enabled: the API server stays the authority.
 */
@Inject
class CheckAccess(private val sessions: ClusterSessions) {
    suspend operator fun invoke(cluster: ClusterId, namespace: String?, query: AccessQuery): AccessAnswer =
        when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value.accessCache.answer(namespace, query)
            is Outcome.Failure -> AccessAnswer.Unknown
        }
}
