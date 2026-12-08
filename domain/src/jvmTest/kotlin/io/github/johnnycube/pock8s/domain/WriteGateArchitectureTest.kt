package io.github.johnnycube.pock8s.domain

import io.github.johnnycube.pock8s.domain.testing.KotlinSource
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The domain's half of "no code path may bypass `ActionGuard`" (CONTRIBUTING.md, product rules), checked on the sources.
 *
 * The compiler already keeps everything outside `domain` away: tickets, permits, `confirm`, `redeem` and
 * `WriteWindow.open` are internal, and [noModuleSuppressesTheVisibilityChecks] makes sure no module talks the compiler
 * out of that. This test keeps the inside narrow, so a later use case cannot mint a ticket, open a window or reach a
 * write port on the side. `data-kube` has the other half: only its write adapter sends writes, and only with a ticket.
 *
 * The rules match names, not call shapes: a constructor reference (`::WriteTicket`), an alias (`val port =
 * session.writes`), a scope function (`with(session) { writes }`) or a member reference count like a call. The scan
 * reads the code as the compiler does ([KotlinSource]): the code inside a string template counts, backticks do not
 * hide a name, and the domain has no import or type aliases that could rename one. The repository has no Konsist yet
 * (spec, "Test strategy"); a plain scan of the sources does the same for these rules.
 */
class WriteGateArchitectureTest {
    private val module = File(".")
    /**
     * Every `.kt` file of the domain module outside the test sets, wherever a build file put it: a folder added with
     * `srcDir` is read as well ([noBuildFileAddsASourceFolder] forbids the call, this is the second line of defence).
     * A file under a `*Main` set's package folder is named by its path in the package (`guard/ActionGuard.kt`), any
     * other by its path in the module.
     */
    private val sources: Map<String, String> = run {
        val roots = File("src").listFiles().orEmpty().filter { it.isDirectory && it.name.endsWith("Main") }
            .map { it.resolve("kotlin/io/github/johnnycube/pock8s/domain").canonicalFile }
        kotlinFilesOutsideTests(module.canonicalFile).associate { file ->
            val root = roots.firstOrNull { file.startsWith(it) }
            (root ?: module.canonicalFile).let { file.relativeTo(it).invariantSeparatorsPath } to code(file.readText())
        }
    }

    private fun filesMatching(pattern: Regex): Set<String> = sources.filterValues { pattern.containsMatchIn(it) }.keys

    @Test
    fun theSourcesAreThere() {
        assertTrue(sources.size > 50, "ran in ${module.absolutePath}")
    }

    @Test
    fun onlyTheGuardMintsTicketsAndPermits() {
        for (type in listOf("WriteTicket", "GuardPermit", "Granted")) {
            // A call or a constructor reference; the type in a signature or an import does not count.
            assertEquals(setOf("guard/ActionGuard.kt"), filesMatching(mints(type)), type)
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

    @Test
    fun onlyOpenWriteWindowOpensAWindow() {
        // A window holder that names `open` in any form: a call, a reference, an alias's call.
        val windowHolders = filesMatching(Regex("""\bWriteWindow\b""")) - "guard/WriteWindow.kt"
        val opening = windowHolders.filter { OPENS.containsMatchIn(sources.getValue(it)) }.toSet()
        assertEquals(setOf("guard/Reauthentication.kt"), opening)
    }

    @Test
    fun onlyTheWriteUseCasesReachAWritePort() {
        // `writes` is the session's write port: the gate and the dry run are the only code that touches it.
        assertEquals(
            setOf("usecase/write/WriteGate.kt", "usecase/write/PreviewWrite.kt"),
            filesMatching(WRITES),
        )
        assertEquals(setOf("port/WritePort.kt", "port/Sessions.kt"), filesMatching(Regex("""\bWritePort\b""")))
    }

    /**
     * `exec` is the session's exec port, which opens a shell with a ticket: only `OpenExecSession` touches it, and only it
     * hands the gate a sender of its own, which is what gets a granted ticket (M5-3).
     */
    @Test
    fun onlyTheExecUseCaseReachesTheExecPort() {
        assertEquals(setOf(EXEC_USE_CASE), filesMatching(EXEC))
        assertEquals(setOf("port/ExecPort.kt", "port/Sessions.kt"), filesMatching(Regex("""\bExecPort\b""")))
        assertEquals(setOf("usecase/write/WriteGate.kt", EXEC_USE_CASE), filesMatching(Regex("""\bWriteSender\b""")))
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
        val makers = kotlinFilesOutsideTests(repository)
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
     */
    @Test
    fun noCodeOutsideTheDomainSetsARequestsChange() {
        val repository = module.canonicalFile.parentFile
        val setters = kotlinFilesOutsideTests(repository)
            .filter { it.relativeTo(repository).invariantSeparatorsPath.substringBefore('/') != "domain" }
            .filter { CHANGE_SET.containsMatchIn(code(it.readText())) }
            .map { it.relativeTo(repository).invariantSeparatorsPath }
            .toSet()
        // The test fixtures build one request per row for the domain's own tests; `domain-testing` never ships.
        assertEquals(setOf("domain-testing/src/commonMain/kotlin/io/github/johnnycube/pock8s/domain/testing/StandardFixtures.kt"), setters)
    }

    /**
     * Descriptor data never reaches the reviewed table (M4-4 security review): the descriptor engine sends a patch, a scale,
     * a create or a delete, never a verb of the table, and names neither the table nor a standard change. A pack's action
     * below T3 needs a row in `domain`, reviewed with its contract test (M6-2).
     */
    @Test
    fun descriptorDataNeverReachesTheReviewedTable() {
        val repository = module.canonicalFile.parentFile
        val descriptors = kotlinFilesOutsideTests(repository)
            .filter { it.relativeTo(repository).invariantSeparatorsPath.startsWith("descriptors/") }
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
        )
        shapes.forEach { (rule, shape) -> assertTrue(rule.containsMatchIn(code(shape)), "not seen by $rule: $shape") }
        // What the code does today: a branch tests a type, the engine sends its four verbs, other rows are other types.
        val today = mapOf(
            CHANGE_MADE to listOf("is StandardChange.Restart -> a", "val c: StandardChange? = null"),
            CHANGE_SET to listOf("val change = request.change", "if (change == null) a", "it.copy(step = step)"),
            DESCRIPTOR_ESCAPES to listOf("ActionVerb.PATCH", "ActionVerb.SCALE else ActionVerb.DELETE", "minimumTier = floor"),
            mints("Row") to listOf("ResourceRow(a)", "Row2(a)", "val r: Row = rows.first()"),
        )
        for ((rule, texts) in today) texts.forEach { assertTrue(!rule.containsMatchIn(code(it)), "$rule: $it") }
    }

    /** An alias would rename a ticket, a permit or the port, and the rules above match names. The domain has none. */
    @Test
    fun theDomainRenamesNothing() {
        assertEquals(emptySet(), filesMatching(ALIAS))
    }

    /**
     * The shapes that slipped past the first scan: a write inside a string template, a backticked name, an import or
     * type alias. Each must be seen by the rule it tries to get around.
     */
    @Test
    fun theScanSeesThroughTemplatesBackticksAndAliases() {
        val ticket = "WriteTicket(cluster, request, false, mark, window, 0L, null)"
        val shapes = listOf<Pair<Regex, String>>(
            mints("WriteTicket") to "fun a() = \"\${$ticket}\"",
            mints("WriteTicket") to "fun a() = `WriteTicket`(cluster, request, false, mark, window, 0L, null)",
            mints("GuardPermit") to "val a = ::`GuardPermit`",
            mints("Granted") to "fun a() = \"\"\"\${Granted(permit)}\"\"\"",
            OPENS to "fun a(window: WriteWindow) = window.`open`(cluster, 1L)",
            OPENS to "fun a(window: WriteWindow) = \"\${window.open(cluster, 1L)}\"",
            OPENS to "fun a(window: WriteWindow) = with(window) { open(cluster, lockEpoch) }",
            OPENS to "fun a(window: WriteWindow) = window.run { open(cluster, lockEpoch) }",
            OPENS to "fun a(window: WriteWindow) = window.apply { open (cluster, lockEpoch) }",
            OPENS to "fun WriteWindow.a() = open(cluster, lockEpoch)",
            OPENS to "fun a(window: WriteWindow) = with(window) { ::open }",
            mints("Granted") to "fun a(t: WriteTicket) = \"\"\"\n    a \${\"b \${\n        Redemption.Granted(t)\n    } c\"} d\n\"\"\"",
            mints("Granted") to "import guard.Redemption.Granted\nfun a(t: WriteTicket) = run { Granted(t) }",
            WRITES to "suspend fun a(session: ClusterSession) = session.run { writes.send(ticket) }",
            WRITES to "suspend fun a(session: ClusterSession) = \"\${session.writes.send(ticket)}\"",
            WRITES to "fun a(session: ClusterSession) = with(session) { \"\$writes\" }",
            WRITES to "fun a(session: ClusterSession) = session.`writes`",
            EXEC to "suspend fun a(session: ClusterSession) = session.run { exec.open(ticket, size, scope) }",
            EXEC to "suspend fun a(session: ClusterSession) = \"\${session.exec.open(ticket, size, scope)}\"",
            EXEC to "fun a(session: ClusterSession) = with(session) { \"\$exec\" }",
            EXEC to "fun a(session: ClusterSession) = session.`exec`",
            EXEC to "fun a(session: ClusterSession) = session::exec",
            ALIAS to "import io.github.johnnycube.pock8s.domain.guard.WriteTicket as Pass",
            ALIAS to "typealias Pass = io.github.johnnycube.pock8s.domain.guard.WriteTicket",
            CONFIRMATION_MADE to "fun a() = \"\${confirm(Confirmation.Sheet(held = true))}\"",
            CONFIRMATION_MADE to "fun a() = confirm(Confirmation.`Sheet`(held = true))",
            CONFIRMATION_MADE to "import io.github.johnnycube.pock8s.domain.guard.Confirmation as Answer",
            CONFIRMATION_MADE to "typealias Answer = io.github.johnnycube.pock8s.domain.guard.Confirmation",
        )
        shapes.forEach { (rule, shape) -> assertTrue(rule.containsMatchIn(code(shape)), "not seen by $rule: $shape") }
        // A declaration, the sessions' own `open` and a local `val open` are not a window opened.
        listOf("fun open(cluster: ClusterId) = Unit", "sessions.open(cluster)", "val open = current(cluster)")
            .forEach { assertTrue(!OPENS.containsMatchIn(code(it)), it) }
        // Names inside comments and plain string contents still do not count.
        assertTrue(!mints("WriteTicket").containsMatchIn(code("// WriteTicket(a)\nval a = \"WriteTicket(a)\"")))
    }

    @Test
    fun everyFunctionOfAWritePortTakesATicket() {
        val port = sources["port/WritePort.kt"] ?: fail("port/WritePort.kt is gone")
        val writePort = port.substringAfter("interface WritePort").substringBefore("}")
        val functions = Regex("""fun\s+\w+\(([^)]*)\)""").findAll(writePort).map { it.groupValues[1] }.toList()
        assertTrue(functions.isNotEmpty())
        functions.forEach { parameters -> assertTrue("WriteTicket" in parameters, "WritePort function without a ticket: ($parameters)") }
    }

    /**
     * `@Suppress("INVISIBLE_REFERENCE")` and its kin let any module call an internal constructor, a ticket's included.
     * The compiler stops them itself: every Kotlin compilation raises `ERROR_SUPPRESSION` to an error (root build
     * file), and it sees through a name split over a concatenation or kept in a constant. This test keeps that flag in
     * place, keeps the flags that undo it or open a module to another (friend paths) out of the repository, and asks
     * every `@Suppress` to name its warnings in plain literals, so a reader sees what is suppressed.
     */
    @Test
    fun noModuleSuppressesTheVisibilityChecks() {
        val repository = module.canonicalFile.parentFile
        assertTrue(repository.resolve("settings.gradle.kts").isFile, "ran in ${module.absolutePath}")
        val rootBuild = repository.resolve("build.gradle.kts")
        assertTrue(ERROR_SUPPRESSION_IS_AN_ERROR in rootBuild.readText(), "the root build file must raise ERROR_SUPPRESSION")
        val self = File("src/jvmTest/kotlin/io/github/johnnycube/pock8s/domain/WriteGateArchitectureTest.kt").absoluteFile
        val offenders = repository.walkTopDown()
            .onEnter { dir -> dir.name !in SKIPPED_DIRECTORIES }
            .filter { it.isFile && it.extension in setOf("kt", "kts", "properties") && it.absoluteFile != self }
            .filter { file ->
                val text = file.readText().let { if (file == rootBuild) it.replaceFirst(ERROR_SUPPRESSION_IS_AN_ERROR, "") else it }
                suppressesVisibility(text)
            }
            .map { it.relativeTo(repository).invariantSeparatorsPath }
            .toList()
        assertEquals(emptyList(), offenders)
    }

    @Test
    fun theSuppressionScanSeesSplitNames() {
        val shapes = listOf(
            "@file:Suppress(\"INVISIBLE_REFERENCE\")",
            "@file:Suppress(\"INVISIBLE_\" + \"REFERENCE\", \"INVISIBLE_\" + \"MEMBER\")",
            "@file:Suppress(\"INVISIBLE\" + \"_REFERENCE\")",
            "@Suppress(HIDE)\nconst val HIDE = \"INVIS\" + \"IBLE_REFERENCE\"",
            "@get:kotlin.Suppress(\n    \"DEPRECATION\",\n    \"\${\"INVISIBLE\"}_MEMBER\",\n)",
            "@Suppress(\"INVISIBLE_MEMBER\", \"DEPRECATION\")",
            "import kotlin.Suppress as Quiet",
            "typealias Quiet = kotlin.Suppress",
            "freeCompilerArgs.add(\"-Xwarning-level=ERROR_SUPPRESSION:warning\")",
            "freeCompilerArgs.add(\"-Xdont-warn-on-error-suppression\")",
        )
        shapes.forEach { assertTrue(suppressesVisibility(it), it) }
        listOf("@Suppress(\"DEPRECATION\")", "@Suppress(\"MagicNumber\", \"CyclomaticComplexMethod\",)", "val invisible = true")
            .forEach { assertTrue(!suppressesVisibility(it), it) }
    }

    /**
     * What the user did is a [io.github.johnnycube.pock8s.domain.guard.Confirmation], and only the design system's
     * confirmation sheet makes one, from the button the user held, the name the user typed or the diff the user accepted
     * (review L7). A feature passes it on; a feature that built `Sheet(held = true)` itself would skip the hold.
     */
    @Test
    fun onlyTheConfirmationSheetOfTheDesignSystemMakesConfirmations() {
        val repository = module.canonicalFile.parentFile
        val makers = kotlinFilesOutsideTests(repository)
            .filter { it.relativeTo(repository).invariantSeparatorsPath.substringBefore('/') != "domain" }
            .filter { CONFIRMATION_MADE.containsMatchIn(code(it.readText())) }
            .map { it.relativeTo(repository).invariantSeparatorsPath }
            .toSet()
        assertEquals(setOf("ui-kit/src/commonMain/kotlin/io/github/johnnycube/pock8s/ui/guard/WriteConfirmation.kt"), makers)
    }

    /**
     * Reflection gets past every rule above and past `internal` too: `internal` is public in the bytecode, so a module
     * can find a ticket's constructor or a window's `open` by name, from a string the scan cannot read. No main code
     * reflects today, and none may: no class by name, no constructor, method or field lookup, no access override, no
     * method handles, no `Unsafe`. Java sources are out as well, because Java does not see `internal` at all.
     */
    @Test
    fun noMainCodeReflects() {
        val repository = module.canonicalFile.parentFile
        val offenders = kotlinFilesOutsideTests(repository, setOf("kt", "java"))
            .filter { it.extension == "java" || REFLECTION.containsMatchIn(code(it.readText())) }
            .map { it.relativeTo(repository).invariantSeparatorsPath }
            .toList()
        val scanned = kotlinFilesOutsideTests(repository).map { it.relativeTo(repository).invariantSeparatorsPath }
        assertTrue(scanned.any { it.startsWith("app-android/src/main/") }, "the app's sets are scanned")
        assertTrue(scanned.none { "/src/commonTest/" in it || it.startsWith("build-logic/") }, "tests and build logic are not")
        assertEquals(emptyList(), offenders)
    }

    /**
     * `ServiceLoader` builds a class named in a `META-INF/services/<interface>` file, a ticket's or a confirmation's
     * included, and the file is a resource, not code. No source set of a module or of the app carries one (no
     * main code uses `ServiceLoader` either, see [noMainCodeReflects]); a library's own come with the library.
     */
    @Test
    fun noMainResourcesRegisterServices() {
        val repository = module.canonicalFile.parentFile
        val offenders = repository.walkTopDown()
            .onEnter { dir -> dir.name !in SKIPPED_DIRECTORIES && dir.name != "build-logic" && !isTestSourceSet(dir) }
            .filter { it.isFile && "META-INF/services/" in it.relativeTo(repository).invariantSeparatorsPath }
            .map { it.relativeTo(repository).invariantSeparatorsPath }
            .toList()
        assertEquals(emptyList(), offenders)
    }

    @Test
    fun theReflectionScanSeesEveryWayIn() {
        val shapes = listOf(
            "val c = Class.forName(\"io.github.johnnycube.pock8s.domain.guard.Redemption\\\$Granted\")",
            "val c = WriteTicket::class.java.declaredConstructors.first()",
            "val c = ticket.javaClass.getDeclaredMethod(\"claim\")",
            "val c = window.javaClass.methods.first { it.name.startsWith(\"open\") }",
            "val c = WriteTicket::class.java.constructors.first()",
            "val c = WriteTicket::class.constructors.first()",
            "val c = WriteWindow::class.members.first()",
            "val c = WriteTicket::class.java.getConstructor()",
            "val c = Confirmation::class.java.classes.first { it.simpleName == \"Held\" }",
            "val c = Confirmation::class.nestedClasses.first()",
            "val c = Confirmation::class.java\n    .classes",
            "fun a(c: java.lang.reflect.Constructor<*>) = c.apply { isAccessible = true }",
            "fun a(m: Method) { m.setAccessible(true) }",
            "import java.lang.reflect.Method",
            "import kotlin.reflect.full.primaryConstructor",
            "import kotlin.reflect.jvm.isAccessible",
            "import java.lang.invoke.MethodHandles",
            "val u = sun.misc.Unsafe::class",
            "val i = WriteTicket::class.java.newInstance()",
            "val listing = Class<*>::getMethods",
            "val listing = Class<*>::getDeclaredConstructors",
            "val listing = Class<*>::getFields",
            "val listing = Class<*>::getClasses",
            "val listing = KClass<*>::nestedClasses",
            "val listing = Class<*>::methods",
            "val listing = KClass<*>::members",
            "val listing = KClass<*>::declaredMemberFunctions",
            "fun a(type: Class<*>) = type",
            "fun a(type: KClass<out Any>) = type",
            "val t: Class = x",
            "val t: KClass = x",
            "val t = x.javaClass",
            "val t = Confirmation::class.java.kotlin",
            "import kotlin.reflect.KClass",
            "import kotlin.reflect.KProperty1",
            "val s = ServiceLoader.load(Confirmation::class.java).first()",
            "import java.util.ServiceLoader",
        )
        shapes.forEach { assertTrue(REFLECTION.containsMatchIn(code(it)), it) }
        // What main code does today: a JSON helper named fields, a key spec by class, a factory, a class name in a message.
        listOf(
            "val f = Objects.fields(obj.raw)",
            "val k = getKeySpec(key, KeyInfo::class.java)",
            "val d = DocumentBuilderFactory.newInstance()",
            "UnsafeCommandItem()",
            "error::class.simpleName",
            "launcher.launch(Intent(application, QrScanActivity::class.java))",
            "context.getSystemService(ClipboardManager::class.java)",
            "@OptIn(ExperimentalFoundationApi::class)",
            "val kotlinVersion = 1",
        ).forEach { assertTrue(!REFLECTION.containsMatchIn(code(it)), it) }
    }

    /**
     * The code that ships, wherever it lies: every file of [extensions] in the repository outside build output, the
     * build logic (which runs in Gradle only) and the test source sets. A folder a build file added with `srcDir` is
     * therefore scanned like `src/commonMain`.
     */
    private fun kotlinFilesOutsideTests(root: File, extensions: Set<String> = setOf("kt")): List<File> = root.walkTopDown()
        .onEnter { dir -> dir.name !in SKIPPED_DIRECTORIES && dir.name != "build-logic" && !isTestSourceSet(dir) }
        .filter { it.isFile && it.extension in extensions }
        .toList()

    /** A test source set: a direct child of a `src` folder named `test`, `*Test`, `androidTest` or `testFixtures`. */
    private fun isTestSourceSet(dir: File): Boolean =
        dir.parentFile?.name == "src" && (dir.name == "test" || dir.name == "testFixtures" || dir.name.endsWith("Test") || dir.name.endsWith("TestFixtures"))

    /**
     * A build file that adds a source folder (`kotlin.srcDir("extra")`, `srcDirs(...)`, `setSrcDirs(...)`) puts code in
     * the module that no rule above reads by name. None does today, so none may: every build file, settings file and
     * convention plugin is scanned for the calls. Allowed: nothing.
     *
     * A folder can also get into main code without `srcDir`: a source set that main `dependsOn`, an Android variant's
     * `addStaticSourceDirectory`, a build type or flavour named `*Test`, `.source(…)`. The module build files may do
     * none of these either ([MODULE_BUILD_SHAPES]); the one real use is allowed below. This is the textual stopgap;
     * `checkSourceFolders` (build-logic, run by `check`) asks Gradle itself which folders each main compilation reads.
     */
    @Test
    fun noBuildFileAddsASourceFolder() {
        val repository = module.canonicalFile.parentFile
        assertTrue(repository.resolve("settings.gradle.kts").isFile, "ran in ${module.absolutePath}")
        val rootBuild = repository.resolve("build.gradle.kts")
        val offenders = repository.walkTopDown()
            .onEnter { dir -> dir.name !in SKIPPED_DIRECTORIES }
            .filter { it.isFile && (it.extension == "kts" || (it.extension == "kt" && "build-logic" in it.relativeTo(repository).path) || it.extension == "gradle") }
            .filter { file ->
                // Allowed once: the root build file READS the source folders of each main compilation (`set.kotlin.srcDirs`)
                // to hand them to `checkSourceFolders`; it adds none.
                val text = file.readText().let { if (file == rootBuild) it.replace("set.kotlin.srcDirs", "") else it }
                SOURCE_FOLDER.containsMatchIn(code(text))
            }
            .map { it.relativeTo(repository).invariantSeparatorsPath }
            .toList()
        assertEquals(emptyList(), offenders)
        // Every script but the root build file, which wires the check and is reviewed by hand: module builds, nested
        // modules, script plugins, the settings files and the build logic's own.
        val scripts = repository.walkTopDown()
            .onEnter { dir -> dir.name !in SKIPPED_DIRECTORIES - "build-logic" }
            .filter { it.isFile && (it.extension == "kts" || it.extension == "gradle") && it != rootBuild }
        val shaped = scripts.filter { file ->
            var text = file.readText()
            // The licence texts become assets of every variant (app-android): the one generated folder, and not a source one.
            text = text.replace("variant.sources.assets?.addGeneratedSourceDirectory(", "")
            // app-android decides at task-graph time whether releaseApk was asked for (signing); it touches no task of the check.
            text = text.replace("gradle.taskGraph.whenReady", "")
            // Task `dependsOn` is only in app-android (verification tasks); no KMP source set is wired there.
            val tasksOnly = file.parentFile.name == "app-android"
            moduleBuildShapes(code(text), text, tasksOnly)
        }.map { it.relativeTo(repository).invariantSeparatorsPath }.toList()
        assertEquals(emptyList(), shaped)
    }

    /**
     * The authoritative half: `checkSourceFolders` of every module (build-logic) judges the files its main compilations
     * compile, and the root build file makes this test run after all of them, with the id of this build. A check that
     * was disabled, skipped (`enabled = false`, `onlyIf`) or left out leaves no report of this build, and fails here.
     * Build scripts are trusted code: a deliberately obfuscated one can defeat the text rules, so a change to a build
     * file needs a human review; this report is what a reviewer can rely on.
     */
    @Test
    fun everyModuleChecksItsSourceFolders() {
        val repository = module.canonicalFile.parentFile
        val id = System.getProperty("pock8s.buildId") ?: fail("pock8s.buildId is set by the root build file; run the test through Gradle")
        val modules = repository.walkTopDown()
            .onEnter { dir -> dir.name !in SKIPPED_DIRECTORIES }
            .filter { it.isFile && it.name == "build.gradle.kts" && it.parentFile != repository && it.parentFile.name != "build-logic" }
            .map { it.parentFile }.toList()
        assertTrue(modules.size > 15, "found ${modules.size} modules in $repository")
        val bad = modules.mapNotNull { dir ->
            val report = dir.resolve("build/reports/source-folders.txt")
            val lines = if (report.isFile) report.readLines() else emptyList()
            val name = dir.relativeTo(repository).invariantSeparatorsPath
            when {
                lines.firstOrNull() != "build-id: $id" -> "$name: no report of this build"
                lines.lastOrNull() != "OK" -> "$name: ${lines.lastOrNull()}"
                else -> null
            }
        }
        assertEquals(emptyList(), bad)
    }

    @Test
    fun theSourceFolderScanSeesEveryWayIn() {
        listOf(
            "kotlin { sourceSets { val sneakTest by creating { dependsOn(commonMain.get()) }; jvmMain.get().dependsOn(sneakTest) } }",
            "kotlin { sourceSets { jvmMain.get().dependsOn(sneakSet) } }",
            "kotlin.sourceSets.create(\"sneak\")",
            "kotlin { sourceSets.register(\"sneak\") }",
            "kotlin { sourceSets.maybeCreate(\"sneak\") }",
            "androidComponents { onVariants { it.sources.kotlin?.addStaticSourceDirectory(\"src/sneakTest/kotlin\") } }",
            "androidComponents { onVariants { it.sources.java?.addGeneratedSourceDirectory(task, Task::out) } }",
            "kotlin { sourceSets.jvmMain.get().kotlin.source(sourceSets.sneak.get().kotlin) }",
            "android { buildTypes { create(\"sneakTest\") } }",
            "android { productFlavors { register(\"sneakTest\") } }",
            "tasks.named(\"checkSourceFolders\") { enabled = false }",
            "tasks.matching { it.name == \"check\" + \"Source\" + \"Folders\" }.configureEach { enabled = false }",
            "tasks.named(\"x\") { onlyIf { false } }",
            "gradle.taskGraph.whenReady { graph -> graph.allTasks.forEach { it.enabled = true } }",
            "tasks.named<KotlinCompile>(\"compileKotlinJvm\") { source(file(\"src/sneakTest/kotlin\")) }",
            "tasks.named<KotlinCompile>(\"compileKotlinJvm\") { setSource(file(\"src/sneakTest/kotlin\")) }",
            "tasks.named<KotlinCompile>(\"compileKotlinJvm\") { sources.from(file(\"src/sneakTest/kotlin\")) }",
            "kotlin { val s = sourceSets\n        .create(\"sneak\" + \"Test\")\n    val wire: (KotlinSourceSet) -> Unit = s::dependsOn }",
            "kotlin { val wire: (KotlinSourceSet) -> Unit = main::dependsOn }",
            "kotlin { sourceSets {\n    create(\"sneakTest\") } }",
            "tasks.named(\"CHECKSOURCEfolders\")",
        ).forEach { shape ->
            assertTrue(moduleBuildShapes(code(shape), shape, tasksOnly = false), "not seen: $shape")
        }
        // What the module build files do today: task wiring in app-android, a dependency, a named database, a signing config.
        assertTrue(!moduleBuildShapes(code("tasks.matching { it.name == \"check\" }.configureEach { dependsOn(verify) }"), "", tasksOnly = true))
        listOf("sourceSets { commonMain.dependencies { api(x) } }", "sqldelight { databases { create(\"Pock8sDatabase\") {} } }", "signingConfigs { create(\"release\") {} }")
            .forEach { assertTrue(!moduleBuildShapes(code(it), it, tasksOnly = true), it) }
        listOf(
            "kotlin { sourceSets.getByName(\"commonMain\").kotlin.srcDir(\"extra\") }",
            "sourceSets[\"main\"].java.srcDirs(\"extra\")",
            "sourceSets { main { java.setSrcDirs(listOf(\"extra\")) } }",
            "kotlin.sourceSets.commonMain { kotlin.srcDirs += file(\"extra\") }",
            "sourceSets.named(\"main\") { java.`srcDir`(\"extra\") }",
            "kotlin.srcDir(\"\${\"extra\"}\")",
        ).forEach { assertTrue(SOURCE_FOLDER.containsMatchIn(code(it)), it) }
        assertTrue(!SOURCE_FOLDER.containsMatchIn(code("// srcDir(\"extra\")\nval a = \"srcDir\"")))
    }

    private companion object {
        /** A call or a reference that adds a source folder to a source set. */
        val SOURCE_FOLDER = Regex("""\b(srcDirs?|setSrcDirs)\b""")

        /**
         * What puts a folder into main code without `srcDir` (see [noBuildFileAddsASourceFolder]): a source set made or
         * wired, an Android source folder, `.source(…)`, a build type or flavour named `*Test`, and a hand at this check.
         */
        val MODULE_BUILD_SHAPES = listOf(
            Regex("""\bby\s+creating\b|\bcreating\s*\{|\bmaybeCreate\s*\(|\bsourceSets\b\s*(\.\s*)?(\{\s*)?(create|register|maybeCreate|creating)\b"""),
            Regex("""\b(addStaticSourceDirectory|addGeneratedSourceDirectory|addSrcDir|addSources)\b"""),
            // Sources added on a compile task, with or without a receiver (`checkSourceFolders` sees these in the compile tasks).
            Regex("""\b(source|setSource)\s*\(|\bsources\b"""),
            // Switching a task off or making it conditional: the check, or the test that reads its report.
            Regex("""\benabled\s*=|\bsetEnabled\b|\bonlyIf\b|\btaskGraph\b"""),
        )
        /** The check is fed and wired in the root build file only; a module that names it could switch it off. */
        val TOUCHES_CHECK = Regex("""check\W*source\W*folders|\bsourceRoots\b|\brootsRequired\b""", RegexOption.IGNORE_CASE)
        val DEPENDS_ON = Regex("""\bdependsOn\b""")
        val TEST_NAMED = Regex("""\b(create|register|maybeCreate|named)\s*\(\s*"\w*Test"|\b(buildTypes|productFlavors)\b[^\n]*\bTest\b""")

        fun moduleBuildShapes(code: String, raw: String, tasksOnly: Boolean): Boolean =
            MODULE_BUILD_SHAPES.any { it.containsMatchIn(code) } || TEST_NAMED.containsMatchIn(raw) || TOUCHES_CHECK.containsMatchIn(raw) ||
                (!tasksOnly && DEPENDS_ON.containsMatchIn(code))

        val SKIPPED_DIRECTORIES = setOf("build", ".gradle", ".git", ".kotlin", ".idea", "node_modules", ".notes")

        /** See [KotlinSource]: no comments, no string contents, but the code of string templates, and no backticks. */
        fun code(source: String): String = KotlinSource.code(source)

        /** A call or a constructor reference; the type in a signature or an import does not count. */
        fun mints(type: String) = Regex("""::\s*$type\b|\b$type\s*\(""")

        /** `writes` is the session's write port; its declaration (`val writes`) does not count. */
        val WRITES = Regex("""(?<!val )\bwrites\b""")

        /** `exec` is the session's exec port; its declaration (`val exec`) does not count. */
        val EXEC = Regex("""(?<!val )\bexec\b""")

        const val EXEC_USE_CASE = "usecase/exec/OpenExecSession.kt"

        /**
         * A window holder that calls or references `open` in any form: on a receiver, an alias, or none, as inside
         * `with(window) { … }` or `window.run { … }`. Not `sessions.open`, not a declaration, and not a local `val open`.
         */
        val OPENS = Regex("""(?<!sessions\.)(?<!fun )\bopen\s*\(|::\s*open\b""")

        /**
         * Every way into reflection that main code has no use for (the rule is the same in poctos): a class by name, a member
         * list by call, by getter reference (`Class<*>::getMethods`) or by property (`.constructors`, `::members`,
         * `.classes`, `nestedClasses`), the types `Class` and `KClass` themselves (a function that takes one can be handed
         * `Confirmation::class.java`), `javaClass`, `.kotlin` on a class object, all of `kotlin.reflect`, access overrides,
         * method handles, `Unsafe` and `ServiceLoader` (it builds a class named in a `META-INF/services` file). `X::class`
         * and `Intent(…, X::class.java)` name no type and stay allowed. No main code needs an exception today.
         */
        val REFLECTION = Regex(
            """\bClass\s*\.\s*forName\b|\bgetDeclared\w*|\bdeclared(Constructors|Methods|Fields|Classes)\b""" +
                """|\bget(Declared)?(Methods?|Constructors?|Fields?|Classes|DeclaredClasses)\b""" +
                """|\.\s*(constructors|methods|members|classes|nestedClasses)\b|::\s*(methods|constructors|classes|nestedClasses|members|declared\w*)""" +
                """|\bK?Class\s*<|:\s*K?Class\b|\bjavaClass\b|\.\s*kotlin\b|\.java\s*\.\s*newInstance\b""" +
                """|\b(isAccessible|setAccessible|trySetAccessible)\b|\bjava\.lang\.(reflect|invoke)\b|\bMethodHandles?\b""" +
                """|\bkotlin\.reflect\b|\bsun\.misc\b|\bUnsafe\b|\bServiceLoader\b""",
        )

        /** A standard change made: a constructor call or reference, or an import that could rename one. */
        val CHANGE_MADE = Regex(
            """\bStandardChange\s*\.\s*\w+\s*\(|\bStandardChange\s*::\s*\w+""" +
                """|import\s+[\w.]*\.StandardChange\.|import\s+[\w.]*\bStandardChange\s+as\s""",
        )

        /** A change passed by name to a constructor or a `copy`; a local `val change =` and a comparison do not count. */
        val CHANGE_SET = Regex("""(?<!val )(?<!var )\bchange\s*=(?!=)""")

        /** What the descriptor engine may not name: a verb outside its four, the verbs by name, a change, the table. */
        val DESCRIPTOR_ESCAPES = Regex(
            """\bActionVerb\s*\.\s*(?!(PATCH|CREATE|DELETE|SCALE)\b)\w+|\bStandardChange\b|\bStandardActions\b|\bchange\s*=""",
        )

        val ALIAS = Regex("""^\s*import\s+\S+\s+as\s|\btypealias\s""", RegexOption.MULTILINE)

        val CONFIRMATION_MADE = Regex(
            """\bConfirmation\s*\.\s*(Sheet|Typed|DiffAccepted|Implicit)\b|::\s*(Sheet|Typed)\b|import\s+[\w.]*\.Confirmation\.""" +
                """|import\s+[\w.]*\bConfirmation\s+as\s|typealias\s+\w+\s*=\s*[\w.]*\bConfirmation\b""",
        )

        /** In the root build file only, once: every Kotlin compilation fails on a suppressed error. */
        const val ERROR_SUPPRESSION_IS_AN_ERROR = "\"-Xwarning-level=ERROR_SUPPRESSION:error\""

        /** Flags that suppress the visibility errors, undo [ERROR_SUPPRESSION_IS_AN_ERROR] or open a module to another. */
        val FORBIDDEN = Regex(
            """"INVISIBLE_[A-Z_]+"|-Xfriend-paths|friendPaths|-Xdont-warn-on-error-suppression|-Xsuppress-version-warnings""" +
                """|-Xwarning-level|ERROR_SUPPRESSION|-Xsuppress-warning""",
        )

        val SUPPRESS = Regex("""@(\w+:)?(kotlin\.)?Suppress\s*\(""")

        val SUPPRESS_ALIAS = Regex("""import\s+kotlin\.Suppress\s+as\s|typealias\s+\w+\s*=\s*(kotlin\.)?Suppress\b""")

        /** One warning's name as a plain literal: no concatenation, no constant, no template. */
        val PLAIN_NAME = Regex("""\s*"[A-Za-z_]+"\s*""")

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
