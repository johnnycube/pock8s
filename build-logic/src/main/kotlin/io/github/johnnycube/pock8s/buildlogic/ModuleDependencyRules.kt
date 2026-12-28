package io.github.johnnycube.pock8s.buildlogic

import java.io.Serializable

/**
 * The layer a module belongs to. The dependency rule of the app (CONTRIBUTING.md, "Modules") is stated per
 * layer, so every module must map to exactly one kind before its dependencies can be judged.
 */
enum class ModuleKind {
    DOMAIN,
    DOMAIN_TESTING,
    NAVIGATION,
    DESCRIPTORS,

    /** The terminal emulator core: pure Kotlin, no module and no library besides the standard library. */
    TERMINAL_CORE,
    UI_KIT,

    /** Screenshot and Compose test helpers shared by the UI modules. Test configurations only, like [DOMAIN_TESTING]. */
    UI_TESTING,
    DATA,

    /** The Kubernetes gateway: the only module besides [DATA_KUBE_WRITES] that knows kube-kmp, and it reads only. */
    DATA_KUBE,

    /**
     * The write channel of the gateway: the only module that may declare kube-kmp's writes artifact and opt in to its
     * writes. It depends on `domain` alone among the app's modules, and only [DATA_KUBE] and the app use it.
     */
    DATA_KUBE_WRITES,

    /**
     * The decoder of Helm's stored releases: base64, gzip and JSON of hostile bytes. It knows the domain alone, and of
     * the libraries only the standard library, coroutines and JSON: no client, no network, no database, so a decoded
     * release cannot leave through it.
     */
    DATA_HELM,

    /**
     * The decoders of the observability APIs: metrics-server's answers, hostile bytes like Helm's. It knows the domain
     * alone, and of the libraries only the standard library and JSON: no client, no network, no database. The gateway reads,
     * the domain hands the answers here.
     */
    DATA_OBSERVABILITY,

    /**
     * The demo cluster: a made-up cluster in memory. It is main code, so it is held as pure as the decoders: the domain
     * alone, and of the libraries only the standard library and coroutines. No client that could reach a network and nothing
     * that holds a credential is on its classpath. Of the platform's own classes it uses the listening socket, in one file that
     * its tests hold to the loopback address.
     */
    DATA_DEMO,
    FEATURE,
    APP,
    ;

    companion object {
        private val exact = mapOf(
            "domain" to DOMAIN,
            "domain-testing" to DOMAIN_TESTING,
            "navigation" to NAVIGATION,
            "descriptors" to DESCRIPTORS,
            "terminal-core" to TERMINAL_CORE,
            "ui-kit" to UI_KIT,
            "ui-testing" to UI_TESTING,
            "data-kube" to DATA_KUBE,
            "data-kube-writes" to DATA_KUBE_WRITES,
            "data-helm" to DATA_HELM,
            "data-observability" to DATA_OBSERVABILITY,
            "data-demo" to DATA_DEMO,
        )

        private val prefixes = listOf(
            "data-" to DATA,
            "feature-" to FEATURE,
            "app-" to APP,
        )

        /**
         * Classifies by name so a new module is covered the moment it is included: `data-vault` is an adapter,
         * `feature-logs` a feature, `app-ios` a shell. A name that fits nothing returns null and fails the check,
         * because guessing a layer would let a new module escape the rule.
         */
        fun of(moduleName: String): ModuleKind? =
            exact[moduleName] ?: prefixes.firstOrNull { (prefix, _) -> moduleName.startsWith(prefix) }?.second

        /**
         * The modules that hold the client library and the credentials: the gateway and its write channel. They build for
         * the JVM alone, which Android consumes, because the write fence is the compile classpath and Kotlin/Native does
         * not keep a library's implementation dependencies off it.
         */
        val GATEWAYS: Set<ModuleKind> = setOf(DATA_KUBE, DATA_KUBE_WRITES)
    }
}

/** One dependency as written in a build file, before any resolution or substitution. */
data class DeclaredDependency(
    val configuration: String,
    val target: String,
    val isProject: Boolean,
) : Serializable {
    companion object {
        private const val serialVersionUID = 1L

        fun project(configuration: String, path: String) = DeclaredDependency(configuration, path, isProject = true)

        fun external(configuration: String, group: String?, name: String) =
            DeclaredDependency(configuration, "${group.orEmpty()}:$name", isProject = false)
    }
}

/**
 * The module dependency rule as data. Kept free of Gradle types so it is unit tested without a build, and so the
 * rule reads as one table when a module is added.
 */
object ModuleDependencyRules {
    /** Module kinds each kind may use in production code. [ModuleKind.APP] is the composition root. */
    private val allowedProjectKinds: Map<ModuleKind, Set<ModuleKind>> = mapOf(
        ModuleKind.DOMAIN to emptySet(),
        ModuleKind.DOMAIN_TESTING to setOf(ModuleKind.DOMAIN),
        ModuleKind.NAVIGATION to setOf(ModuleKind.DOMAIN),
        ModuleKind.DESCRIPTORS to setOf(ModuleKind.DOMAIN),
        // A parser of hostile bytes knows nothing of the app: no domain, no cluster, no credential can reach it.
        ModuleKind.TERMINAL_CORE to emptySet(),
        ModuleKind.UI_KIT to setOf(ModuleKind.DOMAIN, ModuleKind.NAVIGATION, ModuleKind.TERMINAL_CORE),
        ModuleKind.UI_TESTING to setOf(ModuleKind.DOMAIN, ModuleKind.NAVIGATION, ModuleKind.UI_KIT),
        ModuleKind.DATA to setOf(ModuleKind.DOMAIN),
        // The gateway hands the write channel the clients it builds; the one named exception to "adapters never depend
        // on each other".
        ModuleKind.DATA_KUBE to setOf(ModuleKind.DOMAIN, ModuleKind.DATA_KUBE_WRITES),
        ModuleKind.DATA_KUBE_WRITES to setOf(ModuleKind.DOMAIN),
        ModuleKind.DATA_HELM to setOf(ModuleKind.DOMAIN),
        ModuleKind.DATA_OBSERVABILITY to setOf(ModuleKind.DOMAIN),
        ModuleKind.DATA_DEMO to setOf(ModuleKind.DOMAIN),
        ModuleKind.FEATURE to setOf(ModuleKind.DOMAIN, ModuleKind.UI_KIT, ModuleKind.NAVIGATION, ModuleKind.TERMINAL_CORE),
        // Everything except another shell and the test helpers: test doubles must never ship in the app.
        ModuleKind.APP to ModuleKind.entries.toSet() - ModuleKind.APP - ModuleKind.DOMAIN_TESTING - ModuleKind.UI_TESTING,
    )

    /** Modules every test source set may use on top of its production dependencies. */
    private val testOnlyKinds = setOf(ModuleKind.DOMAIN_TESTING, ModuleKind.UI_TESTING)

    /**
     * Modules, by name, that the tests of one kind may use besides [testOnlyKinds]. The demo cluster's tests store its row in
     * the app's own database, whose checks decide whether the row is valid, and read its Helm releases, its usage and the objects
     * of a pack with the app's own decoders and the pack itself, whose YAML the gateway's module reads. Its main code may use none
     * of them.
     */
    private val testOnlyModules =
        mapOf(ModuleKind.DATA_DEMO to setOf("data-db", "data-helm", "data-kube", "data-observability", "descriptors"))

    /**
     * External libraries the pure Kotlin modules may use in production code. The domain uses coroutines and the
     * Metro annotations (docs/decisions/0001), nothing with JSON, IO or a platform. The terminal core uses the standard
     * library alone (docs/decisions/0004). The Helm decoder adds JSON, and inflates with the JDK; the observability
     * decoders add JSON alone; the demo cluster uses coroutines alone.
     */
    private val pureExternalAllowLists: Map<ModuleKind, List<String>> = mapOf(
        ModuleKind.DOMAIN to listOf(
            "org.jetbrains.kotlin:kotlin-stdlib",
            "org.jetbrains.kotlinx:kotlinx-coroutines-core",
            "dev.zacsweers.metro:runtime",
        ),
        ModuleKind.TERMINAL_CORE to listOf("org.jetbrains.kotlin:kotlin-stdlib"),
        ModuleKind.DATA_HELM to listOf(
            "org.jetbrains.kotlin:kotlin-stdlib",
            "org.jetbrains.kotlinx:kotlinx-coroutines-core",
            "org.jetbrains.kotlinx:kotlinx-serialization-json",
        ),
        ModuleKind.DATA_OBSERVABILITY to listOf(
            "org.jetbrains.kotlin:kotlin-stdlib",
            "org.jetbrains.kotlinx:kotlinx-serialization-json",
        ),
        ModuleKind.DATA_DEMO to listOf(
            "org.jetbrains.kotlin:kotlin-stdlib",
            "org.jetbrains.kotlinx:kotlinx-coroutines-core",
        ),
    )

    /** Only the Kubernetes gateway adapter knows the client library (CONTRIBUTING.md, "Modules"). */
    private const val KUBE_KMP_PREFIX = "kube-kmp"

    /**
     * The library's writes artifact. Only the write channel declares it, in any configuration, tests included: a module
     * without it on its compile classpath cannot call a write. `checkCompileClasspaths` judges what resolves.
     */
    const val WRITES_ARTIFACT = "kube-kmp-writes"

    /** The modules that may declare [KUBE_KMP_PREFIX] artifacts, and the one that may declare [WRITES_ARTIFACT]. */
    private val libraryKinds = setOf(ModuleKind.DATA_KUBE, ModuleKind.DATA_KUBE_WRITES)
    private val writesKind = ModuleKind.DATA_KUBE_WRITES

    private val bucketSuffixes = listOf("Api", "Implementation", "CompileOnly", "CompileOnlyApi", "RuntimeOnly")
    private val bucketNames = setOf("api", "implementation", "compileOnly", "compileOnlyApi", "runtimeOnly")

    /**
     * True for configurations a build file declares dependencies in (`commonMainApi`, `implementation`,
     * `debugRuntimeOnly`). Resolvable and tool configurations such as compiler plugin classpaths are skipped:
     * the Kotlin and Android plugins fill them with their own artifacts, which says nothing about layering.
     */
    fun isDeclarationBucket(configuration: String): Boolean =
        configuration in bucketNames || bucketSuffixes.any { configuration.endsWith(it) && configuration.length > it.length }

    /** Test source sets may use the shared fakes in `domain-testing`; production source sets may not. */
    fun isTestConfiguration(configuration: String): Boolean = configuration.contains("test", ignoreCase = true)

    /**
     * `debugImplementation` and friends of the app. Until the data adapters exist, the debug app runs on the fakes of
     * `domain-testing` so it launches and is navigable; the release variant never sees them, because its classpath is
     * built from `releaseImplementation` and the shared buckets only. Only the composition root gets this exception: a
     * library's debug build is the code it publishes.
     */
    fun isDebugConfiguration(configuration: String): Boolean = configuration.startsWith("debug")

    /**
     * Returns one human-readable line per broken rule; an empty list means the module is fine. Lines name the
     * module, the configuration and the target, so a failing build tells the author exactly which line to change.
     */
    fun violations(modulePath: String, dependencies: List<DeclaredDependency>): List<String> {
        val moduleName = modulePath.substringAfterLast(':')
        val kind = ModuleKind.of(moduleName)
            ?: return listOf(
                "$modulePath: no layer for module name '$moduleName'. Use domain, domain-testing, navigation, descriptors, " +
                    "terminal-core, ui-kit, ui-testing, data-*, feature-* or app-*, or add the module to ModuleKind in build-logic.",
            )
        return dependencies
            .filter { isDeclarationBucket(it.configuration) }
            .mapNotNull { dependency ->
                if (dependency.isProject) {
                    projectViolation(modulePath, kind, dependency)
                } else {
                    externalViolation(modulePath, kind, dependency)
                }
            }
            .distinct()
    }

    private fun projectViolation(modulePath: String, kind: ModuleKind, dependency: DeclaredDependency): String? {
        val targetName = dependency.target.substringAfterLast(':')
        val targetKind = ModuleKind.of(targetName)
            ?: return "$modulePath: ${dependency.configuration} uses ${dependency.target}, which has no layer."
        val allowed = allowedProjectKinds.getValue(kind).toMutableSet()
        if (isTestConfiguration(dependency.configuration)) {
            if (targetName in testOnlyModules[kind].orEmpty()) return null
            allowed += testOnlyKinds - kind
        }
        if (kind == ModuleKind.APP && isDebugConfiguration(dependency.configuration)) {
            allowed += ModuleKind.DOMAIN_TESTING
        }
        return if (targetKind in allowed) {
            null
        } else {
            "$modulePath (${kind.label}) must not depend on ${dependency.target} (${targetKind.label}) " +
                "in ${dependency.configuration}. Allowed: ${allowed.sorted().joinToString { it.label }.ifEmpty { "no module" }}."
        }
    }

    private fun externalViolation(modulePath: String, kind: ModuleKind, dependency: DeclaredDependency): String? {
        val (group, name) = dependency.target.split(':', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        if (isWritesArtifact(name) && kind != writesKind) {
            return "$modulePath must not depend on ${dependency.target} in ${dependency.configuration}. " +
                "Only data-kube-writes may use kube-kmp's writes."
        }
        if (name.startsWith(KUBE_KMP_PREFIX) && kind !in libraryKinds) {
            return "$modulePath must not depend on ${dependency.target} in ${dependency.configuration}. " +
                "Only data-kube and data-kube-writes may use kube-kmp."
        }
        val allowList = pureExternalAllowLists[kind]
        if (allowList != null && !isTestConfiguration(dependency.configuration)) {
            val coordinate = "$group:$name"
            if (allowList.none { coordinate.startsWith(it) }) {
                return "$modulePath must stay pure Kotlin but uses ${dependency.target} in ${dependency.configuration}. " +
                    "Allowed: ${allowList.joinToString()}."
            }
        }
        return null
    }

    /** The writes artifact by name, or one of its platform artifacts (`kube-kmp-writes-jvm`). */
    fun isWritesArtifact(name: String): Boolean = name == WRITES_ARTIFACT || name.startsWith("$WRITES_ARTIFACT-")

    private val ModuleKind.label: String get() = name.lowercase().replace('_', '-')
}
