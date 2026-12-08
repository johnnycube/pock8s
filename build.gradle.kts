plugins {
    // Root lifecycle tasks, so `./gradlew build` also runs the checks of the build logic itself.
    base
    // Adds checkModuleDependencies to every module and runs it with `check`. See docs/decisions/0003.
    id("pock8s.module-dependencies")
    // Adds checkSourceFolders to every module: no main code from a folder the architecture scans skip. Fed below.
    id("pock8s.source-folders")
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.metro) apply false
    alias(libs.plugins.sqldelight) apply false
    alias(libs.plugins.roborazzi) apply false
}

allprojects {
    group = "io.github.johnnycube.pock8s"
    version = "0.1.0-SNAPSHOT"
}

tasks.named("check") {
    dependsOn(gradle.includedBuild("build-logic").task(":check"))
}

// Suppressing a visibility error (INVISIBLE_REFERENCE and its kin) would let a module call another's internals, the
// write guard's tickets included; the compiler only warns about such a suppression. Raised to an error in every Kotlin
// compilation, main and test, it also catches a name split over a concatenation or kept in a constant. A second
// warning level for the same diagnostic fails the compiler, and the domain's WriteGateArchitectureTest keeps every
// other copy of the flag out of the repository.
subprojects {
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*>>().configureEach {
        compilerOptions.freeCompilerArgs.add("-Xwarning-level=ERROR_SUPPRESSION:error")
    }
}

// Golden screenshots are inputs of the tests that compare against them (ui-testing's ScreenshotMatrix): a changed or
// deleted golden reruns the comparison instead of reusing a cached pass.
subprojects {
    pluginManager.withPlugin("io.github.takahirom.roborazzi") {
        tasks.withType<Test>().configureEach {
            inputs.files(fileTree("screenshots")).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("screenshotGoldens")
        }
    }
}

// What every main compilation reads, handed to checkSourceFolders (build-logic, SourceFolders.kt). Two views, both read
// when the task runs, after every build file has had its say: the folders of the compilation's source sets (or of an
// Android variant), and the files its compile tasks actually compile, so `source(...)` on a compile task shows up as
// well. Whatever a folder is called, a file the architecture scans skip fails the check. The domain's architecture test
// depends on every module's check and asserts that its report is from this build and says OK, so a check that was
// disabled, skipped or removed fails the test.
subprojects {
    val check = tasks.named<io.github.johnnycube.pock8s.buildlogic.CheckSourceFolders>("checkSourceFolders")
    fun files(vararg collections: org.gradle.api.file.FileCollection?): List<String> =
        collections.filterNotNull().flatMap { it.files }.map { it.absolutePath }
    pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
        val kotlin = extensions.getByType<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension>()
        check.configure { rootsRequired.set(true) }
        kotlin.targets.configureEach {
            val target = name
            compilations.matching { it.name == "main" }.configureEach {
                val compilation = this
                check.configure {
                    read.put(
                        "$target main, its source sets",
                        provider { compilation.allKotlinSourceSets.flatMap { set -> set.kotlin.srcDirs }.map { it.absolutePath } },
                    )
                    read.put(
                        "$target main, its Kotlin compiler",
                        provider { files((compilation.compileTaskProvider.get() as org.jetbrains.kotlin.gradle.tasks.KotlinCompileTool).sources) },
                    )
                    (compilation as? org.jetbrains.kotlin.gradle.plugin.mpp.KotlinJvmCompilation)?.let { jvm ->
                        read.put("$target main, its Java compiler", provider { files(jvm.compileJavaTaskProvider?.get()?.source) })
                    }
                }
            }
        }
    }
    pluginManager.withPlugin("com.android.application") {
        val components = extensions.getByType<com.android.build.api.variant.ApplicationAndroidComponentsExtension>()
        check.configure { rootsRequired.set(true) }
        components.onVariants { variant ->
            val capital = variant.name.replaceFirstChar { it.uppercase() }
            check.configure {
                for ((language, sources) in listOf("Kotlin" to variant.sources.kotlin, "Java" to variant.sources.java)) {
                    if (sources != null) read.put("variant ${variant.name}, its $language folders", sources.all.map { dirs -> dirs.map { it.asFile.absolutePath } })
                }
                read.put(
                    "variant ${variant.name}, its compilers",
                    provider {
                        val compile = tasks.matching { it.name == "compile${capital}Kotlin" || it.name == "compile${capital}JavaWithJavac" }.toList()
                        check(compile.isNotEmpty()) { "no compile task found for variant ${variant.name}: the wiring in the root build file is broken" }
                        compile.flatMap { task ->
                            when (task) {
                                is org.jetbrains.kotlin.gradle.tasks.KotlinCompileTool -> files(task.sources)
                                is JavaCompile -> files(task.source)
                                else -> emptyList()
                            }
                        }
                    },
                )
            }
        }
    }
}

// The architecture test of the domain reads every module's report of that check, so it runs after all of them, and gets
// this build's id to compare with the reports.
project(":domain").afterEvaluate {
    tasks.withType<Test>().configureEach {
        dependsOn(rootProject.subprojects.map { it.tasks.named("checkSourceFolders") })
        systemProperty("pock8s.buildId", rootProject.extra[io.github.johnnycube.pock8s.buildlogic.SourceFoldersPlugin.BUILD_ID_PROPERTY].toString())
    }
}
