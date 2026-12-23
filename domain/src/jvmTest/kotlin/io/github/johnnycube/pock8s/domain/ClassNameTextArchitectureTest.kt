package io.github.johnnycube.pock8s.domain

import io.github.johnnycube.pock8s.domain.testing.ShippedSources
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * No main code takes a class's name at run time. R8 renames the classes of the release build, so a text made from
 * `::class.simpleName` read "Import failed: SQLiteException" in a debug build and "Import failed: a" in the release, and
 * the security log wrote the insecure TLS mode as a letter. The words a failure, a log line or a screen shows are written
 * out instead, by a `when` over the known types where a type decides them. The scan reads every shipped Kotlin file of the
 * repository ([ShippedSources]), comments included: a comment that names one of the calls says it some other way.
 */
class ClassNameTextArchitectureTest {
    private val repository = File(".").canonicalFile.parentFile

    @Test
    fun noMainCodeTakesAClassNameAtRunTime() {
        assertTrue(repository.resolve("settings.gradle.kts").isFile, "ran in ${File(".").absolutePath}")
        val files = ShippedSources.files(repository).toList()
        assertTrue(files.size > MIN_FILES, "found only ${files.size} Kotlin files: the scan lost its way")
        val offenders = files.flatMap { file ->
            file.readLines().withIndex().filter { (_, line) -> RUN_TIME_NAME.containsMatchIn(line) }
                .map { (index, line) -> "${file.relativeTo(repository).invariantSeparatorsPath}:${index + 1}: ${line.trim()}" }
        }
        assertEquals(emptyList(), offenders, "R8 renames classes in the release: write the name out")
    }

    @Test
    fun theScanSeesEachWayToTakeAName() {
        listOf(
            "Unexpected(\"Import failed: \${cause::class.simpleName}\")",
            "failure::class.qualifiedName",
            "error::class.java.simpleName",
            "error::class.java.name",
            "this.javaClass.simpleName",
            "javaClass.name",
            "e :: class . simpleName",
        ).forEach { assertTrue(RUN_TIME_NAME.containsMatchIn(it), it) }
        listOf("kind.qualifiedName", "row.qualifiedName", "Text(row.name)", "ClipboardManager::class.java)").forEach {
            assertFalse(RUN_TIME_NAME.containsMatchIn(it), it)
        }
    }

    private companion object {
        const val MIN_FILES = 500

        val RUN_TIME_NAME = Regex(
            """::\s*class\s*\.\s*(?:java\s*\.\s*)?(?:simpleName|qualifiedName|name|canonicalName)\b""" +
                """|\bjavaClass\s*\.\s*(?:simpleName|name|canonicalName)\b""",
        )
    }
}
