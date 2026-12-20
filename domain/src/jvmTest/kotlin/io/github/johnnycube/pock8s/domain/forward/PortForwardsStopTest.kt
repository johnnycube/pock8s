package io.github.johnnycube.pock8s.domain.forward

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PortForwardEnd
import io.github.johnnycube.pock8s.domain.model.PortForwardHandle
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.PortForwardTraffic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/**
 * [PortForwards.stop] and [PortForwards.stopAll] return only once the entry's state is final, also when the handle's own
 * end settles the entry on another thread at the same time (the flake of the A4 live forward test: `stop` closed the
 * handle, the handle's end took the forward's slot on the registry's thread, and `stop` returned with the entry still
 * active).
 *
 * The race is made certain, not likely: the handle's end runs on another thread, and the handle holds that thread in its
 * `localPort`, which the registry reads while it settles an entry, until `stop` has returned. `close` waits until that
 * thread is there. Before the fix, the other thread had taken the slot at that point and `stop` found nothing to do.
 */
class PortForwardsStopTest {
    private val job = SupervisorJob()
    private val forwards = PortForwards(TimeSource.Monotonic, Dispatchers.Default + job)
    private val target =
        PortForwardTarget(ObjectRef(GroupKind.POD, "shop", "web-0"), podPort = 8080, localPort = PortForwardTarget.ANY_LOCAL_PORT)

    @AfterTest
    fun stop() {
        job.cancel()
    }

    @Test
    fun stopReturnsWithTheEntryStopped() {
        val handle = HeldHandle()
        val id = open(handle)
        try {
            forwards.stop(id)
            assertEquals(PortForwardState.Stopped(PortForwardStopReason.USER, LOCAL_PORT), stateOf(id))
        } finally {
            handle.release()
        }
        assertTrue(handle.wasHeld, "the handle's end never reached the registry on the other thread")
    }

    @Test
    fun stopAllReturnsWithEveryEntryStopped() {
        val handle = HeldHandle()
        val id = open(handle)
        try {
            forwards.stopAll(PortForwardStopReason.LOCKED)
            assertEquals(PortForwardState.Stopped(PortForwardStopReason.LOCKED, LOCAL_PORT), stateOf(id))
        } finally {
            handle.release()
        }
        assertTrue(handle.wasHeld, "the handle's end never reached the registry on the other thread")
    }

    private fun open(handle: HeldHandle): String {
        val begun = checkNotNull(forwards.begin(ClusterId("lab"), target, via = null, scheme = UrlScheme.HTTP))
        assertTrue(forwards.opened(begun.id, handle))
        assertEquals(PortForwardState.Active(LOCAL_PORT), stateOf(begun.id))
        return begun.id
    }

    private fun stateOf(id: String): PortForwardState = forwards.entries.value.single { it.id == id }.state

    /**
     * A handle whose end, once closed, is settled by the registry on its own thread, and which holds that thread where
     * the registry reads [localPort] until [release]. [close] returns once that thread is held, or after [WAIT].
     */
    private class HeldHandle : PortForwardHandle {
        private val end = CompletableDeferred<PortForwardEnd>()
        private val held = CountDownLatch(1)
        private val released = CountDownLatch(1)

        @Volatile
        private var closedBy: Thread? = null

        val wasHeld: Boolean get() = held.count == 0L

        override val localPort: Int
            get() {
                val closer = closedBy
                if (closer != null && Thread.currentThread() !== closer) {
                    held.countDown()
                    released.await(WAIT, TimeUnit.SECONDS)
                }
                return LOCAL_PORT
            }

        override val traffic: StateFlow<PortForwardTraffic> = MutableStateFlow(PortForwardTraffic())

        override suspend fun awaitEnd(): PortForwardEnd = end.await()

        override fun close() {
            closedBy = Thread.currentThread()
            end.complete(PortForwardEnd.Stopped(PortForwardStopReason.USER))
            held.await(WAIT, TimeUnit.SECONDS)
        }

        fun release() {
            released.countDown()
        }
    }

    private companion object {
        const val LOCAL_PORT = 18080
        const val WAIT = 5L
    }
}
