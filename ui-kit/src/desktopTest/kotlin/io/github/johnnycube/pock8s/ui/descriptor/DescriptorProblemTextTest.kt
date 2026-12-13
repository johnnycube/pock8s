package io.github.johnnycube.pock8s.ui.descriptor

import androidx.compose.ui.test.ExperimentalTestApi
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A descriptor's problem codes in the screen's words (A1 review, M4): the words live in ui-kit's strings only. */
@OptIn(ExperimentalTestApi::class)
class DescriptorProblemTextTest {
    private val compact = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)

    private fun render(problems: List<DescriptorProblem>): List<String> {
        val texts = mutableListOf<String>()
        ScreenshotMatrix.render(compact, content = { _ -> problems.forEach { texts += descriptorProblemText(it) } }) {}
        return texts.take(problems.size)
    }

    /** M6-1's acceptance wording, from the code the parser gives for `as: colour` at line 12. */
    @Test
    fun anUnknownColumnTypeReadsWithItsLineAndField() {
        val problem = DescriptorProblem(Code.UNKNOWN_VALUE, "spec.columns[1].as", 12, listOf("text, status, flag, age, number"))
        assertEquals(listOf("line 12: spec.columns[1].as: is unknown. Use text, status, flag, age, number"), render(listOf(problem)))
        assertEquals(listOf("is larger than 256 KiB"), render(listOf(DescriptorProblem(Code.TEXT_TOO_LARGE, args = listOf("256")))))
    }

    /** Every code has words, and they take each argument exactly where the code says it has one. */
    @Test
    fun everyCodeHasWordsThatShowEachArgument() {
        val problems = Code.entries.map { code -> DescriptorProblem(code, "spec", 1, List(code.arguments) { "<arg$it>" }) }
        val texts = render(problems)
        problems.zip(texts).forEach { (problem, text) ->
            assertTrue(text.startsWith("line 1: spec: ") && text.length > "line 1: spec: ".length, "${problem.code}: $text")
            problem.args.forEach { assertTrue(it in text, "${problem.code} shows $it: $text") }
            assertTrue("%" !in text, "${problem.code} has a placeholder left: $text")
        }
        assertEquals(Code.entries.size, texts.toSet().size, "every code has its own words")
    }
}
