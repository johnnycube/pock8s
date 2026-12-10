package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.pock8s.domain.testing.KotlinSource
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What is left on the sources of the gateway (`data-kube`) and its write channel (`data-kube-writes`) after step A3 of
 * M4-5. Which code can send a write is the compiler's (only this module has kube-kmp's writes artifact,
 * `checkCompileClasspaths`, canary `checkWriteFence`) and the bytecode's ([WriterBytecodeTest]: one writer, with a
 * [TicketCheck]); whether a write may leave is asked by kube-kmp right before each attempt ([KubeWriteChannelsTest]).
 * The scans of the names of the library's writes, of the statement before each call, of the waits in between and of the
 * standard actions' request builders are gone with A3 (design 4.3).
 */
class WritesArchitectureTest {
    private val sources: Map<String, String> = sourcesOf(File("src"), CHANNEL) + sourcesOf(File("../$GATEWAY/src"), GATEWAY)

    /**
     * Every main source file by its module and its path under [src], so a second `Exec.kt` in another package or module
     * is a file of its own and not the adapter (it would replace the adapter in a map keyed by the file's name alone).
     */
    private fun sourcesOf(src: File, module: String): Map<String, String> {
        val files = src.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.endsWith("Main") }
            .flatMap { set -> set.walkTopDown().filter { it.isFile && it.extension == "kt" } }
            .map { "$module/${it.relativeTo(src).invariantSeparatorsPath}" to it.readText() }
        assertEquals(files.size, files.map { it.first }.toSet().size, "every source file has its own key")
        return files.toMap()
    }

    /**
     * Only the channel's adapters and its check take a ticket's request or ask a ticket anything (M4-5, steps A2 and A3):
     * the gateway wires their ports into its sessions and holds no guard to check a ticket with.
     */
    @Test
    fun onlyTheChannelsAdaptersAndItsCheckUseATicket() {
        assertTrue(sources.keys.count { it.startsWith("$GATEWAY/") } > 15, "ran in ${File(".").absolutePath}")
        assertTrue(sources.keys.count { it.startsWith("$CHANNEL/") } > 5, "the channel's files: ${sources.keys}")
        for (module in listOf(GATEWAY, CHANNEL)) {
            assertTrue(sources.keys.any { it.startsWith("$module/jvmMain/") }, "every main source set is scanned: ${sources.keys}")
        }
        val using = sources.filterValues { TICKET_USE.containsMatchIn(code(it)) }.keys
        assertEquals(ADAPTERS + CHECK, using)
        listOf("ticket.takeSend()", "t.claim(guard)", "if (ticket.issuedBy(g)) 1", "x.stillAllowed()", "t.server.admits(s, n)")
            .plus(listOf("t.claimForTests()", "with(t) { takeSend() }", "val f = t::takeSend", "t.run { stillAllowed() }"))
            .plus(listOf("with(t.server) { admits(s, n) }", "val f = t.server::admits", "val f = WriteTicket::issuedBy"))
            .plus(listOf("t.sessionHolds()", "val f = t::sessionHolds"))
            .forEach { assertTrue(TICKET_USE.containsMatchIn(code(it)), it) }
    }

    /** The listener binds `127.0.0.1` and nothing else (spec, "Security model"); `PortForwardPortTest` connects to check it. */
    @Test
    fun thePortForwardAdapterListensOnIpv4LoopbackOnly() {
        val adapter = code(sources.getValue(PORT_FORWARD_ADAPTER))
        assertEquals(listOf("LoopbackAddress.IPV4"), Regex("""\bLoopbackAddress\s*\.\s*\w+""").findAll(adapter).map { it.value }.toList())
        assertEquals(1, Regex("""\bLocalPortForwardOptions\s*\(""").findAll(adapter).count(), "one set of options, with the address")
        assertTrue(Regex("""\baddress\s*=\s*LoopbackAddress\.IPV4\b""").containsMatchIn(adapter))
    }

    private companion object {
        const val CHANNEL = "data-kube-writes"
        const val GATEWAY = "data-kube"

        /** The channel's package under a source set. */
        const val PACKAGE = "kotlin/io/github/johnnycube/pock8s/data/kube/writes"
        const val WRITE_ADAPTER = "$CHANNEL/commonMain/$PACKAGE/Writes.kt"
        const val EXEC_ADAPTER = "$CHANNEL/commonMain/$PACKAGE/Exec.kt"
        const val PORT_FORWARD_ADAPTER = "$CHANNEL/jvmMain/$PACKAGE/PortForward.kt"
        val ADAPTERS = setOf(WRITE_ADAPTER, EXEC_ADAPTER, PORT_FORWARD_ADAPTER)

        /** [TicketCheck]: it asks the ticket for kube-kmp, right before each attempt, and takes nothing. */
        const val CHECK = "$CHANNEL/commonMain/$PACKAGE/TicketCheck.kt"

        /** A ticket asked or taken: what only the adapters and the check do. */
        val TICKET_USE = Regex(
            """(\.|::)\s*($TICKET_CALLS)\b|(?<![\w.:])($TICKET_CALLS)\s*\(|\bserver\s*(\.|::)\s*admits\b|(?<![\w.:])admits\s*\(""",
        )

        /** What a ticket answers or hands out; as a call, a bare call in a scope function, or a reference (N3). */
        const val TICKET_CALLS = "takeSend|claim|claimForTests|issuedBy|stillAllowed|sessionHolds"

        fun code(source: String): String = KotlinSource.code(source)
    }
}
