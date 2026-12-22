package io.github.johnnycube.pock8s.feature.helm

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.guard.RevealEnd
import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HelmRefusal
import io.github.johnnycube.pock8s.domain.model.HelmValuesRead
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.RevealedHelmValues
import io.github.johnnycube.pock8s.domain.model.SecretValueRead
import io.github.johnnycube.pock8s.domain.usecase.reveal.RevealRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What the Values tab draws of a reveal of one revision's values, notes and chart defaults (M7-5;
 * M4-12). It holds the [RevealedHelmValues], never their text: the screen asks for the text only while it draws it, and
 * values whose reveal ended give none. Nothing here is saved: no saved state, no log; [toString] says "hidden".
 */
@Immutable
data class HelmRevealModel(
    val phase: HelmRevealPhase = HelmRevealPhase.Closed,
    /** The values shown; only while [phase] is open. */
    val values: RevealedHelmValues? = null,
    /** Whole seconds left of the two minutes while open; the screen's countdown. Reading it extends nothing. */
    val secondsLeft: Long = 0,
    /** Why the reveal ended or could not open. */
    val notice: HelmRevealNotice? = null,
    /** The notes are collapsed until asked for, marked "may contain secrets" (owner decision on the A10 review). */
    val notesOpen: Boolean = false,
    val defaultsOpen: Boolean = false,
) {
    val open: Boolean get() = phase == HelmRevealPhase.Open && values != null

    override fun toString(): String = "HelmRevealModel($phase, ${if (values == null) "none" else "hidden"})"
}

enum class HelmRevealPhase {
    Closed,

    /** The system's prompt is up for the storage Secret. */
    Verifying,

    /** Verified: the storage Secret is read again and decoded. */
    Reading,

    Open,
}

sealed interface HelmRevealNotice {
    data class Ended(val reason: RevealEnd) : HelmRevealNotice

    data object Cancelled : HelmRevealNotice

    data object NotAccepted : HelmRevealNotice

    data object Interrupted : HelmRevealNotice

    /** The storage Secret under this name is another object now. */
    data object Replaced : HelmRevealNotice

    /** The security log could not record the reveal, so nothing is shown. */
    data object NotRecorded : HelmRevealNotice

    /** The reveal refused this read (not covered, missing, another authority's grant). */
    data object NotShown : HelmRevealNotice

    data class Refused(val refusal: HelmRefusal) : HelmRevealNotice

    data class Failed(val failure: KubeFailure) : HelmRevealNotice
}

/**
 * The reveal of one revision's values on the release screen (M7-5 on M4-12): asks for the verification of exactly the
 * revision's storage Secret, by the uid its read showed, opens the reveal at once, reads and decodes the values once, and
 * drops them at every end.
 *
 * Every grant is watched ([RevealGrant.awaitEnd]): the two minutes, the lock and the background end it without the screen,
 * and the values are wiped by the grant itself (`RevealedHelmValues` is held by it). [end] ends it on Hide, on another
 * revision and when the screen is left. [request] and [reveal] are the domain's `RequestSecretReveal` and
 * `RevealHelmValues`; [ticks] drives the countdown, once a second in the app.
 */
class HelmRevealSession(
    private val cluster: ClusterId,
    private val request: suspend (ClusterId, ObjectRef, String) -> RevealRequest,
    private val reveal: suspend (RevealGrant) -> HelmValuesRead,
    private val scope: CoroutineScope,
    private val ticks: Flow<Unit> = everySecond(),
) {
    private val model = MutableStateFlow(HelmRevealModel())
    val state: StateFlow<HelmRevealModel> = model.asStateFlow()

    private var grant: RevealGrant? = null
    private var work: Job? = null
    private var watch: Job? = null

    /** Show the values of the storage Secret [secret] with [uid]: one verification, then one read. */
    fun show(secret: ObjectRef, uid: String) {
        val phase = model.value.phase
        if (phase == HelmRevealPhase.Verifying || phase == HelmRevealPhase.Reading || model.value.open) return
        model.value = HelmRevealModel(phase = HelmRevealPhase.Verifying)
        work = scope.launch {
            when (val answer = request(cluster, secret, uid)) {
                is RevealRequest.Opened -> read(answer.grant)
                RevealRequest.Cancelled -> closed(HelmRevealNotice.Cancelled)
                RevealRequest.ProofRejected -> closed(HelmRevealNotice.NotAccepted)
                RevealRequest.Interrupted -> closed(HelmRevealNotice.Interrupted)
                RevealRequest.NotASecret -> closed(HelmRevealNotice.NotShown)
                is RevealRequest.Failed -> closed(HelmRevealNotice.Failed(answer.failure))
            }
        }
    }

    fun toggleNotes() = model.update { it.copy(notesOpen = !it.notesOpen) }

    fun toggleDefaults() = model.update { it.copy(defaultsOpen = !it.defaultsOpen) }

    /** Hide, another revision, the screen left: the reveal ends and every value is wiped; showing again asks again. */
    fun end() {
        val wasShown = grant != null || model.value.phase != HelmRevealPhase.Closed
        stop()
        model.value = HelmRevealModel(notice = HelmRevealNotice.Ended(RevealEnd.HIDDEN).takeIf { wasShown })
    }

    private suspend fun read(granted: RevealGrant) {
        grant = granted
        model.update { it.copy(phase = HelmRevealPhase.Reading) }
        watch = scope.launch {
            launch {
                ticks.collect {
                    if (grant === granted && granted.holds()) model.update { it.copy(secondsLeft = secondsOf(granted.remaining())) }
                }
            }
            val reason = granted.awaitEnd()
            if (grant === granted) ended(HelmRevealNotice.Ended(reason))
        }
        val answer = reveal(granted)
        if (grant !== granted) return
        when (answer) {
            is HelmValuesRead.Shown -> if (granted.holds() && answer.values.readUnder(granted)) {
                model.value =
                    HelmRevealModel(phase = HelmRevealPhase.Open, values = answer.values, secondsLeft = secondsOf(granted.remaining()))
            } else {
                ended(HelmRevealNotice.Ended(granted.endReason() ?: RevealEnd.HIDDEN))
            }
            is HelmValuesRead.NotRead -> ended(
                when (val read = answer.read) {
                    SecretValueRead.Ended -> HelmRevealNotice.Ended(granted.endReason() ?: RevealEnd.HIDDEN)
                    SecretValueRead.Replaced -> HelmRevealNotice.Replaced
                    SecretValueRead.NotRecorded -> HelmRevealNotice.NotRecorded
                    is SecretValueRead.Failed -> HelmRevealNotice.Failed(read.failure)
                    else -> HelmRevealNotice.NotShown
                },
            )
            is HelmValuesRead.Refused -> ended(HelmRevealNotice.Refused(answer.refusal))
        }
    }

    private fun closed(notice: HelmRevealNotice) {
        work = null
        model.value = HelmRevealModel(notice = notice)
    }

    /** Every end of an open grant comes here: the grant ends, which wipes the values, and the screen drops them. */
    private fun ended(notice: HelmRevealNotice) {
        stop()
        model.value = HelmRevealModel(notice = notice)
    }

    private fun stop() {
        val ended = grant
        grant = null
        ended?.end()
        watch?.cancel()
        watch = null
        work?.cancel()
        work = null
    }

    override fun toString(): String = "HelmRevealSession(${cluster.value})"

    companion object {
        /** Rounded up, so the countdown shows 0:01 until the end, not 0:00 a second early. */
        fun secondsOf(left: Duration): Long = (left.inWholeMilliseconds + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND

        private const val MILLIS_PER_SECOND = 1000L

        fun everySecond(): Flow<Unit> = flow {
            while (true) {
                emit(Unit)
                delay(1.seconds)
            }
        }
    }
}
