package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs [block] of a use case that a screen starts, and makes what it throws a failure the screen shows: an exception in a
 * screen's coroutine would end the app. Only a cancellation goes on. What the local database throws, which cannot be read
 * or written, is [KubeFailure.LocalData], [saving] when the use case changes something stored. A step that is not the
 * database (a login, a probe, a renewal of sessions) runs inside [beyondStorage], so what it throws is that step's own
 * fixed sentence and does not send the user to the phone's storage. Neither keeps the exception's message, which may quote
 * a row, nor its class, whose name R8 changes in the release.
 *
 * What [block] wrote before it threw stays written: each caller says what that leaves, and the log line it writes first
 * is the reason a change that cannot be logged does not happen, not a promise that a logged one did.
 */
internal suspend inline fun <T> caught(saving: Boolean, block: () -> Outcome<T>): Outcome<T> = try {
    block()
} catch (cancellation: CancellationException) {
    throw cancellation
} catch (step: StepFailed) {
    Outcome.Failure(KubeFailure.Unexpected(step.sentence))
} catch (_: Exception) {
    Outcome.Failure(KubeFailure.LocalData(saving))
}

/**
 * Runs [block], a step of a [caught] use case that is not the local database, and makes what it throws the failure
 * [sentence], a fixed sentence for the user that names the step. Only a cancellation goes on.
 */
internal inline fun <T> beyondStorage(sentence: String, block: () -> T): T = try {
    block()
} catch (cancellation: CancellationException) {
    throw cancellation
} catch (_: Exception) {
    throw StepFailed(sentence)
}

/** A step outside the database failed; [caught] shows [sentence]. Carries no cause: its text may quote a row or a token. */
internal class StepFailed(val sentence: String) : Exception()

/** The fixed sentences of [beyondStorage], one per kind of step. */
internal object StepSentences {
    const val LOGIN = "The login stopped for a reason pock8s did not expect"
    const val RECONNECT = "The change is kept, but the cluster could not connect again with it. Open the cluster again"

    /** The renewal after a login, which changed no setting: the tokens are stored. */
    const val RECONNECT_AFTER_LOGIN = "You are signed in, but the cluster could not connect again. Open the cluster again"
    const val CLOSE = "The cluster's connections could not be closed, so it was not removed"

    /** After the removal, whatever it brought. */
    const val CLOSE_AGAIN = "The cluster's connections could not be closed. Lock pock8s to close them"
    const val LOGOUT = "The logout at the login provider stopped for a reason pock8s did not expect, so the cluster was not removed"
    const val JOIN = "The logins with the same settings could not be logged out, so they were not joined"
    const val PROBE = "The server could not be asked which certificate authority it presents"
}
