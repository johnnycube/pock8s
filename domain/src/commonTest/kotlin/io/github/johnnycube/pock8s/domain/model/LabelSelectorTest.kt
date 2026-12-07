package io.github.johnnycube.pock8s.domain.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The selector grammar of `kubectl -l` (apimachinery `labels.Parse`): what it accepts, how it prints it, and why it
 * refuses the rest. The parser follows apimachinery rule for rule, so it refuses what the API server refuses and
 * accepts what it accepts; an invalid selector is never sent.
 */
class LabelSelectorTest {
    private fun valid(text: String): LabelSelector = assertIs<LabelSelectorParse.Valid>(LabelSelector.parse(text), text).selector

    private fun problem(text: String): SelectorProblem = assertIs<LabelSelectorParse.Invalid>(LabelSelector.parse(text), text).problem

    @Test
    fun equalityBasedRequirements() {
        assertEquals(listOf(LabelRequirement("app", LabelOperator.EQUALS, listOf("web"))), valid("app=web").requirements)
        assertEquals(LabelOperator.DOUBLE_EQUALS, valid("app==web").requirements.single().operator)
        assertEquals(LabelOperator.NOT_EQUALS, valid("app!=web").requirements.single().operator)
        assertEquals("app==web", valid(" app == web ").text)
        assertEquals("app!=web", valid("app != web").text)
    }

    @Test
    fun anEmptyValueIsAValue() {
        assertEquals(listOf(""), valid("app=").requirements.single().values)
        assertEquals("app=,tier", valid("app=,tier").text)
    }

    @Test
    fun setBasedRequirements() {
        val selector = valid("env in (prod, staging),tier notin (cache)")
        assertEquals(
            listOf(
                LabelRequirement("env", LabelOperator.IN, listOf("prod", "staging")),
                LabelRequirement("tier", LabelOperator.NOT_IN, listOf("cache")),
            ),
            selector.requirements,
        )
        assertEquals("env in (prod,staging),tier notin (cache)", selector.text)
        assertEquals(listOf("a", "b"), valid("env in (a,b,a)").requirements.single().values, "a set holds each value once")
        assertEquals(listOf("", "a"), valid("env in (,a)").requirements.single().values, "an empty value in a set, as kubectl reads it")
        assertEquals(listOf("in", "notin"), valid("env in (in,notin)").requirements.single().values, "keywords are values in a set")
    }

    @Test
    fun existence() {
        assertEquals(listOf(LabelRequirement("app", LabelOperator.EXISTS)), valid("app").requirements)
        assertEquals(listOf(LabelRequirement("app", LabelOperator.DOES_NOT_EXIST)), valid("!app").requirements)
        assertEquals("app,!canary", valid("app, ! canary").text)
    }

    @Test
    fun greaterAndLessThanTakeAnInteger() {
        assertEquals(LabelRequirement("replicas", LabelOperator.GREATER_THAN, listOf("2")), valid("replicas>2").requirements.single())
        assertEquals("replicas<10", valid("replicas < 10").text)
        assertEquals(SelectorProblem.NotAnInteger("replicas", "two"), problem("replicas>two"))
    }

    @Test
    fun severalRequirementsKeepTheirOrder() {
        val selector = valid("tier=web,app.kubernetes.io/name=checkout,!canary,env in (prod)")
        assertEquals(listOf("tier", "app.kubernetes.io/name", "canary", "env"), selector.requirements.map { it.key })
    }

    @Test
    fun theSameSelectorTypedTwoWaysIsEqual() {
        assertEquals(valid("app=web,env in (a,b)"), valid(" app = web , env in ( a , b ) "))
        assertEquals(valid("app=web").hashCode(), valid("app = web").hashCode())
    }

    @Test
    fun keysFollowTheLabelSyntax() {
        valid("example.com/app=web")
        valid("a=b")
        valid("A_b.c-D=v")
        valid("${"k".repeat(63)}=v")
        valid("${"p".repeat(63)}.${"q".repeat(63)}.${"r".repeat(63)}.${"s".repeat(61)}/name=v")

        assertEquals(SelectorProblem.InvalidKey("-app", KeyProblem.NAME_CHARACTERS), problem("-app=web"))
        assertEquals(SelectorProblem.InvalidKey("app-", KeyProblem.NAME_CHARACTERS), problem("app-=web"))
        val noBreakSpace = SelectorProblem.InvalidKey("ap\u00A0p", KeyProblem.NAME_CHARACTERS)
        assertEquals(noBreakSpace, problem("ap\u00A0p=web"), "only ASCII spaces separate")
        assertEquals(SelectorProblem.InvalidKey("k".repeat(64), KeyProblem.NAME_TOO_LONG), problem("${"k".repeat(64)}=v"))
        assertEquals(SelectorProblem.InvalidKey("example.com/", KeyProblem.NAME_EMPTY), problem("example.com/=web"))
        assertEquals(SelectorProblem.InvalidKey("/app", KeyProblem.PREFIX_EMPTY), problem("/app=web"))
        assertEquals(SelectorProblem.InvalidKey("Example.com/app", KeyProblem.PREFIX_CHARACTERS), problem("Example.com/app=web"))
        assertEquals(SelectorProblem.InvalidKey("a_b/app", KeyProblem.PREFIX_CHARACTERS), problem("a_b/app"))
        assertEquals(SelectorProblem.InvalidKey("a/b/c", KeyProblem.SLASHES), problem("a/b/c=d"))
        val longPrefix = "p".repeat(250) + ".com"
        assertEquals(SelectorProblem.InvalidKey("$longPrefix/app", KeyProblem.PREFIX_TOO_LONG), problem("$longPrefix/app=web"))
    }

    @Test
    fun valuesFollowTheLabelSyntax() {
        valid("app=web-1.2_3")
        valid("app=${"v".repeat(63)}")
        assertEquals(SelectorProblem.InvalidValue("-web", ValueProblem.CHARACTERS), problem("app=-web"))
        assertEquals(SelectorProblem.InvalidValue("we/b", ValueProblem.CHARACTERS), problem("app=we/b"))
        assertEquals(SelectorProblem.InvalidValue("v".repeat(64), ValueProblem.TOO_LONG), problem("app=${"v".repeat(64)}"))
        assertEquals(SelectorProblem.InvalidValue("b.", ValueProblem.CHARACTERS), problem("env in (a, b.)"))
        assertEquals(SelectorProblem.InvalidValue("-5", ValueProblem.CHARACTERS), problem("replicas>-5"))
    }

    @Test
    fun syntaxErrorsSayWhatWasExpectedAndWhatCame() {
        assertEquals(SelectorProblem.Empty, problem(""))
        assertEquals(SelectorProblem.Empty, problem("   "))
        assertEquals(SelectorProblem.Expected(SelectorPart.KEY, "="), problem("=web"))
        assertEquals(SelectorProblem.Expected(SelectorPart.KEY, null), problem("app=web,"))
        assertEquals(SelectorProblem.Expected(SelectorPart.KEY, ","), problem("app=web,,tier"))
        assertEquals(SelectorProblem.Expected(SelectorPart.OPERATOR, "("), problem("in (a)"))
        assertEquals(SelectorProblem.Expected(SelectorPart.COMMA, "tier"), problem("app=web tier=db"))
        assertEquals(SelectorProblem.Expected(SelectorPart.OPERATOR, "!"), problem("app!"))
        assertEquals(SelectorProblem.Expected(SelectorPart.OPERATOR, "("), problem("app (a)"))
        assertEquals(SelectorProblem.Expected(SelectorPart.OPEN_PARENTHESIS, "prod"), problem("env in prod"))
        assertEquals(SelectorProblem.Expected(SelectorPart.OPEN_PARENTHESIS, null), problem("env notin"))
        assertEquals(SelectorProblem.Expected(SelectorPart.VALUE_OR_CLOSE, null), problem("env in (a"))
        assertEquals(SelectorProblem.Expected(SelectorPart.VALUE_OR_CLOSE, "b"), problem("env in (a b)"))
        assertEquals(SelectorProblem.Expected(SelectorPart.VALUE_OR_CLOSE, "="), problem("env in (=)"))
        assertEquals(SelectorProblem.Expected(SelectorPart.VALUE, "("), problem("app=(web)"))
    }

    @Test
    fun anEmptySetHoldsTheEmptyValue() {
        assertEquals(LabelRequirement("env", LabelOperator.IN, listOf("")), valid("env in ()").requirements.single())
        assertEquals(LabelRequirement("env", LabelOperator.NOT_IN, listOf("")), valid("env notin ()").requirements.single())
        assertEquals(valid("env in ()"), valid("env in (,)"), "both are the set of the empty value")
    }

    @Test
    fun keywordsAreKeysWhereAKeyStands() {
        assertEquals(LabelRequirement("in", LabelOperator.EQUALS, listOf("x")), valid("in=x").requirements.single())
        assertEquals(LabelRequirement("in", LabelOperator.EXISTS), valid("in").requirements.single())
        assertEquals(LabelRequirement("in", LabelOperator.DOES_NOT_EXIST), valid("!in").requirements.single())
        assertEquals(LabelRequirement("notin", LabelOperator.IN, listOf("a")), valid("notin in (a)").requirements.single())
        assertEquals(listOf("app", "notin"), valid("app=web,notin").requirements.map { it.key })
    }

    @Test
    fun everyValidSelectorReadsBackAsItself() {
        val keys = listOf("app", "in", "notin", "example.com/team", "A_b.c-D")
        val values = listOf("", "web", "in", "notin", "v-1.2_3")
        val sets = listOf(listOf(""), listOf("a"), listOf("", "a"), listOf("a", ""), listOf("a", "", "b"), listOf("in", "notin"))
        val requirements = keys.flatMap { key ->
            listOf(LabelRequirement(key, LabelOperator.EXISTS), LabelRequirement(key, LabelOperator.DOES_NOT_EXIST)) +
                listOf(LabelOperator.EQUALS, LabelOperator.DOUBLE_EQUALS, LabelOperator.NOT_EQUALS).flatMap { operator ->
                    values.map { LabelRequirement(key, operator, listOf(it)) }
                } +
                listOf(LabelOperator.IN, LabelOperator.NOT_IN).flatMap { operator -> sets.map { LabelRequirement(key, operator, it) } } +
                listOf(
                    LabelRequirement(key, LabelOperator.GREATER_THAN, listOf("2")),
                    LabelRequirement(key, LabelOperator.LESS_THAN, listOf("10")),
                )
        }
        val selectors = requirements.map { listOf(it) } + requirements.zip(requirements.shuffled(Random(51))) { a, b -> listOf(a, b) }
        selectors.forEach { wanted ->
            val text = wanted.joinToString(",") { it.text }
            val selector = valid(text)
            assertEquals(wanted, selector.requirements, text)
            assertEquals(selector, valid(selector.text), text)
            assertEquals(selector.requirements, valid(selector.text).requirements, text)
        }
        keys.forEach { key ->
            values.forEach { value ->
                val tapped = assertNotNull(LabelSelector.equal(key, value), "$key=$value")
                assertEquals(tapped, valid(tapped.text), tapped.text)
                assertEquals(tapped.requirements, valid(tapped.text).requirements, tapped.text)
            }
        }
    }

    @Test
    fun equalBuildsATappedLabel() {
        assertEquals(valid("team=shop"), LabelSelector.equal("team", "shop"))
        assertEquals("example.com/team=", LabelSelector.equal("example.com/team", "")?.text)
        assertNull(LabelSelector.equal("bad key", "shop"))
        assertNull(LabelSelector.equal("team", "-shop"))
    }

    @Test
    fun ofIsForSelectorsKnownToBeValid() {
        assertEquals(valid("app=web"), LabelSelector.of("app=web"))
        assertFailsWith<IllegalArgumentException> { LabelSelector.of("=") }
    }
}
