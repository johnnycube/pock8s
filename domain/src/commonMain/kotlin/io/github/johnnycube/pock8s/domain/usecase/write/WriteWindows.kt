package io.github.johnnycube.pock8s.domain.usecase.write

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.OpenWindow
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How asking for a write window ended. */
sealed interface WindowRequest {
    data class Opened(val window: OpenWindow) : WindowRequest

    /** The user dismissed the prompt. */
    data object Cancelled : WindowRequest

    /** The proof was refused: used, stale or issued for something else. Ask again. */
    data object ProofRejected : WindowRequest

    data class Failed(val failure: KubeFailure) : WindowRequest
}

/**
 * Opens the write window of a cluster: a fresh strong authentication, the biometric or device credential prompt the app
 * lock uses, for exactly this cluster, then [OpenWriteWindow] with the proof. The window lasts ten minutes and closes
 * earlier when the app goes to the background or locks; it lives in memory only, so it never outlives the process. The app's
 * lock closes the prompt too, for every screen that asks for a window ([WindowRequest.Cancelled]).
 */
@Inject
class RequestWriteWindow(
    private val clusters: ClusterRepository,
    private val prompt: ReauthPrompt,
    private val openWriteWindow: OpenWriteWindow,
) {
    suspend operator fun invoke(cluster: ClusterId): WindowRequest {
        if (clusters.find(cluster) == null) return WindowRequest.Failed(KubeFailure.UnknownCluster(cluster))
        // A lock while the prompt shows closes it: the screen's own coroutine may outlive the lock, the prompt must not.
        val asked = openWriteWindow.unlessLocked { prompt.authenticate(ReauthPurpose.OpenWriteWindow(cluster)) }
        val proof = when (val answer = asked ?: return WindowRequest.Cancelled) {
            is Outcome.Success -> answer.value
            is Outcome.Failure ->
                return if (answer.failure ==
                    KubeFailure.AuthenticationCancelled
                ) {
                    WindowRequest.Cancelled
                } else {
                    WindowRequest.Failed(answer.failure)
                }
        }
        return when (val opened = openWriteWindow(cluster, proof)) {
            is OpenWriteWindow.Result.Opened -> WindowRequest.Opened(opened.window)
            OpenWriteWindow.Result.ProofRejected -> WindowRequest.ProofRejected
            // The app locked or went to the background meanwhile: nothing to tell, the user is not looking.
            OpenWriteWindow.Result.Interrupted -> WindowRequest.Cancelled
        }
    }
}

/** Closes the write window of a cluster before it runs out. Closing is always allowed and needs no proof. */
@Inject
class CloseWriteWindow(private val window: WriteWindow) {
    operator fun invoke(cluster: ClusterId) {
        window.close(cluster)
    }
}

/**
 * The time left in every open write window, for the countdown in the cluster chip. Ticks once a second while a window
 * is open and is quiet otherwise; a window that runs out drops from the map, which also closes it in [WriteWindow].
 */
@Inject
class ObserveWriteWindows(private val window: WriteWindow) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(): Flow<Map<ClusterId, Duration>> = window.windows.transformLatest { open ->
        while (true) {
            val left = open.keys.associateWith { window.remaining(it) }.filterValues { it > Duration.ZERO }
            emit(left)
            if (left.isEmpty()) break
            // Wake when the shortest countdown shows its next second, so the chip never shows a second twice.
            val next = left.values.min().let { it - it.inWholeSeconds.seconds }.takeIf { it > Duration.ZERO } ?: TICK
            delay(next)
        }
    }.distinctUntilChanged()

    private companion object {
        val TICK: Duration = 1.seconds
    }
}
