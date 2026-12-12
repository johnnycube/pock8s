package io.github.johnnycube.pock8s.domain.usecase.reveal

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RevealPaths
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/**
 * Shows one value of the Secret a reveal is open for (M4-12): the tap on one value's Show. The gateway reads the Secret
 * again and returns that one value, only on a grant of the app's reveal authority that still holds.
 *
 * The first value shown under a grant writes the reveal's one line to the security log, before the value is returned
 * (`SECRET_VALUES_SHOWN`, the cluster and `<namespace>/<name>`; no key, no value, no hash). A reveal the log cannot record
 * shows nothing ([SecretValueRead.NotRecorded]), as a lock timeout the log cannot record is not saved.
 *
 * It hands the gateway the factory of its own reveal authority, [reveals], the only one whose values the gateway returns,
 * and reads nothing on another authority's grant. The constructor is private, so no feature runs this on sessions of its
 * own and captures that factory; the graph builds the one instance, and tests get one from `domain-testing`'s
 * `TestWriteAuthority`.
 */
@Inject
class RevealSecretValue private constructor(
    private val sessions: ClusterSessions,
    private val log: SecurityLog,
    private val clock: Clock,
    private val reveals: SecretReveals,
) {
    suspend operator fun invoke(grant: RevealGrant, path: ObjectPath): SecretValueRead {
        if (!grant.grantedBy(reveals)) return SecretValueRead.Refused
        if (!grant.holds()) return SecretValueRead.Ended
        if (RevealPaths.encodingAt(grant.ref.kind, path) == null) return SecretValueRead.NotCovered
        val session = when (val opened = sessions.open(grant.cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return SecretValueRead.Failed(opened.failure)
        }
        if (session.clusterId != grant.cluster) return SecretValueRead.Refused
        val read = session.secretValues.read(grant, path, reveals.valueFactory)
        val shown = read as? SecretValueRead.Shown ?: return read
        val value = shown.value
        // The port answered with another grant's value or another path: nothing of it is shown.
        if (!value.readUnder(grant) || value.path != path) {
            value.wipe()
            return SecretValueRead.Refused
        }
        // A lock, the background, Hide or the end of the two minutes during the read: nothing shown, nothing logged.
        if (!grant.holds()) {
            value.wipe()
            return SecretValueRead.Ended
        }
        if (!record(grant)) {
            value.wipe()
            return SecretValueRead.NotRecorded
        }
        // The same while the line was written: the line stays, the value is gone.
        if (!grant.holds()) {
            value.wipe()
            return SecretValueRead.Ended
        }
        return shown
    }

    /** The reveal's one line, once per grant; false when the log refused it. */
    private suspend fun record(grant: RevealGrant): Boolean {
        grant.recording.lock()
        try {
            if (grant.recorded) return true
            log.record(SecurityEvent(clock.now(), SecurityEventKind.SECRET_VALUES_SHOWN, grant.cluster, "${grant.ref.namespace}/${grant.ref.name}"))
            grant.recorded = true
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        } finally {
            grant.recording.unlock()
        }
    }

    companion object {
        /** For `domain-testing`'s `TestWriteAuthority` only: the constructor is private (see the class). */
        @SecondWriteAuthority
        fun forTests(sessions: ClusterSessions, log: SecurityLog, clock: Clock, reveals: SecretReveals): RevealSecretValue =
            RevealSecretValue(sessions, log, clock, reveals)
    }
}
