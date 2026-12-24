package io.github.johnnycube.pock8s.domain

import io.github.johnnycube.pock8s.domain.testing.KotlinSource
import io.github.johnnycube.pock8s.domain.testing.ShippedSources
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every live test has `LiveClusterGuard` take its cluster. The guard judges what it is given, but nothing makes a new test
 * ask it, so this scan does: a Kotlin file that reads a `POCK8S_IT_...` variable, or uses the packs' live cluster, calls one
 * of the ways into the guard, and none opens the kubeconfig by itself, since the text the guard took is the one to use.
 */
class LiveTestGuardArchitectureTest {
    private val repository = File(".").canonicalFile.parentFile

    @Test
    fun everyLiveTestAsksTheGuard() {
        assertTrue(repository.resolve("settings.gradle.kts").isFile, "ran in ${File(".").absolutePath}")
        val live = ShippedSources.files(repository, tests = true)
            // This file's samples are no live tests.
            .filter { it.name != "LiveTestGuardArchitectureTest.kt" }
            .associate { it.relativeTo(repository).invariantSeparatorsPath to it.readText() }
            .filterValues(::isLive)
        assertTrue(live.size >= MIN_FILES, "found only ${live.keys}: the scan lost its way")
        assertEquals(emptyMap(), live.mapValues { (_, source) -> problems(source) }.filterValues { it.isNotEmpty() })
    }

    @Test
    fun theScanSeesALiveTestWithoutTheGuard() {
        val variable = """private val path = System.getenv("POCK8S_IT_KUBECONFIG").orEmpty()"""
        val taken = "val text = KubectlAdmin.taken(path, CONTEXT)"
        assertEquals(emptyList(), problems("$variable\n$taken"))
        assertEquals(listOf(NO_GUARD), problems(variable))
        assertEquals(listOf(NO_GUARD), problems("$variable\n// $taken\nval name = \"KubectlAdmin.taken(\""))
        assertEquals(listOf(NO_GUARD), problems("private val cluster = LiveFluxCluster()"))
        for (read in listOf("File(path).readText()", "File( path ).inputStream()", "Files.readString(Path.of(path))", "Paths.get(path)")) {
            assertEquals(listOf(OPENED), problems("$variable\n$taken\nval own = $read"), read)
        }
        val renamed = variable.replace("path", "file")
        assertEquals(listOf(OPENED), problems("$renamed\n$taken\nval own = File(file).readText()"))
        val direct = """File(System.getenv("POCK8S_IT_KUBECONFIG")).readText()"""
        assertEquals(listOf(NO_GUARD, OPENED), problems(direct))
        assertTrue(!isLive("/** Needs `POCK8S_IT_KUBECONFIG`. */ class A") && !isLive("File(path).readText()"))
    }

    private fun isLive(source: String): Boolean = LIVE.containsMatchIn(KotlinSource.withoutComments(source))

    private fun problems(source: String): List<String> {
        val text = KotlinSource.withoutComments(source)
        val names = (KUBECONFIG.findAll(text).map { it.groupValues[1] } + USUAL_NAMES).joinToString("|")
        val opened = Regex(
            """\b(?:File|Path|Path\s*\.\s*of|Paths\s*\.\s*get)\(\s*(?:(?:$names)\b|System\s*\.\s*getenv\(\s*"POCK8S_IT_KUBECONFIG)""",
        )
        return listOfNotNull(
            NO_GUARD.takeUnless { GUARD.containsMatchIn(KotlinSource.code(source)) },
            OPENED.takeIf { opened.containsMatchIn(text) },
        )
    }

    private companion object {
        const val MIN_FILES = 20
        const val NO_GUARD = "never has LiveClusterGuard take its cluster"
        const val OPENED = "opens the kubeconfig itself: use the text the guard took"

        val LIVE = Regex("""\bgetenv\(\s*"POCK8S_IT_|\bLiveFluxCluster\(""")

        /** The property a file keeps the kubeconfig's path in; [USUAL_NAMES] are looked for in every live test. */
        val KUBECONFIG = Regex("""\bval\s+(\w+)[^=\n]*=\s*System\s*\.\s*getenv\(\s*"POCK8S_IT_KUBECONFIG"""")
        val USUAL_NAMES = listOf("path", "kubeconfig")
        val GUARD = Regex("""\b(?:KubectlAdmin\s*\.\s*taken|LiveClusterGuard\s*\.\s*take|takeLiveContext|assumeCluster)\(""")
    }
}
