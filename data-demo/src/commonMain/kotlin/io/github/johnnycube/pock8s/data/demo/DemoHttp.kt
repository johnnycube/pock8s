package io.github.johnnycube.pock8s.data.demo

/**
 * What a pod of the demo answers to a browser: a small fixed page that says that it is the demo's, whatever was asked. Nothing of the
 * request is repeated, kept or logged, and the answer sets nothing in the browser: a real forward may have used the same local
 * address before, and what the browser keeps for it stays as it is.
 *
 * Only a well-formed `GET` or `HEAD` gets an answer, and only one that asks for this device by its loopback address: a web page whose
 * own name was made to point here sends that name in `Host`. Everything else is closed without data.
 */
internal object DemoHttp {
    /** The most bytes a request's head may have. */
    const val MAX_HEAD = 8 * 1024

    sealed interface Reply {
        /** The head goes on. */
        data object More : Reply

        /** Close without data. */
        data object Nothing : Reply

        class Answer(val bytes: ByteArray) : Reply
    }

    /** What to do after the first [received] bytes of a connection to [port] of [pod], which came in on [localPort] of this device. */
    fun reply(received: ByteArray, pod: String, port: Int, localPort: Int): Reply {
        // One character for each byte.
        val text = CharArray(received.size) { (received[it].toInt() and 0xFF).toChar() }.concatToString()
        if (METHODS.none { text.startsWith(it) || it.startsWith(text) }) return Reply.Nothing
        val end = text.indexOf("\r\n\r\n")
        if (end < 0 && received.size < MAX_HEAD) return Reply.More
        if (end < 0 || end + 4 > MAX_HEAD) return Reply.Nothing
        val lines = text.substring(0, end).split("\r\n")
        val asked = lines.first().split(' ')
        val isWellFormed = asked.size == 3 && asked[1].none { it < ' ' } && asked[2] in VERSIONS && lines.drop(1).all(::isHeader)
        if (!isWellFormed || !isForThisDevice(lines.drop(1), localPort)) return Reply.Nothing
        return Reply.Answer(answer(isFound = asked[1].substringBefore('?') == "/", hasBody = asked[0] == "GET", pod, port))
    }

    /** A name without spaces, a colon and a value, on one line. */
    private fun isHeader(line: String): Boolean {
        val colon = line.indexOf(':')
        return colon > 0 && line.substring(0, colon).none { it <= ' ' } && line.none { it == '\r' || it == '\n' }
    }

    /** Whether the one `Host` among [headers] is this listener's. A request of HTTP/1.0 may leave it out, and gets no answer then. */
    private fun isForThisDevice(headers: List<String>, localPort: Int): Boolean {
        val hosts = headers.filter { it.substringBefore(':').equals("Host", ignoreCase = true) }
        val host = hosts.singleOrNull()?.substringAfter(':')?.trim(' ', '\t')
        return LOOPBACK_NAMES.any { "$it:$localPort".equals(host, ignoreCase = true) }
    }

    private fun answer(isFound: Boolean, hasBody: Boolean, pod: String, port: Int): ByteArray {
        val title = if (isFound) "Demo" else "Demo: page not found"
        val body = """
            <!DOCTYPE html>
            <html lang="en">
            <head><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>Demo</title></head>
            <body>
            <h1>$title</h1>
            <p>This page comes from pock8s's demo cluster. No server was contacted.</p>
            <p>Pod ${escaped(pod)}, port $port</p>
            </body>
            </html>
        """.trimIndent().encodeToByteArray()
        val head = listOf(
            if (isFound) "HTTP/1.1 200 OK" else "HTTP/1.1 404 Not Found",
            "Content-Type: text/html; charset=utf-8",
            "Content-Length: ${body.size}",
            "Connection: close",
            "Cache-Control: no-store",
            "X-Content-Type-Options: nosniff",
            "Content-Security-Policy: default-src 'none'",
        ).joinToString("") { "$it\r\n" } + "\r\n"
        return if (hasBody) head.encodeToByteArray() + body else head.encodeToByteArray()
    }

    private fun escaped(text: String): String = buildString {
        for (char in text) append(ENTITIES[char] ?: char)
    }

    private val ENTITIES = mapOf('&' to "&amp;", '<' to "&lt;", '>' to "&gt;", '"' to "&quot;", '\'' to "&#39;")

    /** How a request begins that may get an answer: with its method, and a path. */
    private val METHODS = listOf("GET /", "HEAD /")
    private val LOOPBACK_NAMES = listOf("127.0.0.1", "localhost")
    private val VERSIONS = setOf("HTTP/1.0", "HTTP/1.1")
}
