package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeEngines
import io.github.johnnycube.kubekmp.transport.EngineFactory
import io.github.johnnycube.kubekmp.transport.EnginePool
import io.github.johnnycube.kubekmp.transport.NoCredentialSource
import io.github.johnnycube.kubekmp.transport.OkHttpEngineFactory
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.TrustRoots
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/**
 * A probe that is cancelled, as by leaving the screen, drops the engine it made, also while the pool is busy: then the
 * eviction has to wait for the pool's lock, where a cancelled coroutine gives up.
 */
class CancelledProbeTest {
    @Test
    fun `a cancelled probe drops its engine while another connection is being made`() = runBlocking<Unit> {
        // It accepts the connection and never answers, so the probe hangs in its handshake.
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { silent ->
            val finishBusy = CountDownLatch(1)
            val busyBegan = CountDownLatch(1)
            val real = OkHttpEngineFactory()
            val factory = EngineFactory<HttpClientEngine> { spec ->
                if (spec.tls.serverName == BUSY) {
                    busyBegan.countDown()
                    finishBusy.await()
                }
                real.create(spec)
            }
            val pool = EnginePool(factory)
            val connections = Connections(KubeEngines(pool))
            val server = "https://127.0.0.1:${silent.localPort}"
            val probing = launch(Dispatchers.IO) {
                KubeConnectionProbe(connections).probe(Fixtures.endpoint(server, TlsMode.Verified(TrustRoots.System)))
            }
            // Once the connection is there, the probe has its engine and is inside its request.
            silent.soTimeout = LIMIT.inWholeMilliseconds.toInt()
            withContext(Dispatchers.IO) { silent.accept() }.use { connection ->
                assertEquals(1, pool.size())
                // The other one holds the pool's lock from here on.
                val busy = launch(Dispatchers.IO) {
                    val endpoint = Fixtures.endpoint(server, TlsMode.Verified(TrustRoots.System, BUSY))
                    connections.client(endpoint, NoCredentialSource)
                }
                busyBegan.await()
                probing.cancel()
                // The probe gave its request up; the pause lets it reach the lock. Too short a one only hides a fault.
                withContext(Dispatchers.IO) { connection.getInputStream().readAllBytes() }
                delay(300)
                finishBusy.countDown()
                withTimeout(LIMIT) {
                    probing.join()
                    busy.join()
                }
            }
            assertEquals(1, pool.size(), "only the engine of the other connection stays")
            pool.close()
        }
    }

    private companion object {
        const val BUSY = "busy"
        val LIMIT = 20.seconds
    }
}
