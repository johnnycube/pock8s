package io.github.johnnycube.pock8s.domain.usecase.reveal

import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/**
 * The reveal's one line in the security log, once per [grant] (`SECRET_VALUES_SHOWN`, the cluster and
 * `<namespace>/<name>`; no key, no value, no hash), for a Secret on the cluster and a manifest's sealed Secret alike, the
 * latter marked [FROM_MANIFEST] (A6 review, item 10): its values came from the text the user entered, not the cluster's
 * object of that name; false when the log refused it.
 */
internal suspend fun recordReveal(grant: RevealGrant, log: SecurityLog, clock: Clock): Boolean {
    grant.recording.lock()
    try {
        if (grant.recorded) return true
        val where = "${grant.ref.namespace}/${grant.ref.name}" + if (grant.ofManifest) FROM_MANIFEST else ""
        log.record(SecurityEvent(clock.now(), SecurityEventKind.SECRET_VALUES_SHOWN, grant.cluster, where))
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

/** What a reveal's log line adds for a manifest's sealed Secret. */
internal const val FROM_MANIFEST = " (from a manifest)"
