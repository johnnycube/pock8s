package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * Stands in front of the gateway's factory: the demo cluster gets a session of the demo, every other cluster goes to [gateway]
 * untouched. The id alone decides, never a name or a server, so no real cluster can end up here and the demo can never reach the
 * gateway, whatever its row holds.
 *
 * The world belongs to the factory, not to a session: Home opens sessions of its own, and they must show the same cluster. It begins
 * with the first session of the demo and lasts as long as the app's process.
 */
class DemoSessionFactory(
    private val gateway: ClusterSessionFactory,
    /** The app's one write authority, from its graph: a ticket another guard issued changes nothing here. */
    private val guard: ActionGuard,
    /** The app's one reveal authority, from its graph: the values of a Helm release are shown on its grants alone. */
    private val reveals: SecretReveals,
    private val clock: Clock,
    private val timeSource: TimeSource.WithComparableMarks,
    /** What a port-forward of the demo listens on, the only socket there is in it. */
    private val listeners: LoopbackListeners,
) : ClusterSessionFactory {
    private val world by lazy { DemoWorld(clock) }

    override suspend fun create(config: ClusterConfig): ManagedClusterSession =
        if (config.id.isDemo) session(config.id) else gateway.create(config)

    private fun session(id: ClusterId) = DemoSession(id, world, guard, reveals, clock, timeSource, listeners)

    /** Whether real clusters go to [gateway]; for the app's graph test. */
    fun standsBefore(gateway: ClusterSessionFactory): Boolean = this.gateway === gateway

    /** Whether the demo takes tickets of [guard] and of no other; for the app's graph test. */
    fun takesOnlyTicketsOf(guard: ActionGuard): Boolean = this.guard === guard

    /** Whether the demo takes grants of [reveals] and of no other; for the app's graph test. */
    fun takesOnlyGrantsOf(reveals: SecretReveals): Boolean = this.reveals === reveals

    /** Whether a port-forward of the demo listens through [listeners] and nothing else; for the app's graph test. */
    fun listensThrough(listeners: LoopbackListeners): Boolean = this.listeners === listeners
}
