package io.github.johnnycube.pock8s.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.language.base.plugins.LifecycleBasePlugin
import java.io.File
import java.util.UUID

/**
 * The compiler's side of "every file that ships is read by the architecture tests" (`WriteGateArchitectureTest` in
 * `domain`). Those tests read every `.kt` file of the repository except the folders [SKIPPED_DIRECTORIES], the build
 * logic and the test source sets under `src`. A build file can still compile one of those folders into main code
 * (a source set named `sneakTest` that main depends on, `addStaticSourceDirectory`, a build type called `*Test`), and
 * then the code would be built and never read. This check asks Gradle instead of the folder name: it takes the source
 * folders of every main compilation (and every Android variant) and fails for any file in them that the tests skip.
 */
object SourceFolderRules {
    /** Folders no architecture scan enters, at any depth (`WriteGateArchitectureTest.SKIPPED_DIRECTORIES`). */
    val SKIPPED_DIRECTORIES = setOf("build", ".gradle", ".git", ".kotlin", ".idea", "node_modules", ".notes", "build-logic")

    /** Source folders that code generators fill in `build/`; the scans do not read them. Each is named by its prefix. */
    val GENERATED = listOf(
        // Compose Multiplatform resources: the `Res` class and its accessors of each module with resources
        // (`org.jetbrains.compose` plugin, task `generateResourceAccessorsFor*`).
        "build/generated/compose/resourceGenerator/kotlin/",
        // SQLDelight: the database and query classes made from the `.sq` and `.sqm` files of data-db
        // (`app.cash.sqldelight` plugin, task `generate*Pock8sDatabaseInterface`).
        "build/generated/sqldelight/code/",
    )

    fun isTestSourceSet(name: String): Boolean =
        name == "test" || name == "testFixtures" || name.endsWith("Test") || name.endsWith("TestFixtures")

    /** Why the scans skip [relative] (a path inside the module, with `/`), or null when they read it. */
    fun skippedBecause(relative: String, allowedGenerated: List<String>): String? {
        if (allowedGenerated.any { relative.startsWith(it) }) return null
        val segments = relative.split('/')
        segments.dropLast(1).firstOrNull { it in SKIPPED_DIRECTORIES }?.let { return "it lies in a folder named `$it`" }
        val src = segments.indexOf("src")
        if (src >= 0 && src + 2 < segments.size && isTestSourceSet(segments[src + 1])) return "it lies in the test source set `${segments[src + 1]}`"
        return null
    }

    /** Violations for the compiled [files] of the module in [moduleDir]; [roots] only decides the wording. */
    fun violations(moduleDir: File, files: Collection<File>, allowedGenerated: List<String>): List<String> {
        val module = moduleDir.canonicalFile
        return files.map { it.canonicalFile }.mapNotNull { file ->
            if (!file.startsWith(module)) return@mapNotNull "${file.path} is compiled into the module but lies outside it"
            val relative = file.relativeTo(module).invariantSeparatorsPath
            skippedBecause(relative, allowedGenerated)?.let { "$relative is compiled into main code, but the architecture scans skip it: $it" }
        }.distinct().sorted()
    }
}

/** Adds `checkSourceFolders` to every subproject and runs it with `check`; the root build file feeds it the folders. */
class SourceFoldersPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        require(target == target.rootProject) { "Apply pock8s.source-folders in the root build file only." }
        // One id per build, in every check task and in the architecture test (root build file), see [CheckSourceFolders.buildId].
        val buildId = UUID.randomUUID().toString()
        target.extensions.extraProperties[BUILD_ID_PROPERTY] = buildId
        target.subprojects { registerCheck(this, buildId) }
    }

    private fun registerCheck(project: Project, id: String) {
        val checkTask = project.tasks.register(TASK_NAME, CheckSourceFolders::class.java) {
            group = LifecycleBasePlugin.VERIFICATION_GROUP
            description = "Fails if main code is compiled from a folder the architecture scans do not read."
            moduleDirectory.set(project.projectDir.absolutePath)
            buildId.set(id)
            allowedGenerated.set(SourceFolderRules.GENERATED)
            report.set(project.layout.buildDirectory.file("reports/source-folders.txt"))
        }
        project.tasks.matching { it.name == LifecycleBasePlugin.CHECK_TASK_NAME }.configureEach { dependsOn(checkTask) }
    }

    companion object {
        const val TASK_NAME = "checkSourceFolders"
        const val BUILD_ID_PROPERTY = "sourceFoldersBuildId"

        /** The last line of a passing report; `WriteGateArchitectureTest` asserts it for every module, with this build's id. */
        const val REPORT_OK = "OK"
    }
}

/** Judges the source folders of the main compilations of one module. Always runs: the folders' files are its input. */
abstract class CheckSourceFolders : DefaultTask() {
    @get:Input
    abstract val moduleDirectory: Property<String>

    /**
     * What each main compilation or variant reads, by its name: absolute paths of folders and files, resolved when the
     * task runs. Two kinds: the folders of its source sets (or the variant's Kotlin and Java folders) and the files its
     * compile tasks actually compile, which also holds what `source(…)` on a compile task added.
     */
    @get:Input
    abstract val read: MapProperty<String, List<String>>

    /** This build's id (root build file). The report carries it, so a skipped or disabled check leaves a stale report. */
    @get:Input
    abstract val buildId: Property<String>

    /** The module has a Kotlin or Android plugin, so an empty [sourceRoots] means the wiring is broken. */
    @get:Input
    abstract val rootsRequired: Property<Boolean>

    @get:Input
    abstract val allowedGenerated: ListProperty<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    init {
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun check() {
        val read = read.get()
        val files = read.values.flatten().distinct().map(::File).filter { it.exists() }
            .flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.toList() }
        val problems = mutableListOf<String>()
        if (rootsRequired.getOrElse(false) && read.values.all { it.isEmpty() }) problems += "no source of a main compilation was found: the wiring in the root build file is broken"
        problems += SourceFolderRules.violations(File(moduleDirectory.get()), files, allowedGenerated.get())
        val out = report.get().asFile
        out.parentFile.mkdirs()
        out.writeText(
            "build-id: ${buildId.get()}\n" +
                read.entries.sortedBy { it.key }.joinToString("") { (reader, paths) -> "$reader\n" + paths.distinct().sorted().joinToString("") { "  $it\n" } } +
                (if (problems.isEmpty()) "${SourceFoldersPlugin.REPORT_OK}\n" else problems.joinToString("\n", postfix = "\n")),
        )
        if (problems.isNotEmpty()) {
            throw GradleException(
                "Main code is compiled from folders the architecture scans do not read (WriteGateArchitectureTest):\n" +
                    problems.joinToString("\n") { "  - $it" },
            )
        }
    }
}
