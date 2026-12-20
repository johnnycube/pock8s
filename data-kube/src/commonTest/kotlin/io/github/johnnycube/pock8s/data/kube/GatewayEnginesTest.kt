package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.transport.EngineFactory
import io.github.johnnycube.kubekmp.transport.EngineSpec
import io.github.johnnycube.kubekmp.transport.Timeouts
import io.github.johnnycube.kubekmp.transport.TlsConfig
import io.github.johnnycube.kubekmp.transport.TlsTrust
import io.github.johnnycube.kubekmp.transport.TransportLimits
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

/** The lock's end of the connection pool: every engine closes, the pools stay usable. Real sockets: `GatewayTlsTest`. */
class GatewayEnginesTest {
    private val created = mutableListOf<HttpClientEngine>()
    private val factory = EngineFactory<HttpClientEngine> { MockEngine { respondOk() }.also { created += it } }

    private fun spec(serverName: String?): EngineSpec = EngineSpec(
        TlsConfig(TlsTrust.SystemRoots, serverName),
        Timeouts(),
        TransportLimits(),
    )

    private val HttpClientEngine.open: Boolean get() = coroutineContext.isActive

    @Test
    fun closeAllClosesEveryEngineOfBothPools() = runTest {
        val gateway = GatewayEngines(factory, plainHttp = factory)
        val clusterA = gateway.engines.tls.engineFor(spec("a.example"))
        val clusterB = gateway.engines.tls.engineFor(spec("b.example"))
        val plain = gateway.engines.plainHttp!!.engineFor(spec(null))
        assertTrue(clusterA.open && clusterB.open && plain.open)

        gateway.closeAll()

        assertEquals(3, created.size)
        created.forEach { assertFalse(it.open, "$it must be closed by the lock") }
        assertEquals(0, gateway.engines.tls.size())
        assertEquals(0, gateway.engines.plainHttp!!.size())
    }

    @Test
    fun thePoolsStayUsableAndTheNextLockClosesTheNewEngines() = runTest {
        val gateway = GatewayEngines(factory, plainHttp = null)
        val before = gateway.engines.tls.engineFor(spec("a.example"))
        gateway.closeAll()

        val after = gateway.engines.tls.engineFor(spec("a.example"))
        assertNotSame(before, after, "after the unlock a request needs a new engine, with new connections")
        assertTrue(after.open)

        gateway.closeAll()
        assertFalse(after.open)
    }

    /** One engine that fails to close must not keep the others open. */
    @Test
    fun anEngineThatFailsToCloseDoesNotStopTheOthers() = runTest {
        val failing = object : HttpClientEngine by MockEngine({ respondOk() }) {
            override fun close() = throw IllegalStateException("close failed")
        }
        val engines = mutableListOf<HttpClientEngine>()
        val gateway = GatewayEngines(
            EngineFactory { spec ->
                (
                    if (spec.tls.serverName ==
                        "a.example"
                    ) {
                        failing
                    } else {
                        MockEngine { respondOk() }
                    }
                    ).also { engines += it }
            },
            plainHttp = null,
        )
        gateway.engines.tls.engineFor(spec("a.example"))
        val other = gateway.engines.tls.engineFor(spec("b.example"))

        gateway.closeAll()

        assertFalse(other.open)
        assertEquals(0, gateway.engines.tls.size())
    }
}
