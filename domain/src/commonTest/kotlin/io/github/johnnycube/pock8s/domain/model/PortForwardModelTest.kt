package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PortForwardModelTest {
    private val pod = ObjectRef(GroupKind.POD, "shop", "api-1")

    @Test
    fun theRequestCarriesThePodAndBothPorts() {
        val target = PortForwardTarget(pod, 8080, 18080)
        val request = PortForwardRequests.request(target)
        assertEquals(ActionVerb.PORT_FORWARD, request.verb)
        assertEquals("portforward", request.subresource)
        assertEquals(listOf("api-1"), request.names)
        assertEquals("podPort=8080\nlocalPort=18080", request.body)
        assertEquals(target, PortForwardRequests.target(request))
        assertEquals(PortForwardTarget(pod, 443), PortForwardRequests.target(PortForwardRequests.request(PortForwardTarget(pod, 443))))
    }

    /** One spelling per number, so a body the permit binds cannot mean other ports than it shows. */
    @Test
    fun aBodyThisModuleDidNotWriteNamesNoTarget() {
        val request = PortForwardRequests.request(PortForwardTarget(pod, 8080))
        val hostile = listOf(
            "podPort=08080\nlocalPort=0", "podPort=+8080\nlocalPort=0", "podPort=8080\nlocalPort=00", "podPort=8080\nlocalPort=80",
            "podPort=0\nlocalPort=0", "podPort=70000\nlocalPort=0", "podPort=8080\nlocalPort=0\n", "podPort=8080",
            "podPort=8080\nlocalPort=0\nlocalPort=1", "localPort=0\npodPort=8080", "podPort=８０\nlocalPort=0", "",
        )
        for (body in hostile) assertNull(PortForwardRequests.target(request.revised(body = body)), body)
        assertNull(PortForwardRequests.target(request.revised(verb = ActionVerb.EXEC)))
        assertNull(PortForwardRequests.target(request.revised(subresource = "exec")))
        assertNull(PortForwardRequests.target(request.revised(names = listOf("a", "b"))))
        assertNull(PortForwardRequests.target(request.revised(namespace = null)))
    }

    @Test
    fun portsOutsideTheirRangesAreRefused() {
        assertFailsWith<IllegalArgumentException> { PortForwardTarget(pod, 0) }
        assertFailsWith<IllegalArgumentException> { PortForwardTarget(pod, 65_536) }
        // Android lets an app bind nothing below 1024.
        assertFailsWith<IllegalArgumentException> { PortForwardTarget(pod, 80, localPort = 80) }
        assertFailsWith<IllegalArgumentException> { PortForwardTarget(ObjectRef(GroupKind.SERVICE, "shop", "api"), 80) }
        assertFailsWith<IllegalArgumentException> { PortForwardTarget(ObjectRef(GroupKind.POD, null, "api"), 80) }
        PortForwardTarget(pod, 1, localPort = 1024)
        PortForwardTarget(pod, 65_535, localPort = 65_535)
    }
}
