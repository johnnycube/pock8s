package io.github.johnnycube.pock8s.buildlogic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ModuleDependencyRulesTest {
    private fun project(configuration: String, path: String) = DeclaredDependency.project(configuration, path)

    private fun external(configuration: String, coordinate: String) =
        DeclaredDependency.external(configuration, coordinate.substringBefore(':'), coordinate.substringAfter(':'))

    @Test
    fun `classifies modules by exact name first, then by prefix`() {
        assertEquals(ModuleKind.DOMAIN, ModuleKind.of("domain"))
        assertEquals(ModuleKind.DOMAIN_TESTING, ModuleKind.of("domain-testing"))
        assertEquals(ModuleKind.DATA_KUBE, ModuleKind.of("data-kube"))
        assertEquals(ModuleKind.DATA, ModuleKind.of("data-vault"))
        assertEquals(ModuleKind.FEATURE, ModuleKind.of("feature-logs"))
        assertEquals(ModuleKind.APP, ModuleKind.of("app-ios"))
        assertEquals(null, ModuleKind.of("utils"))
    }

    @Test
    fun `the current module graph passes`() {
        assertEquals(emptyList(), ModuleDependencyRules.violations(":descriptors", listOf(project("commonMainApi", ":domain"))))
        assertEquals(emptyList(), ModuleDependencyRules.violations(":data-db", listOf(project("commonMainImplementation", ":domain"))))
        assertEquals(emptyList(), ModuleDependencyRules.violations(":ui-kit", listOf(project("commonMainApi", ":domain"))))
        val app = listOf(":domain", ":ui-kit", ":data-kube").map { project("implementation", it) }
        assertEquals(emptyList(), ModuleDependencyRules.violations(":app-android", app))
    }

    @Test
    fun `a feature must not use an adapter or another feature`() {
        val violations = ModuleDependencyRules.violations(
            ":feature-resources",
            listOf(project("commonMainImplementation", ":data-kube"), project("commonMainImplementation", ":feature-detail")),
        )
        assertEquals(2, violations.size)
        assertTrue(violations[0].contains(":data-kube"), violations[0])
        assertTrue(violations[1].contains(":feature-detail"), violations[1])
    }

    @Test
    fun `features may use domain, ui-kit and navigation`() {
        val dependencies = listOf(":domain", ":ui-kit", ":navigation").map { project("commonMainImplementation", it) }
        assertEquals(emptyList(), ModuleDependencyRules.violations(":feature-shell", dependencies))
    }

    @Test
    fun `only data-kube may use kube-kmp, the app shell included`() {
        val client = external("commonMainImplementation", "io.github.johnnycube:kube-kmp-client")
        assertEquals(emptyList(), ModuleDependencyRules.violations(":data-kube", listOf(client)))
        assertEquals(1, ModuleDependencyRules.violations(":app-android", listOf(client.copy(configuration = "implementation"))).size)
        assertEquals(1, ModuleDependencyRules.violations(":data-db", listOf(client)).size)
        val inTests = client.copy(configuration = "commonTestImplementation")
        assertEquals(1, ModuleDependencyRules.violations(":feature-detail", listOf(inTests)).size)
    }

    @Test
    fun `domain stays pure Kotlin in production code`() {
        val allowed = listOf(
            external("commonMainApi", "org.jetbrains.kotlinx:kotlinx-coroutines-core"),
            external("commonMainImplementation", "dev.zacsweers.metro:runtime"),
            external("commonMainImplementation", "org.jetbrains.kotlin:kotlin-stdlib"),
            external("commonTestImplementation", "org.jetbrains.kotlinx:kotlinx-coroutines-test"),
        )
        assertEquals(emptyList(), ModuleDependencyRules.violations(":domain", allowed))
        val json = external("commonMainImplementation", "org.jetbrains.kotlinx:kotlinx-serialization-json")
        assertEquals(1, ModuleDependencyRules.violations(":domain", listOf(json)).size)
        assertEquals(1, ModuleDependencyRules.violations(":domain", listOf(project("commonMainImplementation", ":ui-kit"))).size)
    }

    @Test
    fun `fakes from domain-testing are for tests only`() {
        val fakesInTests = listOf(project("commonTestImplementation", ":domain-testing"))
        assertEquals(emptyList(), ModuleDependencyRules.violations(":data-db", fakesInTests))
        assertEquals(emptyList(), ModuleDependencyRules.violations(":domain", fakesInTests))
        assertEquals(1, ModuleDependencyRules.violations(":data-db", listOf(project("commonMainImplementation", ":domain-testing"))).size)
        assertEquals(1, ModuleDependencyRules.violations(":app-android", listOf(project("implementation", ":domain-testing"))).size)
    }

    @Test
    fun `ui-testing is a test-only module like domain-testing`() {
        assertEquals(ModuleKind.UI_TESTING, ModuleKind.of("ui-testing"))
        val production = listOf(":domain", ":navigation", ":ui-kit").map { project("desktopMainApi", it) }
        assertEquals(emptyList(), ModuleDependencyRules.violations(":ui-testing", production))
        assertEquals(1, ModuleDependencyRules.violations(":ui-testing", listOf(project("desktopMainApi", ":feature-shell"))).size)
        assertEquals(
            emptyList(),
            ModuleDependencyRules.violations(":feature-shell", listOf(project("desktopTestImplementation", ":ui-testing"))),
        )
        assertEquals(emptyList(), ModuleDependencyRules.violations(":ui-kit", listOf(project("desktopTestImplementation", ":ui-testing"))))
        assertEquals(1, ModuleDependencyRules.violations(":feature-shell", listOf(project("commonMainImplementation", ":ui-testing"))).size)
        assertEquals(1, ModuleDependencyRules.violations(":app-android", listOf(project("implementation", ":ui-testing"))).size)
    }

    @Test
    fun `the debug build of the app may wire the fakes, the release build may not`() {
        assertEquals(
            emptyList(),
            ModuleDependencyRules.violations(":app-android", listOf(project("debugImplementation", ":domain-testing"))),
        )
        assertEquals(1, ModuleDependencyRules.violations(":app-android", listOf(project("releaseImplementation", ":domain-testing"))).size)
        assertEquals(1, ModuleDependencyRules.violations(":app-android", listOf(project("implementation", ":domain-testing"))).size)
        // Debug is an exception of the composition root only: a feature's debug build ships the same code as its release.
        assertEquals(1, ModuleDependencyRules.violations(":data-db", listOf(project("debugImplementation", ":domain-testing"))).size)
    }

    @Test
    fun `ui-kit may use navigation but navigation may not use ui-kit`() {
        assertEquals(emptyList(), ModuleDependencyRules.violations(":ui-kit", listOf(project("commonMainApi", ":navigation"))))
        assertEquals(1, ModuleDependencyRules.violations(":navigation", listOf(project("commonMainApi", ":ui-kit"))).size)
    }

    @Test
    fun `an unclassified module fails with a hint`() {
        val violations = ModuleDependencyRules.violations(":utils", emptyList())
        assertEquals(1, violations.size)
        assertTrue(violations.single().contains("ModuleKind"))
    }

    @Test
    fun `the terminal core uses nothing but the standard library, and only the UI side may use it`() {
        assertEquals(ModuleKind.TERMINAL_CORE, ModuleKind.of("terminal-core"))
        assertEquals(emptyList(), ModuleDependencyRules.violations(":terminal-core", emptyList()))
        assertEquals(
            emptyList(),
            ModuleDependencyRules.violations(
                ":terminal-core",
                listOf(external("commonTestImplementation", "org.jetbrains.kotlin:kotlin-test")),
            ),
        )
        assertEquals(1, ModuleDependencyRules.violations(":terminal-core", listOf(project("commonMainImplementation", ":domain"))).size)
        val coroutines = external("commonMainImplementation", "org.jetbrains.kotlinx:kotlinx-coroutines-core")
        assertEquals(1, ModuleDependencyRules.violations(":terminal-core", listOf(coroutines)).size)
        val users = listOf(":ui-kit", ":feature-terminal", ":app-android")
        users.forEach {
            assertEquals(emptyList(), ModuleDependencyRules.violations(it, listOf(project("commonMainApi", ":terminal-core"))))
        }
        listOf(":domain", ":data-kube", ":navigation").forEach {
            assertEquals(1, ModuleDependencyRules.violations(it, listOf(project("commonMainApi", ":terminal-core"))).size, it)
        }
    }

    @Test
    fun `the Helm decoder knows the domain, JSON and coroutines alone, and only the app uses it`() {
        assertEquals(ModuleKind.DATA_HELM, ModuleKind.of("data-helm"))
        val allowed = listOf(
            project("commonMainImplementation", ":domain"),
            external("commonMainImplementation", "org.jetbrains.kotlinx:kotlinx-coroutines-core"),
            external("commonMainImplementation", "org.jetbrains.kotlinx:kotlinx-serialization-json"),
            external("commonTestImplementation", "org.jetbrains.kotlinx:kotlinx-coroutines-test"),
        )
        assertEquals(emptyList(), ModuleDependencyRules.violations(":data-helm", allowed))
        listOf(
            project("commonMainImplementation", ":data-kube"),
            project("commonMainImplementation", ":ui-kit"),
            external("jvmMainImplementation", "io.github.johnnycube:kube-kmp-client"),
            external("jvmMainImplementation", "io.ktor:ktor-client-core"),
            external("jvmMainImplementation", "com.squareup.okhttp3:okhttp"),
            external("commonMainImplementation", "app.cash.sqldelight:runtime"),
        ).forEach { assertEquals(1, ModuleDependencyRules.violations(":data-helm", listOf(it)).size, it.target) }
        assertEquals(emptyList(), ModuleDependencyRules.violations(":app-android", listOf(project("implementation", ":data-helm"))))
        listOf(":feature-detail", ":data-kube", ":domain", ":ui-kit").forEach {
            assertEquals(1, ModuleDependencyRules.violations(it, listOf(project("commonMainImplementation", ":data-helm"))).size, it)
        }
    }

    @Test
    fun `the observability decoders know the domain and JSON alone, and only the app uses them`() {
        assertEquals(ModuleKind.DATA_OBSERVABILITY, ModuleKind.of("data-observability"))
        val allowed = listOf(
            project("commonMainImplementation", ":domain"),
            external("commonMainImplementation", "org.jetbrains.kotlinx:kotlinx-serialization-json"),
            project("commonTestImplementation", ":domain-testing"),
        )
        assertEquals(emptyList(), ModuleDependencyRules.violations(":data-observability", allowed))
        listOf(
            project("commonMainImplementation", ":data-kube"),
            project("commonMainImplementation", ":ui-kit"),
            external("jvmMainImplementation", "io.github.johnnycube:kube-kmp-client"),
            external("jvmMainImplementation", "io.ktor:ktor-client-core"),
            external("commonMainImplementation", "org.jetbrains.kotlinx:kotlinx-coroutines-core"),
            external("commonMainImplementation", "app.cash.sqldelight:runtime"),
        ).forEach { assertEquals(1, ModuleDependencyRules.violations(":data-observability", listOf(it)).size, it.target) }
        assertEquals(
            emptyList(),
            ModuleDependencyRules.violations(":app-android", listOf(project("implementation", ":data-observability"))),
        )
        listOf(":feature-detail", ":data-kube", ":data-helm", ":domain", ":ui-kit").forEach {
            assertEquals(
                1,
                ModuleDependencyRules.violations(it, listOf(project("commonMainImplementation", ":data-observability"))).size,
                it,
            )
        }
    }

    @Test
    fun `the demo cluster knows the domain and coroutines alone, and only the app uses it`() {
        assertEquals(ModuleKind.DATA_DEMO, ModuleKind.of("data-demo"))
        val allowed = listOf(
            project("commonMainImplementation", ":domain"),
            external("commonMainImplementation", "org.jetbrains.kotlinx:kotlinx-coroutines-core"),
            project("jvmTestImplementation", ":domain-testing"),
        )
        assertEquals(emptyList(), ModuleDependencyRules.violations(":data-demo", allowed))
        listOf(
            project("commonMainImplementation", ":data-kube"),
            project("commonMainImplementation", ":data-kube-writes"),
            project("commonMainImplementation", ":data-vault"),
            project("commonMainImplementation", ":domain-testing"),
            project("commonMainImplementation", ":ui-kit"),
            external("commonMainImplementation", "io.github.johnnycube:kube-kmp-client"),
            external("commonMainImplementation", "io.ktor:ktor-client-core"),
            external("commonMainImplementation", "com.squareup.okhttp3:okhttp"),
            external("commonMainImplementation", "org.jetbrains.kotlinx:kotlinx-serialization-json"),
        ).forEach { assertEquals(1, ModuleDependencyRules.violations(":data-demo", listOf(it)).size, it.target) }
        assertEquals(emptyList(), ModuleDependencyRules.violations(":app-android", listOf(project("implementation", ":data-demo"))))
        listOf(":feature-shell", ":data-kube", ":data-db", ":domain", ":ui-kit").forEach {
            assertEquals(1, ModuleDependencyRules.violations(it, listOf(project("commonMainImplementation", ":data-demo"))).size, it)
        }
    }

    @Test
    fun `the demo cluster's tests may use the database and the app's readers, its main code and the tests of others may not`() {
        listOf(":data-db", ":data-helm", ":data-kube", ":data-observability", ":descriptors").forEach { module ->
            assertEquals(emptyList(), ModuleDependencyRules.violations(":data-demo", listOf(project("jvmTestImplementation", module))))
            listOf("commonMainImplementation", "commonMainApi", "jvmMainImplementation", "jvmMainRuntimeOnly").forEach {
                assertEquals(1, ModuleDependencyRules.violations(":data-demo", listOf(project(it, module))).size, "$it $module")
            }
        }
        assertEquals(1, ModuleDependencyRules.violations(":data-demo", listOf(project("jvmTestImplementation", ":data-kube-writes"))).size)
        assertEquals(1, ModuleDependencyRules.violations(":data-demo", listOf(project("jvmTestImplementation", ":data-vault"))).size)
        assertEquals(1, ModuleDependencyRules.violations(":data-helm", listOf(project("commonTestImplementation", ":data-db"))).size)
    }

    @Test
    fun `tool configurations of the Kotlin and Android plugins are ignored`() {
        assertTrue(ModuleDependencyRules.isDeclarationBucket("commonMainApi"))
        assertTrue(ModuleDependencyRules.isDeclarationBucket("implementation"))
        assertTrue(ModuleDependencyRules.isDeclarationBucket("debugRuntimeOnly"))
        assertTrue(!ModuleDependencyRules.isDeclarationBucket("kotlinCompilerPluginClasspathMain"))
        assertTrue(!ModuleDependencyRules.isDeclarationBucket("commonMainImplementationDependenciesMetadata"))
        val pluginClasspath = DeclaredDependency.project("kotlinCompilerPluginClasspathMain", ":feature-x")
        assertEquals(emptyList(), ModuleDependencyRules.violations(":domain", listOf(pluginClasspath)))
    }

    @Test
    fun `the write channel is a kind of its own, and only the gateway and the app use it`() {
        assertEquals(ModuleKind.DATA_KUBE_WRITES, ModuleKind.of("data-kube-writes"))
        assertEquals(setOf(ModuleKind.DATA_KUBE, ModuleKind.DATA_KUBE_WRITES), ModuleKind.GATEWAYS)
        val channel = project("commonMainImplementation", ":data-kube-writes")
        assertEquals(emptyList(), ModuleDependencyRules.violations(":data-kube", listOf(channel)))
        assertEquals(emptyList(), ModuleDependencyRules.violations(":app-android", listOf(channel.copy(configuration = "implementation"))))
        listOf(":feature-detail", ":data-db", ":ui-kit", ":domain").forEach {
            assertEquals(1, ModuleDependencyRules.violations(it, listOf(channel)).size, it)
        }
    }

    @Test
    fun `the write channel depends on the domain alone among the app's modules`() {
        assertEquals(
            emptyList(),
            ModuleDependencyRules.violations(":data-kube-writes", listOf(project("commonMainImplementation", ":domain"))),
        )
        assertEquals(
            emptyList(),
            ModuleDependencyRules.violations(":data-kube-writes", listOf(project("jvmTestImplementation", ":domain-testing"))),
        )
        listOf(":data-kube", ":data-db", ":ui-kit", ":navigation", ":feature-detail").forEach {
            assertEquals(1, ModuleDependencyRules.violations(":data-kube-writes", listOf(project("commonMainImplementation", it))).size, it)
        }
    }

    @Test
    fun `only the write channel declares the writes artifact, in no configuration of any other module`() {
        val writes = external("commonMainImplementation", "io.github.johnnycube:kube-kmp-writes")
        assertEquals(emptyList(), ModuleDependencyRules.violations(":data-kube-writes", listOf(writes)))
        assertEquals(
            emptyList(),
            ModuleDependencyRules.violations(
                ":data-kube-writes",
                listOf(external("jvmMainImplementation", "io.github.johnnycube:kube-kmp-client")),
            ),
        )
        listOf(
            "commonMainImplementation",
            "jvmTestImplementation",
            "commonTestImplementation",
            "jvmMainCompileOnly",
        ).forEach { configuration ->
            val violations = ModuleDependencyRules.violations(":data-kube", listOf(writes.copy(configuration = configuration)))
            assertEquals(1, violations.size, configuration)
            assertTrue("Only data-kube-writes may use kube-kmp's writes" in violations.single(), violations.single())
        }
        val platform = external("jvmMainImplementation", "io.github.johnnycube:kube-kmp-writes-jvm")
        assertEquals(1, ModuleDependencyRules.violations(":data-kube", listOf(platform)).size)
        assertEquals(1, ModuleDependencyRules.violations(":app-android", listOf(writes.copy(configuration = "implementation"))).size)
        assertTrue(ModuleDependencyRules.isWritesArtifact("kube-kmp-writes") && !ModuleDependencyRules.isWritesArtifact("kube-kmp-writesx"))
    }
}
