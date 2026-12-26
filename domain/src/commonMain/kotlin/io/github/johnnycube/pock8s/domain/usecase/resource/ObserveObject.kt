package io.github.johnnycube.pock8s.domain.usecase.resource

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import io.github.johnnycube.pock8s.domain.usecase.forgettingAccessOnDenial
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * One live object for the detail view. Secret data, `stringData`, annotations and the last-applied annotation are masked here,
 * whatever the adapter did, so no adapter bug can put a Secret on screen. Connectivity failures keep the last known
 * object with its age, like lists do.
 */
@Inject
class ObserveObject(
    private val sessions: ClusterSessions,
    private val clock: Clock,
) {
    operator fun invoke(cluster: ClusterId, ref: ObjectRef): Flow<ObjectState> = flow {
        var lastGood: ObjectDetail? = null
        var unreachableSince: Instant? = null
        sessions.flowIn<ObjectState>(cluster, { ObjectState.Failed(it) }) { session ->
            session.resources.observe(ref)
                .forgettingAccessOnDenial(session, { (it as? ObjectState.Forbidden)?.failure }, ObjectState::Forbidden)
        }.collect { raw ->
            val next = when (raw) {
                is ObjectState.Ready -> {
                    val masked = SecretMasking.mask(raw.detail)
                    lastGood = masked
                    unreachableSince = null
                    ObjectState.Ready(masked)
                }
                is ObjectState.Deleted -> ObjectState.Deleted(raw.lastKnown?.let(SecretMasking::mask) ?: lastGood)
                is ObjectState.Unreachable -> {
                    val since = unreachableSince ?: raw.since
                    unreachableSince = since
                    raw.copy(stale = raw.stale?.let(SecretMasking::mask) ?: lastGood, since = since)
                }
                is ObjectState.Failed -> if (raw.failure.isConnectivity) {
                    val since = unreachableSince ?: clock.now()
                    unreachableSince = since
                    ObjectState.Unreachable(lastGood, since, raw.failure, reconnecting = false)
                } else {
                    raw
                }
                ObjectState.Loading, is ObjectState.Forbidden -> raw
            }
            emit(next)
        }
    }
}
