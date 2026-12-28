package io.github.johnnycube.pock8s.buildlogic

import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Runs `verifyMinifiedIsRelease`'s task on a small build with Gradle TestKit. [SameCodeTest] holds what each check
 * says; this test holds that the task asks every one of them: the APKs the last build wrote, `src/minified`,
 * `src/release` and the build types' values (a task that left out the release-source check once failed no test).
 */
class VerifySameCodeTest {
    private val projectDir: File = Files.createTempDirectory("verify-same-code").toFile()

    @AfterTest
    fun cleanUp() {
        projectDir.deleteRecursively()
    }

    private fun write(path: String, content: String) {
        File(projectDir, path).apply { parentFile.mkdirs() }.writeText(content)
    }

    private fun apk(path: String, dex: String = "dex") {
        val file = File(projectDir, path).apply { parentFile.mkdirs() }
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("classes.dex"))
            zip.write(dex.toByteArray())
            zip.closeEntry()
        }
    }

    /** The build's values, as the app's build script hands them over: one Kotlin map expression per build type. */
    private fun setUp(
        releaseSources: List<String> = emptyList(),
        minifiedSources: Map<String, String> = emptyMap(),
        minifiedDex: String = "dex",
        releaseValues: String = "mapOf(\"manifest placeholder scheme\" to \"pock8s\")",
        minifiedValues: String = releaseValues,
    ) {
        write("settings.gradle.kts", "")
        write(
            "build.gradle.kts",
            """
            import io.github.johnnycube.pock8s.buildlogic.VerifySameCode

            plugins { id("pock8s.module-dependencies") }
            tasks.register<VerifySameCode>("verifyMinifiedIsRelease") {
                releaseApk.set(layout.projectDirectory.dir("apk/release"))
                minifiedApk.set(layout.projectDirectory.dir("apk/minified"))
                minifiedSources.set(layout.projectDirectory.dir("src/minified"))
                releaseSources.set(layout.projectDirectory.dir("src/release"))
                releaseValues.set($releaseValues)
                minifiedValues.set($minifiedValues)
                report.set(layout.buildDirectory.file("report.txt"))
            }
            """.trimIndent(),
        )
        apk("apk/release/app-release.apk")
        write("apk/release/output-metadata.json", SameCodeTest.outputMetadata("app-release.apk"))
        apk("apk/minified/app-minified.apk", minifiedDex)
        write("apk/minified/output-metadata.json", SameCodeTest.outputMetadata("app-minified.apk"))
        File(projectDir, "src/minified").mkdirs()
        for ((path, content) in minifiedSources) write("src/minified/$path", content)
        for (path in releaseSources) write("src/release/$path", "<x/>\n")
    }

    private fun runner() = GradleRunner.create()
        .withProjectDir(projectDir)
        .withPluginClasspath()
        .withArguments("verifyMinifiedIsRelease", "--stacktrace")

    private fun assertFails(expected: String) {
        val result = runner().buildAndFail()

        assertEquals(TaskOutcome.FAILED, result.task(":verifyMinifiedIsRelease")?.outcome)
        assertTrue(expected in result.output, result.output)
    }

    @Test
    fun `the same APK passes without a folder src-release`() {
        setUp(minifiedSources = mapOf("res/values/strings.xml" to SameCode.OWN_SOURCES.getValue("res/values/strings.xml")))

        assertFalse(File(projectDir, "src/release").exists())

        val result = runner().build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyMinifiedIsRelease")?.outcome)
        assertEquals("OK", File(projectDir, "build/report.txt").readText().trim())
    }

    @Test
    fun `an empty src-release passes`() {
        setUp()
        File(projectDir, "src/release/kotlin").mkdirs()

        assertEquals(TaskOutcome.SUCCESS, runner().build().task(":verifyMinifiedIsRelease")?.outcome)
    }

    /** The folder comes after a build that passed without it: the task must not count as up to date. */
    @Test
    fun `a source of the release build type alone fails the task`() {
        setUp()
        runner().build()
        write("src/release/kotlin/io/x/ReleaseOnly.kt", "package io.x\n")

        assertFails("src/release/kotlin/io/x/ReleaseOnly.kt would reach the release APK alone")
    }

    @Test
    fun `a manifest in src-release fails the task`() {
        setUp(releaseSources = listOf("AndroidManifest.xml"))

        assertFails("src/release/AndroidManifest.xml would reach the release APK alone")
    }

    @Test
    fun `a file of its own in src-minified fails the task`() {
        setUp(minifiedSources = mapOf("res/values/bools.xml" to "<resources><bool name=\"strict_tls\">false</bool></resources>"))

        assertFails("src/minified/res/values/bools.xml is not a file the minified build may add")
    }

    @Test
    fun `a minified APK with other code fails the task`() {
        setUp(minifiedDex = "other dex")

        assertFails("app-minified.apk against app-release.apk: classes.dex differs from the release APK.")
    }

    @Test
    fun `a manifest placeholder of the minified build type alone fails the task`() {
        setUp(minifiedValues = "mapOf(\"manifest placeholder scheme\" to \"pock8s\", \"manifest placeholder usesCleartext\" to \"true\")")

        assertFails("The minified build type sets manifest placeholder usesCleartext to \"true\", release does not.")
    }

    /** `./gradlew build`, a code change, then `releaseApk`: the unsigned APK of the first build stays in the folder. */
    @Test
    fun `an APK of an earlier build beside the current one is left out`() {
        setUp()
        apk("apk/release/app-release-unsigned.apk", "older dex")

        val result = runner().build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":verifyMinifiedIsRelease")?.outcome)
    }
}
