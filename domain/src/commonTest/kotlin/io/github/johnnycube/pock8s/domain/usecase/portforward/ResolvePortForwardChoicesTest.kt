package io.github.johnnycube.pock8s.domain.usecase.portforward

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.Fixtures.fields
import io.github.johnnycube.pock8s.domain.testing.Fixtures.text
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ResolvePortForwardChoicesTest {
    private val cluster = ClusterId("lab")
    private val sessions = FakeClusterSessions()
    private val resolve = ResolvePortForwardChoices(sessions)
    private val resources get() = sessions.session(cluster).resources

    private fun port(number: Int, name: String? = null, protocol: String? = null) = fields(
        *listOfNotNull(
            "containerPort" to FieldNode.Numeric(number.toString()),
            name?.let { "name" to text(it) },
            protocol?.let { "protocol" to text(it) },
        ).toTypedArray(),
    )

    private fun pod(name: String, vararg containers: Pair<String, List<FieldNode>>): ObjectDetail = ObjectDetail(
        ref = ObjectRef(GroupKind.POD, "shop", name),
        uid = "uid-$name",
        resourceVersion = "1",
        content = fields(
            "spec" to fields(
                "containers" to FieldNode.Items(
                    containers.map { (container, ports) -> fields("name" to text(container), "ports" to FieldNode.Items(ports)) },
                ),
            ),
        ),
    )

    @Test
    fun aPodOffersThePortsItsContainersDeclare() = runTest(timeout = 20.seconds) {
        val detail = pod("api-1", "api" to listOf(port(8080, "http"), port(53, "dns", "UDP")), "sidecar" to listOf(port(9090)))
        resources.obj(detail.ref).value = ObjectState.Ready(detail)
        val ready = assertIs<PortForwardChoices.Ready>(resolve(cluster, detail.ref))
        assertEquals(detail.ref, ready.pod)
        assertEquals(null, ready.via)
        assertEquals(
            listOf(PortChoice(8080, "http", "api", "TCP"), PortChoice(53, "dns", "api", "UDP"), PortChoice(9090, null, "sidecar", "TCP")),
            ready.ports,
        )
        assertEquals(listOf(true, false, true), ready.ports.map { it.forwardable }, "port-forward carries TCP only")
    }

    /** As `kubectl port-forward svc/…`: a ready pod the selector matches, the oldest, and the service's ports mapped to it. */
    @Test
    fun aServiceResolvesToItsOldestReadyPod() = runTest(timeout = 20.seconds) {
        val service = ObjectDetail(
            ref = ObjectRef(GroupKind.SERVICE, "shop", "api"),
            uid = "uid-svc",
            resourceVersion = "1",
            content = fields(
                "spec" to fields(
                    "selector" to fields("app" to text("api")),
                    "ports" to FieldNode.Items(
                        listOf(
                            fields("name" to text("http"), "port" to FieldNode.Numeric("80"), "targetPort" to text("web")),
                            fields(
                                "name" to text("metrics"),
                                "port" to FieldNode.Numeric("9100"),
                                "targetPort" to FieldNode.Numeric("9090"),
                            ),
                            fields("name" to text("https"), "port" to FieldNode.Numeric("8443")),
                            fields("name" to text("gone"), "port" to FieldNode.Numeric("81"), "targetPort" to text("nothing")),
                        ),
                    ),
                ),
            ),
        )
        resources.obj(service.ref).value = ObjectState.Ready(service)
        val young = Fixtures.podRow("api-young", createdAt = Fixtures.Now)
        val old = Fixtures.podRow("api-old", createdAt = Fixtures.Now - 10.minutes)
        val older = Fixtures.podRow("api-broken", state = HealthState.FAILED, createdAt = Fixtures.Now - 20.minutes)
        resources.table(GroupKind.POD, NamespaceScope.Named("shop"), Selectors(labels = "app=api")).value =
            ListState.Ready(Fixtures.podTable(young, old, older))
        val oldPod = pod("api-old", "api" to listOf(port(8080, "web")))
        resources.obj(oldPod.ref).value = ObjectState.Ready(oldPod)

        val ready = assertIs<PortForwardChoices.Ready>(resolve(cluster, service.ref))
        assertEquals(oldPod.ref, ready.pod, "the oldest of the ready pods")
        assertEquals(service.ref, ready.via)
        assertEquals(listOf(8080, 9090, 8443, null), ready.ports.map { it.podPort })
        assertEquals(listOf(80, 9100, 8443, 81), ready.ports.map { it.servicePort })
        assertFalse(ready.ports.last().forwardable, "a named target port the pod does not declare")
        assertTrue(ready.ports[2].tls)
    }

    @Test
    fun aServiceWithoutSelectorOrReadyPodForwardsNothing() = runTest(timeout = 20.seconds) {
        val bare = ObjectDetail(ObjectRef(GroupKind.SERVICE, "shop", "external"), "uid-ext", "1", content = fields("spec" to fields()))
        resources.obj(bare.ref).value = ObjectState.Ready(bare)
        assertEquals(PortForwardChoices.Failed(PortForwardChoices.Reason.NoSelector), resolve(cluster, bare.ref))

        val service = ObjectDetail(
            ObjectRef(GroupKind.SERVICE, "shop", "api"),
            "uid-svc",
            "1",
            content = fields("spec" to fields("selector" to fields("app" to text("api")))),
        )
        resources.obj(service.ref).value = ObjectState.Ready(service)
        resources.table(GroupKind.POD, NamespaceScope.Named("shop"), Selectors(labels = "app=api")).value =
            ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1", state = HealthState.PROGRESSING)))
        assertEquals(PortForwardChoices.Failed(PortForwardChoices.Reason.NoReadyPod), resolve(cluster, service.ref))
    }

    @Test
    fun onlyPodsAndServicesForward() = runTest(timeout = 20.seconds) {
        val result = resolve(cluster, ObjectRef(GroupKind.DEPLOYMENT, "shop", "api"))
        assertEquals(PortForwardChoices.Failed(PortForwardChoices.Reason.NotForwardable), result)
    }
}
