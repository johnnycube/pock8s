package io.github.johnnycube.pock8s.domain

import io.github.johnnycube.pock8s.domain.testing.KotlinSource
import io.github.johnnycube.pock8s.domain.testing.ShippedSources
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The domain's half of "no code path may bypass `ActionGuard`" (CONTRIBUTING.md, product rules), checked on the sources.
 *
 * The guarantee is the app's one write authority: every ticket names the guard that minted it, and the ports refuse a
 * ticket of any other guard (`WriteTicket.claim`; `data-kube`'s adapters hold the graph's guard). The compiler keeps the
 * rest outside `domain` away as defence in depth: the constructors of tickets, permits, windows, guards and the write
 * use cases are private (an internal one is reachable through a type alias), `confirm`, `redeem` and `WriteWindow.open`
 * are internal, and the test-only factories sit behind an internal opt-in marker. [noModuleSuppressesTheVisibilityChecks]
 * and [onlyTheTestFixturesOptIntoASecondWriteAuthority] make sure no module talks the compiler out of that, Metro's
 * generated factory included. This test keeps the inside narrow, so a later use case cannot mint a ticket, open a window or reach a
 * write port on the side. `data-kube` has the other half: only its write adapter sends writes, and only with a ticket.
 *
 * The rules match names, not call shapes: a constructor reference (`::WriteTicket`), an alias (`val port =
 * session.writes`), a scope function (`with(session) { writes }`) or a member reference count like a call. The scan
 * reads the code as the compiler does ([KotlinSource]): the code inside a string template counts, backticks do not
 * hide a name, and the domain has no import or type aliases that could rename one. It reads every file that ships
 * ([ShippedSources]), and the build files may put no other file into main code ([noBuildFileAddsASourceFolder],
 * [everyModuleChecksItsSourceFolders]).
 *
 * The rules outside the domain, their names and their shapes are the same in pock8s and poctos; only the domain's own
 * (who mints, who asks), the names of its types and the lists of today's legitimate uses differ.
 */
class WriteGateArchitectureTest {
    private val module = File(".")

    /** Every Kotlin file of the module outside its tests, by its path in the domain's package (`port/Sessions.kt`). */
    private val sources: Map<String, String> = ShippedSources.files(module.canonicalFile)
        .associate { file ->
            val path = file.relativeTo(module.canonicalFile).invariantSeparatorsPath
            path.replace(DOMAIN_ROOT, "") to code(file.readText())
        }

    private fun filesMatching(pattern: Regex): Set<String> = sources.filterValues { pattern.containsMatchIn(it) }.keys

    @Test
    fun theSourcesAreThere() {
        assertTrue(sources.size > MIN_SOURCES, "ran in ${module.absolutePath}")
    }

    // The domain's own rules: who mints tickets and permits, and who asks for them.

    @Test
    fun onlyTheGuardMintsTicketsAndPermits() {
        // A call or a constructor reference; the type in a signature or an import does not count. The constructors are
        // private, so only the type's own factory calls one, and only the guard calls the factories.
        val home = mapOf("WriteTicket" to "guard/WriteTicket.kt", "GuardPermit" to "guard/ActionGuard.kt", "Granted" to "guard/ActionGuard.kt")
        for ((type, file) in home) {
            assertEquals(setOf(file), filesMatching(mints(type)), type)
            assertEquals(setOf("guard/ActionGuard.kt"), filesMatching(issues(type)), type)
        }
    }

    @Test
    fun onlyTheWriteUseCasesAskTheGuardForPermitsAndTickets() {
        // Other classes have a `redeem` or a `cancel` too (the re-auth verifier, a job); only a holder of the guard counts.
        val guardHolders = filesMatching(Regex("""\bActionGuard\b""")) - "guard/ActionGuard.kt"
        val asking = guardHolders.filter { Regex("""\b(confirm|redeem|cancel)\b""").containsMatchIn(sources.getValue(it)) }.toSet()
        assertEquals(setOf("usecase/write/WriteGate.kt"), asking)
        assertEquals(setOf("guard/ActionGuard.kt", "usecase/write/PreviewWrite.kt"), filesMatching(Regex("""\bdryRunTicket\b""")))
    }

    // The rules both apps share.

    @Test
    fun onlyOpenWriteWindowOpensAWindow() {
        // A window holder that names `open` in any form: a call, a reference, an alias's call.
        val windowHolders = filesMatching(Regex("""\bWriteWindow\b""")) - WINDOW
        val opening = windowHolders.filter { OPENS.containsMatchIn(sources.getValue(it)) }.toSet()
        assertEquals(WINDOW_OPENERS, opening)
    }

    @Test
    fun onlyTheWriteUseCasesReachTheWritePort() {
        // `writes` is the session's write port: only the write use cases touch it.
        assertEquals(WRITE_PORT_USERS, filesMatching(WRITE_PORT))
        assertEquals(WRITE_PORT_TYPE_NAMERS, filesMatching(Regex("""\b$WRITE_PORT_TYPE\b""")))
    }

    @Test
    fun everyFunctionOfTheWritePortTakesATicket() {
        val (file, start, end) = WRITE_PORT_DECLARATION
        val port = sources[file] ?: fail("$file is gone")
        val writePort = port.substringAfter(start).substringBefore(end)
        val functions = Regex("""fun\s+\w+\(([^)]*)\)""").findAll(writePort).map { it.groupValues[1] }.toList()
        assertTrue(functions.isNotEmpty())
        functions.forEach { parameters ->
            assertTrue("WriteTicket" in parameters, "$WRITE_PORT_TYPE function without a ticket: ($parameters)")
        }
    }

    /**
     * `exec` is the session's exec port, which opens a shell with a ticket: only `OpenExecSession` touches it, and only it
     * hands the gate a sender of its own, which is what gets a granted ticket (M5-3).
     */
    @Test
    fun onlyTheExecUseCaseReachesTheExecPort() {
        assertEquals(setOf(EXEC_USE_CASE), filesMatching(EXEC))
        assertEquals(setOf("port/ExecPort.kt", "port/Sessions.kt"), filesMatching(Regex("""\bExecPort\b""")))
        assertEquals(setOf("usecase/write/WriteGate.kt", EXEC_USE_CASE, PORT_FORWARD_USE_CASE), filesMatching(Regex("""\bWriteSender\b""")))
    }

    @Test
    fun everyFunctionOfTheExecPortTakesATicket() {
        val port = sources["port/ExecPort.kt"] ?: fail("port/ExecPort.kt is gone")
        val execPort = port.substringAfter("interface ExecPort")
        val functions = Regex("""fun\s+\w+\(([^)]*)\)""").findAll(execPort).map { it.groupValues[1] }.toList()
        assertTrue(functions.isNotEmpty())
        functions.forEach { parameters -> assertTrue("WriteTicket" in parameters, "ExecPort function without a ticket: ($parameters)") }
    }

    /**
     * `portForward` is the session's port-forward port, which lets every app on the device reach a pod with the user's
     * credentials: only `StartPortForward` touches it, with a sender of its own that the gate hands a granted ticket
     * (M5-4). The registry of forwards holds handles, never the port.
     */
    @Test
    fun onlyThePortForwardUseCaseReachesThePortForwardPort() {
        assertEquals(setOf(PORT_FORWARD_USE_CASE), filesMatching(PORT_FORWARD))
        assertEquals(setOf("port/PortForwardPort.kt", "port/Sessions.kt"), filesMatching(Regex("""\bPortForwardPort\b""")))
    }

    @Test
    fun everyFunctionOfThePortForwardPortTakesATicket() {
        val port = sources["port/PortForwardPort.kt"] ?: fail("port/PortForwardPort.kt is gone")
        val forwardPort = port.substringAfter("interface PortForwardPort")
        val functions = Regex("""fun\s+\w+\(([^)]*)\)""").findAll(forwardPort).map { it.groupValues[1] }.toList()
        assertTrue(functions.isNotEmpty())
        functions.forEach { parameters -> assertTrue("WriteTicket" in parameters, "PortForwardPort function without a ticket: ($parameters)") }
    }

    /**
     * The reviewed table of the standard actions is the only way to a tier below a plain patch (spec, "The standard
     * actions"). Its rows are made in one file, where a review sees all of them; `Row`'s constructor is internal, so no
     * other module can make one at all.
     */
    @Test
    fun onlyTheReviewedTableMakesRows() {
        assertEquals(setOf("guard/StandardActions.kt"), filesMatching(mints("Row")))
    }

    /**
     * A standard change carries a delete's uid, an undo's ReplicaSet and the like, read from the live object by
     * `PrepareAction`. No main code of any module makes one but that use case and the table's own rows, so a screen cannot
     * hand the gate a change it made up, for example a delete without the uid it read.
     */
    @Test
    fun onlyPrepareActionMakesStandardChanges() {
        val repository = module.canonicalFile.parentFile
        val makers = mainSources(repository, except = emptySet())
            .filter { CHANGE_MADE.containsMatchIn(code(it.readText())) }
            .map { it.relativeTo(repository).invariantSeparatorsPath }
            .toSet()
        val domain = "domain/src/commonMain/kotlin/io/github/johnnycube/pock8s/domain"
        // The test fixtures make one of each for the tests that walk every verb; `domain-testing` never ships.
        val fixtures = "domain-testing/src/commonMain/kotlin/io/github/johnnycube/pock8s/domain/testing/StandardFixtures.kt"
        assertEquals(setOf("$domain/guard/StandardActions.kt", "$domain/usecase/write/PrepareAction.kt", fixtures), makers)
    }

    /**
     * A request's change is set in `domain` only (M4-2 review M2): no main code outside it passes `change =` to a request
     * or to its `copy`, so a screen or an adapter cannot attach, swap or drop a change the domain built. A delete's facts
     * cannot be made or copied outside `domain` at all ([io.github.johnnycube.pock8s.domain.guard.StandardChange.Delete]
     * has an internal constructor and `copy`); dropping the change only makes a request wider.
     *
     * By position too (M4-2 review N1): the change is the request's tenth parameter, so a constructor call or a `copy` with
     * a tenth argument that is not named passes one, and a reference to the constructor or to `copy` can be called with
     * one later.
     */
    @Test
    fun noCodeOutsideTheDomainSetsARequestsChange() {
        val repository = module.canonicalFile.parentFile
        val setters = mainSources(repository, except = emptySet())
            .filter { it.relativeTo(repository).invariantSeparatorsPath.substringBefore('/') != "domain" }
            .filter { setsAChange(code(it.readText())) }
            .map { it.relativeTo(repository).invariantSeparatorsPath }
            .toSet()
        // The test fixtures build one request per row for the domain's own tests; `domain-testing` never ships.
        assertEquals(setOf("domain-testing/src/commonMain/kotlin/io/github/johnnycube/pock8s/domain/testing/StandardFixtures.kt"), setters)
    }

    /**
     * Only `domain` and the gateway read a request's change (M4-2 review N1): `.change`, `?.change`, `::change`, the data
     * class's `component10` or a destructuring of ten or more names. A screen that read one could pass it on by position
     * with another object's name; inside `data-kube`, `WritesArchitectureTest` keeps it to the write adapter and its
     * request builders. The rule matches the name on any receiver, so no other type of main code calls a property `change`.
     */
    @Test
    fun noCodeOutsideTheDomainAndTheGatewayReadsARequestsChange() {
        val repository = module.canonicalFile.parentFile
        val readers = mainSources(repository, except = setOf("domain", "data-kube"))
            .filter { CHANGE_READ.containsMatchIn(code(it.readText())) }
            .map { it.relativeTo(repository).invariantSeparatorsPath }
            .toSet()
        assertEquals(emptySet(), readers)
    }

    /**
     * Descriptor data never reaches the reviewed table (M4-4 security review): the descriptor engine sends a patch, a scale,
     * a create or a delete, never a verb of the table, and names neither the table nor a standard change. A pack's action
     * below T3 needs a row in `domain`, reviewed with its contract test (M6-2).
     */
    @Test
    fun descriptorDataNeverReachesTheReviewedTable() {
        val repository = module.canonicalFile.parentFile
        val descriptors = mainSources(repository, except = emptySet())
            .filter { it.relativeTo(repository).invariantSeparatorsPath.startsWith("descriptors/") }
            .toList()
        assertTrue(descriptors.isNotEmpty(), "the descriptor engine's sources are there")
        val offenders = descriptors
            .flatMap { file -> DESCRIPTOR_ESCAPES.findAll(code(file.readText())).map { "${file.name}: ${it.value}" } }
            .toList()
        assertEquals(emptyList(), offenders)
    }

    @Test
    fun theStandardActionScansSeeEveryShape() {
        val shapes = listOf<Pair<Regex, String>>(
            mints("Row") to "val r = Row(ActionVerb.PATCH, null) { true }",
            mints("Row") to "val r = StandardActions.`Row`(ActionVerb.PATCH, null) { true }",
            CHANGE_MADE to "val c = StandardChange.Delete(Propagation.ORPHAN, null)",
            CHANGE_MADE to "val c = StandardChange.`Restart`(\"now\")",
            CHANGE_MADE to "val c = \"\${StandardChange.Unschedulable(true)}\"",
            CHANGE_MADE to "val make = StandardChange::RunJob",
            CHANGE_MADE to "import io.github.johnnycube.pock8s.domain.guard.StandardChange.Delete",
            CHANGE_MADE to "import io.github.johnnycube.pock8s.domain.guard.StandardChange as Change",
            DESCRIPTOR_ESCAPES to "val v = ActionVerb.CORDON",
            DESCRIPTOR_ESCAPES to "val v = ActionVerb.`RECONCILE`",
            DESCRIPTOR_ESCAPES to "val v = ActionVerb.valueOf(call.id)",
            DESCRIPTOR_ESCAPES to "val v = ActionVerb.entries.first { it.name == id }",
            DESCRIPTOR_ESCAPES to "val r = request.copy(change = change)",
            DESCRIPTOR_ESCAPES to "import io.github.johnnycube.pock8s.domain.guard.StandardActions",
            // The review's breach files (M4-2 review M2): a screen that drops, swaps or makes up a change.
            CHANGE_SET to "is StandardChange.Delete -> request.copy(change = change.copy(uid = null))",
            CHANGE_SET to "request.copy(change = null, minimumTier = RiskTier.T0_READ)",
            CHANGE_SET to "ActionRequest(ActionVerb.DELETE, GroupKind.POD, namespace, listOf(name), change = taken)",
            CHANGE_SET to "ActionRequest(verb, kind, ns, names,\n    change=c)",
            // M4-2 review N1: the change read from one request, passed on by position, or read at all.
            CHANGE_READ to "val c = read.change",
            CHANGE_READ to "val c = prepared?.request?.change",
            CHANGE_READ to "val c = \"\${read.`change`}\"",
            CHANGE_READ to "val get = ActionRequest::change",
            CHANGE_READ to "val c = read.component10()",
            CHANGE_READ to "val (v, t, n, names, s, p, b, r, m, c) = read",
            CHANGE_READ to "requests.map { (v, t, n, names, s, p, b, r, m, c) -> c }",
        )
        shapes.forEach { (rule, shape) -> assertTrue(rule.containsMatchIn(code(shape)), "not seen by $rule: $shape") }
        val positional = listOf(
            "ActionRequest(read.verb, read.target, read.namespace, listOf(other), null, null, null, null, read.minimumTier, read.change)",
            "ActionRequest(\n v, t, ns, names, s,\n p, b, r, m,\n c,\n)",
            "ActionRequest(verb = v, t, ns, listOf(\"a\", \"b\"), s, p, b, r, m, c)",
            "read.copy(v, t, ns, listOf(other), s, p, b, r, m, c)",
            "read?.copy(v, t, ns, mapOf(1 to 2, 3 to 4).keys.toList(), s, p, b, { x -> x }, m, c)",
            "val make = ::ActionRequest",
            "val again = read::copy",
        )
        positional.forEach { assertTrue(setsAChange(code(it)), "not seen: $it") }
        // What the code does today: a branch tests a type, the engine sends its four verbs, other rows are other types.
        val today = mapOf(
            CHANGE_MADE to listOf("is StandardChange.Restart -> a", "val c: StandardChange? = null"),
            CHANGE_SET to listOf("val change = request.change", "if (change == null) a", "it.copy(step = step)"),
            CHANGE_READ to listOf("val changed = a.changes", "resolution.context.namespace", "val change = ContextChange(n)", "exchange"),
            DESCRIPTOR_ESCAPES to listOf("ActionVerb.PATCH", "ActionVerb.SCALE else ActionVerb.DELETE", "minimumTier = floor"),
            mints("Row") to listOf("ResourceRow(a)", "Row2(a)", "val r: Row = rows.first()"),
        )
        for ((rule, texts) in today) texts.forEach { assertTrue(!rule.containsMatchIn(code(it)), "$rule: $it") }
        // What the request builders outside `domain` do today: named arguments, and nine or fewer.
        listOf(
            "ActionRequest(verb, kind, namespace, listOf(name), change = change)",
            "ActionRequest(verb = v, target = t, namespace = n, names = l, subresource = s, patchType = p, body = b, replicas = r, " +
                "minimumTier = m)",
            "ActionRequest(v, t, n, l, s, p, b, r, m)",
            "state.copy(a, b, c)",
            "listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)",
        ).forEach { assertTrue(!POSITIONAL_REFERENCE.containsMatchIn(code(it)) && positionalChanges(code(it)).isEmpty(), it) }
    }

    @Test
    fun theExecScanSeesEveryShape() {
        listOf(
            "suspend fun a(session: ClusterSession) = session.run { exec.open(ticket, size, scope) }",
            "suspend fun a(session: ClusterSession) = \"\${session.exec.open(ticket, size, scope)}\"",
            "fun a(session: ClusterSession) = with(session) { \"\$exec\" }",
            "fun a(session: ClusterSession) = session.`exec`",
            "fun a(session: ClusterSession) = session::exec",
        ).forEach { assertTrue(EXEC.containsMatchIn(code(it)) && SESSION_PORTS.containsMatchIn(code(it)), it) }
        listOf(
            "override val exec = port",
            "/** session.exec */ val text = \"exec\"",
            "import io.github.johnnycube.$APP.domain.usecase.exec.OpenExecSession",
            "import io . github . johnnycube . $APP . domain . usecase . exec . OpenExecSession",
            "import io.github.johnnycube.$APP.domain.usecase.writes.X",
            "val open = io.github.johnnycube.$APP.domain.usecase.exec.OpenExecSession(gate)",
        ).forEach { assertFalse(SESSION_PORTS.containsMatchIn(code(it)), it) }
    }

    /**
     * Review of 9 December 2026: the scan let any `usecase.` prefix pass, so a local named `usecase` reached a port. Only
     * the domain's own package path, by import or fully qualified, is no port.
     */
    @Test
    fun theSessionPortScanSkipsOnlyTheDomainsPackagePath() {
        listOf(
            "suspend fun a(usecase: ClusterSession) = usecase.writes.send(x)",
            "suspend fun a(usecase: ClusterSession) = usecase . exec . open(t, size, scope)",
            "suspend fun a() = my.usecase.writes.send(x)",
            "import a.usecase.exec.OpenExecSession",
            "suspend fun a(domain: Any) = io.github.johnnycube.$APP.domain.usecase.writes; writes.send(x)",
        ).forEach { assertTrue(SESSION_PORTS.containsMatchIn(code(it)), it) }
    }

    /** A request's change passed by name, by position or through a reference to the constructor or to `copy`. */
    private fun setsAChange(code: String): Boolean =
        CHANGE_SET.containsMatchIn(code) || POSITIONAL_REFERENCE.containsMatchIn(code) || positionalChanges(code).isNotEmpty()

    /**
     * The calls of [REQUEST_CALL] whose tenth argument, the change's place, is not named. Arguments are split at the commas
     * outside brackets, braces and parentheses; a comma inside angle brackets splits too, which can only add arguments,
     * so a call is never seen as shorter than it is.
     */
    private fun positionalChanges(code: String): List<String> = REQUEST_CALL.findAll(code).mapNotNull { call ->
        val arguments = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        var index = call.range.last + 1
        while (index < code.length) {
            val char = code[index++]
            if (char in "([{") depth++
            if (char in ")]}") {
                if (depth == 0) break
                depth--
            }
            if (char == ',' && depth == 0) {
                arguments += current.toString()
                current.clear()
            } else {
                current.append(char)
            }
        }
        if (current.isNotBlank()) arguments += current.toString()
        val tenth = arguments.getOrNull(CHANGE_POSITION) ?: return@mapNotNull null
        if (NAMED_ARGUMENT.containsMatchIn(tenth)) null else call.value + arguments.joinToString(",") + ")"
    }.toList()

    @Test
    fun thePortForwardScanSeesEveryShape() {
        listOf(
            "suspend fun a(session: ClusterSession) = session.run { portForward.open(ticket, scope) }",
            "suspend fun a(session: ClusterSession) = \"\${session.portForward.open(ticket, scope)}\"",
            "fun a(session: ClusterSession) = with(session) { \"\$portForward\" }",
            "fun a(session: ClusterSession) = session.`portForward`",
            "fun a(session: ClusterSession) = session::portForward",
            "fun a(session: ClusterSession) = session.let { s -> s.portForward }",
        ).forEach { assertTrue(PORT_FORWARD.containsMatchIn(code(it)) && SESSION_PORTS.containsMatchIn(code(it)), it) }
        listOf("override val portForward = port", "val forwards = portForwards", "import a.feature.portforward.PortForwardRoute")
            .forEach { assertFalse(SESSION_PORTS.containsMatchIn(code(it)), it) }
    }

    /** An alias would rename a ticket, a window or the port, and the rules above match names. The domain has none. */
    @Test
    fun theDomainRenamesNothing() {
        assertEquals(emptySet(), filesMatching(ALIAS))
    }

    /** The shapes that slipped past earlier scans: a call in a string template, a backticked name, a reference. */
    @Test
    fun theMintScanSeesEveryShape() {
        val ticket = "WriteTicket(cluster, request, false, mark, window, 0L, null)"
        listOf(
            "fun a() = \"\${$ticket}\"",
            "fun a() = `WriteTicket`(cluster, request, false, mark, window, 0L, null)",
            "val a = ::`WriteTicket`",
            "val a = ::WriteTicket",
            "fun a() = \"\"\"\n    a \${\"b \${\n        $ticket\n    } c\"} d\n\"\"\"",
            "fun a() = run { $ticket }",
        ).forEach { assertTrue(mints("WriteTicket").containsMatchIn(code(it)), it) }
        // A type in a signature, an import, a comment and plain string contents are no mint.
        listOf("fun a(t: WriteTicket) = t", "import a.WriteTicket", "// WriteTicket(a)\nval a = \"WriteTicket(a)\"")
            .forEach { assertFalse(mints("WriteTicket").containsMatchIn(code(it)), it) }
        listOf(
            "fun a() = WriteTicket.issue(cluster, request, false, mark, this, window, 0L, null)",
            "fun a() = WriteTicket . `issue`(cluster, request, false, mark, this, window, 0L, null)",
            "fun a() = WriteTicket.Companion.issue(cluster, request, false, mark, this, window, 0L, null)",
            "val a = WriteTicket::issue",
            "val a = WriteTicket.Companion::issue",
            "fun a() = with(WriteTicket) { issue(cluster, request, false, mark, this, window, 0L, null) }",
            "fun a() = WriteTicket.run { issue(cluster, request, false, mark, this, window, 0L, null) }",
            "val factory = WriteTicket.Companion",
            "import io.github.johnnycube.$APP.domain.guard.WriteTicket.Companion.issueTicket",
            "fun a(g: ActionGuard) = with(WriteTicket) { g.issueTicket(cluster, request, false, mark, 0L, null) }",
            "val a = WriteTicket::issueTicket",
        ).forEach { assertTrue(issues("WriteTicket").containsMatchIn(code(it)), it) }
        listOf("fun issue(a: Int) = a", "fun a(t: WriteTicket) = t.claim(guard)", "val p = verifier.issue(purpose)")
            .forEach { assertFalse(issues("WriteTicket").containsMatchIn(code(it)), it) }
    }

    /** Review of pock8s M4-4: a rule that needs a receiver misses a scope function's bare call. */
    @Test
    fun theOpenScanSeesEveryShape() {
        listOf(
            "fun a(window: WriteWindow) = window.open(cluster, epoch)",
            "val go = window::open",
            "fun a(window: WriteWindow) = with(window) { ::open }",
            "fun a(window: WriteWindow) = with(window) { open(cluster, epoch) }",
            "fun a(window: WriteWindow) = window.run { open(cluster, epoch) }",
            "fun a(window: WriteWindow) = window.apply { open (cluster, epoch) }",
            "fun WriteWindow.a() = open(cluster, epoch)",
            "fun a(window: WriteWindow) = window.`open`(cluster, epoch)",
            "fun a(window: WriteWindow) = \"\${window.open(cluster, epoch)}\"",
        ).forEach { assertTrue(OPENS.containsMatchIn(code(it)), it) }
        // A declaration, the sessions' own `open` and a local `val open` are not a window opened.
        listOf(
            "fun open(cluster: ClusterId) = Unit",
            "sessions.open(cluster)",
            "val go = sessions::open",
            "val open = current(cluster)",
            "suspend fun a() = sessions.open(cluster).also { window.isOpen(cluster) }",
        ).forEach { assertFalse(OPENS.containsMatchIn(code(it)), it) }
    }

    @Test
    fun theWritePortScanSeesEveryShape() {
        listOf(
            "suspend fun a(session: ClusterSession) = session.run { writes.send(ticket) }",
            "suspend fun a(session: ClusterSession) = \"\${session.writes.send(ticket)}\"",
            "fun a(session: ClusterSession) = with(session) { \"\$writes\" }",
            "fun a(session: ClusterSession) = session.`writes`",
            "val port = session.writes",
            "fun a(writes: Any) = \"\$writes\"",
        ).forEach { assertTrue(WRITE_PORT.containsMatchIn(code(it)), it) }
        listOf("override val writes = port", "/** session.writes */ val text = \"no writes\"")
            .forEach { assertFalse(WRITE_PORT.containsMatchIn(code(it)), it) }
    }

    @Test
    fun theAliasScanSeesEveryShape() {
        listOf(
            "import io.github.johnnycube.$APP.domain.WriteTicket as Pass",
            "import io.github.johnnycube.$APP.domain.WriteTicket   as   Pass",
            "typealias Pass = io.github.johnnycube.$APP.domain.WriteTicket",
            "internal typealias Pass = WriteTicket",
        ).forEach { assertTrue(ALIAS.containsMatchIn(code(it)), it) }
        listOf("import io.github.johnnycube.$APP.domain.WriteTicket", "val alias = \"typealias A = B\"")
            .forEach { assertFalse(ALIAS.containsMatchIn(code(it)), it) }
    }

    /**
     * `@Suppress("INVISIBLE_REFERENCE")` and its kin let any module call an internal constructor, a ticket's included.
     * The compiler stops them itself: every Kotlin compilation raises `ERROR_SUPPRESSION` to an error (root build
     * file), and it sees through a name split over a concatenation or kept in a constant. This test keeps that flag in
     * place, keeps the flags that undo it or open a module to another (friend paths) out of the repository, tests and
     * build files included, and asks every `@Suppress` to name its warnings in plain literals, so a reader sees what is
     * suppressed.
     */
    @Test
    fun noModuleSuppressesTheVisibilityChecks() {
        val repository = module.canonicalFile.parentFile
        assertTrue(repository.resolve("settings.gradle.kts").isFile, "ran in ${module.absolutePath}")
        val rootBuild = repository.resolve("build.gradle.kts")
        assertTrue(ERROR_SUPPRESSION_IS_AN_ERROR in rootBuild.readText(), "the root build file must raise ERROR_SUPPRESSION")
        val self = module.canonicalFile.resolve("src/jvmTest/kotlin/io/github/johnnycube/$APP/domain/WriteGateArchitectureTest.kt")
        val offenders = ShippedSources.files(repository, setOf("kt", "kts", "properties"), tests = true)
            .filter { it != self }
            .filter { file ->
                val text = file.readText().let { if (file == rootBuild) it.replaceFirst(ERROR_SUPPRESSION_IS_AN_ERROR, "") else it }
                suppressesVisibility(text)
            }
            .map { it.relativeTo(repository).invariantSeparatorsPath }
            .toList()
        assertEquals(emptyList(), offenders)
    }

    @Test
    fun theSuppressionScanSeesEveryShape() {
        listOf(
            "@file:Suppress(\"INVISIBLE_REFERENCE\")",
            "@file:Suppress(\"INVISIBLE_\" + \"REFERENCE\", \"INVISIBLE_\" + \"MEMBER\")",
            "@file:Suppress(\"INVISIBLE\" + \"_REFERENCE\")",
            "@Suppress(\"INVI\" + \"SIBLE_MEMBER\") fun a() = Unit",
            "@Suppress(HIDE)\nconst val HIDE = \"INVIS\" + \"IBLE_REFERENCE\"",
            "@Suppress(Names.HIDDEN) fun a() = Unit",
            "@get:kotlin.Suppress(\n    \"DEPRECATION\",\n    \"\${\"INVISIBLE\"}_MEMBER\",\n)",
            "@Suppress(\"INVISIBLE_MEMBER\", \"DEPRECATION\")",
            "import kotlin.Suppress as Quiet",
            "typealias Quiet = kotlin.Suppress",
            "freeCompilerArgs.add(\"-Xfriend-paths=../domain\")",
            "freeCompilerArgs.add(\"-Xwarning-level=ERROR_SUPPRESSION:warning\")",
            "freeCompilerArgs.add(\"-Xdont-warn-on-error-suppression\")",
            "freeCompilerArgs.add(\"-Xsuppress-warning=ERROR_SUPPRESSION\")",
            // Review of 9 December 2026: Metro's factory reaches a private constructor behind an error-level deprecation.
            "@Suppress(\"DEPRECATION_ERROR\") fun a(g: ActionGuard) = WriteGate.MetroFactory.newInstance(c, s, g, l, k, i)",
            "@file:Suppress(\"DEPRECATION\", \"DEPRECATION_ERROR\")",
            "val f = WriteGate.MetroFactory",
            "val f = WriteGate . MetroFactory . Companion",
            "@Suppress(\"OPT_IN_USAGE_ERROR\") fun a(w: WriteWindow) = WriteWindow.forTests(w)",
            "@Suppress(\"OPT_IN_USAGE_FUTURE_ERROR\")",
        ).forEach { assertTrue(suppressesVisibility(it), it) }
        listOf("@Suppress(\"DEPRECATION\")", "@Suppress(\"MagicNumber\", \"CyclomaticComplexMethod\",)", "val invisible = true")
            .forEach { assertFalse(suppressesVisibility(it), it) }
    }

    /**
     * The test-only factories of the write authority sit behind an internal opt-in marker in `domain`
     * (`SecondWriteAuthority`), and the fixture that uses them behind one in `domain-testing` (`WriteAuthorityFixture`).
     * Only a compiler flag opts in, as no other module can name an internal marker. This test keeps the flags where they
     * are: `domain-testing`'s build file for the first, the root build file, for test compilations, for the second. A
     * flag anywhere else would hand main code a second write authority, or a ticket without a permit, in the debug app,
     * which has `domain-testing` on its classpath for the demo clusters.
     */
    @Test
    fun onlyTheTestFixturesOptIntoASecondWriteAuthority() {
        val repository = module.canonicalFile.parentFile
        val flags = ShippedSources.files(repository, setOf("kts", "properties"), tests = true).flatMap { file ->
            file.readLines().map { it.trim() }.filter { OPT_IN.containsMatchIn(it) && it != COMPOSE_TEST_API }
                .map { "${file.relativeTo(repository).invariantSeparatorsPath}: $it" }
        }.toList()
        assertSameLines(OPT_IN_FLAGS, flags)
        val naming = ShippedSources.files(repository, setOf("kt", "kts", "properties"), tests = true)
            .filter { MARKERS.containsMatchIn(it.readText()) }
            .map { it.relativeTo(repository).invariantSeparatorsPath }
            .filterNot { path -> MARKER_HOMES.any { path.startsWith(it) } || path == "domain/src/jvmTest/kotlin/io/github/johnnycube/$APP/domain/WriteGateArchitectureTest.kt" }
            .toList()
        assertEquals(emptyList(), naming)
    }

    @Test
    fun theOptInScanSeesEveryShape() {
        listOf(
            "compilerOptions.freeCompilerArgs.add(\"-opt-in=io.github.johnnycube.$APP.domain.guard.SecondWriteAuthority\")",
            "freeCompilerArgs += listOf(\"-Xopt-in=\" + marker)",
            "compilerOptions { optIn.add(marker) }",
            "languageSettings.optIn(\"io.github.johnnycube.$APP.domain.testing.\" + \"WriteAuthorityFixture\")",
            "kotlin.compiler.OPTIN=x",
        ).forEach { assertTrue(OPT_IN.containsMatchIn(it), it) }
        listOf("val option = 1", "// a plain line").forEach { assertFalse(OPT_IN.containsMatchIn(it), it) }
    }

    /**
     * What the user did is a `Confirmation`, and only the design system's confirmation sheet makes one, from the button
     * the user held, the name the user typed or (pock8s) the diff the user accepted. A feature passes it on; a feature
     * that built a held confirmation itself would skip the hold.
     */
    @Test
    fun onlyTheConfirmationSheetOfTheDesignSystemMakesConfirmations() {
        val repository = module.canonicalFile.parentFile
        val makers = mainSources(repository, except = setOf("domain"))
            .filter { CONFIRMATION_MADE.containsMatchIn(code(it.readText())) }
            .map { it.relativeTo(repository).invariantSeparatorsPath }
            .toSet()
        assertEquals(setOf(CONFIRMATION_SHEET), makers)
    }

    @Test
    fun theConfirmationScanSeesEveryShape() {
        val made = CONFIRMATIONS.split('|').first()
        listOf(
            "fun a() = Confirmation.$made()",
            "fun a() = Confirmation.`$made`()",
            "fun a() = \"\${confirm(Confirmation.$made())}\"",
            "val make = Confirmation::$made",
            "import io.github.johnnycube.$APP.domain.Confirmation.$made",
            "import io.github.johnnycube.$APP.domain.Confirmation as Ok\nfun a() = Unit",
            "fun a() = Ok.$made()",
            "fun a() = with(Confirmation) { $made() }",
            "fun a() = Confirmation.run { $made() }",
            "typealias Answer = io.github.johnnycube.$APP.domain.Confirmation",
            "fun a() = \"\${io.github.johnnycube.$APP.domain.Confirmation.$made()}\"",
        ).forEach { assertTrue(CONFIRMATION_MADE.containsMatchIn(code(it)), it) }
        CONFIRMATIONS.split('|').forEach { name -> assertTrue(CONFIRMATION_MADE.containsMatchIn(code("val a = Confirmation.$name")), name) }
        listOf("/** Confirmation.$made() */\nfun a(c: Confirmation) = \"$made(\"", "fun a(c: Confirmation) = onConfirm(c)")
            .forEach { assertFalse(CONFIRMATION_MADE.containsMatchIn(code(it)), it) }
    }

    /**
     * Outside `domain` no main source names a port of a session ([SESSION_PORTS]: the write port, and in pock8s the exec
     * and the port-forward port) either: a feature that held one would still need a ticket, which only the use cases of
     * the domain get, but it has no business there. The gateway implements them (`override val writes`), and
     * `domain-testing`, which no release build reaches, fakes them. Other uses of the names are listed line by line in [OTHER_WRITES].
     */
    @Test
    fun noOtherModuleReachesAPortOfASession() {
        val repository = module.canonicalFile.parentFile
        val reaching = mainSources(repository, except = setOf("domain", "domain-testing")).flatMap { file ->
            linesMatching(code(file.readText()), SESSION_PORTS).map { "${file.relativeTo(repository).invariantSeparatorsPath}: $it" }
        }.toList()
        assertTrue(mainSources(repository, except = emptySet()).count() > MIN_SOURCES * 2)
        assertSameLines(OTHER_WRITES, reaching)
    }

    /**
     * Reflection gets past every text scan and past `internal` too: an internal member is public in the bytecode under
     * a mangled name, so `WriteWindow::class.java.methods.first { … }` opens a window and a nested class's constructor
     * builds a held confirmation, from strings no scan reads. So does a getter taken as a function reference
     * (`Class<*>::getMethods`), a `ServiceLoader` with a provider file naming a nested class, a JavaBeans `Expression`
     * or the `Introspector`'s method descriptors, a script engine, deserialisation, and a class loader. No shipped
     * source reflects today, the build logic's included, and none may; nor may Java sources, as Java does not see
     * `internal` at all. [mainCodeUsesOnlyTheAllowedJavaClasses] ends the list: a Java class main code does not use
     * today needs a change of this test first.
     */
    @Test
    fun noMainCodeReflects() {
        val repository = module.canonicalFile.parentFile
        val scanned = mainSources(repository, except = emptySet(), extensions = setOf("kt", "java")).toList()
        val reflecting = scanned
            .filter { it.extension == "java" || REFLECTION.containsMatchIn(code(it.readText())) }
            .map { it.relativeTo(repository).invariantSeparatorsPath }
        val paths = scanned.map { it.relativeTo(repository).invariantSeparatorsPath }
        assertTrue(paths.any { it.startsWith("app-android/src/main/") }, "the app is scanned")
        assertTrue(paths.any { it.startsWith("build-logic/src/main/") }, "the build logic is scanned")
        assertTrue(paths.none { "/src/commonTest/" in it || it.startsWith("build-logic/src/test/") }, "tests are not")
        assertEquals(emptyList(), reflecting)
    }

    @Test
    fun theReflectionScanSeesEveryWayIn() {
        val shapes = listOf(
            // A class by name, a member list by call, by property or by getter reference, a new instance.
            "val c = Class.forName(\"io.github.johnnycube.$APP.domain.WriteTicket\")",
            "val f = Class<*>::forName",
            "val f = ::forName",
            "val c = loader.loadClass(\"x\")",
            "val c = Thread.currentThread().contextClassLoader",
            "val c = WriteWindow::class.java.classLoader",
            "val l = ClassLoader.getSystemClassLoader()",
            "WriteWindow::class.java.methods.first { it.name.startsWith(\"op\" + \"en\") && it.parameterCount == 2 }.invoke(w, c, e)",
            "Confirmation::class.java.classes.first { it.simpleName == \"He\" + \"ld\" }.constructors.first().newInstance(null)",
            "val k = WriteTicket::class.java.declaredConstructors.single()",
            "val m = type.declaredMethods",
            "val f = type.getDeclaredFields()",
            "val c = ticket.javaClass.getDeclaredMethod(\"claim\")",
            "val c = window.javaClass.methods.first { it.name.startsWith(\"open\") }",
            "val c = WriteTicket::class.java.constructors.first()",
            "val c = WriteTicket::class.constructors.first()",
            "val c = WriteWindow::class.members.first()",
            "val c = WriteTicket::class.java.getConstructor()",
            "val c = Confirmation::class.java\n    .classes",
            "val n = Confirmation::class.nestedClasses",
            "val n = type.classes",
            "val n = type.getClasses()",
            "val m = type.getMethods()",
            "val f = type.getField(\"x\")",
            "val f = type.fields",
            "val n = type.getDeclaredClasses",
            "val m = type.getMethod",
            "val i = WriteTicket::class.java.newInstance()",
            "fun a(c: Class<*>) = with(c) { newInstance() }",
            "val o = Confirmation::class.objectInstance",
            "fun a() = with(Confirmation::class) { sealedSubclasses }",
            "val listing = Class<*>::getMethods",
            "val listing = Class<*>::getDeclaredConstructors",
            "val listing = Class<*>::getFields",
            "val listing = Class<*>::getClasses",
            "val listing = KClass<*>::nestedClasses",
            "val listing = Class<*>::methods",
            "val listing = KClass<*>::members",
            "val listing = KClass<*>::declaredMemberFunctions",
            "val m = ::methods",
            "val m = Type::declaredMethods",
            "val m = WriteWindow::class.let(KClass<*>::members)",
            "val g = java.lang.Class::getDeclaredConstructors",
            // Access overrides, method handles, Unsafe, the reflective packages.
            "fun a(c: java.lang.reflect.Constructor<*>) = c.apply { isAccessible = true }",
            "fun a(m: Method) { m.setAccessible(true) }",
            "constructor.isAccessible = true",
            "import java.lang.reflect.Method",
            "import java . lang . reflect . Method",
            "import kotlin.reflect.full.primaryConstructor",
            "import kotlin.reflect.jvm.isAccessible",
            "import kotlin.reflect.KClass",
            "import kotlin.reflect.KProperty1",
            "val t = kotlin.reflect.typeOf<WriteWindow>()",
            "import kotlin.jvm.internal.Reflection",
            "val k = kotlin.jvm.internal.Reflection.getOrCreateKotlinClass(c)",
            "import java.lang.invoke.MethodHandles",
            "val l = MethodHandles.lookup()",
            "val h: VarHandle = x",
            "val u = sun.misc.Unsafe::class",
            "val u = theUnsafe as Unsafe",
            "import jdk.internal.misc.Unsafe",
            // Class and KClass as a type, a cast or a kept class object.
            "fun a(type: Class<*>) = type",
            "fun a(type: KClass<out Any>) = type",
            "fun a(k: Class<out Any>) = k",
            "val t: Class = x",
            "val t: KClass = x",
            "fun a(c: Any) = (c as Class<*>)",
            "fun a(c: Any) = c as? KClass<*>",
            "val t = x.javaClass",
            "val t = Confirmation::class.java.kotlin",
            "fun a(c: Class<*>) = c.kotlin.members",
            "val k = WriteWindow::class",
            "val k = WriteWindow::class.java",
            "fun a() = with(WriteWindow::class.java) { methods.first() }",
            "fun a() = (WriteWindow::class).members",
            "fun a() = (WriteWindow::class.java).fields",
            "fun a() = listOf(WriteWindow::class.java).first().getMethod(\"open\")",
            "val f = window.javaClass.fields",
            "fun a() = WriteWindow::class.let { it.members }",
            // A provider named in a resource file, loaded by its interface.
            "val s = ServiceLoader.load(Confirmation::class.java).first()",
            "import java.util.ServiceLoader",
            // JavaBeans, scripting and deserialisation build or call by name too (reviews L2, N3).
            "val e = java.beans.Expression(Redemption.Granted::class.java, \"new\", arrayOf(ticket)).value",
            "import java.beans.Introspector",
            "val found = Introspector.getBeanInfo(type).methodDescriptors",
            "val found = info.methodDescriptors",
            "fun a(d: MethodDescriptor) = d",
            "fun a(d: PropertyDescriptor) = d",
            "val p = info.propertyDescriptors",
            "fun a(i: BeanInfo) = i",
            "import javax.script.ScriptEngineManager",
            "val e = ScriptEngineManager().getEngineByName(\"js\")",
            "import java.io.ObjectInputStream",
            "val o = ObjectInputStream(input).readObject()",
        )
        shapes.forEach { assertTrue(REFLECTION.containsMatchIn(code(it)), it) }
        // What shipped code does today, in pock8s and poctos: a class for a service, a key spec, an intent or a task, a
        // factory, annotations, a class's name, a JSON helper named fields, members of a cluster or of etcd, and names
        // that only look like it.
        listOf(
            "val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return",
            "SecretKeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE).getKeySpec(key, KeyInfo::class.java)",
            "val checkTask = project.tasks.register(TASK_NAME, CheckModuleDependencies::class.java) {",
            "val document = DocumentBuilderFactory.newInstance().apply {",
            "val d = DocumentBuilderFactory.newInstance()",
            "@SingleIn(AppScope::class)\nfun a() = Unit",
            "data class Members(@Serializable(with = ClusterIdSerializer::class) override val cluster: ClusterId)",
            "@OptIn(ExperimentalMaterial3Api::class)",
            "@OptIn(ExperimentalFoundationApi::class)",
            "else -> failure::class.simpleName?.let(::screaming) ?: \"FAILED\"",
            "error::class.simpleName",
            "launcher.launch(Intent(application, QrScanActivity::class.java))",
            "val intent = Intent(context, MainActivity::class.java)",
            "return when (val members = session.members(config.defaultNode)) {",
            "listOfNotNull(version, status, etcd?.members, etcd?.status)",
            "Part(etcd.members) { members -> }",
            "val f = Objects.fields(obj.raw)",
            "content = Fixtures.fields(\"metadata\" to Fixtures.fields(\"name\" to Fixtures.text(name)))",
            "val options = informerOptions.copy(labelSelector = selectors.labels, fieldSelector = selectors.fields)",
            "startActivity(\n    Intent(this, MainActivity::class.java)\n        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),\n)",
            "val fields = listOf(entry).map { it.encodeToByteArray() }",
            "if (text.none(::isUnsafe)) return text",
            "UnsafeCommandItem()",
            "declaredDependencies.set(project.provider { declaredDependenciesOf(project) })",
            "val locality = parseIpv4(text)?.let(::classifyIpv4)",
            "import org.jetbrains.kotlin.gradle.dsl.JvmTarget",
            "val type = WriteTicket::class.simpleName // Class.forName",
            "sealed interface ClusterRoute : Route",
            "val kotlinVersion = 1",
            "val described = describe(bean)",
        ).forEach { assertFalse(REFLECTION.containsMatchIn(code(it)), it) }
    }

    /**
     * The end of the reflection whack-a-mole: main code names only the Java classes it uses today ([ALLOWED_JAVA]),
     * by import or fully qualified, and nothing of `jdk`, `sun` or `com.sun`. A new one, `java.beans` or
     * `javax.script` say, fails here before any rule above has to know it; a class no longer used leaves the list. The
     * classes of `java.lang` need no import, and [REFLECTION] names the reflective ones (`Class`, `ClassLoader`).
     */
    @Test
    fun mainCodeUsesOnlyTheAllowedJavaClasses() {
        val repository = module.canonicalFile.parentFile
        val used = mainSources(repository, except = emptySet())
            .flatMap { file -> javaClasses(code(file.readText())).map { it to file.relativeTo(repository).invariantSeparatorsPath } }
            .groupBy({ it.first }, { it.second })
        assertEquals(emptyMap(), used.filterKeys { it !in ALLOWED_JAVA }, "Java classes outside the allowlist")
        assertEquals(emptySet(), ALLOWED_JAVA - used.keys, "allowed, but no longer used: take them off the list")
    }

    @Test
    fun theJavaClassScanSeesEveryShape() {
        mapOf(
            "import java.beans.Introspector" to "java.beans.Introspector",
            "val e = java.beans.Expression(type, \"new\", args).value" to "java.beans.Expression",
            "val e = \"\${java.beans.Expression(type, \"new\", args).value}\"" to "java.beans.Expression",
            "import javax.script.ScriptEngineManager" to "javax.script.ScriptEngineManager",
            "import java.io.ObjectInputStream" to "java.io.ObjectInputStream",
            "import java.lang.reflect.*" to "java.lang.reflect.*",
            "val c = java . lang . Class.forName(\"x\")" to "java.lang.Class",
            "import jdk.internal.misc.Unsafe" to "jdk.internal.misc.Unsafe",
            "import sun.misc.Unsafe" to "sun.misc.Unsafe",
            "import com.sun.net.httpserver.HttpServer" to "com.sun.net.httpserver.HttpServer",
            "val m = java.util.concurrent.ConcurrentHashMap<String, String>()" to "java.util.concurrent.ConcurrentHashMap",
            "import java.util.Map.Entry" to "java.util.Map",
            "return java.io.File(path)" to "java.io.File",
            "import java.lang.invoke" to "java.lang.invoke",
        ).forEach { (shape, name) -> assertEquals(setOf(name), javaClasses(code(shape)), shape) }
        // A class object's `.java`, a comment, a string and a package that only ends in `java` name no Java class.
        listOf(
            "val k = getKeySpec(key, KeyInfo::class.java)",
            "context.getSystemService(ClipboardManager::class.java)",
            "val n = Foo::class\n    .java.simpleName",
            "// java.beans.Introspector",
            "val s = \"java.beans.Introspector\"",
            "import org.example.java.Thing",
            "val javaVersion = 17",
        ).forEach { assertEquals(emptySet(), javaClasses(code(it)), it) }
    }

    /**
     * A `META-INF/services` file names a class for `ServiceLoader`, which builds it by reflection, so a nested class
     * of `Confirmation` could be made from a resource file. `ServiceLoader` is forbidden in main code ([REFLECTION]),
     * and no shipped folder holds such a file, of a module, of the app or of the build logic. None does today; a
     * library's own come with the library.
     */
    @Test
    fun noShippedFolderRegistersAService() {
        val repository = module.canonicalFile.parentFile
        val registered = ShippedSources.files(repository, extensions = null)
            .map { it.relativeTo(repository).invariantSeparatorsPath }
            .filter { "META-INF/services/" in it }
            .toList()
        assertEquals(emptyList(), registered)
    }

    /**
     * A build file that adds a directory to a source set compiles code from anywhere into a module, inside its
     * `internal`, and the scans would not see it if it lay in a folder they skip. So no build file adds a source
     * directory, creates a source set, uses `dependsOn` (a set's or a task's), hands sources to a compilation, names a
     * set, a build type or a flavour like a test, touches a task's running (`enabled`, `onlyIf`, the task graph) or its
     * actions (`actions`, `doFirst`, `doLast`), the check, its inputs or its report, reaches another project
     * (`rootProject`, `project(":x").…`, `allprojects`, `parent`) or calls by name (`withGroovyBuilder`, `invokeMethod`,
     * `javaClass`, `getMethod`), but the uses listed in [ALLOWED_BUILD_FILE_LINES], line by line with their reasons.
     * Every `.kts` and `.gradle` file counts, settings files and the build logic's included; the build logic's Kotlin
     * and the root build file, which wires the check and is reviewed by hand, are held to the `srcDir` rule only. The
     * build files are read without comments, strings kept.
     *
     * This is the textual stopgap, and it does not chase names split over strings: build scripts are trusted code, and
     * a change to one needs a human review. The authority is `checkSourceFolders` with its tamper-evident,
     * content-hashed report ([everyModuleChecksItsSourceFolders]).
     */
    @Test
    fun noBuildFileAddsASourceFolder() {
        val repository = module.canonicalFile.parentFile
        val rootBuild = repository.resolve("build.gradle.kts")
        val buildFiles = ShippedSources.files(repository, setOf("kts", "gradle"), tests = true).toList()
        assertTrue(buildFiles.size > MIN_MODULES && rootBuild in buildFiles, "read ${buildFiles.size} build files")
        val logic = ShippedSources.files(repository.resolve("build-logic"), setOf("kt"), tests = true).toList()
        assertTrue(logic.size > 5, "read ${logic.size} files of the build logic")
        fun File.named(lines: List<String>) = lines.map { "${relativeTo(repository).invariantSeparatorsPath}: $it" }
        val found = buildFiles.flatMap { file ->
            val text = file.readText()
            file.named(if (file == rootBuild) linesMatching(code(text), SOURCE_FOLDER) else addsSources(text))
        } + logic.flatMap { file -> file.named(linesMatching(code(file.readText()), SOURCE_FOLDER)) }
        assertSameLines(ALLOWED_BUILD_FILE_LINES, found)
    }

    @Test
    fun theSourceFolderScanSeesEveryWayIn() {
        listOf(
            // A directory or sources added, in every spelling a review used.
            "kotlin { sourceSets.getByName(\"commonMain\").kotlin.srcDir(\"extra\") }",
            "sourceSets[\"main\"].java.srcDirs(\"extra\")",
            "kotlin.srcDirs += file(\"extra\")",
            "java.setSrcDirs(listOf(\"extra\"))",
            "sourceSets.named(\"main\") { java.`srcDir`(\"extra\") }",
            "kotlin.srcDir(\"\${\"extra\"}\")",
            "sourceSets.getByName(\"main\").kotlin.directories += \"extra\"",
            "tasks.withType<KotlinCompile>().configureEach { source(\"extra\") }",
            "tasks.named<KotlinCompile>(\"compileKotlinJvm\") { setSource(files(\"extra\")) }",
            "tasks.named<KotlinCompile>(\"compileKotlinJvm\") { sources.from(file(\"extra\")) }",
            "kotlin { sourceSets.jvmMain.get().kotlin.source(sourceSets.sneak.get().kotlin) }",
            "androidComponents { onVariants { it.sources.kotlin?.addStaticSourceDirectory(\"src/sneakTest/kotlin\") } }",
            "androidComponents { onVariants { it.sources.java?.addGeneratedSourceDirectory(task, Generate::outputDir) } }",
            "androidComponents { onVariants { it.sources.kotlin?.addSrcDir(\"extra\") } }",
            // A source set made or wired.
            "kotlin { sourceSets { val sneakTest by creating { dependsOn(commonMain.get()) }; jvmMain.get().dependsOn(sneakTest) } }",
            "kotlin { sourceSets { jvmMain.get().dependsOn(sneakSet) } }",
            "kotlin.sourceSets.create(\"sneak\")",
            "kotlin { sourceSets.register(\"sneak\") }",
            "kotlin { sourceSets { register(\"sneak\") } }",
            "kotlin { sourceSets.maybeCreate(\"sneak\") }",
            "kotlin { sourceSets { maybeCreate(\"sneak\") } }",
            "kotlin { sourceSets {\n    create(\"sneakTest\") } }",
            "kotlin.sourceSets.getByName(\"jvmMain\").dependsOn(kotlin.sourceSets.getByName(\"sneak\"))",
            "val hiddenSet = kotlin.sourceSets.let { all -> all.create(\"bu\" + \"ild\") }",
            "val made = kotlin.sourceSets.also { it.create(\"sneak\") }",
            "with(kotlin.sourceSets) { create(\"sneak\") }",
            "kotlin.sourceSets\n    .run { register(\"sneak\") }",
            "kotlin { val s = sourceSets\n        .create(\"sneak\" + \"Test\")\n    val wire: (KotlinSourceSet) -> Unit = s::dependsOn }",
            "val link: KotlinSourceSet.(KotlinSourceSet) -> Unit =\n    org.jetbrains.kotlin.gradle.plugin.KotlinSourceSet::dependsOn",
            // Review N4: the probe as it ran, a set wired by names split over strings.
            "val everySet = kotlin.sourceSets\nval made = everySet.create(\"te\" + \"st\")\n" +
                "made.dependsOn(everySet.getByName(\"common\" + \"Main\"))",
            // A build type, flavour or set named like a test.
            "android { buildTypes { create(\"sneakTest\") { } } }",
            "android { productFlavors { register(\"freeTest\") } }",
            "kotlin.sourceSets.named(\"sneakTest\")",
            // A hand at a task's running, at the check, its inputs or its report.
            "tasks.named(\"checkSourceFolders\") { enabled = false }",
            "tasks.matching { it.name == \"check\" + \"Source\" + \"Folders\" }.configureEach { enabled = false }",
            "tasks.named(\"x\") { onlyIf { false } }",
            "tasks.named(\"x\") { setEnabled(false) }",
            "tasks.named(\"CHECKSOURCEfolders\")",
            "gradle.taskGraph.whenReady { allTasks.forEach { it.enabled = false } }",
            "tasks.withType<Task>().configureEach { if (name.endsWith(\"Folders\")) compilesCode.set(false) }",
            "file(\"build/reports/source-folders.txt\").writeText(\"OK\")",
            // Review L1 (f2e): the check's work replaced and its report forged, a folder added through Groovy's builder.
            "tasks.matching { it.name.endsWith(\"Folders\") }.configureEach { actions.clear() }",
            "tasks.named(\"x\") { doFirst { } }",
            "tasks.named(\"x\") { doLast { } }",
            "val id = rootProject.extra[\"sourceFoldersBuildId\"]",
            "kotlin.sourceSets.getByName(\"desktopMain\").kotlin.withGroovyBuilder { (\"src\" + \"Dir\")(\"src/sneakTest/kotlin\") }",
            "kotlin.sourceSets.getByName(\"desktopMain\").kotlin.invokeMethod(\"src\" + \"Dir\", \"src/sneakTest/kotlin\")",
            // Review N4: the check fed another map through reflection.
            "val map = javaClass.getMethod(\"getRead\").invoke(this)",
            "val map = this::class.java.getMethod(\"getRead\").invoke(this)",
            // Another project reached: the domain's test or another module's check.
            "project(\":domain\").tasks.named(\"jvmTest\") { }",
            "project(\":domain\") { }",
            "allprojects { }",
            "subprojects { }",
            "parent!!.tasks",
            "findProject(\":domain\")",
            "gradle.projectsEvaluated { }",
            "gradle.includedBuild(\"x\")",
        ).forEach { shape -> assertTrue(addsSources(shape).isNotEmpty(), "not seen: $shape") }
        // What the build files do today, in pock8s and poctos.
        listOf(
            "kotlin { sourceSets { commonMain.dependencies { implementation(project(\":domain\")) } } }",
            "sourceSets { commonMain.dependencies { api(x) } }",
            "kotlin { sourceSets { matching { it.name.endsWith(\"Test\") }.configureEach { } } }",
            "kotlin { sourceSets { getByName(\"desktopTest\").dependencies { } } }",
            "// The licence texts travel in every APK. The repository keeps the one source.\nval a = 1",
            "// Gradle skips the actions of a copy task without source (the unsigned APK)\nval a = 1",
            "buildTypes { create(\"minified\") { } }",
            "sqldelight { databases { create(\"Pock8sDatabase\") { } } }",
            "sqldelight { databases { create(\"PoctosDatabase\") { } } }",
            "signingConfigs { create(\"release\") {} }",
            "val copy = tasks.register<LicenceAssets>(\"\${variant.name}LicenceAssets\") { }",
            "tasks.withType<Test>().matching { it.name == \"desktopTest\" }.configureEach { }",
            "requested = ReleaseSigning.requested(gradle.startParameter.taskNames),",
            "implementation(project(\":domain\"))",
            "val parentDir = layout.projectDirectory",
        ).forEach { assertEquals(emptyList(), addsSources(it), it) }
        assertTrue(SOURCE_FOLDER.containsMatchIn(code("subprojects { kotlin.srcDir(\"extra\") }")))
        assertFalse(SOURCE_FOLDER.containsMatchIn(code("// srcDir(\"extra\")\nval a = \"srcDir\"")))
    }

    /**
     * The authority. `checkSourceFolders` of every module (build-logic, wired in the root build file) judges what its
     * main compilations read, and the root build file runs this test after all of them. It hands the test this build's
     * id, the folder of every module (`$APP.modules`, from the root's list of projects, so a module with a Groovy or
     * renamed build file counts too) and, per module that compiles code, the folders and files its main compilations
     * read (`$APP.compiled.<module>`), from the root's own providers and not from what a check was fed.
     *
     * The test collects the files under those itself and fails unless every module's report is of this build, holds
     * the fingerprint of the same files and says OK: a check switched off, skipped or left out leaves no report of this
     * build, and a check fed another map (review N4) or whose work a build file replaced (review L1) shows another
     * fingerprint. It also judges the files itself: each lies in its module and is read by the scans, or is the
     * generated code of a main set.
     */
    @Test
    fun everyModuleChecksItsSourceFolders() {
        val repository = module.canonicalFile.parentFile
        val id = property("buildId")
        val modules = property("modules").split(',').filter { it.isNotEmpty() }
        assertTrue(modules.size > MIN_MODULES && "domain" in modules && "app-android" in modules, "modules: $modules")
        val shipped = ShippedSources.files(repository, setOf("kt", "java")).map { it.canonicalFile }.toSet()
        val bad = modules.flatMap { name ->
            val dir = repository.resolve(name).canonicalFile
            val report = dir.resolve("build/reports/source-folders.txt")
            val lines = if (report.isFile) report.readLines() else emptyList()
            val roots = System.getProperty("$APP.compiled.$name")?.split(File.pathSeparator)?.filter { it.isNotEmpty() }
            val compiled = ShippedSources.compiled(roots.orEmpty().map(::File))
            buildList {
                when {
                    lines.firstOrNull() != "build-id: $id" -> add("$name: no report of this build")
                    "compiled: ${ShippedSources.fingerprint(compiled)}" !in lines ->
                        add("$name: the check judged other files than the module compiles")
                    lines.last() != "OK" -> add("$name: ${lines.last()}")
                }
                if (roots != null && roots.isEmpty()) add("$name: compiles code, but nothing it reads was found")
                compiled.forEach { file ->
                    val output = file.startsWith(dir.resolve("build"))
                    when {
                        !file.startsWith(dir) -> add("$name compiles ${file.path}: outside the module")
                        output && !ShippedSources.isGenerated(dir, file) -> add("$name compiles ${file.path}: in the build output")
                        !output && file !in shipped -> add("$name compiles ${file.path}: the scans do not read it")
                    }
                }
            }
        }
        assertEquals(emptyList(), bad)
        assertTrue(modules.count { System.getProperty("$APP.compiled.$it") != null } > MIN_MODULES, "modules that compile code")
    }

    /** What the scans read: a directory outside `src` and a set with a new name, but no test set and no output. */
    @Test
    fun theScansReadEveryDirectoryButTheTests() {
        val root = kotlin.io.path.createTempDirectory("shipped").toFile().canonicalFile
        try {
            val files = listOf(
                "mod/extra/A.kt", "mod/src/commonMain/kotlin/B.kt", "mod/src/sneakyMain/kotlin/C.kt", "mod/src/sneaky/kotlin/D.kt",
                "mod/test/E.kt", "mod/src/commonTest/kotlin/F.kt", "mod/src/jvmTest/kotlin/G.kt", "mod/build/H.kt",
                "mod/src/commonMain/build/I.kt", "mod/src/jvmMain/kotlin/J.java", "mod/src/build/kotlin/K.kt", "mod/build.gradle.kts",
                "build/L.kt", "settings.gradle.kts", "build-logic/src/main/kotlin/M.kt", "build-logic/src/test/kotlin/N.kt",
                "mod/src/sneakTest/kotlin/O.kt", "mod/.kotlin/P.kt",
            )
            files.forEach { root.resolve(it).apply { parentFile.mkdirs() }.writeText("") }
            // A project's build output is skipped, but a folder named build elsewhere is read; so is a set named like a
            // test that is not one of the test sets (checkSourceFolders refuses both).
            val read = setOf(
                "mod/extra/A.kt", "mod/src/commonMain/kotlin/B.kt", "mod/src/sneakyMain/kotlin/C.kt", "mod/src/sneaky/kotlin/D.kt",
                "mod/test/E.kt", "mod/src/commonMain/build/I.kt", "mod/src/build/kotlin/K.kt", "build-logic/src/main/kotlin/M.kt",
                "mod/src/sneakTest/kotlin/O.kt",
            )
            assertEquals(read, ShippedSources.files(root).map { it.relativeTo(root).invariantSeparatorsPath }.toSet())
            files.filter { it.endsWith(".kt") }.forEach { assertEquals(it in read, ShippedSources.isShipped(root, root.resolve(it)), it) }
            val withTests = ShippedSources.files(root, tests = true).map { it.relativeTo(root).invariantSeparatorsPath }
            assertTrue("mod/src/commonTest/kotlin/F.kt" in withTests)
        } finally {
            root.deleteRecursively()
        }
        // build-logic's checkSourceFolders refuses a main compilation's file that lies in a folder named like a test set
        // or like a skipped one, by these shapes; so it refuses at least every folder the scans skip.
        ShippedSources.TEST_SETS.forEach { assertTrue(ShippedSources.isTestNamed(it), it) }
        ShippedSources.SKIPPED_DIRECTORIES.forEach { assertTrue(it == "build" || it == "node_modules" || it.startsWith("."), it) }
    }

    /** The test judges generated code as build-logic's check does: the same patterns, for main sets only. */
    @Test
    fun theTestJudgesGeneratedCodeAsTheCheckDoes() {
        val repository = module.canonicalFile.parentFile
        val check = repository.resolve("build-logic/src/main/kotlin/io/github/johnnycube/$APP/buildlogic/SourceFolders.kt").readText()
        assertEquals(ShippedSources.GENERATED.size, Regex("""Regex\(""\"build/generated/""").findAll(check).count())
        ShippedSources.GENERATED.forEach { assertTrue("Regex(\"\"\"${it.pattern}\"\"\")" in check, it.pattern) }
        val dir = File("/repo/feature-a")
        val compose = "build/generated/compose/resourceGenerator/kotlin"
        assertTrue(ShippedSources.isGenerated(dir, dir.resolve("$compose/commonMainResourceAccessors/A.kt")))
        assertTrue(ShippedSources.isGenerated(dir, dir.resolve("build/generated/sqldelight/code/Db/commonMain/a/Q.kt")))
        assertFalse(ShippedSources.isGenerated(dir, dir.resolve("build/generated/sqldelight/code/Db/commonTest/a/Q.kt")))
        assertFalse(ShippedSources.isGenerated(dir, dir.resolve("build/generated/ksp/A.kt")))
        assertFalse(ShippedSources.isGenerated(dir, dir.resolve("$compose/commonResClassSneak/A.kt")))
    }

    /** Every shipped source of the repository ([ShippedSources]), but those of the top-level directories [except]. */
    private fun mainSources(repository: File, except: Set<String>, extensions: Set<String> = setOf("kt")): Sequence<File> =
        ShippedSources.files(repository, extensions)
            .filter { it.relativeTo(repository).invariantSeparatorsPath.substringBefore('/') !in except }

    private fun property(name: String): String =
        System.getProperty("$APP.$name") ?: fail("$APP.$name is set by the root build file; run the test through Gradle")

    private companion object {
        // What differs between pock8s and poctos: the app, its domain's names and today's legitimate uses.

        const val APP = "pock8s"
        val DOMAIN_ROOT = Regex("""^src/[^/]+/kotlin/io/github/johnnycube/pock8s/domain/""")
        const val MIN_SOURCES = 50
        const val MIN_MODULES = 15
        const val WINDOW = "guard/WriteWindow.kt"
        val WINDOW_OPENERS = setOf("guard/Reauthentication.kt")
        val WRITE_PORT_USERS = setOf("usecase/write/WriteGate.kt", "usecase/write/PreviewWrite.kt")
        const val WRITE_PORT_TYPE = "WritePort"
        val WRITE_PORT_TYPE_NAMERS = setOf("port/WritePort.kt", "port/Sessions.kt")

        /** A standard change made: a constructor call or reference, or an import that could rename one. */
        val CHANGE_MADE = Regex(
            """\bStandardChange\s*\.\s*\w+\s*\(|\bStandardChange\s*::\s*\w+""" +
                """|import\s+[\w.]*\.StandardChange\.|import\s+[\w.]*\bStandardChange\s+as\s""",
        )

        /** A change passed by name to a constructor or a `copy`; a local `val change =` and a comparison do not count. */
        val CHANGE_SET = Regex("""(?<!val )(?<!var )\bchange\s*=(?!=)""")

        /** A call whose arguments [positionalChanges] counts: the request's constructor or any `copy`. */
        val REQUEST_CALL = Regex("""\bActionRequest\s*\(|\.\s*copy\s*\(""")

        /** A reference to the constructor or to a `copy`, which can be called with the change by position later. */
        val POSITIONAL_REFERENCE = Regex("""::\s*(ActionRequest|copy)\b""")

        /** Where `change` is in [io.github.johnnycube.pock8s.domain.guard.ActionRequest]'s constructor, counted from 0. */
        const val CHANGE_POSITION = 9

        /** An argument that names its parameter: `name = value`, not `a == b`. */
        val NAMED_ARGUMENT = Regex("""^\s*\w+\s*=(?!=)""")

        /**
         * A read of a change: a member access or reference on any receiver, the data class's tenth component, or a
         * destructuring of ten or more names (in a declaration or a lambda).
         */
        val CHANGE_READ = Regex("""(\.|::)\s*change\b|\bcomponent10\b|\(([^(),]*,){9,}[^(),]*\)\s*(=(?!=)|->)""")

        /** What the descriptor engine may not name: a verb outside its four, the verbs by name, a change, the table. */
        val DESCRIPTOR_ESCAPES = Regex(
            """\bActionVerb\s*\.\s*(?!(PATCH|CREATE|DELETE|SCALE)\b)\w+|\bStandardChange\b|\bStandardActions\b|\bchange\s*=""",
        )

        /** `exec` is the session's exec port; its declaration (`val exec`) does not count. */
        val EXEC = Regex("""(?<!val )\bexec\b""")

        const val EXEC_USE_CASE = "usecase/exec/OpenExecSession.kt"

        /** `portForward` is the session's port-forward port; its declaration (`val portForward`) does not count. */
        val PORT_FORWARD = Regex("""(?<!val )\bportForward\b""")

        const val PORT_FORWARD_USE_CASE = "usecase/portforward/StartPortForward.kt"
        val WRITE_PORT_DECLARATION = Triple("port/WritePort.kt", "interface WritePort", "}")
        const val CONFIRMATIONS = "Sheet|Typed|DiffAccepted|Implicit"
        const val CONFIRMATION_SHEET = "ui-kit/src/commonMain/kotlin/io/github/johnnycube/pock8s/ui/guard/WriteConfirmation.kt"

        /** The Java classes main code uses today ([mainCodeUsesOnlyTheAllowedJavaClasses]), none of them reflective. */
        val ALLOWED_JAVA = setOf(
            "java.io.ByteArrayInputStream", "java.io.ByteArrayOutputStream", "java.io.DataInputStream", "java.io.DataOutputStream",
            "java.io.EOFException", "java.io.File", "java.io.FileOutputStream", "java.io.IOException", "java.io.InputStream",
            "java.io.Serializable",
            "java.lang.ref.WeakReference",
            "java.net.InetAddress", "java.net.Socket", "java.net.UnknownHostException",
            "java.nio.ByteBuffer",
            "java.nio.channels.FileChannel",
            "java.nio.charset.CharacterCodingException", "java.nio.charset.CodingErrorAction",
            "java.nio.file.Files", "java.nio.file.StandardCopyOption", "java.nio.file.StandardOpenOption",
            "java.security.GeneralSecurityException", "java.security.InvalidAlgorithmParameterException", "java.security.Key",
            "java.security.KeyFactory", "java.security.KeyStore", "java.security.KeyStoreException", "java.security.MessageDigest",
            "java.security.Principal", "java.security.PrivateKey", "java.security.ProviderException", "java.security.SecureRandom",
            "java.security.Signature", "java.security.UnrecoverableKeyException",
            "java.security.cert.CertificateFactory", "java.security.cert.X509Certificate",
            "java.security.spec.PKCS8EncodedKeySpec",
            "java.util.Base64", "java.util.Properties", "java.util.UUID",
            "java.util.concurrent.ExecutorService", "java.util.concurrent.Executors",
            "java.util.concurrent.atomic.AtomicBoolean",
            "java.util.zip.ZipFile",
            "javax.crypto.AEADBadTagException", "javax.crypto.Cipher", "javax.crypto.KeyGenerator", "javax.crypto.SecretKey",
            "javax.crypto.SecretKeyFactory",
            "javax.crypto.spec.GCMParameterSpec", "javax.crypto.spec.SecretKeySpec",
            "javax.net.ssl.X509KeyManager",
            "javax.xml.XMLConstants",
            "javax.xml.parsers.DocumentBuilderFactory",
        )

        /** The build files' own uses of what [noBuildFileAddsASourceFolder] forbids, each with its reason. */
        val ALLOWED_BUILD_FILE_LINES = listOf(
            // The project names.
            "settings.gradle.kts: rootProject.name = \"pock8s\"",
            "build-logic/settings.gradle.kts: rootProject.name = \"build-logic\"",
            // The licence texts and notices of the repository and of kube-kmp, read from the root folder, become assets of
            // every variant: the one generated folder, and not a source one.
            "app-android/build.gradle.kts: val licenceSource = files(ApkLicences.SOURCES.map { rootProject.layout.projectDirectory.dir(it) })",
            "app-android/build.gradle.kts: variant.sources.assets?.addGeneratedSourceDirectory(copy, LicenceAssets::outputDir)",
            "app-android/build.gradle.kts: appNotice.set(rootProject.layout.projectDirectory.file(\"NOTICE\"))",
            "app-android/build.gradle.kts: libraryNotice.from(rootProject.layout.projectDirectory.file(\"../kube-kmp/NOTICE\"))",
            // The app's verification tasks (manifest, licences, signing) run with check, assemble and the signing task.
            "app-android/build.gradle.kts: .configureEach { dependsOn(verify) }",
            "app-android/build.gradle.kts: tasks.matching { it.name == \"check\" }.configureEach { dependsOn(verify, index) }",
            "app-android/build.gradle.kts: tasks.matching { it.name == ReleaseSigning.SIGNING_TASK }.configureEach { dependsOn(verify, index) }",
            "app-android/build.gradle.kts: tasks.matching { it.name == \"packageRelease\" }.configureEach { dependsOn(checkSigning) }",
            // The signing check refuses a release without its key once the task graph is known, in its own actions; it
            // switches no task off and touches no task of the check.
            "app-android/build.gradle.kts: doLast { if (signingProblem != null) throw GradleException(\"\$signingProblem See docs/RELEASING.md.\") }",
            "app-android/build.gradle.kts: gradle.taskGraph.whenReady {",
            "app-android/build.gradle.kts: doLast {",
            // The compile-time fence of the write authority (CapabilityFenceTest) runs in a task of its own with its own
            // heap: the compiler it loads is a configuration of its own, the class leaves jvmTest for that task, and the
            // check runs the task. It adds no source: its snippets are no Kotlin sources of the build.
            "domain/build.gradle.kts: val fenceCompiler: Configuration by configurations.creating {",
            "domain/build.gradle.kts: val jvmTestTask = tasks.named<Test>(\"jvmTest\")",
            "domain/build.gradle.kts: tasks.named(\"check\") { dependsOn(capabilityFence) }",
        )

        /**
         * The ports of a session that change a cluster or open one to the device; their declarations (`override val
         * writes`) and the domain's own package path (`io.github.johnnycube.pock8s.domain.usecase.exec`, by import or fully
         * qualified) do not count. Any other prefix does: a receiver named `usecase` is a receiver.
         */
        val SESSION_PORTS = Regex("""(?<!val )(?<!\bio\s{0,20}\.\s{0,20}github\s{0,20}\.\s{0,20}johnnycube\s{0,20}\.\s{0,20}""" +
            """$APP\s{0,20}\.\s{0,20}domain\s{0,20}\.\s{0,20}usecase\s{0,20}\.\s{0,20})\b(writes|exec|portForward)\b""")

        /**
         * The other uses of [SESSION_PORTS] outside the domain and its fakes ([noOtherModuleReachesAPortOfASession]):
         * the write actions an action sheet or a detail screen offers (`WriteActions`, the RBAC answers), a lock, the
         * gateway's call of kube-kmp's `exec` and the demo clusters' fake shell.
         */
        val OTHER_WRITES = run {
            val detail = "feature-detail/src/commonMain/kotlin/io/github/johnnycube/pock8s/feature/detail"
            val resources = "feature-resources/src/commonMain/kotlin/io/github/johnnycube/pock8s/feature/resources"
            listOf(
                // The settings file is written under a lock named `writes`.
                "app-android/src/main/kotlin/io/github/johnnycube/pock8s/app/platform/FileAppSettingsStore.kt: writes.withLock {",
                // The write actions of the detail screen and of the action sheet, and the RBAC answers for each.
                "$detail/DetailScreen.kt: if (state.actions.writes.isNotEmpty()) {",
                "$detail/DetailScreen.kt: " +
                    "state.actions.writes.filter { it.missing != null }.groupBy { it.missing }.forEach { (missing, writes) ->",
                "$detail/DetailScreen.kt: val (deletes, others) = state.actions.writes.partition { it.action == StandardAction.DELETE }",
                "$detail/DetailScreen.kt: actions = writes.map { writeTitle(it.action) }.joinToString(\"\"),",
                "$detail/DetailViewModel.kt: actions.copy(writes = actions.writes.filter { it.action == null || it.action in offered })",
                "$detail/DetailViewModel.kt: " +
                    "is DetailIntent.Act -> if (state.value.actions.writes.any { it.action == intent.action && it.enabled }) {",
                "$detail/DetailViewModel.kt: " +
                    "actions.value = DetailActions(drillWordOf(found), logs, ordered(writes.map {" +
                    " (action, _) -> WriteActionModel(action, checked = false) }), shell)",
                "$detail/DetailViewModel.kt: " +
                    "val writeAnswers = writes.map { (action, query) -> async { WriteActionModel(action, missing(query)) } }",
                "$detail/DetailViewModel.kt: private fun ordered(writes: List<WriteActionModel>): List<WriteActionModel> =",
                "$detail/DetailViewModel.kt: " +
                    "writes.filter { it.action != StandardAction.DELETE } + writes.filter { it.action == StandardAction.DELETE }",
                "$resources/ActionSheet.kt: " +
                    "sheet.writes.filter { it.action != StandardAction.DELETE }.forEach { WriteItem(it, copy, act) }",
                "$resources/ActionSheet.kt: sheet.writes.filter { it.action == StandardAction.DELETE }.forEach {",
                "$resources/ResourceListViewModel.kt: " +
                    "val enabled = sheet?.row?.key == intent.key && sheet.writes.any { it.action == intent.action && it.enabled }",
                "$resources/ResourceListViewModel.kt: " +
                    "updateSheet(key) { it.copy(writes = answered.offeredNow(read), logs = logsAnswer, checking = false) }",
                "$resources/ResourceListViewModel.kt: updateSheet(key) { sheet -> sheet.copy(writes = sheet.writes.offeredNow(read)) }",
                // The gateway's exec adapter calls kube-kmp's exec, with the ticket it claimed (data-kube's WritesArchitectureTest).
                "data-kube/src/commonMain/kotlin/io/github/johnnycube/pock8s/data/kube/Exec.kt: " +
                    "val exit = client.exec(PODS.obj(target.pod.name, target.pod.namespace), options(spec, size)) { open ->",
                // The demo clusters of the debug build give their fake exec port a fake shell.
                "app-android/src/debug/kotlin/io/github/johnnycube/pock8s/app/DemoClusters.kt: exec.shell = { FakeShell(it) }",
            )
        }

        // The same in pock8s and poctos.

        /** A directory added to a source set, in any build file, the root's included. */
        val SOURCE_FOLDER = Regex("""\b(srcDirs?|setSrcDirs)\b""")

        /**
         * Sources added anywhere: a directory to a source set or a variant, sources to a compilation, a source set made,
         * any `dependsOn`, a set, build type or flavour named like a test, a hand at a task's running, at its actions,
         * at the check, its inputs or its report, another project reached, or a call by name.
         */
        private val ADDS_SOURCES = Regex(
            listOf(
                """\b(srcDirs?|setSrcDirs|addStaticSourceDirectory|addGeneratedSourceDirectory|addSrcDir|addSources|setSource)\b|\.\s*directories\b""",
                """\bsource\s*\(|\bsources\b""",
                """\bby\s+(creating|registering)\b|\b(creating|registering)\s*\{|\bmaybeCreate\s*\(""",
                """\bsourceSets\b\s*(\.\s*)?(\{\s*)?(create|register|maybeCreate|creating)\b""",
                """\bsourceSets\b[\s\S]{0,80}?\.\s*(let|run|apply|also)\s*\{[^}]*\b(create|register|maybeCreate)\s*\(""",
                """\bwith\s*\(\s*[\w.]*\bsourceSets\b""",
                """\bdependsOn\b""",
                """\b(create|register|maybeCreate|named)\s*(<[^>]*>)?\s*\(\s*"[^"]*[tT]est[^"]*"""",
                """\b(buildTypes|productFlavors)\b[^\n]*\bTest\b""",
                """\benabled\s*=|\bsetEnabled\b|\bonlyIf\b|\btaskGraph\b""",
                """(?i:check\W*source\W*folders)|\b(compilesCode|moduleDirectory|buildId)\b|reports/source-folders""",
                """\b(actions|doFirst|doLast|withGroovyBuilder|invokeMethod|rootProject|allprojects|subprojects|findProject)\b""",
                """\b(getMethod|getDeclaredMethod|getMethods|getDeclaredMethods)\b|\bjavaClass\b""",
                """\bproject\s*\(\s*"[^"]*"\s*\)\s*[.{]|\bparent\b""",
                """\bgradle\s*\.\s*(projectsEvaluated|afterProject|beforeProject|addListener|addBuildListener|includedBuild|rootProject)\b""",
            ).joinToString("|"),
        )

        /** Inside a `sourceSets { … }` block, nothing is made and nothing depends on anything. */
        private val IN_SOURCE_SETS = Regex("""\b(create|register|maybeCreate|creating|registering|dependsOn)\b""")

        /** The lines of a build file, without its comments, that add sources ([ADDS_SOURCES], [IN_SOURCE_SETS]). */
        fun addsSources(buildFile: String): List<String> {
            val text = KotlinSource.withoutComments(buildFile)
            val blocks = Regex("""\bsourceSets\s*\{""").findAll(text).map { opening ->
                var depth = 0
                var at = opening.range.last
                do {
                    when (text[at]) {
                        '{' -> depth++
                        '}' -> depth--
                    }
                    at++
                } while (depth > 0 && at < text.length)
                opening.range.last until at
            }.toList()
            val offsets = ADDS_SOURCES.findAll(text).map { it.range.first } +
                IN_SOURCE_SETS.findAll(text).map { it.range.first }.filter { at -> blocks.any { at in it } }
            return lines(text, offsets)
        }

        /** The lines of [text] that [pattern] matches, trimmed, each once. */
        fun linesMatching(text: String, pattern: Regex): List<String> = lines(text, pattern.findAll(text).map { it.range.first })

        /** The lines at [offsets], trimmed: each line once, but two equal lines twice, so an allowed line covers one use. */
        private fun lines(text: String, offsets: Sequence<Int>): List<String> = offsets
            .map { at -> text.lastIndexOf('\n', at) + 1 }
            .distinct()
            .sorted()
            .map { start -> text.substring(start).substringBefore('\n').trim() }
            .toList()

        /** [found] holds the [allowed] lines, each as often as listed, and nothing else; the message names the difference. */
        fun assertSameLines(allowed: List<String>, found: List<String>) {
            val extra = found.toMutableList().apply { allowed.forEach { remove(it) } }
            val gone = allowed.toMutableList().apply { found.forEach { remove(it) } }
            assertEquals(emptyList(), extra, "not allowed")
            assertEquals(emptyList(), gone, "allowed, but no longer there: take them off the list")
        }

        /** See [KotlinSource]: no comments, no string contents, but the code of string templates, and no backticks. */
        fun code(source: String): String = KotlinSource.code(source)

        /** A call or a constructor reference; the type in a signature or an import does not count. */
        fun mints(type: String) = Regex("""::\s*$type\b|\b$type\s*\(""")

        /** A call or a reference of a type's internal factory, also through its companion or a scope function. */
        fun issues(type: String) = Regex(
            """\b$type\s*(\.\s*Companion\s*)?(\.|::)\s*issue\w*|\b$type\s*\.\s*Companion\b|\bwith\s*\(\s*$type\b|""" +
                """\b$type\s*\.\s*(run|let|apply|also)\b""",
        )

        /**
         * A window holder that opens a window in any form: a call with or without a receiver (`with(window) { open(…) }`)
         * or a reference. Not `sessions.open` or `sessions::open`, which open a session, and not a declaration.
         */
        val OPENS = Regex("""(?<!sessions\.)(?<!fun )\bopen\s*\(|(?<!sessions)::\s*open\b""")

        /** The session's write port by name; the gateway's `override val writes` declares it. */
        val WRITE_PORT = Regex("""(?<!val )\bwrites\b""")

        val ALIAS = Regex("""^\s*import\s+\S+\s+as\s|\btypealias\s""", RegexOption.MULTILINE)

        /**
         * Whether a source makes a confirmation: `Confirmation.<kind>`, a reference, an import of one or an alias of
         * the class, or a call of anything named like a kind (`Ok.Sheet()` after `import … as Ok`, `with(Confirmation)`).
         */
        val CONFIRMATION_MADE = Regex(
            """\bConfirmation\s*\.\s*($CONFIRMATIONS)\b|::\s*($CONFIRMATIONS)\b|import\s+[\w.]*\bConfirmation\s*\.|""" +
                """import\s+[\w.]*\bConfirmation\b[\w.]*\s+as\b|typealias\s+\w+\s*=\s*[\w.]*\bConfirmation\b|""" +
                """\b($CONFIRMATIONS)\s*\(""",
        )

        /** A dotted name with any whitespace around its dots, as the compiler reads it. */
        private fun dotted(name: String) = name.split('.').joinToString("""\s*\.\s*""")

        /**
         * Reflection, which reaches what `internal` hides; the same in pock8s and poctos:
         * - a class by name or by a class loader; its methods, constructors, fields, nested classes or instance, by
         *   property, by getter (called or as a function reference), or bare as inside `with(type) { … }`; a new
         *   instance (`DocumentBuilderFactory`'s factory method is no reflection);
         * - access overrides, method handles, `Unsafe`, `ServiceLoader`, and the packages `java.lang.reflect`,
         *   `java.lang.invoke`, `kotlin.reflect` (all of it: `KClass` and `typeOf` too), `kotlin.jvm.internal`,
         *   `sun.misc` and `jdk.internal`;
         * - JavaBeans (`java.beans`, the `Introspector`, its descriptors), scripting (`javax.script`) and
         *   deserialisation (`ObjectInputStream`), which build objects or call methods by name (reviews L2, N3);
         * - a class object kept or handled: `X::class` only as an argument or for its name, `X::class.java` only as an
         *   argument, never in `with(…)`, and no `javaClass` and no `.kotlin`. A `KClass`'s `members` would otherwise
         *   need its own rule, and `members` alone names poctos's cluster and etcd members;
         * - `Class<…>` or `KClass<…>` as a type or in a cast.
         * Allowed by name, for pock8s: its JSON helpers `Objects.fields` and `Fixtures.fields` and a selector's `fields`;
         * and an `Intent(…, X::class.java)` whose flags are added after the call (`LoginLinkActivity`).
         */
        val REFLECTION = Regex(
            listOf(
                """\bClass\s*(\.|::)\s*forName\b|::\s*forName\b|\b(loadClass|defineClass)\b""",
                """\b(ClassLoader|classLoader|contextClassLoader)\b|\bServiceLoader\b""",
                """\bgetDeclared\w*|\bdeclared(Constructors?|Methods?|Fields?|Classes|Members|Functions)\b""",
                """\bget(Declared)?(Methods?|Constructors?|Fields?|Classes|DeclaredClasses)\b""",
                """::\s*(methods|constructors|classes|nestedClasses|members|declared\w*)\b""",
                """\bK?Class\s*<|:\s*K?Class\b|\bas\??\s*K?Class\b""",
                """\b(methods|constructors|classes|nestedClasses|sealedSubclasses)\b|\.\s*objectInstance\b""",
                """(?<!\b(?:Objects|Fixtures|selectors))\.\s*fields\b""",
                """(?<!DocumentBuilderFactory\.)\bnewInstance\b""",
                """\b(isAccessible|setAccessible|trySetAccessible)\b""",
                """\b${dotted("java.lang.reflect")}\b|\b${dotted("java.lang.invoke")}\b|\bMethodHandles?\b|\bVarHandle\b""",
                """\b${dotted("kotlin.reflect")}\b|\b${dotted("kotlin.jvm.internal")}\b""",
                """\b${dotted("sun.misc")}\b|\b${dotted("jdk.internal")}\b|\bUnsafe\b""",
                """\b${dotted("java.beans")}\b|\b(Introspector|BeanInfo|MethodDescriptor|PropertyDescriptor)\b""",
                """\b(methodDescriptors|propertyDescriptors)\b""",
                """\b${dotted("javax.script")}\b|\bScriptEngine\w*|\bObjectInputStream\b""",
                """\bjavaClass\b|(?<!\bimport\s[\w.]{0,200})\.\s*kotlin\b""",
                """::\s*class\b(?!\s*(\.\s*java\s*)?[,)](?!\s*\.(?!\s*addFlags\b))|\s*\.\s*(simpleName|qualifiedName)\b)""",
                """\bwith\s*\(\s*[\w.]*::\s*class\b""",
            ).joinToString("|"),
        )

        /** A name of the Java platform in code, by import or fully qualified: `java`, `javax`, `jdk`, `sun`, `com.sun`. */
        private val JAVA_NAME = Regex("""(?<!\.\s{0,20})\b(javax?|jdk|sun|com\s*\.\s*sun)((\s*\.\s*\w+)+)(\s*\.\s*\*)?""")

        /** The Java classes [code] names: each name up to its first capitalised segment, or the whole name if it has none. */
        fun javaClasses(code: String): Set<String> = JAVA_NAME.findAll(code).map { match ->
            val parts = match.value.replace(Regex("""\s+"""), "").split('.')
            val type = parts.indexOfFirst { it.first().isUpperCase() }
            (if (type < 0) parts else parts.take(type + 1)).joinToString(".")
        }.toSet()

        /** An opt-in in a build or properties file, in any spelling: `-opt-in=`, `-Xopt-in=`, `optIn`. */
        val OPT_IN = Regex("""opt-?in""", RegexOption.IGNORE_CASE)

        /** Every opt-in flag of the repository's build files, line by line ([onlyTheTestFixturesOptIntoASecondWriteAuthority]). */
        val OPT_IN_FLAGS = listOf(
            "build.gradle.kts: if (\"Test\" in name) compilerOptions.freeCompilerArgs.add(" +
                "\"-opt-in=io.github.johnnycube.$APP.domain.testing.WriteAuthorityFixture\")",
            "domain-testing/build.gradle.kts: compilerOptions.freeCompilerArgs.add(\"-opt-in=io.github.johnnycube.$APP.domain.guard.SecondWriteAuthority\")",
        )

        /** The UI modules' test source sets opt into Compose's test API; that line is no write authority's business. */
        const val COMPOSE_TEST_API = "languageSettings.optIn(\"androidx.compose.ui.test.ExperimentalTestApi\")"

        /** The two internal opt-in markers of the write authority's test-only factories, by name. */
        val MARKERS = Regex("""\b(SecondWriteAuthority|WriteAuthorityFixture)\b""")

        /** Where [MARKERS] may be named: the domain and `domain-testing` (sources and build file) and the root build file. */
        val MARKER_HOMES = listOf("domain/src/commonMain/", "domain-testing/src/commonMain/", "domain-testing/build.gradle.kts", "build.gradle.kts")

        /** In the root build file only, once: every Kotlin compilation fails on a suppressed error. */
        const val ERROR_SUPPRESSION_IS_AN_ERROR = "\"-Xwarning-level=ERROR_SUPPRESSION:error\""

        /**
         * Flags that suppress the visibility errors, undo [ERROR_SUPPRESSION_IS_AN_ERROR] or open a module to another; and
         * the suppressions the compiler accepts although they reach past the write authority's fences: `DEPRECATION_ERROR`
         * guards Metro's generated factory, which calls a private `@Inject` constructor (`X.MetroFactory.newInstance`),
         * and `OPT_IN_USAGE_ERROR` guards the test-only factories of the authority (`SecondWriteAuthority`). Nothing in
         * the repository suppresses either, and no source names the generated factory.
         */
        private val FORBIDDEN = Regex(
            """"INVISIBLE_[A-Z_]+"|-Xfriend-paths|friendPaths|-Xdont-warn-on-error-suppression|-Xsuppress-version-warnings""" +
                """|-Xwarning-level|ERROR_SUPPRESSION|-Xsuppress-warning""" +
                """|"DEPRECATION_ERROR"|"OPT_IN_[A-Z_]+"|\bMetroFactory\b""",
        )

        private val SUPPRESS = Regex("""@(\w+:)?(kotlin\.)?Suppress\s*\(""")

        private val SUPPRESS_ALIAS = Regex("""import\s+kotlin\.Suppress\s+as\s|typealias\s+\w+\s*=\s*(kotlin\.)?Suppress\b""")

        /** One warning's name as a plain literal: no concatenation, no constant, no template. */
        private val PLAIN_NAME = Regex("""\s*"[A-Za-z_]+"\s*""")

        fun suppressesVisibility(text: String): Boolean =
            FORBIDDEN.containsMatchIn(text) || SUPPRESS_ALIAS.containsMatchIn(text) ||
                SUPPRESS.findAll(text).any { annotation ->
                    val arguments = argumentsAfter(text, annotation.range.last + 1) ?: return@any true
                    arguments.split(',').filter { it.isNotBlank() }.any { !PLAIN_NAME.matches(it) || "INVISIBLE" in it }
                }

        /** The text between the opening parenthesis before [from] and its closing one, or null if it never closes. */
        private fun argumentsAfter(text: String, from: Int): String? {
            var depth = 1
            for (index in from until text.length) {
                when (text[index]) {
                    '(' -> depth++
                    ')' -> if (--depth == 0) return text.substring(from, index)
                }
            }
            return null
        }
    }
}
