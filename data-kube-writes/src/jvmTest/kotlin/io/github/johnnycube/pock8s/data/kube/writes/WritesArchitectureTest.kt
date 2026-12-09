package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.pock8s.domain.testing.KotlinSource
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The gateway's half of "no code path may bypass `ActionGuard`" (the repository guide), checked on the sources of every
 * main source set of the gateway (`data-kube`) and its write channel (`data-kube-writes`), the only modules that know the
 * client library (`checkModuleDependencies`): only the channel's [KubeWritePort] (`Writes.kt`) names a write of the
 * library, its [KubeExecPort] (`Exec.kt`) its exec and its [KubePortForwardPort] (`PortForward.kt`) its port-forward.
 * The gateway names none (M4-5, step A2).
 *
 * The scan matches the names, whatever the receiver and whatever the shape: `client.delete(…)`, an alias's
 * `kube.delete(…)`, `it.delete(…)` in a `let`, a bare `delete(…)` in `with(client) { … }`, a reference
 * `client::delete`, a backticked ``client.`delete`(…)``, a call inside a string template, an import alias of an
 * extension (its import names it). The few other uses of those names are listed one by one in [ALLOWED]: the access reviews, whose
 * `SelfSubject*Review` objects ask a question and are never stored, and names that are not the library's (the vault's
 * `delete`, the client and engine factories' `create`, a state flow's `update { … }`). A raw HTTP request around the
 * library is the domain's `theGatewaysNameOnlyTheAllowedPackages`: the gateways name no request API. The domain's
 * `WriteGateArchitectureTest` shows that only the guard makes the tickets [KubeWritePort] takes.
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

    @Test
    fun onlyTheWriteAdapterNamesAWriteOfTheLibrary() {
        assertTrue(sources.keys.count { it.startsWith("$GATEWAY/") } > 15, "ran in ${File(".").absolutePath}")
        assertTrue(sources.keys.count { it.startsWith("$CHANNEL/") } > 5, "the channel's files: ${sources.keys}")
        for (module in listOf(GATEWAY, CHANNEL)) {
            assertTrue(sources.keys.any { it.startsWith("$module/jvmMain/") }, "every main source set is scanned: ${sources.keys}")
        }
        assertEquals(emptyList(), offenders(sources.filterKeys { it !in ADAPTERS }))
    }

    /**
     * Only the channel's adapters take a ticket's request or ask a ticket anything (M4-5, step A2): the gateway wires
     * their ports into its sessions and holds no guard to check a ticket with.
     */
    @Test
    fun onlyTheChannelsAdaptersUseATicket() {
        val using = sources.filterValues { TICKET_USE.containsMatchIn(code(it)) }.keys
        assertEquals(ADAPTERS, using)
        listOf("ticket.takeSend()", "t.claim(guard)", "if (ticket.issuedBy(g)) 1", "x.stillAllowed()", "t.server.admits(s, n)")
            .plus(listOf("t.claimForTests()", "with(t) { takeSend() }", "val f = t::takeSend", "t.run { stillAllowed() }"))
            .plus(listOf("with(t.server) { admits(s, n) }", "val f = t.server::admits", "val f = WriteTicket::issuedBy"))
            .forEach { assertTrue(TICKET_USE.containsMatchIn(code(it)), it) }
    }

    /**
     * Every adapter compares the server of the client it is about to send on with the ticket's confirmed server (M4-5),
     * after it got the client and before the request; the write adapter in its `write` helper, between getting the
     * client and the last look at the ticket.
     */
    @Test
    fun everyAdapterComparesTheClientsServerWithTheTickets() {
        for (adapter in ADAPTERS) {
            val text = code(sources.getValue(adapter))
            val compared = SERVER_CHECK.findAll(text).toList()
            assertEquals(1, compared.size, adapter)
            val client = text.indexOf("connection.client()")
            assertTrue(client in 0 until compared.single().range.first, "$adapter: the client first, then its server")
        }
        val helper = code(sources.getValue(WRITE_ADAPTER)).substringAfter("private suspend fun write(ticket: WriteTicket")
        val call = helper.indexOf("block(connected.client)")
        val order = listOf(helper.indexOf("val connected = connection.client()"), helper.indexOf("if (!ticket.server.admits("))
            .plus(helper.lastIndexOf(TICKET_CHECK, call)).plus(call)
        assertTrue(order.all { it >= 0 } && order == order.sorted(), "the helper's order: $order")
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
        assertEquals(emptyList(), writes.filter { calledName(it) in setOf("exec", "execAndCollect", "portForward", "forwardLocalPort") })
    }

    /**
     * The port-forward adapter (M5-4) names the library's local forward and nothing else of [NAMES]; the other two name
     * no forward. A forward opened anywhere else would let every app on the device reach a pod without a ticket.
     */
    @Test
    fun onlyThePortForwardAdapterForwardsAPort() {
        val forward = offenders(mapOf(PORT_FORWARD_ADAPTER to sources.getValue(PORT_FORWARD_ADAPTER)))
        assertTrue(forward.isNotEmpty(), "the port-forward adapter forwards a port")
        assertEquals(emptyList(), forward.filterNot { calledName(it) == "forwardLocalPort" })
        val others = offenders(sources.filterKeys { it == WRITE_ADAPTER || it == EXEC_ADAPTER })
        assertEquals(emptyList(), others.filter { calledName(it) in setOf("portForward", "forwardLocalPort") })
    }

    /**
     * The port-forward adapter opens the client and reads the pod after the take, which takes time; it asks the ticket
     * again right before it starts listening, as the exec adapter does before its upgrade: the `if (!ticket.stillAllowed())`
     * block is the statement directly before the listener ([askedDirectlyBefore]). Not before each later connection: a
     * forward outlives its ticket's 15 seconds, its window and the trip to the background by design, and
     * `PortForwards` ends it on the lock and its deadline, Stop, its maximum duration and the rest.
     */
    @Test
    fun thePortForwardAdapterAsksItsTicketRightBeforeItListens() {
        val adapter = code(sources.getValue(PORT_FORWARD_ADAPTER))
        assertEquals(1, LISTEN.findAll(adapter).count(), "one listener")
        assertEquals(null, askedDirectlyBefore(adapter, LISTEN))
    }

    @Test
    fun thePortForwardAdapterClaimsItsTicketBeforeAnything() {
        val adapter = sources.getValue(PORT_FORWARD_ADAPTER)
        val open = adapter.substringAfter("override suspend fun open(ticket: WriteTicket").lines().drop(1).first { it.isNotBlank() }
        assertTrue("if (!ticket.issuedBy(guard)) return PortForwardOpening.TicketRefused" in open, open)
        assertTrue("val request = ticket.takeSend() ?: return PortForwardOpening.TicketRefused" in second(adapter, "override suspend fun open(ticket: WriteTicket"))
        assertTrue(BOUND_TO_THE_GRAPHS_GUARD.containsMatchIn(adapter), "the authority comes from the graph, with no default")
        assertEquals(1, Regex("""override\s+suspend\s+fun\s+open\b""").findAll(adapter).count())
    }

    /** The listener binds `127.0.0.1` and nothing else (spec, "Security model"); `PortForwardPortTest` connects to check it. */
    @Test
    fun thePortForwardAdapterListensOnIpv4LoopbackOnly() {
        val adapter = code(sources.getValue(PORT_FORWARD_ADAPTER))
        assertEquals(listOf("LoopbackAddress.IPV4"), Regex("""\bLoopbackAddress\s*\.\s*\w+""").findAll(adapter).map { it.value }.toList())
        assertEquals(1, Regex("""\bLocalPortForwardOptions\s*\(""").findAll(adapter).count(), "one set of options, with the address")
        assertTrue(Regex("""\baddress\s*=\s*LoopbackAddress\.IPV4\b""").containsMatchIn(adapter))
    }

    /**
     * The exec adapter opens the client after the take, which takes time; it asks the ticket again right before the
     * upgrade request (M4-2 review M4), and the check is the statement directly before it (M5-4 review L1).
     */
    @Test
    fun theExecAdapterAsksItsTicketRightBeforeTheUpgrade() {
        val adapter = code(sources.getValue(EXEC_ADAPTER))
        assertEquals(1, UPGRADE.findAll(adapter).count(), "one upgrade")
        assertEquals(null, askedDirectlyBefore(adapter, UPGRADE))
    }

    /**
     * M5-4 review L1: a list of names that wait cannot see a call it does not list, such as a pod read through a helper
     * (`podFailure(client, target, namespace)`) between the check and the listener. So the rule is the shape: the check's
     * block, which ends in a return of its own, and then the call, with at most `val x =` in between and nothing in the
     * call's arguments that could wait. The re-review's shapes (a return inside a lambda, a lambda among the arguments)
     * passed the first version of the rule.
     */
    @Test
    fun theDirectlyBeforeScanSeesAnyStatementInBetween() {
        val check = "if (!ticket.stillAllowed()) {\n opened.complete(Refused)\n return@coroutineScope\n }\n"
        fun inScope(body: String) = "coroutineScope {\n try {\n $body\n } finally {\n done()\n }\n}"
        fun checkWith(block: String) = "if (!ticket.stillAllowed()) {\n $block\n }\nclient.forwardLocalPort(ref, o) { }"
        val breaches = mapOf(
            "the review's pod read" to "${check}podFailure(client, target, namespace)?.let { throw it }\nclient.forwardLocalPort(ref, o) { }",
            "a flag" to "${check}upgradeSent = true\nval exit = client.exec(ref, o) { }",
            "a call in the binding" to "${check}val exit = read(client).let { client.exec(ref, o) { } }",
            "a check that does not return" to "if (!ticket.stillAllowed()) {\n log(ticket)\n }\nclient.forwardLocalPort(ref, o) { }",
            "a check as an else" to "if (ready) {\n go()\n } else if (!ticket.stillAllowed()) {\n return\n }\nclient.forwardLocalPort(ref, o) { }",
            "another check" to "if (!other.stillAllowed()) {\n return\n }\nclient.forwardLocalPort(ref, o) { }",
            "no check" to "val p = 1\nclient.forwardLocalPort(ref, o) { }",
            "a return from a lambda" to checkWith("listOf(1).forEach { return@forEach }"),
            "a return from a run" to checkWith("run { return@run 1 }"),
            "a return that may not run" to checkWith("if (strict) return"),
            "a return before the end" to checkWith("return\n log(ticket)"),
            "a return to a label not around it" to checkWith("return@forEach"),
            "a lambda in the arguments" to "${check}client.forwardLocalPort(ref.also { podFailure(client, t, ns) }, o) { }",
            "a call in the arguments" to "${check}val exit = client.exec(podOf(client, target), o) { }",
            "a suspend options" to "suspend fun options(t: T) = read(t)\n${check}client.forwardLocalPort(ref, options(t)) { }",
        )
        breaches.forEach { (shape, text) ->
            val call = if ("client.exec(" in text) UPGRADE else LISTEN
            assertTrue(askedDirectlyBefore(code(inScope(text)), call) != null, shape)
        }
        val good = listOf(
            "${check}client.forwardLocalPort(ref, o) { }",
            "${check}val exit = client.exec(ref, o) { }",
            "${check}client.forwardLocalPort(PODS.obj(target.pod.name, namespace), options(target)) { local -> }",
            checkWith("finish(\n Stopped(LOCKED),\n )\n return"),
        )
        good.forEach { assertEquals(null, askedDirectlyBefore(code(inScope(it)), if ("client.exec(" in it) UPGRADE else LISTEN), it) }
        val inAFunction = "suspend fun run() {\n if (x) {\n go()\n }\n ${checkWith("return@run")}\n}"
        assertEquals(null, askedDirectlyBefore(code(inAFunction), LISTEN))
    }

    /**
     * Why [call] is not directly preceded by the ticket's check, or null when it is: the statement before it must be an
     * `if (!ticket.stillAllowed()) { … }` block whose last statement is its own `return`, bare or to the label of the
     * lambda or function around it, not one inside a lambda of the block; only `val x =` may stand between the block's
     * brace and the call; and the call's arguments hold no lambda and no call but [ARGUMENT_CALLS], none of them
     * declared `suspend`.
     */
    private fun askedDirectlyBefore(code: String, call: Regex): String? {
        val match = call.find(code) ?: return "no call"
        val at = match.range.first
        argumentsBreach(code, match.range.last)?.let { return it }
        val before = code.substring(0, at).trimEnd()
        val binding = Regex("""(?:\b(?:val|var)\s+\w+\s*=\s*)?$""").find(before)?.value.orEmpty()
        val head = before.dropLast(binding.length).trimEnd()
        if (!head.endsWith("}")) return "no block right before the call: ${head.takeLast(80)}"
        val open = openingOf(head, head.length - 1) ?: return "unbalanced braces"
        val body = head.substring(open + 1, head.length - 1)
        val condition = head.substring(0, open).trimEnd()
        val check = Regex("""(?<!else )\bif\s*\(\s*!\s*ticket\s*\.\s*stillAllowed\s*\(\s*\)\s*\)$""").find(condition)
            ?: return "the block before the call is not the ticket's check: ${condition.takeLast(80)}"
        val last = topLevelStatements(body).lastOrNull() ?: return "the check's block is empty"
        val ret = Regex("""^return(?:@(\w+))?$""").find(last) ?: return "the check's block does not end in its own return: $last"
        val label = ret.groupValues[1]
        if (label.isNotEmpty()) {
            val around = labelAround(code, check.range.first) ?: return "return@$label, but no lambda or function is around the check"
            if (label != around) return "return@$label leaves $label, not the code around the check ($around)"
        }
        return null
    }

    /** Why the arguments of the call whose `(` is at [paren] could wait, or null when they hold only plain values. */
    private fun argumentsBreach(code: String, paren: Int): String? {
        val close = closingOf(code, paren) ?: return "unbalanced parentheses"
        val arguments = code.substring(paren + 1, close)
        if ('{' in arguments) return "a lambda in the call's arguments: $arguments"
        Regex("""(\w+)\s*\(""").findAll(arguments).map { it.groupValues[1] }.forEach { name ->
            if (name !in ARGUMENT_CALLS) return "a call in the call's arguments: $name"
            if (Regex("""\bsuspend\s+fun\s+(<[^>]*>\s*)?([\w.]+\.)?$name\b""").containsMatchIn(code)) return "$name is declared suspend"
        }
        return null
    }

    /** The statements of a block's [body] outside any nested bracket, trimmed, without blank ones. */
    private fun topLevelStatements(body: String): List<String> {
        val statements = mutableListOf<String>()
        var depth = 0
        val current = StringBuilder()
        body.forEach { c ->
            when (c) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth--
            }
            if ((c == '\n' || c == ';') && depth == 0) {
                statements += current.toString().trim()
                current.clear()
            } else {
                current.append(c)
            }
        }
        statements += current.toString().trim()
        return statements.filter { it.isNotEmpty() }
    }

    /**
     * The label a `return@` at [at] may name to leave the code around it: the call that takes the innermost lambda
     * around it (`coroutineScope {`), or the name of the function, past `try`, `if`, `when` and other blocks that are
     * not lambdas. Null when there is none, or when the lambda has no name to return to.
     */
    private fun labelAround(code: String, at: Int): String? {
        var depth = 0
        var i = at - 1
        while (i >= 0) {
            when (code[i]) {
                '}' -> depth++
                '{' -> if (depth > 0) depth-- else labelOfBlock(code.substring(0, i).trimEnd())?.let { return it.ifEmpty { null } }
            }
            i--
        }
        return null
    }

    /** What the block opened after [before] is: null for a block that is no lambda, else its label ("" for none). */
    private fun labelOfBlock(before: String): String? {
        if (Regex("""\b(try|finally|else|do)$|->$""").containsMatchIn(before)) return null
        val function = Regex("""\bfun\s+(<[^>]*>\s*)?([\w.]+\.)?(\w+)\s*\(""")
        val head = if (before.endsWith(")")) {
            val open = openingOf(before, before.length - 1, '(', ')') ?: return ""
            val name = Regex("""(\w+)\s*$""").find(before.substring(0, open))?.groupValues?.get(1).orEmpty()
            if (name in setOf("if", "while", "for", "catch", "when")) return null
            function.findAll(before.substring(0, open + 1)).lastOrNull()?.takeIf { it.range.last == open }
                ?.let { return it.groupValues[3] }
            return name
        } else {
            before
        }
        function.findAll(head).lastOrNull()?.let { declared ->
            if (Regex("""^\([^{}=]*\)\s*:\s*[\w.<>?, ]+$""").matches(head.substring(declared.range.last))) return declared.groupValues[3]
        }
        return Regex("""(\w+)$""").find(head)?.groupValues?.get(1) ?: ""
    }

    /** Where the `{` (or [open]) that the `}` (or [close]) at [end] closes is, counted back. */
    private fun openingOf(text: String, end: Int, open: Char = '{', close: Char = '}'): Int? {
        var depth = 0
        var i = end
        while (i >= 0) {
            if (text[i] == close) depth++
            if (text[i] == open && --depth == 0) return i
            i--
        }
        return null
    }

    /** Where the `)` that closes the `(` at [start] is. */
    private fun closingOf(text: String, start: Int): Int? {
        var depth = 0
        for (i in start until text.length) {
            if (text[i] == '(') depth++
            if (text[i] == ')' && --depth == 0) return i
        }
        return null
    }

    @Test
    fun theExecAdapterClaimsItsTicketBeforeAnything() {
        val adapter = sources.getValue(EXEC_ADAPTER)
        val open = adapter.substringAfter("override suspend fun open(ticket: WriteTicket").lines().drop(1).first { it.isNotBlank() }
        assertTrue("if (!ticket.issuedBy(guard)) return ExecOpening.TicketRefused" in open, open)
        assertTrue("val request = ticket.takeSend() ?: return ExecOpening.TicketRefused" in second(adapter, "override suspend fun open(ticket: WriteTicket"))
        assertTrue(BOUND_TO_THE_GRAPHS_GUARD.containsMatchIn(adapter), "the authority comes from the graph, with no default")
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
            "local port-forward" to "suspend fun a() { holder.get().forwardLocalPort(pod, options) { awaitCancellation() } }",
            "local port-forward in with" to "suspend fun a() { with(client) { forwardLocalPort(pod, options) { } } }",
            "imported local port-forward" to "import io.github.johnnycube.kubekmp.client.forwardLocalPort\nfun a() = Unit",
            "apply" to "suspend fun a() { client.serverSideApply(ref, obj) }",
            "update" to "suspend fun a() { client.update(ref, obj) }",
            "collection" to "suspend fun a() { client.deleteCollection(ref) }",
            "create" to "suspend fun a() { holder.get().create(PODS.inNamespace(ns), pod) }",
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
            File(src, EXEC_ADAPTER.removePrefix("$CHANNEL/")).apply { parentFile.mkdirs() }.writeText(sources.getValue(EXEC_ADAPTER))
            File(src, "commonMain/$PACKAGE/sneak/Exec.kt").apply { parentFile.mkdirs() }
                .writeText("suspend fun shell() { holder.get().exec(pod, options) { it.write(bytes) } }")
            val scanned = sourcesOf(src, CHANNEL)
            assertEquals(2, scanned.size, scanned.keys.toString())
            assertEquals(
                listOf("$CHANNEL/commonMain/$PACKAGE/sneak/Exec.kt: .exec"),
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
        assertTrue("if (!ticket.issuedBy(guard)) return WriteResult.TicketRefused" in send, send)
        assertTrue("val request = ticket.takeSend() ?: return WriteResult.TicketRefused" in second(adapter, "override suspend fun send(ticket: WriteTicket)"))
        assertTrue(BOUND_TO_THE_GRAPHS_GUARD.containsMatchIn(adapter), "the authority comes from the graph, with no default")
        // Every library call in the adapter sits in a function that only `send` reaches, after the claim.
        assertEquals(1, Regex("""override\s+suspend\s+fun""").findAll(adapter).count())
    }

    /** The second line of code after [declaration] in [adapter]: the take, after the issuer's check. */
    private fun second(adapter: String, declaration: String): String =
        adapter.substringAfter(declaration).lines().drop(1).filter { it.isNotBlank() }[1]

    /** The name an offender calls: `.exec` and `exec(` give `exec`. */
    private fun calledName(offender: String): String = Regex("""\w+""").findAll(offender.substringAfter(": ")).last().value

    /**
     * The reads before a write (discovery, the CronJob of a run now, the Deployment and ReplicaSet of an undo, the object
     * of a delete) take time after the claim, so every write of the adapter sits in the lambda of `write(ticket, …)`,
     * whose first line asks the ticket again without claiming it: a lock or a closed window during a read sends nothing
     * (M4-2 review M4). The exec adapter's rule holds here too (M4-2 review N2): nothing that waits ([WAITS]) between the
     * helper's last look at the ticket and the lambda, nor in the lambda before its write.
     */
    @Test
    fun everyWriteOfTheAdapterAsksItsTicketRightBefore() {
        val adapter = code(sources.getValue(WRITE_ADAPTER))
        val helper = adapter.substringAfter("private suspend fun write(ticket: WriteTicket").substringAfter("{\n")
            .lines().first { it.isNotBlank() }
        assertTrue("if (!ticket.stillAllowed()) return WriteResult.TicketRefused" in helper, helper)
        val writes = WRITE.findAll(adapter).toList()
        assertTrue(writes.size >= 5, "the adapter's writes: ${writes.map { it.value }}")
        assertEquals(emptyList(), ticketBreaches(adapter))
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
            assertTrue(ticketBreaches(code).isNotEmpty(), text)
        }
        val inside = code("suspend fun a() = write(ticket, subject(\"patch\", t, r, n)) { client ->\n client.patch(target, p)\n }")
        assertTrue(WRITE.findAll(inside).all { insideAWrite(inside, it.range.first) })
        assertEquals(emptyList(), ticketBreaches(inside))
    }

    /** M4-2 review N2: a wait inside the lambda before the write, or in the helper after its last check, is a breach. */
    @Test
    fun theTicketScanSeesAWaitBetweenTheCheckAndTheWrite() {
        val helper = "private suspend fun write(ticket: WriteTicket, s: S, block: suspend (KubeClient) -> WriteResult): WriteResult {\n" +
            " if (!ticket.stillAllowed()) return WriteResult.TicketRefused\n"
        val breaches = mapOf(
            // The review's breach: a read inside the lambda, after the helper's check, before the write.
            "read in the lambda" to
                "suspend fun a() = write(ticket, s) { client ->\n val now = client.get(ref)\n client.patch(target, p)\n }",
            "delay in the lambda" to "suspend fun a() = write(ticket, s) { client ->\n delay(5000)\n client.delete(ref, o)\n }",
            "await in the lambda" to "suspend fun a() = write(ticket, s) { c ->\n gate.await()\n c.create(jobs, job)\n }",
            "read in the arguments" to "suspend fun a() = write(ticket, s) { c ->\n c.patch(target, body(c.get(ref)))\n }",
            "client got after the check" to
                "$helper return block(holder.get()) }\nsuspend fun a() = write(ticket, s) { c -> c.patch(t, p) }",
            "helper without a check" to "private suspend fun write(ticket: WriteTicket, s: S): WriteResult {\n return block(client) }\n" +
                "suspend fun a() = write(ticket, s) { c -> c.patch(t, p) }",
        )
        breaches.forEach { (shape, text) -> assertTrue(ticketBreaches(code(text)).isNotEmpty(), shape) }
        // The helper as it is: the client first, then the ticket, then the write.
        val today = "$helper val client = holder.get()\n if (!ticket.stillAllowed()) return WriteResult.TicketRefused\n" +
            " return block(client) }\nsuspend fun a() = write(ticket, s) { client ->\n client.patch(target, p, patchOptions(ticket))\n }"
        assertEquals(emptyList(), ticketBreaches(code(today)))
    }

    /**
     * Where [code] lets time pass between the ticket's last check and a write: a write outside a `write(ticket, …)` lambda,
     * a wait in such a lambda before its write, and, in the helper `write` when [code] declares one, no check before the
     * call of its block or a wait between the last check and that call.
     */
    private fun ticketBreaches(code: String): List<String> {
        val breaches = mutableListOf<String>()
        for (write in WRITE.findAll(code)) {
            val open = writeLambdaOpen(code, write.range.first)
            if (open == null) {
                breaches += "outside a write lambda: ${write.value.trim()}"
                continue
            }
            // Up to the end of the write's arguments: they are evaluated before the request goes out. A bare call's match
            // ends with its opening parenthesis.
            val after = if (write.value.endsWith("(")) write.range.last else write.range.last + 1
            val before = code.substring(open, write.range.first) + code.substring(after, argumentsEnd(code, after))
            WAITS.findAll(before).forEach { breaches += "waits before ${write.value.trim()}: ${it.value}" }
        }
        val declared = HELPER.find(code) ?: return breaches
        val body = code.substring(declared.range.last + 1)
        val call = BLOCK_CALL.find(body) ?: return breaches + "the helper calls no block"
        val check = body.lastIndexOf(TICKET_CHECK, call.range.first)
        if (check < 0) return breaches + "the helper calls its block without asking the ticket"
        val between = body.substring(check + TICKET_CHECK.length, argumentsEnd(body, call.range.last))
        WAITS.findAll(between).forEach { breaches += "the helper waits: ${it.value}" }
        return breaches
    }

    /** Where the argument list that opens at or after [from] (blanks first) closes; [from] when no list opens there. */
    private fun argumentsEnd(code: String, from: Int): Int {
        var index = from
        while (index < code.length && code[index].isWhitespace()) index++
        if (index >= code.length || code[index] != '(') return from
        var depth = 0
        while (index < code.length) {
            if (code[index] == '(') depth++
            if (code[index] == ')' && --depth == 0) return index + 1
            index++
        }
        return code.length
    }

    /** Whether [at] lies in the lambda of a call `write(ticket, …) { … }` (not in the declaration of `write`). */
    private fun insideAWrite(code: String, at: Int): Boolean = writeLambdaOpen(code, at) != null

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

    /**
     * The request builders only build: they hold no client and suspend for nothing, so all they make goes through
     * [KubeWritePort].
     */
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

    /** The opening brace of the `write(ticket, …) { … }` lambda that [at] lies in, or null when it lies in none. */
    private fun writeLambdaOpen(code: String, at: Int): Int? = WRITE_CALL.findAll(code).firstNotNullOfOrNull { call ->
        var index = call.range.last + 1
        var parens = 1
        while (index < code.length && parens > 0) {
            if (code[index] == '(') parens++
            if (code[index] == ')') parens--
            index++
        }
        val open = code.indexOf('{', index)
        if (open < 0 || code.substring(index, open).isNotBlank() || at < open) return@firstNotNullOfOrNull null
        var depth = 0
        for (position in open until at) {
            if (code[position] == '{') depth++
            if (code[position] == '}') depth--
            if (depth == 0) return@firstNotNullOfOrNull null
        }
        open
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
        writes.toList()
    }

    private companion object {
        /** The write channel's module, this one, and the gateway's, which wires it. */
        const val CHANNEL = "data-kube-writes"
        const val GATEWAY = "data-kube"

        /** The write channel's package under a source set. */
        const val PACKAGE = "kotlin/io/github/johnnycube/pock8s/data/kube/writes"
        const val WRITE_ADAPTER = "$CHANNEL/commonMain/$PACKAGE/Writes.kt"
        const val EXEC_ADAPTER = "$CHANNEL/commonMain/$PACKAGE/Exec.kt"
        const val REQUEST_BUILDERS = "$CHANNEL/commonMain/$PACKAGE/StandardPatches.kt"
        const val ROLLOUTS = "$CHANNEL/commonMain/$PACKAGE/Rollbacks.kt"

        /** A ticket asked or taken: what only the adapters do. */
        val TICKET_USE = Regex(
            """(\.|::)\s*($TICKET_CALLS)\b|(?<![\w.:])($TICKET_CALLS)\s*\(|\bserver\s*(\.|::)\s*admits\b|(?<![\w.:])admits\s*\(""",
        )

        /** What a ticket answers or hands out; as a call, a bare call in a scope function, or a reference (N3). */
        const val TICKET_CALLS = "takeSend|claim|claimForTests|issuedBy|stillAllowed|sessionHolds"

        /**
         * The comparison of the server and trust the gateway reports for the client with the ticket's confirmed ones, and
         * the refusal that names it (A2 review L6).
         */
        val SERVER_CHECK = Regex(
            """\bif\s*\(\s*!\s*ticket\s*\.\s*server\s*\.\s*admits\s*\(""" +
                """\s*connected\s*\.\s*server\s*,\s*connected\s*\.\s*tls\s*\)\s*\)\s*""" +
                """return\s+(WriteResult\.ServerChanged|ExecOpening\.Failed\(ExecFailure\.ServerChanged\)|""" +
                """PortForwardOpening\.Failed\(PortForwardFailure\.ServerChanged\))""",
        )

        /**
         * The type, a read of a request's `change` (M4-2 review M2: `request.change` passed on untyped), or a wildcard
         * import of the guard's package, which would bring it in unnamed.
         */
        val CHANGE = Regex("""\bStandardChange\b|\.change\b|import\s+io\.github\.johnnycube\.pock8s\.domain\.guard\.\*""")

        /**
         * The adapter's guard is a constructor parameter without a default: the gateway hands in the graph's one guard, and
         * nothing builds a second one on the side (review of 9 December 2026).
         */
        val BOUND_TO_THE_GRAPHS_GUARD = Regex("""\n\s*private val guard: ActionGuard,\n""")

        /** The port-forward adapter's listener and the exec adapter's upgrade, each asked for right before. */
        val LISTEN = Regex("""\bclient\.forwardLocalPort\(""")
        val UPGRADE = Regex("""\bclient\.exec\(""")

        /** The only calls the listener's or the upgrade's arguments may make: the pod's reference and the options. */
        val ARGUMENT_CALLS = setOf("obj", "options")

        /** What could wait between the ticket's last check and the request: a suspending call or a read. */
        val WAITS = Regex("""\b(await\w*|delay|withTimeout\w*|first|get|receive|join|launch|async)\b""")

        /** A call of the adapter's ticket-checking `write`; `fun write(` is its declaration. */
        val WRITE_CALL = Regex("""(?<!fun )\bwrite\(ticket\b""")

        /** The declaration of that helper, up to the brace that opens its body. */
        val HELPER = Regex("""\bfun\s+write\(ticket:\s*WriteTicket\b[^{]*\{""")

        /** Where the helper hands the client to the lambda. */
        val BLOCK_CALL = Regex("""\bblock\(""")

        /** The helper's look at the ticket, without claiming it. */
        const val TICKET_CHECK = "if (!ticket.stillAllowed()) return WriteResult.TicketRefused"

        /** A client, its holder or connection, or a call that could wait on one. */
        val CLIENT = Regex("""\b(ClientHolder|KubeClient|holder|connection|WriteConnection|suspend)\b""")
        const val PORT_FORWARD_ADAPTER = "$CHANNEL/jvmMain/$PACKAGE/PortForward.kt"
        val ADAPTERS = setOf(WRITE_ADAPTER, EXEC_ADAPTER, PORT_FORWARD_ADAPTER)

        /**
         * The library's writes, members and extensions. Ktor's `post` or `put` are too common as names (a JSON builder's
         * `put`); a raw request needs Ktor's request package or its client, which the gateway may not name (the domain's
         * `theGatewaysNameOnlyTheAllowedPackages`).
         */
        const val NAMES = "create|update|patch|delete|deleteCollection|serverSideApply|exec|execAndCollect|portForward|forwardLocalPort"

        /** A member call or reference (`.name`, `::name`), or a bare call (`name(`, `name {`) as inside `with`. */
        val WRITE = Regex("""(\.|::)\s*($NAMES)\b|(?<![\w.:])()($NAMES)\s*[({]""")

        val LAMBDA_AFTER = Regex("""\s*\{""")

        val ALLOWED = listOf(
            Regex("""holder\.get\(\)\.create\(SELF_SUBJECT_(RULES_|ACCESS_)?REVIEWS\.clusterWide\(\)"""),
            Regex("""\bKubeClients\.create\("""),
            Regex("""\bfactory\.create\(spec\)"""),
            Regex("""\bvault\.delete\("""),
            // The gateway's sessions hand on the write channel's ports, which are no library call.
            Regex("""\bchannel\.(exec|portForward)\b"""),
        )

        /**
         * The code as [KotlinSource] reads it (no comments, no string contents but the code of templates, no
         * backticks), without function declarations and the imports of other libraries, so a KDoc, a message,
         * `fun create(…)` or `import kotlinx.coroutines.flow.update` does not count as a call. Imports of the client
         * library stay: importing a write extension is a write, under an alias too.
         */
        fun code(source: String): String = KotlinSource.code(source)
            .lines()
            .filterNot { it.trimStart().startsWith("import ") && "io.github.johnnycube.kubekmp" !in it }
            .joinToString("\n")
            .replace(Regex("""\bfun\s+(<[^>]*>\s*)?([\w.]+\.)?($NAMES)\b"""), "fun declared")
    }
}
