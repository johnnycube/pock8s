package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.data.demo.LoopbackListeners.Listening
import io.github.johnnycube.pock8s.domain.model.PortForwardEnd
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketImpl
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.nio.channels.UnsupportedAddressTypeException
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/**
 * The one listener the demo opens on the system, with real connections of this machine: it is reached on the IPv4 loopback address and
 * nowhere else, and it is gone when the forward is. All the while every other socket and every lookup of a name is refused, as in
 * DemoOpensNoSocketTest. Real sockets need real time, so these tests run blocking, each bounded.
 *
 * The test connects with a channel of `java.nio`, which does not pass through the factories the trap replaces.
 */
class DemoForwardLoopbackTest {
    @BeforeTest
    fun trap() {
        NetworkTrap.set(allowListener = true)
        NetworkTrap.touched.clear()
    }

    /**
     * A test within a bound that touches nothing but its listener. It runs in a scope of its own: a call that waits in a socket for ever
     * would otherwise keep the bound from ending the test.
     */
    private fun bounded(test: suspend CoroutineScope.() -> Unit) {
        val running = CoroutineScope(Dispatchers.Default).async { test() }
        runBlocking { withTimeout(30.seconds) { running.await() } }
        assertEquals(emptyList(), NetworkTrap.touched)
    }

    private fun listener(port: Int = 0): LoopbackListener = assertIs<Listening.Started>(SystemLoopbackListeners.listen(port)).listener

    private suspend fun connect(port: Int, to: InetAddress = LOOPBACK, from: InetAddress? = null): SocketChannel =
        runInterruptible(Dispatchers.IO) {
            val channel = SocketChannel.open()
            try {
                if (from != null) channel.bind(InetSocketAddress(from, 0))
                channel.connect(InetSocketAddress(to, port))
                channel
            } catch (refused: Exception) {
                channel.close()
                throw refused
            }
        }

    private suspend fun SocketChannel.ask(text: String) {
        runInterruptible(Dispatchers.IO) { write(ByteBuffer.wrap(text.encodeToByteArray())) }
    }

    /** All that comes until the other side closes; a connection that is reset has ended, too. */
    private suspend fun SocketChannel.toTheEnd(): String = runInterruptible(Dispatchers.IO) {
        val all = ByteBuffer.allocate(64 * 1024)
        try {
            while (read(all) >= 0) check(all.hasRemaining())
        } catch (_: IOException) {
            // Reset.
        }
        String(all.array(), 0, all.position())
    }

    private suspend fun isRefused(port: Int, to: InetAddress = LOOPBACK): Boolean = try {
        connect(port, to).close()
        false
    } catch (_: IOException) {
        true
    } catch (_: UnsupportedAddressTypeException) {
        // This machine has no such address family.
        true
    }

    private fun CoroutineScope.forward(listener: LoopbackListener) = DemoForward(
        listener,
        PortForwardTarget(HEALTHY_API_POD, 9000),
        DemoWorld(Clock.System),
        closed = MutableStateFlow(false),
        holds = { true },
        scope = this,
    )

    /** The control: only a listener is free. */
    @Test
    fun theTrapStillCatchesEveryWayOut() {
        assertFails { Socket("192.0.2.11", 6443).close() }
        assertFails { InetAddress.getByName("api.pock8s.invalid") }
        assertFails { DatagramSocket().close() }
        ServerSocket(0, 1, LOOPBACK).close()
        assertEquals(listOf("socket", "lookup of api.pock8s.invalid", "datagram socket"), NetworkTrap.touched)
    }

    @Test
    fun aBrowserOnThisDeviceReadsThePage() = bounded {
        val forward = forward(listener())
        assertTrue(forward.localPort >= 1024)
        repeat(3) {
            connect(forward.localPort).use { browser ->
                browser.ask("GET / HTTP/1.1\r\nHost: localhost:${forward.localPort}\r\n")
                delay(20)
                browser.ask("\r\n")
                val page = browser.toTheEnd()
                assertTrue(page.startsWith("HTTP/1.1 200 OK\r\n") && page.endsWith("</html>"), page)
                assertTrue("<p>Pod ${HEALTHY_API_POD.name}, port 9000</p>" in page)
            }
        }
        val counted = forward.traffic.first { it.active == 0 }
        assertEquals(3L to 0L, counted.accepted to counted.failed)
        val silent = connect(forward.localPort)
        forward.traffic.first { it.active == 1 }
        forward.close()
        assertTrue(isRefused(forward.localPort))
        assertEquals("", silent.use { it.toTheEnd() }, "an open connection ends with the forward")
        assertEquals(PortForwardEnd.Stopped(PortForwardStopReason.USER), forward.awaitEnd())
    }

    /** What keeps the network out: no other address of this machine leads to the port, the IPv6 loopback address included. */
    @Test
    fun itIsReachedOnTheIpv4LoopbackAddressAlone() = bounded {
        val listener = listener()
        val others = (addresses() + InetAddress.getByAddress(ByteArray(15) + 1) + InetAddress.getByAddress(byteArrayOf(127, 0, 0, 2)))
            .filterNot { it == LOOPBACK }
        for (address in others.distinct()) assertTrue(isRefused(listener.port, address), "reached on $address")
        connect(listener.port).close()
        listener.close()
    }

    /** With sockets that only say where they came from: neither end may be anything but the loopback address. */
    @Test
    fun aConnectionThatIsNotLocalClosesTheListener() = bounded {
        val outside = InetAddress.getByAddress(byteArrayOf(192.toByte(), 0, 2, 11))
        val second = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 2))
        assertIs<LoopbackConnection>(SystemListener(ServerOf(SocketBetween(LOOPBACK, LOOPBACK))).accept())
        assertIs<LoopbackConnection>(SystemListener(ServerOf(SocketBetween(LOOPBACK, second))).accept())
        val wrong = listOf(outside to LOOPBACK, LOOPBACK to outside, second to LOOPBACK, outside to outside, LOOPBACK to null)
        for ((local, remote) in wrong) {
            val socket = SocketBetween(local, remote)
            val server = ServerOf(socket)
            assertNull(SystemListener(server).accept(), "$local from $remote")
            assertTrue(socket.closed && server.closed, "$local from $remote")
        }
    }

    @Test
    fun aPortInUseOrOutOfRangeIsNotTaken() = bounded {
        val first = listener()
        assertEquals(Listening.PortInUse, SystemLoopbackListeners.listen(first.port))
        first.close()
        val again = listener(first.port)
        assertEquals(first.port, again.port)
        again.close()
        for (port in listOf(-1, 80, 1023, 65_536)) {
            assertFailsWith<IllegalArgumentException>("$port") { SystemLoopbackListeners.listen(port) }
        }
    }

    @Test
    fun aClosedListenerAcceptsNothingAndACancelClosesIt() = bounded {
        val closed = listener()
        val accepting = async(Dispatchers.Default) { closed.accept() }
        delay(100)
        closed.close()
        closed.close()
        assertNull(accepting.await())
        assertNull(closed.accept())

        val cancelled = listener()
        val waiting = async(Dispatchers.Default) { cancelled.accept() }
        delay(100)
        waiting.cancelAndJoin()
        assertTrue(isRefused(cancelled.port))
    }

    /** The system has accepted a connection, and the caller has gone before it could take it. */
    @Test
    fun aConnectionThatComesInDuringACancelIsClosed() = bounded {
        val socket = SocketBetween(LOOPBACK, LOOPBACK)
        lateinit var accepting: Job
        val server = ServerOf(socket, atAccept = { accepting.cancel() })
        accepting = async(Dispatchers.Default, start = CoroutineStart.LAZY) { SystemListener(server).accept() }
        accepting.join()
        assertTrue(accepting.isCancelled && socket.closed && server.closed)
    }

    @Test
    fun aCancelledReadClosesTheConnectionAndABrokenOneSaysSo() = bounded {
        val listener = listener()
        val browser = connect(listener.port)
        val connection = checkNotNull(listener.accept())
        browser.ask("ab")
        val buffer = ByteArray(8)
        assertEquals(2, connection.read(buffer))
        assertTrue(connection.write("cd".encodeToByteArray()))
        val reading = async(Dispatchers.Default) { connection.read(buffer) }
        delay(100)
        reading.cancelAndJoin()
        assertFailsWith<CancellationException> { reading.await() }
        assertEquals("cd", browser.use { it.toTheEnd() })
        assertEquals(-1, connection.read(buffer))
        assertEquals(false, connection.write(buffer))
        listener.close()
    }

    private suspend fun addresses(): List<InetAddress> = withContext(Dispatchers.IO) {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .filter { it is Inet4Address || !(it as Inet6Address).isLinkLocalAddress }
    }

    /** A connected socket by its word alone; it belongs to no connection. */
    private class SocketBetween(private val local: InetAddress, private val remote: InetAddress?) : Socket(null as SocketImpl?) {
        var closed = false
            private set

        override fun getLocalAddress(): InetAddress = local

        override fun getInetAddress(): InetAddress? = remote

        override fun close() {
            closed = true
        }
    }

    /** A listener on no port, to which [next] connects. */
    private class ServerOf(private val next: Socket, private val atAccept: () -> Unit = {}) : ServerSocket() {
        var closed = false
            private set

        override fun getLocalPort(): Int = 40_000

        override fun accept(): Socket = next.also { atAccept() }

        override fun close() {
            closed = true
            super.close()
        }
    }

    private companion object {
        val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    }
}
