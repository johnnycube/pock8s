package io.github.johnnycube.pock8s.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Where a selector typed after `-l` ends and the free text around it begins: the filter field and the palette agree. */
class FilterLineTest {
    private fun span(line: String, from: Int = 0): Int = SelectorWords.span(line.split(' ').filter { it.isNotEmpty() }, from)

    @Test
    fun aSelectorWithoutSpacesIsOneWord() {
        assertEquals(1, span("app=web shop"))
        assertEquals(1, span("app=web,tier=db shop"))
        assertEquals(1, span("!canary shop"))
    }

    @Test
    fun aSelectorRunsOnWhileItIsNotComplete() {
        assertEquals(4, span("env in (prod, staging) shop"), "inside parentheses")
        assertEquals(2, span("app=web, tier=db shop"), "after a comma")
        assertEquals(3, span("app = web shop"), "around an operator")
        assertEquals(3, span("app == web shop"))
        assertEquals(3, span("app != web shop"))
        assertEquals(2, span("app ,tier shop"), "before a comma")
        assertEquals(3, span("env notin (a) shop"), "a key followed by in or notin")
        assertEquals(2, span("env in(a,b) shop"))
        assertEquals(1, span("app=web in"), "in after a whole requirement is not part of it")
        assertEquals(1, span("app=web !crash"), "a word starting with ! is not an operator")
        assertEquals(2, span("app=web !=x"), "but != is")
    }

    @Test
    fun onlyLowerCaseInAndNotinAreKeywords() {
        assertEquals(1, span("env IN (a) shop"), "the parser reads IN as a word, so the selector ends before it")
        assertEquals(1, span("env NotIn (a) shop"))
        assertEquals(1, span("in shop"), "in where a key stands is the key")
        assertEquals(FilterLine("IN (a)", LabelSelectorParse.Valid(LabelSelector.of("env"))), FilterLine.parse("-l env IN (a)"))
    }

    @Test
    fun theSpanStopsAtTheEndOfTheWords() {
        assertEquals(3, span("env in (a,"))
        assertEquals(1, span("shop app=web", from = 1))
        assertEquals(0, SelectorWords.span(listOf("po"), 1))
    }

    @Test
    fun aLineWithoutDashLIsTextOnly() {
        assertEquals(FilterLine("crash", null), FilterLine.parse("crash"))
        assertEquals(FilterLine("!crash", null), FilterLine.parse("!crash"))
        assertFalse(FilterLine.hasSelector("crash -lx"))
        assertNull(FilterLine.parse("  ").selector)
    }

    @Test
    fun theSelectorAndTheTextAroundIt() {
        assertEquals(FilterLine("", LabelSelectorParse.Valid(LabelSelector.of("app=web"))), FilterLine.parse("-l app=web"))
        assertEquals(FilterLine("crash", LabelSelectorParse.Valid(LabelSelector.of("app=web"))), FilterLine.parse("-l app=web crash"))
        assertEquals(FilterLine("crash", LabelSelectorParse.Valid(LabelSelector.of("app=web"))), FilterLine.parse("crash -l app=web"))
        assertEquals(
            FilterLine("api !x", LabelSelectorParse.Valid(LabelSelector.of("env in (a,b)"))),
            FilterLine.parse("api -l env in (a, b)   !x"),
        )
        assertTrue(FilterLine.hasSelector("  -l app"))
    }

    @Test
    fun aMissingOrSecondSelectorIsAProblem() {
        assertEquals(FilterLine("", LabelSelectorParse.Invalid(SelectorProblem.Empty)), FilterLine.parse("-l"))
        assertEquals(FilterLine("crash", LabelSelectorParse.Invalid(SelectorProblem.Empty)), FilterLine.parse("crash -l "))
        assertEquals(LabelSelectorParse.Invalid(SelectorProblem.MoreThanOne), FilterLine.parse("-l app=web -l tier=db").selector)
    }

    @Test
    fun anInvalidSelectorKeepsItsReason() {
        assertEquals(
            LabelSelectorParse.Invalid(SelectorProblem.Expected(SelectorPart.VALUE_OR_CLOSE, null)),
            FilterLine.parse("-l env in (a,").selector,
        )
    }
}
