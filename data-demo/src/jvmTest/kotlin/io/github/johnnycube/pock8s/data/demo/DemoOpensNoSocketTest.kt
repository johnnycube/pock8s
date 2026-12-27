package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddDemoCluster
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

/**
 * Nothing the demo does opens a socket or looks up a name, in a process where both are written down and refused. The first test
 * is the control: the trap does catch what an app would do to reach a server. A channel of `java.nio` does not pass through
 * these factories; DemoSourcesTest keeps the module from naming any class of `java`.
 */
class DemoOpensNoSocketTest {
    @BeforeTest
    fun trap() {
        NetworkTrap.set()
        NetworkTrap.touched.clear()
    }

    @Test
    fun theTrapCatchesWhatWouldReachAServer() {
        assertFails { Socket("192.0.2.11", 6443).close() }
        assertFails { Socket("demo.pock8s.invalid", 6443).close() }
        assertFails { InetAddress.getByName("api.pock8s.invalid") }
        assertFails { DatagramSocket().close() }
        assertFails { ServerSocket(0).close() }
        assertEquals(
            setOf("socket", "lookup of demo.pock8s.invalid", "lookup of api.pock8s.invalid", "datagram socket", "server socket"),
            NetworkTrap.touched.toSet(),
        )
    }

    /** All that a visit to the demo can do: add it, every read of every object, the logs, the permissions, a close. */
    @Test
    fun aWholeVisitToTheDemoTouchesNoNetwork() = runTest {
        val kit = DemoKit(this)
        kit.network.permission = LocalNetworkPermission.DENIED
        kit.clusters.remove(ClusterId.DEMO)
        AddDemoCluster(kit.clusters, DemoClusterRow(), kit.clock)().value()
        val session = kit.session()
        session.discovery.refresh()
        session.summary.serverVersion().value()
        for (type in KINDS) {
            session.names.names(type.groupKind, null, 10).value()
            session.schema.field(type.groupKind, FieldPath("spec")).value()
            for (row in session.table(type.groupKind).rows) {
                session.resources.observe(row.ref).first()
                session.resources.yaml(row.ref, SecretMasking.policyFor(type.groupKind)).value()
                session.resources.scaleSelector(row.ref).value()
                session.resources.lookup(listOf(row.ref))
                session.events.watch(NamespaceScope.All, row.ref).first()
            }
        }
        for (kind in listOf(GroupKind.NODE, GroupKind.POD, GroupKind.DEPLOYMENT)) session.summary.sample(kind, null, 10).value()
        session.resources.rolloutHistory(API).value()
        session.logs.stream(LogSource("shop", HEALTHY_API_POD.name, "api"), LogRequest(follow = true, tailLines = 5)).take(9).toList()
        session.logs.stream(LogSource("shop", CRASHING_POD.name, "api"), LogRequest(follow = false, previous = true)).toList()
        session.accessCache.answer("shop", ActionPermissions.LOGS)
        kit.sessions.disposeAll()
        assertEquals(emptyList(), NetworkTrap.touched)
    }
}
