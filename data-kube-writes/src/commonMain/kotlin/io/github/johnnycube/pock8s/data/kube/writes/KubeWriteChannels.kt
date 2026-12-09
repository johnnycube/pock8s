package io.github.johnnycube.pock8s.data.kube.writes

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.port.DiscoveryPort
import io.github.johnnycube.pock8s.domain.port.ExecPort
import io.github.johnnycube.pock8s.domain.port.PortForwardPort
import io.github.johnnycube.pock8s.domain.port.WritePort

/**
 * The app's write channel (M4-5): the only code that sends a write, opens an exec or forwards a port. The app's graph
 * builds one, a singleton with its one [ActionGuard] (spec, "The write channel"), and hands it to the gateway, whose
 * sessions take their write, exec and port-forward ports from [forCluster]. The constructor is private and Metro builds
 * it: a second channel needs Metro's generated factory, behind an error-level deprecation whose suppression the domain's
 * `WriteGateArchitectureTest` refuses, or [forTests], which takes only a guard a test built. Outside this module only the
 * graph names the type other than as a type (`onlyTheGraphBuildsTheGateway`).
 *
 * Every send takes three steps before its request goes out: the ticket must be one the graph's guard issued
 * ([io.github.johnnycube.pock8s.domain.guard.WriteTicket.issuedBy]); its request is taken once
 * ([io.github.johnnycube.pock8s.domain.guard.WriteTicket.takeSend]) and must be for the session's cluster; and the
 * server the gateway reports for the client the request goes out on must be the one the user confirmed
 * ([io.github.johnnycube.pock8s.domain.guard.WriteTicket.server], [ConnectedClient]), with
 * [io.github.johnnycube.pock8s.domain.guard.WriteTicket.stillAllowed] asked again right before the call. A ticket of
 * any other guard sends nothing; a report of another server sends nothing and says so
 * ([io.github.johnnycube.pock8s.domain.model.WriteResult.ServerChanged]). Until step A3 that report is the gateway's,
 * not the client's.
 */
@SingleIn(AppScope::class)
@Inject
class KubeWriteChannels private constructor(private val guard: ActionGuard) {
    /** The ports of one session of [cluster], over its [connection]; [discovery] resolves the kinds a write names. */
    fun forCluster(cluster: ClusterId, connection: WriteConnection, discovery: DiscoveryPort): KubeWriteChannel =
        KubeWriteChannel(cluster, guard, connection, discovery)

    /** Whether this channel sends only the tickets [guard] issued; for the app's graph test. */
    fun sendsOnlyTicketsOf(guard: ActionGuard): Boolean = this.guard === guard

    companion object {
        /**
         * A channel on [guard], a guard a test built (`domain-testing`'s `TestWriteAuthority`), for the tests of the
         * gateway and of this module. It refuses any other guard, the graph's included: the app gets its one channel from
         * its graph.
         */
        fun forTests(guard: ActionGuard): KubeWriteChannels {
            check(guard.builtForTests) { "Only a guard built for tests gets a channel outside the app's graph." }
            return KubeWriteChannels(guard)
        }
    }
}

/** The write, exec and port-forward ports of one session. */
class KubeWriteChannel internal constructor(cluster: ClusterId, guard: ActionGuard, connection: WriteConnection, discovery: DiscoveryPort) {
    val writes: WritePort = KubeWritePort(cluster, connection, discovery, guard)
    val exec: ExecPort = KubeExecPort(cluster, connection, guard)
    val portForward: PortForwardPort = portForwardPort(cluster, connection, guard)
}

/**
 * The port-forward adapter. Expected here and built in `jvmMain`, because kube-kmp's local listener
 * (`forwardLocalPort`) is a JVM socket: the only target of this module, which Android consumes, has it.
 */
internal expect fun portForwardPort(cluster: ClusterId, connection: WriteConnection, guard: ActionGuard): PortForwardPort
