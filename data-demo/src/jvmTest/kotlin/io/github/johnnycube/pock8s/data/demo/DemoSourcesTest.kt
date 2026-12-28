package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.testing.KotlinSource
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the module may be made of. It compiles for the JVM alone, so the compiler would take a class of `java` in its common code
 * too; this scan is what keeps it out, and with it every way to a socket or a file.
 */
class DemoSourcesTest {
    private val sources = File("src")
    private val files = sources.resolve("commonMain").walkTopDown().filter { it.isFile }.toList()
    private val texts = files.associate { it.name to it.readText() }

    private fun found(pattern: Regex, allowed: (String) -> Boolean = { false }): List<String> =
        texts.flatMap { (file, text) -> pattern.findAll(text).map { it.value }.filterNot(allowed).map { "$file: $it" }.toList() }

    @Test
    fun theMainCodeIsCommonKotlinAlone() {
        assertTrue(files.size >= 12, "ran in ${File(".").absolutePath}")
        assertEquals(setOf("commonMain", "jvmTest"), sources.list()!!.toSet())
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

    /** Times follow the clock, so the demo does not get old. */
    @Test
    fun noDateIsWrittenDown() {
        assertEquals(emptyList(), found(Regex("""\b(19|20)\d\d-\d\d|Instant\.(parse|fromEpoch\w*)|Clock\.System""")))
    }

    /** Only what the RFCs keep for documentation (5737, 3849, 7042), and hosts that never resolve (6761). */
    @Test
    fun everyAddressIsOneOfTheDocumentations() {
        val ipv4 = found(Regex("""\b\d{1,3}\.\d{1,3}\.\d{1,3}\.""")) { it in setOf("192.0.2.", "198.51.100.", "203.0.113.") }
        assertEquals(emptyList(), ipv4)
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

        /** And the package of the one import from it ([ALLOWED]). */
        val NO_HOSTS = KUBERNETES_NAMES + "kotlin.io"
        val IMPORT = Regex("""(?m)^import (\S+)""")

        /** Base64 is the one thing of `kotlin.io` that reads and writes nothing: Helm keeps a release in it. */
        val ALLOWED = listOf("io.github.johnnycube.pock8s.domain.", "kotlin.time.", "kotlinx.coroutines.", "kotlin.io.encoding.Base64")
        val REACHES_OUT = Regex(
            """(?<![\w.])(java|javax|android|androidx|sun|jdk|kotlin\.io(?!\.encoding\.Base64\b)|kotlin\.jvm)\.|\.java\b|\bjavaClass\b|""" +
                """(?<![\w.])(Class|ClassLoader|ModuleLayer|Process(Builder|Handle)?|Runtime|System|Thread)\b|""" +
                """\bprintln\(|\b(expect|external)\s+fun\b""",
        )
    }
}
