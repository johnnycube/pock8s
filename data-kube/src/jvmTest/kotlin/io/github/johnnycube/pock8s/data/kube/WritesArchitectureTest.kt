package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.domain.testing.KotlinSource
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The gateway's half of "no code path may bypass `ActionGuard`" (CONTRIBUTING.md), checked on the sources of every main
 * source set: `data-kube` is the only module that knows the client library (`checkModuleDependencies`), and inside it
 * only [KubeWritePort] (`Writes.kt`) names a write of the library.
 *
 * The scan matches the names, whatever the receiver and whatever the shape: `client.delete(…)`, an alias's
 * `kube.delete(…)`, `it.delete(…)` in a `let`, a bare `delete(…)` in `with(client) { … }`, a reference
 * `client::delete`, a backticked ``client.`delete`(…)``, a call inside a string template, an import alias of an
 * extension (its import names it). The few other uses of those names are listed one by one in [ALLOWED]: the access reviews, whose
 * `SelfSubject*Review` objects ask a question and are never stored, and names that are not the library's (the vault's
 * `delete`, the client and engine factories' `create`, a state flow's `update { … }`). A raw HTTP request around the
 * library is forbidden as well. The domain's `WriteGateArchitectureTest` shows that only the guard makes the tickets
 * [KubeWritePort] takes.
 */
class WritesArchitectureTest {
    private val sources: Map<String, String> = sourcesOf(File("src"))

    /**
     * Every main source file by its path under [src], so a second `Exec.kt` in another package is a file of its own and
     * not the adapter (it would replace the adapter in a map keyed by the file's name alone).
     */
    private fun sourcesOf(src: File): Map<String, String> {
        val files = src.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.endsWith("Main") }
            .flatMap { set -> set.walkTopDown().filter { it.isFile && it.extension == "kt" } }
            .map { it.relativeTo(src).invariantSeparatorsPath to it.readText() }
        assertEquals(files.size, files.map { it.first }.toSet().size, "every source file has its own key")
        return files.toMap()
    }

    @Test
    fun onlyTheWriteAdapterNamesAWriteOfTheLibrary() {
        assertTrue(sources.size > 15, "ran in ${File(".").absolutePath}")
        assertTrue(sources.keys.any { it.startsWith("jvmMain/") }, "every main source set is scanned: ${sources.keys}")
        assertEquals(emptyList(), offenders(sources.filterKeys { it != WRITE_ADAPTER && it != EXEC_ADAPTER }))
    }

    /**
     * The exec adapter (M5-3) names the library's `exec` and nothing else of [NAMES]; the write adapter names no exec.
     * So each of the two opens only what its own port's ticket carries.
     */
    @Test
    fun onlyTheExecAdapterOpensAnExec() {
        val exec = offenders(mapOf(EXEC_ADAPTER to sources.getValue(EXEC_ADAPTER)))
        assertTrue(exec.isNotEmpty(), "the exec adapter opens an exec")
        assertEquals(emptyList(), exec.filterNot { calledName(it) == "exec" })
        val writes = offenders(mapOf(WRITE_ADAPTER to sources.getValue(WRITE_ADAPTER)))
        assertEquals(emptyList(), writes.filter { calledName(it) in setOf("exec", "execAndCollect", "portForward") })
    }

    /**
     * The exec adapter opens the client after the claim, which takes time; it asks the ticket again right before the
     * upgrade request, with nothing that waits in between (M4-2 review M4).
     */
    @Test
    fun theExecAdapterAsksItsTicketRightBeforeTheUpgrade() {
        val adapter = code(sources.getValue(EXEC_ADAPTER))
        val exec = Regex("""\bclient\.exec\(""").findAll(adapter).toList()
        assertEquals(1, exec.size, "one upgrade")
        val asked = adapter.lastIndexOf("if (!ticket.stillAllowed())", exec.single().range.first)
        assertTrue(asked >= 0, "the ticket is asked before the upgrade")
        val between = adapter.substring(asked, exec.single().range.first)
        assertEquals(emptyList(), WAITS.findAll(between).map { it.value }.toList(), between)
    }

    @Test
    fun theExecAdapterClaimsItsTicketBeforeAnything() {
        val adapter = sources.getValue(EXEC_ADAPTER)
        val open = adapter.substringAfter("override suspend fun open(ticket: WriteTicket").lines().drop(1).first { it.isNotBlank() }
        assertTrue("ticket.claim() ?: return ExecOpening.TicketRefused" in open, open)
        assertEquals(1, Regex("""override\s+suspend\s+fun\s+open\b""").findAll(adapter).count())
    }

    @Test
    fun theScanCatchesEveryShapeOfAWrite() {
        val shapes = mapOf(
            "direct" to "suspend fun a() { holder.get().delete(ref, DeleteOptions()) }",
            "alias" to "suspend fun a() { val kube = holder.get(); kube.delete(ref) }",
            "with" to "suspend fun a() { with(holder.get()) { delete(ref) } }",
            "let" to "suspend fun a() { holder.get().let { it.patch(ref, p) } }",
            "reference" to "suspend fun a() { val remove = holder.get()::delete\n remove(ref) }",
            "exec" to "suspend fun a() { client.execAndCollect(pod, options) }",
            "exec session" to "suspend fun a() { holder.get().exec(pod, options) { it.write(bytes) } }",
            "port-forward" to "suspend fun a() { client.portForward(pod, options) { it.read() } }",
            "apply" to "suspend fun a() { client.serverSideApply(ref, obj) }",
            "update" to "suspend fun a() { client.update(ref, obj) }",
            "collection" to "suspend fun a() { client.deleteCollection(ref) }",
            "create" to "suspend fun a() { holder.get().create(PODS.inNamespace(ns), pod) }",
            "ktor" to "import io.ktor.client.request.post\nsuspend fun a() { http.post(url) }",
            "imported extension" to "import io.github.johnnycube.kubekmp.client.serverSideApply\nfun a() = Unit",
            "aliased extension" to "import io.github.johnnycube.kubekmp.client.serverSideApply as ssa\nsuspend fun a() { client.ssa(r, o) }",
            "template" to "suspend fun a() = \"gone: \${holder.get().delete(ref, DeleteOptions())}\"",
            "raw template" to "suspend fun a() = \"\"\"\${client.patch(ref, p)}\"\"\"",
            "bare in template" to "suspend fun a() = with(client) { \"\${delete(ref)}\" }",
            "backticks" to "suspend fun a() { holder.get().`delete`(ref, DeleteOptions()) }",
            "backticked reference" to "suspend fun a() { val remove = holder.get()::`delete`\n remove(ref) }",
            "backticked bare" to "suspend fun a() { with(holder.get()) { `delete`(ref) } }",
        )
        shapes.forEach { (shape, text) -> assertTrue(offenders(mapOf("commonMain/Sneaky.kt" to text)).isNotEmpty(), shape) }

        // A file named like an adapter in another package is not the adapter.
        val src = createTempDirectory("writes-scan").toFile()
        try {
            File(src, EXEC_ADAPTER).apply { parentFile.mkdirs() }.writeText(sources.getValue(EXEC_ADAPTER))
            File(src, "commonMain/$PACKAGE/sneak/Exec.kt").apply { parentFile.mkdirs() }
                .writeText("suspend fun shell() { holder.get().exec(pod, options) { it.write(bytes) } }")
            val scanned = sourcesOf(src)
            assertEquals(2, scanned.size, scanned.keys.toString())
            assertEquals(
                listOf("commonMain/$PACKAGE/sneak/Exec.kt: .exec"),
                offenders(scanned.filterKeys { it != WRITE_ADAPTER && it != EXEC_ADAPTER }),
            )
        } finally {
            src.deleteRecursively()
        }
    }

    @Test
    fun theWriteAdapterClaimsItsTicketBeforeAnything() {
        val adapter = sources.getValue(WRITE_ADAPTER)
        val send = adapter.substringAfter("override suspend fun send(ticket: WriteTicket)").lines().drop(1).first { it.isNotBlank() }
        assertTrue("ticket.claim() ?: return WriteResult.TicketRefused" in send, send)
        // Every library call in the adapter sits in a function that only `send` reaches, after the claim.
        assertEquals(1, Regex("""override\s+suspend\s+fun""").findAll(adapter).count())
    }

    /** The name an offender calls: `.exec` and `exec(` give `exec`. */
    private fun calledName(offender: String): String = Regex("""\w+""").findAll(offender.substringAfter(": ")).last().value

    /**
     * The reads before a write (discovery, the CronJob of a run now, the Deployment and ReplicaSet of an undo, the object
     * of a delete) take time after the claim, so every write of the adapter sits in the lambda of `write(ticket, …)`,
     * whose first line asks the ticket again without claiming it: a lock or a closed window during a read sends nothing
     * (M4-2 review M4).
     */
    @Test
    fun everyWriteOfTheAdapterAsksItsTicketRightBefore() {
        val adapter = code(sources.getValue(WRITE_ADAPTER))
        val helper = adapter.substringAfter("private suspend fun write(ticket: WriteTicket").substringAfter("{\n")
            .lines().first { it.isNotBlank() }
        assertTrue("if (!ticket.stillAllowed()) return WriteResult.TicketRefused" in helper, helper)
        val writes = WRITE.findAll(adapter).toList()
        assertTrue(writes.size >= 5, "the adapter's writes: ${writes.map { it.value }}")
        assertEquals(emptyList(), writes.filterNot { insideAWrite(adapter, it.range.first) }.map { it.value.trim() })
    }

    @Test
    fun theTicketScanSeesAWriteOutsideItsLambda() {
        val outside = listOf(
            "suspend fun a() { val got = read(type, ref)\n holder.get().create(jobs, job) }",
            "suspend fun a() { write(ticket, subject) { client -> WriteResult.Accepted() }\n client.patch(target, p) }",
            "private suspend fun write(ticket: WriteTicket, s: S) {\n holder.get().delete(ref) }",
        )
        for (text in outside) {
            val code = code(text)
            val write = WRITE.findAll(code).toList()
            assertTrue(write.isNotEmpty() && write.any { !insideAWrite(code, it.range.first) }, text)
        }
        val inside = code("suspend fun a() = write(ticket, subject(\"patch\", t, r, n)) { client ->\n client.patch(target, p)\n }")
        assertTrue(WRITE.findAll(inside).all { insideAWrite(inside, it.range.first) })
    }

    /**
     * A standard action's request is written from the change the guard accepted in the shape of its reviewed row
     * (spec, "The standard actions"), by the adapter and the pure [StandardPatches] it calls; nothing else in the
     * gateway reads a change, so no second path turns one into a request.
     */
    @Test
    fun onlyTheWriteAdapterAndItsRequestBuildersReadAStandardChange() {
        // With the imports: an imported `StandardChange.Restart` or an alias names it there only.
        val readers = sources.filterValues { CHANGE.containsMatchIn(KotlinSource.code(it)) }.keys
        assertEquals(setOf(WRITE_ADAPTER, REQUEST_BUILDERS), readers)
    }

    /** The request builders only build: they hold no client and suspend for nothing, so all they make goes through [KubeWritePort]. */
    @Test
    fun theRequestBuildersHoldNoClient() {
        for (file in listOf(REQUEST_BUILDERS, ROLLOUTS)) {
            val found = CLIENT.findAll(code(sources.getValue(file))).map { it.value }.toList()
            assertEquals(emptyList(), found, file)
        }
    }

    @Test
    fun theStandardActionScansSeeEveryShape() {
        val changes = listOf(
            "fun a(c: StandardChange) = c",
            "import io.github.johnnycube.pock8s.domain.guard.StandardChange.Restart",
            "val x = \"\${(request.change as StandardChange.Paused).paused}\"",
            "import io.github.johnnycube.pock8s.domain.guard.StandardChange as Sc",
            "import io.github.johnnycube.pock8s.domain.guard.*",
            // The review's breach file: a second data-kube file that reads the change without naming its type.
            "internal fun changeOf(request: ActionRequest): Any? = request.change",
            "val c = request?.change",
        )
        changes.forEach { assertTrue(CHANGE.containsMatchIn(KotlinSource.code(it)), it) }
        val clients = listOf(
            "fun a(holder: ClientHolder) = holder",
            "suspend fun a() = Unit",
            "fun a(client: KubeClient) = client",
            "val k = holder.get()",
        )
        clients.forEach { assertTrue(CLIENT.containsMatchIn(code(it)), it) }
        // What the builders do today: they name the patch types and the delete options of the library, not a client.
        listOf("Patch.StrategicMerge(body)", "DeleteOptions(propagationPolicy = p)", "fun job(cronJob: KubeObject)")
            .forEach { assertTrue(!CLIENT.containsMatchIn(code(it)), it) }
    }

    /** Whether [at] lies in the lambda of a call `write(ticket, …) { … }` (not in the declaration of `write`). */
    private fun insideAWrite(code: String, at: Int): Boolean = WRITE_CALL.findAll(code).any { call ->
        var index = call.range.last + 1
        var parens = 1
        while (index < code.length && parens > 0) {
            if (code[index] == '(') parens++
            if (code[index] == ')') parens--
            index++
        }
        val open = code.indexOf('{', index)
        if (open < 0 || code.substring(index, open).isNotBlank() || at < open) return@any false
        var depth = 0
        for (position in open until at) {
            if (code[position] == '{') depth++
            if (code[position] == '}') depth--
            if (depth == 0) return@any false
        }
        true
    }

    private fun offenders(files: Map<String, String>): List<String> = files.flatMap { (file, text) ->
        val code = code(text)
        // An allowed use covers the whole match, so a write next to an allowed one is still found.
        val allowed = ALLOWED.flatMap { it.findAll(code).map { use -> use.range } }
        val writes = WRITE.findAll(code).filterNot { match ->
            val name = match.groupValues[2].ifEmpty { match.groupValues[4] }
            allowed.any { match.range.first >= it.first && match.range.last <= it.last } ||
                (name == "update" && LAMBDA_AFTER.matchesAt(code, match.range.last + 1))
        }.map { "$file: ${it.value.trim()}" }
        val raw = RAW_HTTP.findAll(code).map { "$file: ${it.value}" }
        (writes + raw).toList()
    }

    private companion object {
        /** The gateway's package under a source set. */
        const val PACKAGE = "kotlin/io/github/johnnycube/pock8s/data/kube"
        const val WRITE_ADAPTER = "commonMain/$PACKAGE/Writes.kt"
        const val EXEC_ADAPTER = "commonMain/$PACKAGE/Exec.kt"
                const val REQUEST_BUILDERS = "commonMain/$PACKAGE/StandardPatches.kt"
        const val ROLLOUTS = "commonMain/$PACKAGE/Rollouts.kt"

        /**
         * The type, a read of a request's `change` (M4-2 review M2: `request.change` passed on untyped), or a wildcard
         * import of the guard's package, which would bring it in unnamed.
         */
        val CHANGE = Regex("""\bStandardChange\b|\.change\b|import\s+io\.github\.johnnycube\.pock8s\.domain\.guard\.\*""")

        /** What could wait between the ticket's last check and the request: a suspending call or a read. */
        val WAITS = Regex("""\b(await\w*|delay|withTimeout\w*|first|get|receive|join|launch|async)\b""")

        /** A call of the adapter's ticket-checking `write`; `fun write(` is its declaration. */
        val WRITE_CALL = Regex("""(?<!fun )\bwrite\(ticket\b""")

        /** A client, its holder, or a call that could wait on one. */
        val CLIENT = Regex("""\b(ClientHolder|KubeClient|holder|suspend)\b""")

        /**
         * The library's writes, members and extensions. Ktor's `post` or `put` are too common as names (a JSON builder's
         * `put`); a raw request needs Ktor's request package or its client, which [RAW_HTTP] forbids.
         */
        const val NAMES = "create|update|patch|delete|deleteCollection|serverSideApply|exec|execAndCollect|portForward"

        /** A member call or reference (`.name`, `::name`), or a bare call (`name(`, `name {`) as inside `with`. */
        val WRITE = Regex("""(\.|::)\s*($NAMES)\b|(?<![\w.:])()($NAMES)\s*[({]""")

        val LAMBDA_AFTER = Regex("""\s*\{""")

        val ALLOWED = listOf(
            Regex("""holder\.get\(\)\.create\(SELF_SUBJECT_(RULES_|ACCESS_)?REVIEWS\.clusterWide\(\)"""),
            Regex("""\bKubeClients\.create\("""),
            Regex("""\bfactory\.create\(spec\)"""),
            Regex("""\bvault\.delete\("""),
        )

        val RAW_HTTP = Regex("""\bio\.ktor\.client\.(request|statement|call)\b|\bio\.ktor\.http\.HttpMethod\b|\bHttpClient\b""")

        /**
         * The code as [KotlinSource] reads it (no comments, no string contents but the code of templates, no
         * backticks), without function declarations and the imports of other libraries, so a KDoc, a message,
         * `fun create(…)` or `import kotlinx.coroutines.flow.update` does not count as a call. Imports of the client
         * library stay: importing a write extension is a write, under an alias too.
         */
        fun code(source: String): String = KotlinSource.code(source)
            .lines()
            .filterNot { it.trimStart().startsWith("import ") && "io.github.johnnycube.kubekmp" !in it && "io.ktor" !in it }
            .joinToString("\n")
            .replace(Regex("""\bfun\s+(<[^>]*>\s*)?([\w.]+\.)?($NAMES)\b"""), "fun declared")
    }
}
