package io.github.johnnycube.pock8s.ui.action

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The writes the user confirmed, owned by the app and not by the screen they were confirmed on. [ActionFlow] and
 * [PackActionFlow] carry each of theirs out in [scope], which ends with the process, so Back, Home or a closed pane
 * neither stops a delete that counts down nor loses the answer of one that went out. Only the user's own Cancel, or
 * another action started in its place, stops one, and only while it counts down.
 *
 * While a screen is not on the display, whether it is gone or only below another one, the shell shows what its writes do
 * and how they ended ([left]), so a countdown and its Cancel are always in sight. Nothing here sends: a flow sends once,
 * for one confirmation, and `WriteGate` decides as ever, so a lock, the background or a closed window still stops what
 * has not gone out.
 *
 * One per app, on the main thread, as the flows themselves.
 */
class ConfirmedWrites(private val scope: CoroutineScope) {
    private data class Underway(val key: Key, val job: Job, val sent: Boolean = false)

    /** The same action on the same object, on whichever screen it was started. */
    internal data class Key(val cluster: ClusterId, val ref: ObjectRef, val action: String)

    private val underway = MutableStateFlow<List<Underway>>(emptyList())
    private val handedOver = MutableStateFlow<List<LeftFlow>>(emptyList())
    private var lastId = 0

    /** What screens that are not on the display have open: the countdown, the writes on their way, the outcomes nobody saw. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val left: Flow<List<LeftWrites>> = handedOver.flatMapLatest { flows ->
        if (flows.isEmpty()) flowOf(emptyList()) else combine(flows.map { it.writes }) { all -> all.filterNot { it.isEmpty } }
    }

    fun onEvent(event: LeftWriteEvent) {
        handedOver.value.firstOrNull { it.id == event.id }?.onEvent?.invoke(event)
    }

    /** Where the same action on the same object stands while it is under way: started again now, it may run twice. */
    internal fun standing(key: Key): Flow<WriteStanding?> = underway.map { all ->
        val same = all.filter { it.key == key && it.job.isActive }
        when {
            same.isEmpty() -> null
            same.any { it.sent } -> WriteStanding.SENT
            else -> WriteStanding.NOT_SENT
        }
    }.distinctUntilChanged()

    /** Runs [write] in the app's scope; it says with the function it is given when the request goes out. */
    internal fun launch(key: Key, write: suspend (sent: () -> Unit) -> Unit): Job {
        // Lazy, so it is known here before its first step runs.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val self = currentCoroutineContext()[Job]
            write { underway.update { all -> all.map { if (it.job === self) it.copy(sent = true) else it } } }
        }
        underway.update { it + Underway(key, job) }
        job.invokeOnCompletion { underway.update { all -> all.filter { it.job !== job } } }
        job.start()
        return job
    }

    internal fun nextId(): Int = ++lastId

    internal fun handOver(flow: LeftFlow) = handedOver.update { it + flow }

    internal fun finished(id: Int) = handedOver.update { flows -> flows.filter { it.id != id } }
}

/** Whether a write under way was sent. One that was not still counts down or waits for the cluster's session. */
internal enum class WriteStanding { NOT_SENT, SENT }

/** A flow whose screen is not on the display, as [ConfirmedWrites] holds it. */
internal class LeftFlow(val id: Int, val writes: Flow<LeftWrites>, val onEvent: (LeftWriteEvent) -> Unit)

/** What one screen that is not on the display has open on [cluster]. */
@Immutable
sealed interface LeftWrites {
    val id: Int
    val cluster: ClusterId

    /** Still to be cancelled: shown before what only tells. */
    val counting: Boolean
    val isEmpty: Boolean

    data class Standard(override val id: Int, override val cluster: ClusterId, val state: ActionFlowState) : LeftWrites {
        override val counting: Boolean get() = state.step is ActionStep.Counting
        override val isEmpty: Boolean get() = !counting && state.notice == null && state.sending.isEmpty()
    }

    data class Pack(override val id: Int, override val cluster: ClusterId, val state: PackActionState) : LeftWrites {
        override val counting: Boolean get() = state.step is PackStep.Counting
        override val isEmpty: Boolean get() = !counting && state.notice == null && state.sending.isEmpty()
    }
}

/** What the user does about one of [ConfirmedWrites.left]: cancels a countdown or dismisses an outcome. */
sealed interface LeftWriteEvent {
    val id: Int

    data class Standard(override val id: Int, val event: ActionEvent) : LeftWriteEvent

    data class Pack(override val id: Int, val event: PackEvent) : LeftWriteEvent
}

/** Runs [left] when this scope ends, whatever its other coroutines still do. */
internal fun CoroutineScope.whenScreenGoes(left: () -> Unit) {
    // Undispatched, so a screen that goes at once is noticed too.
    launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            left()
        }
    }
}

/**
 * The notices of one flow, one on screen at a time, oldest first. It knows which are the outcome of a confirmed write and
 * which the user has seen, so a screen that is not on the display leaves the unseen outcomes and nothing else.
 */
internal class NoticeQueue<N : Any>(private val show: (N?) -> Unit) {
    private class Entry<N>(val notice: N, val ofWrite: Boolean, var seen: Boolean = false) {
        /** Seen before its screen left the display: the shell does not repeat it. */
        var known = false
    }

    private val entries = ArrayDeque<Entry<N>>()
    private var hidden = false

    private val current: Entry<N>? get() = entries.firstOrNull { !hidden || (it.ofWrite && !it.known) }

    val isEmpty: Boolean get() = current == null

    fun post(notice: N, ofWrite: Boolean) {
        // What a try that sent nothing said makes room for the next; the outcome of a write waits for the user.
        if (entries.firstOrNull()?.ofWrite == false) entries.removeFirst()
        entries.addLast(Entry(notice, ofWrite))
        show(current?.notice)
    }

    fun next() {
        current?.let(entries::remove)
        show(current?.notice)
    }

    /**
     * The user starts another action: the notice they have seen goes, unless it [stays]. One nobody has seen yet is said after
     * the action.
     */
    fun makeRoom(stays: (N) -> Boolean) {
        val first = current ?: return
        if (first.seen && !stays(first.notice)) next()
    }

    fun seen() {
        current?.seen = true
    }

    /** The screen left the display: only what the user confirmed and has not seen the end of is still said. */
    fun hide() {
        hidden = true
        entries.forEach { it.known = it.seen }
        show(current?.notice)
    }

    /** The screen is back and says all that was not dismissed. */
    fun back() {
        hidden = false
        show(current?.notice)
    }

    /** The hidden screen does not come back: what only it could say goes with it. */
    fun forget() {
        entries.removeAll { !it.ofWrite || it.known }
        show(current?.notice)
    }
}
