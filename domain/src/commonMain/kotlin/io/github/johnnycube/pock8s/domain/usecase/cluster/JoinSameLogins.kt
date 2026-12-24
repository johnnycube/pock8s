package io.github.johnnycube.pock8s.domain.usecase.cluster

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.tryRecord
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlin.time.Clock

/**
 * One login per issuer, client and scopes (spec, "OIDC session rules", rule 10), for the data of versions up to 0.4.0. They
 * stored one for each cluster, and the clusters then used one session without saying so: tokens of one login could be kept
 * under the other and go to servers that only the other was allowed for.
 *
 * So all of them are logged out before their clusters move to the one that stays. The user logs in once more, and is asked
 * for each server the kept login was not allowed for ([ClusterStore.join]). The security log says which clusters moved. It
 * runs after every unlock and does nothing once there are no two logins alike; cut off half way, the next unlock does the
 * rest. So it does where tokens are left after the logout, as they could be another login's, and where the log takes no line.
 */
@Inject
class JoinSameLogins(
    private val store: ClusterStore,
    private val oidc: OidcLogin,
    private val sessions: ClusterSessions,
    private val clock: Clock,
    private val log: SecurityLog,
) {
    suspend operator fun invoke(): Outcome<Unit> = caught(saving = true) {
        for (same in store.sameLogins()) {
            beyondStorage(StepSentences.JOIN) { same.identities.forEach { oidc.logout(it) } }
            if (store.allLoggedOut(same) && log.tryRecord(eventOf(same))) store.join(same)
            beyondStorage(StepSentences.RECONNECT) { sessions.renew((same.staying + same.moving).map { it.id }) }
        }
        return Outcome.Success(Unit)
    }

    private fun eventOf(same: ClusterStore.SameLogins): SecurityEvent {
        val moving = same.moving.joinToString { it.name }
        val staying = same.staying.joinToString { it.name }
        return SecurityEvent(
            clock.now(),
            SecurityEventKind.LOGINS_JOINED,
            detail = "$moving now with the login of $staying at ${same.kept.issuer}; all logged out",
        )
    }
}
