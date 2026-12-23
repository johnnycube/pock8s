package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs [block] of a use case that a screen starts, and makes what it throws, a local database that cannot be read or
 * written above all, a failure the screen shows: an exception in a screen's coroutine would end the app. Only a
 * cancellation goes on. The text names [action] and the exception's class, never its message, which may quote a row.
 *
 * What [block] wrote before it threw stays written: each caller says what that leaves, and the log line it writes first
 * is the reason a change that cannot be logged does not happen, not a promise that a logged one did.
 */
internal suspend inline fun <T> caught(action: String, block: () -> Outcome<T>): Outcome<T> = try {
    block()
} catch (cancellation: CancellationException) {
    throw cancellation
} catch (failure: Exception) {
    Outcome.Failure(KubeFailure.Unexpected("$action failed: ${failure::class.simpleName}"))
}
