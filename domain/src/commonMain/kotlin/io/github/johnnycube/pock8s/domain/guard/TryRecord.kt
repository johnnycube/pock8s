package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Writes [event] and says whether the log took it, instead of throwing into the screen's scope, where it would end the app.
 * What has already happened goes on without its line; what the user is only now asking for is refused instead.
 */
// detekt: ensureActive() throws the caller's cancellation again, before anything else.
@Suppress("SuspendFunSwallowedCancellation")
internal suspend fun SecurityLog.tryRecord(event: SecurityEvent): Boolean = try {
    record(event)
    true
} catch (_: Exception) {
    currentCoroutineContext().ensureActive()
    false
}
