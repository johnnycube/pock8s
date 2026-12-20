package io.github.johnnycube.pock8s.feature.detail.reveal

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.guard.RevealEnd
import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.RevealedValue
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What the screen draws of a reveal of one Secret's values (M4-12; M4-8 design 6.3).
 *
 * It holds [RevealedValue]s, never their text: the screen asks a value for its text only while it draws it, and a value
 * whose reveal ended gives none. Nothing here is saved: no saved state, no `SavedStateHandle`, no log; [toString] of a
 * value says "hidden".
 */
@Immutable
data class RevealModel(
    val phase: RevealPhase = RevealPhase.Closed,
    /** The values shown, by where they stand in the Secret; each by its own tap. Empty whenever the reveal is not open. */
    val shown: Map<ObjectPath, ShownValue> = emptyMap(),
    /** Values whose read is under way. */
    val reading: Set<ObjectPath> = emptySet(),
    /** Values that could not be shown, and why; the reveal stays open for the others. */
    val problems: Map<ObjectPath, ValueProblem> = emptyMap(),
    /** Whole seconds left of the two minutes while the reveal is open; the screen's countdown. Reading it extends nothing. */
    val secondsLeft: Long = 0,
    /** What the screen says about the reveal as a whole: why it ended or could not open. */
    val notice: RevealNotice? = null,
    /** What a screen reader is told; never a value, a key or a length. */
    val announcement: RevealAnnouncement? = null,
) {
    val open: Boolean get() = phase == RevealPhase.Open
}

enum class RevealPhase {
    /** No reveal: every value masked. A Show asks for a verification first. */
    Closed,

    /** The system's prompt is up for this Secret. */
    Verifying,

    /** The two minutes run: each Show reads one value. */
    Open,
}

/**
 * One value on screen. [changed]: when it was read, it differed from the mask the page showed then, so it was read after a
 * change the page had not shown yet (the detail's mask carries the length only, so a change of the same length is not
 * seen here). A value never stays on screen once the page moves on: it is dropped ([ValueProblem.Stale]). [base64]: a
 * `data` value drawn as stored instead of decoded.
 */
@Immutable
data class ShownValue(val value: RevealedValue, val changed: Boolean = false, val base64: Boolean = false)

sealed interface ValueProblem {
    /** The Secret holds no value at this key now. */
    data object Missing : ValueProblem

    /**
     * The page moved on after this value was read (another version of the Secret): the value was dropped, so a stale
     * credential never stays on screen as if it were current. The reveal stays open; Show reads it again.
     */
    data object Stale : ValueProblem

    /** The app's reveal refused this read; nothing was shown. */
    data object NotShown : ValueProblem

    data class Failed(val failure: KubeFailure) : ValueProblem
}

sealed interface RevealNotice {
    /** The reveal ended and every value is masked again. */
    data class Ended(val reason: RevealEnd) : RevealNotice

    /** The user dismissed the prompt. */
    data object Cancelled : RevealNotice

    /** The prompt's proof was not accepted (revoked by a trip to the background, or stale). */
    data object NotAccepted : RevealNotice

    /** The app locked or went to the background during the verification. */
    data object Interrupted : RevealNotice

    /** The Secret under this name is another object now; its values are not shown. */
    data object Replaced : RevealNotice

    /** The security log could not record the reveal, so nothing is shown. */
    data object NotRecorded : RevealNotice

    data class Failed(val failure: KubeFailure) : RevealNotice
}

enum class RevealAnnouncement {
    /** "Values of <name> can be shown for two minutes." */
    OPENED,

    /** "Value shown." Never the value. */
    VALUE_SHOWN,

    /** "Values hidden." */
    HIDDEN,
}

/**
 * The reveal of one Secret on one screen (M4-12): asks for the verification of exactly this Secret, by the uid the
 * screen shows, opens the reveal at once, reads each value by its own tap, and drops every value at every end.
 *
 * Every grant it gets is watched ([RevealGrant.awaitEnd]): the two minutes, the lock and the background end it without
 * the screen, and every value is dropped at once. [end] ends it on Hide, Esc, another tab, or when the screen is left.
 * The countdown reads [RevealGrant.remaining], which extends nothing.
 *
 * [request] and [reveal] are the domain's `RequestSecretReveal` and `RevealSecretValue`: a value comes only from a grant of
 * the app's reveal authority. [ticks] drives the countdown, once a second in the app.
 */
internal class SecretRevealSession(
    private val cluster: ClusterId,
    private val ref: ObjectRef,
    private val request: suspend (ClusterId, ObjectRef, String) -> RevealRequest,
    private val reveal: suspend (RevealGrant, ObjectPath) -> SecretValueRead,
    private val scope: CoroutineScope,
    private val ticks: Flow<Unit> = everySecond(),
) {
    private val model = MutableStateFlow(RevealModel())
    val state: StateFlow<RevealModel> = model.asStateFlow()

    private var grant: RevealGrant? = null
    private var watch: Job? = null
    private var verification: Job? = null
    private val reads = mutableMapOf<ObjectPath, Job>()

    /** Whether a value differs from the mask the page shows now ([objectChanged]). */
    private var differs: (RevealedValue) -> Boolean = { false }

    /** The version of the Secret the page shows now; [NOT_SEEN] before the first. */
    private var pageVersion: String? = NOT_SEEN

    /** The page's version when each value on screen, or under way, was asked for. */
    private val readAt = mutableMapOf<ObjectPath, String?>()

    /**
     * Show the value at [path] of the Secret the screen shows by [uid]. Without an open reveal this asks for the
     * verification first, and the value is shown once it passed: one tap, one value.
     */
    fun show(path: ObjectPath, uid: String) {
        if (path in model.value.shown || path in reads || model.value.phase == RevealPhase.Verifying) return
        val current = grant
        if (current != null && current.holds() && current.uid == uid) {
            read(current, path)
            return
        }
        // A grant that stopped holding before its end reached the screen ends for its own reason; one of another object
        // under this name ends as replaced. Either way before a new one is asked for.
        val ended = when {
            current == null -> null
            current.uid != uid -> RevealNotice.Replaced
            else -> RevealNotice.Ended(current.endReason() ?: RevealEnd.TIMED_OUT)
        }
        ended?.let(::end)
        model.value = RevealModel(phase = RevealPhase.Verifying, notice = ended)
        verification = scope.launch {
            when (val answer = request(cluster, ref, uid)) {
                is RevealRequest.Opened -> opened(answer.grant, path)
                RevealRequest.Cancelled -> closed(RevealNotice.Cancelled)
                RevealRequest.ProofRejected -> closed(RevealNotice.NotAccepted)
                RevealRequest.Interrupted -> closed(RevealNotice.Interrupted)
                RevealRequest.NotASecret -> closed(null)
                is RevealRequest.Failed -> closed(RevealNotice.Failed(answer.failure))
            }
        }
    }

    /** Hide, Esc, another tab, the screen left: the reveal ends, every value is dropped, and showing again asks again. */
    fun end() {
        verification?.cancel()
        verification = null
        if (grant == null && model.value.phase == RevealPhase.Verifying) {
            model.value = RevealModel()
            return
        }
        end(RevealNotice.Ended(RevealEnd.HIDDEN))
    }

    /** Draw the value at [path] as stored (base64) or decoded. */
    fun toggleBase64(path: ObjectPath) {
        model.update {
            it.copy(
                shown = it.shown.mapValues { (at, shown) ->
                    if (at ==
                        path
                    ) {
                        shown.copy(base64 = !shown.base64)
                    } else {
                        shown
                    }
                },
            )
        }
    }

    /**
     * The object the screen shows now, at [version]: another uid under the name is not this object, so the reveal ends.
     * A newer version drops every value read at an older one, and every read under way, each with [ValueProblem.Stale]:
     * what was shown may no longer be what the cluster holds. [changed] tells whether a value read from now on differs
     * from the mask the page shows.
     */
    fun objectChanged(uid: String?, version: String?, changed: (RevealedValue) -> Boolean) {
        differs = changed
        val moved = version != pageVersion
        pageVersion = version
        val current = grant ?: return
        if (uid != null && uid != current.uid) {
            end(RevealNotice.Replaced)
            return
        }
        if (!moved) return
        val stale = readAt.filterValues { it != version }.keys
        if (stale.isEmpty()) return
        stale.forEach { path ->
            readAt.remove(path)
            reads.remove(path)?.cancel()
        }
        model.update { model ->
            model.copy(
                shown = model.shown - stale,
                reading = model.reading - stale,
                problems = model.problems + stale.associateWith { ValueProblem.Stale },
            )
        }
    }

    private fun opened(granted: RevealGrant, first: ObjectPath) {
        grant = granted
        verification = null
        model.value =
            RevealModel(phase = RevealPhase.Open, secondsLeft = secondsOf(granted.remaining()), announcement = RevealAnnouncement.OPENED)
        watch = scope.launch {
            launch {
                ticks.collect {
                    if (grant === granted && granted.holds()) model.update { it.copy(secondsLeft = secondsOf(granted.remaining())) }
                }
            }
            val reason = granted.awaitEnd()
            if (grant === granted) end(RevealNotice.Ended(reason))
        }
        read(granted, first)
    }

    private fun read(granted: RevealGrant, path: ObjectPath) {
        model.update { it.copy(reading = it.reading + path, problems = it.problems - path) }
        readAt[path] = pageVersion
        reads[path] = scope.launch {
            val answer = reveal(granted, path)
            // Dropped while it ran (the page moved on, Hide, an end): cancelled, though the read may not have suspended
            // since; nothing of it is shown.
            if (!isActive) return@launch
            reads.remove(path)
            if (grant !== granted) return@launch
            model.update { it.copy(reading = it.reading - path) }
            if (answer !is SecretValueRead.Shown) readAt.remove(path)
            when (answer) {
                is SecretValueRead.Shown -> if (granted.holds()) {
                    model.update {
                        it.copy(
                            shown = it.shown + (path to ShownValue(answer.value, changed = differs(answer.value))),
                            announcement = RevealAnnouncement.VALUE_SHOWN,
                        )
                    }
                }
                SecretValueRead.Ended -> end(RevealNotice.Ended(granted.endReason() ?: RevealEnd.HIDDEN))
                SecretValueRead.Replaced -> end(RevealNotice.Replaced)
                SecretValueRead.NotRecorded -> end(RevealNotice.NotRecorded)
                SecretValueRead.Missing -> problem(path, ValueProblem.Missing)
                SecretValueRead.Refused, SecretValueRead.NotCovered -> problem(path, ValueProblem.NotShown)
                is SecretValueRead.Failed -> problem(path, ValueProblem.Failed(answer.failure))
            }
        }
    }

    private fun problem(path: ObjectPath, problem: ValueProblem) {
        model.update { it.copy(problems = it.problems + (path to problem)) }
    }

    private fun closed(notice: RevealNotice?) {
        verification = null
        model.value = RevealModel(notice = notice)
    }

    /** Every end comes here: the grant ends (which wipes what was read under it) and the screen drops every value at once. */
    private fun end(notice: RevealNotice) {
        val ended = grant
        grant = null
        ended?.end()
        watch?.cancel()
        watch = null
        reads.values.forEach { it.cancel() }
        reads.clear()
        readAt.clear()
        val wasOpen = ended != null
        model.value = RevealModel(notice = notice.takeIf { wasOpen }, announcement = RevealAnnouncement.HIDDEN.takeIf { wasOpen })
    }

    override fun toString(): String = "SecretRevealSession(${ref.label})"

    companion object {
        /** Rounded up, so the countdown shows 0:01 until the end, not 0:00 a second early. */
        fun secondsOf(left: Duration): Long = (left.inWholeMilliseconds + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND

        private const val MILLIS_PER_SECOND = 1000L

        /** No version seen yet: the first one the page shows is not a move. */
        private const val NOT_SEEN = "\u0000not-seen"

        fun everySecond(): Flow<Unit> = flow {
            while (true) {
                emit(Unit)
                delay(1.seconds)
            }
        }
    }
}
