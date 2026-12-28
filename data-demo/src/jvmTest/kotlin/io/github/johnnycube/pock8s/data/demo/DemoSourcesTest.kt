package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.testing.KotlinSource
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * What the module may be made of. It compiles for the JVM alone, so the compiler would take a class of `java` in its common code
 * too; this scan is what keeps it out, and with it every way to a socket or a file.
 *
 * One file is apart, the only one of `jvmMain`: it listens on the loopback address for a port-forward. It is held to a literal list of
 * what it may name, so it can do nothing else: no other address, no way out, no lookup of a name.
 */
class DemoSourcesTest {
    private val sources = File("src")
    private val files = sources.resolve("commonMain").walkTopDown().filter { it.isFile }.toList()
    private val texts = files.associate { it.path() to it.readText() }
    private val platform = sources.resolve("jvmMain").walkTopDown().filter { it.isFile }.toList()
    private val listener = platform.first().readText()

    /** Below `src`, so that two files of one name in two folders are two. */
    private fun File.path() = relativeTo(sources).invariantSeparatorsPath

    /** In all main code, the listener's file included. */
    private fun found(pattern: Regex, allowed: (String) -> Boolean = { false }): List<String> =
        (texts + (LISTENER_FILE to listener)).flatMap { (file, text) ->
            pattern.findAll(text).map { it.value }.filterNot(allowed).map { "$file: $it" }.toList()
        }

    @Test
    fun theMainCodeIsCommonKotlinAndOneListener() {
        assertTrue(files.size >= 12, "ran in ${File(".").absolutePath}")
        assertEquals(setOf("commonMain", "jvmMain", "jvmTest"), sources.list()!!.toSet())
        assertEquals(listOf(LISTENER_FILE), platform.map { it.path() })
        assertEquals(files.size, texts.size)
        assertTrue(texts.keys.all { it.startsWith("commonMain/kotlin/") }, "${texts.keys}")
        assertEquals(setOf("kt"), files.map { it.extension }.toSet())
    }

    @Test
    fun itImportsTheDomainAndTheLanguageOnly() {
        val imports = texts.flatMap { (file, text) -> IMPORT.findAll(text).map { file to it.groupValues[1] }.toList() }
        assertTrue(imports.size > 50)
        assertEquals(emptyList(), imports.filterNot { (_, name) -> ALLOWED.any(name::startsWith) })
        // Nor by its full name in the code, nor through the class of an object, which leads to its loader and further.
        val code = texts.mapValues { KotlinSource.code(it.value) }
        assertEquals(emptyList(), code.filterValues { REACHES_OUT.containsMatchIn(it) }.keys.toList())
        listOf("java.net.Socket(a, 1)", "val s = javax.net.SocketFactory.getDefault()", "x::class.java", "android.net.Uri.EMPTY")
            // Kotlin knows the names of java.lang without an import.
            .plus(listOf("Class.forName(a)", "ClassLoader.getSystemClassLoader()", "Thread { }.start()", "ModuleLayer.boot()"))
            .plus(listOf("ProcessBuilder(a).start()", "ProcessHandle.current()", "Runtime.getRuntime().exec(a)", "System.getenv(a)"))
            .plus(listOf("kotlin.io.encoding.x()", "kotlin.io.path.Path(a)"))
            .plus(listOf("x.javaClass", "kotlin.io.println(1)", "println(1)", "expect fun open()", "external fun open()"))
            .forEach { assertTrue(REACHES_OUT.containsMatchIn(it), it) }
    }

    @Test
    fun theOneListenerFileCanOnlyListenOnLoopback() {
        assertEquals(emptyList(), widened(listener))
        // The control: each of these, put into the file, is found.
        val inside = "    private const val BACKLOG = 16\n"
        val words = listOf(
            "Socket(a, 1)", "s.connect(a)", "s::connect", "s.bind(a)", "s::bind", "InetAddress.getByName(a)",
            "InetAddress.getAllByName(a)", "InetAddress.getLocalHost()", "InetAddress.getLoopbackAddress()", "a.hostName",
            "a.getHostName()", "a.canonicalHostName", "a.isReachable(1)", "NetworkInterface.x()", "\${localhost}",
            "DatagramSocket()", "SocketFactory.x()", "Socket.setSocketImplFactory(f)", "ServerSocket.setSocketFactory(f)",
            "x.sslContext", "s.channel", "URL(a).openStream()", "URI(a)", "java.net.URL(a).openStream()",
            "java.net.http.HttpClient.newHttpClient()", "java.nio.channels.SocketChannel.open()", "ServerSocket(1)",
            "ServerSocket()", "::ServerSocket", "::Socket", "InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0))",
            "with(InetAddress) { getByAddress(b) }", "val LOOPBACK: InetAddress? = null", "val BACKLOG = 1", "System.getenv(a)",
            "x::class.java", "Class.forName(a)",
        )
        val planted = words.map { listener.replace(inside, "$inside    fun planted() { $it }\n") } +
            listOf("java.net.URL", "java.net.Socket as Plain", "java.nio.channels.SocketChannel", "javax.net.ssl.SSLSocketFactory").map {
                listener.replace("import java.net.Socket\n", "import java.net.Socket\nimport $it\n")
            } + listOf(
                listener.replace("byteArrayOf(127, 0, 0, 1)", "byteArrayOf(0, 0, 0, 0)"),
                listener.replace("ServerSocket(port, BACKLOG, LOOPBACK)", "ServerSocket(port, BACKLOG)"),
                listener.replace("ServerSocket(port, BACKLOG, LOOPBACK)", "ServerSocket(port, BACKLOG, null)"),
                listener.replace("accepted.localAddress == LOOPBACK && ", ""),
                listener.replace(" && accepted.inetAddress?.isLoopbackAddress == true", ""),
                listener.replace("port in 1024..65535", "port >= 0"),
                "$listener\ntypealias Plain = Socket\n",
            )
        for ((index, text) in planted.withIndex()) {
            assertNotEquals(listener, text, "planted $index")
            assertNotEquals(emptyList(), widened(text), "planted $index: ${words.getOrNull(index)}")
        }
    }

    /** What the listener's file, as [text], has beyond a listener on the loopback address. */
    private fun widened(text: String): List<String> {
        val code = KotlinSource.code(text)
        val body = code.lines().filterNot { it.startsWith("import ") }.joinToString("\n")
        val imports = code.lines().filter { it.startsWith("import ") }.map { it.removePrefix("import ") }
        val pinned = LISTENER_LINES.filter { line -> code.lines().count { it.trim() == line } != 1 }
        val counted = LISTENER_COUNTS.filter { (pattern, count) -> Regex(pattern).findAll(body).count() != count }.keys
        val named = (REACHES_OUT.findAll(body) + WIDER.findAll(body)).map { it.value }
        return (imports - LISTENER_IMPORTS) + (LISTENER_IMPORTS - imports.toSet()) + pinned + counted + named
    }

    /** Times follow the clock, so the demo does not get old. */
    @Test
    fun noDateIsWrittenDown() {
        assertEquals(emptyList(), found(Regex("""\b(19|20)\d\d-\d\d|Instant\.(parse|fromEpoch\w*)|Clock\.System""")))
    }

    /** Only what the RFCs keep for documentation (5737, 3849, 7042), and hosts that never resolve (6761). */
    @Test
    fun everyAddressIsOneOfTheDocumentations() {
        val ipv4 = found(Regex("""\b\d{1,3}\.\d{1,3}\.\d{1,3}\.""")) { it in setOf("192.0.2.", "198.51.100.", "203.0.113.") }
        // The device's own loopback, only as the name a forward is asked by.
        assertEquals(listOf("commonMain/kotlin/io/github/johnnycube/pock8s/data/demo/DemoHttp.kt: 127.0.0."), ipv4)
        assertEquals(emptyList(), found(Regex("""\b20[0-9a-f]{2}:[0-9a-f]+""")) { it == "2001:db8" })
        assertEquals(emptyList(), found(Regex("""\b([0-9a-f]{2}:){5}""")) { it == "00:00:5e:00:53:" })
        assertEquals(emptyList(), found(Regex("""[\w-]+\.(com|org|net|io|dev|local|lan|home|example|test)\b""")) { it in NO_HOSTS })
        assertTrue(texts.values.any { ".pock8s.invalid" in it })
    }

    @Test
    fun noKeyIsInIt() {
        assertEquals(emptyList(), found(Regex("PRIVATE KEY|BEGIN (?!CERTIFICATE-----)[A-Z ]+|LS0tLS1")))
    }

    private companion object {
        /**
         * Kubernetes' own label prefix and API groups, that of cert-manager, and the domain every cluster gives its services. None of
         * them is a server.
         */
        val KUBERNETES_NAMES = setOf("kubernetes.io", "k8s.io", "cert-manager.io", "cluster.local")

        /** And the packages of the imports ([ALLOWED], [LISTENER_IMPORTS]). */
        val NO_HOSTS = KUBERNETES_NAMES + setOf("kotlin.io", "java.io", "java.net")
        val IMPORT = Regex("""(?m)^import (\S+)""")

        /** Base64 is the one thing of `kotlin.io` that reads and writes nothing: Helm keeps a release in it. */
        val ALLOWED = listOf("io.github.johnnycube.pock8s.domain.", "kotlin.time.", "kotlinx.coroutines.", "kotlin.io.encoding.Base64")
        val REACHES_OUT = Regex(
            """(?<![\w.])(java|javax|android|androidx|sun|jdk|kotlin\.io(?!\.encoding\.Base64\b)|kotlin\.jvm)\.|\.java\b|\bjavaClass\b|""" +
                """(?<![\w.])(Class|ClassLoader|ModuleLayer|Process(Builder|Handle)?|Runtime|System|Thread)\b|""" +
                """\bprintln\(|\b(expect|external)\s+fun\b""",
        )

        const val LISTENER_FILE = "jvmMain/kotlin/io/github/johnnycube/pock8s/data/demo/SystemLoopbackListeners.kt"
        val LISTENER_IMPORTS = listOf(
            "io.github.johnnycube.pock8s.data.demo.LoopbackListeners.Listening",
            "kotlinx.coroutines.CancellationException",
            "kotlinx.coroutines.CoroutineDispatcher",
            "kotlinx.coroutines.Dispatchers",
            "kotlinx.coroutines.async",
            "kotlinx.coroutines.coroutineScope",
            "java.io.IOException",
            "java.net.InetAddress",
            "java.net.ServerSocket",
            "java.net.Socket",
        )

        /** The lines that decide where it listens and what it accepts, each there once. */
        val LISTENER_LINES = listOf(
            "private val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))",
            "private const val BACKLOG = 16",
            "require(port == 0 || port in 1024..65535) { \"\" port  }",
            "Listening.Started(SystemListener(ServerSocket(port, BACKLOG, LOOPBACK)))",
            "accepted.localAddress == LOOPBACK && accepted.inetAddress?.isLoopbackAddress == true",
            "if (SystemLoopbackListeners.isLocal(socket)) return SystemConnection(socket, io)",
        )

        /** And no second use of what they are made of. */
        val LISTENER_COUNTS = mapOf(
            """\bLOOPBACK\b""" to 3,
            """\bBACKLOG\b""" to 2,
            """\bServerSocket\s*\(""" to 1,
            """\bInetAddress\b""" to 2,
            """getByAddress""" to 1,
            """\bSystemConnection\s*\(""" to 2,
        )

        /** Another socket, a lookup, a probe or a way out, also by a class whose import is allowed. */
        val WIDER = Regex(
            """(?<!Server)Socket\s*\(|::\s*(Server)?Socket\b|connect|\bbind\b|getByName|getAllByName|getLocalHost|getLoopbackAddress|""" +
                """hostName|HostName|isReachable|NetworkInterface|localhost|Datagram|SocketFactory|setSocket|ssl|channel|URL|URI|\btypealias\b""",
        )
    }
}
