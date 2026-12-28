package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What a pod of the demo says to whatever a program on the device sends it. */
class DemoHttpTest {
    private fun reply(request: String, pod: String = "web-1") = DemoHttp.reply(request.encodeToByteArray(), pod, 8080, localPort = 40_000)

    private fun answer(request: String, pod: String = "web-1"): ByteArray =
        assertIs<DemoHttp.Reply.Answer>(reply(request, pod), request.take(60)).bytes

    private fun get(path: String, headers: String = "") = "GET $path HTTP/1.1\r\nHost: localhost:40000\r\n$headers\r\n"

    /** The whole answer, so that a header more or less is a decision: none for other origins, none that sets or clears anything. */
    @Test
    fun theStartPageIsFixed() {
        val body = """
            <!DOCTYPE html>
            <html lang="en">
            <head><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>Demo</title></head>
            <body>
            <h1>Demo</h1>
            <p>This page comes from pock8s's demo cluster. No server was contacted.</p>
            <p>Pod web-1, port 8080</p>
            </body>
            </html>
        """.trimIndent()
        val head = listOf(
            "HTTP/1.1 200 OK",
            "Content-Type: text/html; charset=utf-8",
            "Content-Length: ${body.length}",
            "Connection: close",
            "Cache-Control: no-store",
            "X-Content-Type-Options: nosniff",
            "Content-Security-Policy: default-src 'none'",
        ).joinToString("\r\n")
        assertEquals("$head\r\n\r\n$body", answer(get("/")).decodeToString())
        assertEquals("$head\r\n\r\n", answer("HEAD / HTTP/1.1\r\nHost: 127.0.0.1:40000\r\n\r\n").decodeToString())
    }

    /** Also what is not found says whose page it is, so that no check of a server takes it for a real one. */
    @Test
    fun everyOtherPathIsNotFoundAndSaysThatThisIsTheDemo() {
        for (path in listOf("/health", "/favicon.ico", "/index.html", "//", "/%00", "/a/../")) {
            val text = answer(get(path)).decodeToString()
            assertTrue(text.startsWith("HTTP/1.1 404 Not Found\r\nContent-Type: text/html; charset=utf-8\r\n"), path)
            assertTrue("This page comes from pock8s's demo cluster. No server was contacted." in text && "<title>Demo</title>" in text)
        }
        val head = answer("HEAD /health HTTP/1.0\r\n$HOST\r\n").decodeToString()
        assertTrue(head.startsWith("HTTP/1.1 404 ") && head.endsWith("\r\n\r\n"))
        assertContentEquals(answer(get("/a")), answer(get("/b")))
    }

    @Test
    fun nothingOfTheRequestIsInTheAnswer() {
        val plain = answer(get("/"))
        val secrets = "Cookie: session=s3cr3t\r\nAuthorization: Bearer s3cr3t\r\nOrigin: https://a.invalid\r\nX-Note: gr\u00fc\u00df\r\n"
        assertContentEquals(plain, answer(get("/", secrets)))
        assertContentEquals(plain, answer(get("/?q=${"a".repeat(6000)}")))
        assertContentEquals(plain, answer(get("/") + "and what comes after the head"))
    }

    @Test
    fun whatIsNoGetOrHeadIsClosedWithoutData() {
        val refused = listOf(
            "POST / HTTP/1.1\r\n$HOST\r\n", "OPTIONS / HTTP/1.1\r\n$HOST\r\n", "get / HTTP/1.1\r\n$HOST\r\n", "GET / HTTP/2\r\n$HOST\r\n",
            "GET /\r\n$HOST\r\n", "GET / a HTTP/1.1\r\n$HOST\r\n", "GET http://a.invalid/ HTTP/1.1\r\n$HOST\r\n",
            "CONNECT a.invalid:443 HTTP/1.1\r\n$HOST\r\n", "GET / HTTP/1.1\r\n${HOST}no header\r\n\r\n",
            "GET / HTTP/1.1\r\n$HOST : a\r\n\r\n", "GET /\ta HTTP/1.1\r\n$HOST\r\n", "GET / HTTP/1.1\r\n$HOST: a\r\n\r\n",
            "GET / HTTP/1.1\r\n${HOST}a: b\nc: d\r\n\r\n", "\u0016\u0003\u0001", "SSH-2.0-a\r\n", "\r\n\r\n",
        )
        for (request in refused) assertEquals(DemoHttp.Reply.Nothing, reply(request), request)
    }

    /**
     * Only who asks for this device by its loopback address and the forward's own port is answered. A web page whose name was made to
     * point at 127.0.0.1 sends its own name, and a browser sends one `Host` always; HTTP/1.0 without one is no browser, and gets nothing.
     */
    @Test
    fun onlyTheLoopbackNamesWithTheForwardsPortAreAnswered() {
        val page = answer(get("/"))
        for (host in listOf("Host: localhost:40000", "host:127.0.0.1:40000", "HOST: \tLocalHost:40000 ")) {
            for (version in listOf("HTTP/1.1", "HTTP/1.0")) {
                assertContentEquals(page, answer("GET / $version\r\nX-A: b\r\n$host\r\n\r\n"), "$host $version")
            }
        }
        val refused = listOf(
            "", "X-Host: localhost:40000\r\n", "Host:\r\n", "Host: localhost\r\n", "Host: 127.0.0.1\r\n", "Host: localhost:8080\r\n",
            "Host: rebound.invalid:40000\r\n", "Host: localhost.rebound.invalid:40000\r\n", "Host: a@localhost:40000\r\n",
            "Host: 127.0.0.2:40000\r\n", "Host: [::1]:40000\r\n", "Host: localhost:400000\r\n", "Host: localhost:40000, a.invalid\r\n",
            "${HOST}Host: rebound.invalid:40000\r\n", "$HOST$HOST",
        )
        for (headers in refused) {
            for (version in listOf("HTTP/1.1", "HTTP/1.0")) {
                assertEquals(DemoHttp.Reply.Nothing, reply("GET / $version\r\n$headers\r\n"), "$headers $version")
            }
        }
    }

    @Test
    fun aHeadMayComeInPiecesButHasALimit() {
        val whole = get("/")
        for (length in 0 until whole.length) assertEquals(DemoHttp.Reply.More, reply(whole.take(length)), "$length")
        fun sized(size: Int) = get("/", "X-Fill: ").let { it.dropLast(2) + "a".repeat(size - it.length - 2) + "\r\n\r\n" }
        assertEquals(DemoHttp.MAX_HEAD, sized(DemoHttp.MAX_HEAD).length)
        assertIs<DemoHttp.Reply.Answer>(reply(sized(DemoHttp.MAX_HEAD)))
        assertEquals(DemoHttp.Reply.Nothing, reply(sized(DemoHttp.MAX_HEAD + 1)))
        assertEquals(DemoHttp.Reply.More, reply(sized(DemoHttp.MAX_HEAD + 1).take(DemoHttp.MAX_HEAD - 1)))
        assertEquals(DemoHttp.Reply.Nothing, reply(sized(DemoHttp.MAX_HEAD + 1).take(DemoHttp.MAX_HEAD)))
    }

    /** The pod's name is the one text that is not fixed. */
    @Test
    fun aNameCannotBringMarkupIntoThePage() = runTest {
        val text = answer(get("/"), pod = "<script src=\"a\">'&").decodeToString()
        assertTrue("<p>Pod &lt;script src=&quot;a&quot;&gt;&#39;&amp;, port 8080</p>" in text)
        assertFalse("<script" in text)
        val names = DemoKit(this).session().table(GroupKind.POD).rows.map { it.ref.name }
        assertEquals(emptyList(), names.filterNot(Regex("[a-z0-9-]+")::matches))
    }

    private companion object {
        const val HOST = "Host: localhost:40000\r\n"
    }
}
