package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ExecOpening
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HelmValuesRead
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.PortForwardOpening
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.EditPort
import io.github.johnnycube.pock8s.domain.port.ManagedClusterSession
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.helm.HelmRevisionDiff
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.io.File
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Nothing the demo does opens a socket or looks up a name, in a process where both are written down and refused. The first test
 * is the control: the trap does catch what an app would do to reach a server. A channel of `java.nio` does not pass through
 * these factories; DemoSourcesTest keeps the module from naming any class of `java`, but for the listener of a port-forward. A
 * port-forward runs here on listeners in memory, so nothing but what it is given to listen on opens anything; the system's own
 * listener has DemoForwardLoopbackTest.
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

    /**
     * What a session has, each used in the visit below. A port that is added to [ClusterSession] later fails here until the visit uses
     * it: one with a default would else answer for the demo without anybody having decided it. The visit reaches some of them through
     * the app's own steps, which take the session from the kit.
     */
    @Test
    fun theVisitKnowsEveryPortOfASession() {
        val parts = ManagedClusterSession::class.java.methods.map { it.name }.filter { it.startsWith("get") }
            // The id is a value class, whose getter carries a hash behind its name.
            .map { it.removePrefix("get").substringBefore('-').replaceFirstChar(Char::lowercase) }
        assertEquals(PORTS.keys, parts.toSet() - "clusterId")
        val visit = File("src/jvmTest/kotlin/io/github/johnnycube/pock8s/data/demo/DemoOpensNoSocketTest.kt").readText()
            .substringBeforeLast("private companion object")
        assertEquals(emptyList(), PORTS.filterNot { (port, use) -> (use ?: "session.$port.") in visit }.keys.toList())
    }

    /**
     * All that a visit to the demo can do: add it, every read of every object, the logs, the permissions, every change, a shell, a
     * port-forward, Helm's releases, the usage, a certificate renewed, a close.
     */
    @Test
    fun aWholeVisitToTheDemoTouchesNoNetwork() = runTest {
        val kit = DemoKit(this)
        kit.network.permission = LocalNetworkPermission.DENIED
        kit.clusters.remove(ClusterId.DEMO)
        AddDemoCluster(kit.clusters, DemoClusterRow(), kit.clock)().value()
        val session = kit.session()
        session.discovery.refresh()
        session.discovery.catalog().first()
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
        session.access.identity()
        session.access.subject()
        session.access.rules("shop")
        session.access.canI("shop", ActionPermissions.LOGS)
        session.names.cached(KINDS.map { it.groupKind }.toSet())
        everyChange(kit, session)
        everyExtra(kit, session)
        kit.sessions.disposeAll()
        assertEquals(emptyList(), NetworkTrap.touched)
    }

    /** Helm's releases with their values, what is used, the search for a Prometheus, and Renew; each port the app's steps leave out. */
    private suspend fun TestScope.everyExtra(kit: DemoKit, session: ClusterSession) {
        val helm = DemoHelmRig(kit)
        for (found in helm.list(ClusterId.DEMO, null).value().releases) {
            helm.history(ClusterId.DEMO, found.namespace, found.name).value()
            val release = helm.release(found.latest.revision, found.namespace, found.name)
            assertIs<HelmValuesRead.Shown>(helm.values(release))
        }
        assertIs<HelmRevisionDiff.Shown>(helm.diff(ClusterId.DEMO, "shop", "shop", 1, 3))
        assertIs<ManifestSealing.Refused>(kit.authority.sealManifest(kit.sessions)(ClusterId.DEMO, "kind: Secret\n").value())
        val usage = DemoUsageRig(kit, backgroundScope)
        val targets = listOf(UsageTarget.Nodes, UsageTarget.Node("demo-node-1"), UsageTarget.Pods(null))
        for (target in targets + UsageTarget.Pod("shop", HEALTHY_API_POD.name) + UsageTarget.Workload(API, "app=api")) usage.of(target)
        session.metrics.apiService()
        assertEquals(EditPort.Unavailable, session.edits, "the demo opens nothing for editing")
        session.resources.refresh(typeOf(MetricsLimits.POD_METRICS), SHOP)
        val endpoint = PrometheusEndpoint("shop", "web", "80")
        session.prometheus.services(PrometheusLimits.SELECTORS.first()).value()
        session.prometheus.probe(endpoint, atSeconds = 0)
        session.prometheus.query(endpoint, PrometheusLimits.QUERY_PATH, emptyList())
        val pack = DemoPackRig(kit)
        pack.table(WEB_CERTIFICATE.kind)
        pack.detail(WEB_CERTIFICATE)
        assertEquals(ACCEPTED, pack.renew(WEB_CERTIFICATE))
    }

    private suspend fun TestScope.everyChange(kit: DemoKit, session: ClusterSession) {
        kit.openWindow()
        kit.act(API, StandardAction.SCALE, ActionInput.Replicas(3))
        kit.act(API, StandardAction.RESTART)
        kit.act(API, StandardAction.UNDO_ROLLOUT, ActionInput.Revision(1))
        kit.act(API, StandardAction.PAUSE_ROLLOUT)
        kit.act(API, StandardAction.RESUME_ROLLOUT)
        kit.act(API, StandardAction.EDIT_LABELS, ActionInput.MetadataLines("tier=back"))
        kit.act(API, StandardAction.EDIT_ANNOTATIONS, ActionInput.MetadataLines("note=text"))
        val (web, front) = session.table(GroupKind.POD, SHOP, Selectors(labels = "app=web")).rows.map { it.ref }
        kit.act(web, StandardAction.DELETE, ActionInput.DeleteWith(Propagation.BACKGROUND))
        val pod = session.table(GroupKind.POD, SHOP, Selectors(labels = "app=worker")).rows.single().ref
        val shell = kit.authority.ticket(ClusterId.DEMO, ExecRequests.request(ExecTarget(pod, "worker")))
        val terminal = assertIs<ExecOpening.Opened>(session.exec.open(shell, TerminalSize(80, 24), this)).connection
        terminal.write("hostname\rexit\r".encodeToByteArray())
        terminal.output.toList()
        val forward = kit.authority.ticket(ClusterId.DEMO, PortForwardRequests.request(PortForwardTarget(front, 8080)))
        val opened = assertIs<PortForwardOpening.Opened>(session.portForward.open(forward, backgroundScope)).handle
        val browser = kit.listeners.last().connect()
        browser.send("GET / HTTP/1.1\r\nHost: localhost:${opened.localPort}\r\n\r\n")
        assertTrue(browser.receivedToTheEnd().startsWith("HTTP/1.1 200 OK"))
        opened.close()
    }

    private companion object {
        /** The ports of a session, each with the text by which the visit uses it, where that is not `session.<port>.` */
        val PORTS = listOf(
            "access", "accessCache", "discovery", "events", "exec", "logs", "metrics", "names", "portForward", "prometheus", "resources",
            "schema", "summary",
        ).associateWith<String, String?> { null } + mapOf(
            "edits" to "EditPort.Unavailable, session.edits",
            "helm" to "helm.list(ClusterId.DEMO",
            "manifests" to "sealManifest(kit.sessions)",
            "secretValues" to "helm.values(release)",
            "writes" to "kit.act(API, StandardAction.SCALE",
        )
    }
}
