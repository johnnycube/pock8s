package io.github.johnnycube.pock8s.ui.theme

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Two things a screen must not do, looked for in the sources of ui-kit, the features and the app. Lists of words, no proof.
 *
 * - **An indicator of Material that turns or runs without an end.** With animations off in Android its animation jumps to the end,
 *   and nothing or only the track is left. `ActivitySpinner` and `ActivityBar` stand still and stay visible. An indicator with
 *   `progress` has no animation of that kind.
 * - **A text size that does not follow the font size of Android:** a size made of `dp`, or a density with a font scale of its own.
 */
class UiSourcesTest {
    private val root = File(System.getProperty("pock8s.rootDir") ?: error("run the test through Gradle"))

    private val sources: List<File> = root
        .listFiles { file -> file.isDirectory && (file.name in OTHERS || file.name.startsWith("feature-")) }
        .orEmpty()
        .flatMap { module -> File(module, "src").walk().filter { it.extension == "kt" && it.isShipped(module) } }

    /** Of a source set that is in the app: `commonMain` and the like, or the `main` of an Android module. */
    private fun File.isShipped(
        module: File,
    ): Boolean = relativeTo(module).invariantSeparatorsPath.split('/')[1].endsWith("main", ignoreCase = true)

    private fun found(words: Regex): List<String> = sources.flatMap { file ->
        val text = file.readText()
        words.findAll(text).map {
            "${file.relativeTo(root).invariantSeparatorsPath}:${text.take(it.range.first).count { c -> c == '\n' } + 1}"
        }
    }.sorted()

    @Test
    fun noIndicatorOfMaterialRunsWithoutAnEnd() {
        assertTrue(sources.size > 100, "only ${sources.size} sources under $root")
        OTHERS.forEach { module -> assertTrue(sources.any { it.startsWith(File(root, module)) }, "no source of $module") }
        assertEquals(emptyList(), found(ENDLESS), "use ActivitySpinner or ActivityBar")
    }

    @Test
    fun everyTextSizeFollowsTheFontSize() = assertEquals(emptyList(), found(FIXED_TEXT))

    @Test
    fun theWordsTellTheCasesApart() {
        listOf("CircularProgressIndicator(Modifier.size(18.dp))", "LinearProgressIndicator(\n    Modifier)", "LoadingIndicator()")
            .forEach { assertTrue(ENDLESS.containsMatchIn(it), it) }
        listOf("LinearProgressIndicator(progress = { fraction })", "CircularProgressIndicator(\n    progress = { 1f })")
            .forEach { assertFalse(ENDLESS.containsMatchIn(it), it) }
        listOf("14.dp.toSp()", "size.toSp()", "Density(density.density, fontScale = 1f)", "Density(density.density, 1f)", "Density(2f)")
            .forEach { assertTrue(FIXED_TEXT.containsMatchIn(it), it) }
        listOf("14.sp", "LocalDensity.current", "Density(density.density, density.fontScale)")
            .forEach { assertFalse(FIXED_TEXT.containsMatchIn(it), it) }
    }

    private companion object {
        val OTHERS = setOf("ui-kit", "app-android")
        val ENDLESS = Regex("""\b(?:\w+ProgressIndicator|LoadingIndicator)\((?!\s*progress\b)""")
        val FIXED_TEXT = Regex("""\.toSp\(\)|(?<!Local)\bDensity\((?![^)]*fontScale\s*\))""")
    }
}
