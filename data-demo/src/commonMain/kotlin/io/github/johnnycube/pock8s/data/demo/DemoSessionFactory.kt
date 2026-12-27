package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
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
    private val clock: Clock,
    private val timeSource: TimeSource.WithComparableMarks,
) : ClusterSessionFactory {
    private val world by lazy { DemoWorld(clock) }

    override suspend fun create(config: ClusterConfig): ManagedClusterSession =
        if (config.id.isDemo) DemoSession(config.id, world, clock, timeSource) else gateway.create(config)

    /** Whether real clusters go to [gateway]; for the app's graph test. */
    fun standsBefore(gateway: ClusterSessionFactory): Boolean = this.gateway === gateway
}
