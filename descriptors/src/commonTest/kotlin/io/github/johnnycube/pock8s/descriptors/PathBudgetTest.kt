package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem.Code
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PathCapsTest {
    private fun problem(path: String): Why = assertFailsWith<JsonPathException>(path) { JsonPath.parse(path) }.why

    private fun refused(path: String): Code = problem(path).code

    @Test
    fun recursiveDescentIsRefusedInEverySpelling() {
        for (path in listOf("..name", "$..name", ".a..b", "{..a}", ".a.", "a..b", ".a[?(@..b==\"x\")]", ".a[*]..b", "{$..a}")) {
            assertEquals(Code.PATH_DESCENT, refused(path), path)
        }
        // A quoted key may be called `..`: it is a key, not a descent.
        assertEquals("x", JsonPath.parse(".a['..']").firstText(json("""{"a": {"..": "x"}}""")))
    }

    @Test
    fun atMostFourWildcardsCountingTheFilters() {
        JsonPath.parse(".a[*].b[*].c[*].d[*]")
        assertEquals(listOf("5", "4"), problem(".a[*].b[*].c[*].d[*].e[*]").args)
        assertEquals(listOf("5", "4"), problem(".*.*.*.*[?(@.x.*==\"1\")]").args)
        assertEquals(Why(Code.PATH_WILDCARDS, "5", "4").toString(), problem(".a[*].b[*][?(@.c[*].d[*].e[*]==\"1\")]").toString())
    }

    @Test
    fun oneFilterLevel() {
        JsonPath.parse(""".a[?(@.b=="x")].c[?(@.d=="y")]""")
        assertEquals(Code.PATH_NESTED_FILTER, refused(""".a[?(@.b[?(@.c=="x")].d=="y")]"""))
        assertEquals(Code.PATH_NESTED_FILTER, refused(""".a[?(@.b[?(@.c[?(@.d=="x")])])]"""))
    }

    @Test
    fun filtersRespectQuotes() {
        val obj = json("""{"items": [{"k": "a==b", "v": 1}, {"k": "c!=d", "v": 2}, {"k": "e]f", "v": 3}]}""")
        assertEquals("1", JsonPath.parse(""".items[?(@.k=="a==b")].v""").firstText(obj))
        assertEquals("2", JsonPath.parse(""".items[?(@.k=='c!=d')].v""").firstText(obj))
        assertEquals("3", JsonPath.parse(""".items[?(@.k=="e]f")].v""").firstText(obj))
        assertEquals("1", JsonPath.parse(""".items[?(@.k!="c!=d")].v""").firstText(obj))
        assertEquals("2", JsonPath.parse(""".items[?(@.v==2)].v""").firstText(obj))
        // Anything after the value is refused: no second clause, no expression.
        assertEquals(Code.PATH_FILTER_VALUE, refused(""".items[?(@.k=="a" && @.v==1)].v"""))
        assertEquals(Code.PATH_FILTER_VALUE, refused(""".items[?(@.k=="a"||1)].v"""))
        assertEquals(Code.PATH_FILTER_VALUE, refused(""".items[?(@.v==1 || true)].v"""))
        assertEquals(Code.PATH_FILTER_NO_VALUE, refused(""".items[?(@.k==)].v"""))
        assertEquals(Code.PATH_FILTER_AT, refused(""".items[?(k=="a")].v"""))
        assertEquals(Code.PATH_FILTER_FORM, refused(""".items[?@.k]"""))
    }

    @Test
    fun aProblemNeverRepeatsThePath() {
        val path = ".a.b\u202E" + "x".repeat(50) + ".."
        val message = problem(path).toString()
        assertTrue("x" !in message && "\u202E" !in message, message)
        assertEquals(listOf("U+202E", "6"), problem(".a[0]\u202E").args)
        assertEquals(Code.PATH_UNEXPECTED, refused(".a[0]\u202E"))
        assertEquals(Code.PATH_SELECTOR, refused(".a[1:2]"))
        assertEquals(Code.PATH_SELECTOR, refused(".a[99999999999]"))
    }
}

class VisitBudgetTest {
    private val wide = JsonObject(
        mapOf("items" to JsonArray(List(10_000) { JsonObject(mapOf("k" to JsonPrimitive("v$it"), "n" to JsonPrimitive(it))) })),
    )

    @Test
    fun firstStopsAtTheFirstValue() {
        val budget = VisitBudget()
        assertEquals("v0", JsonPath.parse(".items[*].k").firstText(wide, budget))
        assertTrue(budget.used <= 5, "visited ${budget.used}")
        val filtered = VisitBudget()
        assertEquals("v3", JsonPath.parse(""".items[?(@.n==3)].k""").firstText(wide, filtered))
        assertTrue(filtered.used <= 20, "visited ${filtered.used}")
    }

    @Test
    fun aPathPastTheBudgetStopsThere() {
        val budget = VisitBudget()
        assertFailsWith<OverBudget> { JsonPath.parse(".items[*].k").evaluate(wide, budget) }
        assertFailsWith<OverBudget> { JsonPath.parse(""".items[?(@.n==9999)].k""").firstText(wide) }
    }

    /** Nested lists and wildcards that would visit 20^4 nodes: the caps and the budget keep it to one row's share. */
    @Test
    fun nestedWildcardsAndFiltersCannotEscapeTheBudget() {
        fun level(depth: Int): kotlinx.serialization.json.JsonElement =
            if (depth ==
                0
            ) {
                JsonPrimitive("x")
            } else {
                JsonArray(List(20) { JsonObject(mapOf("a" to level(depth - 1), "t" to JsonPrimitive("y"))) })
            }
        val deep = JsonObject(mapOf("a" to level(4)))
        val budget = VisitBudget()
        assertFailsWith<OverBudget> { JsonPath.parse(""".a[*].a[*].a[*].a[?(@.t=="z")].a""").evaluate(deep, budget) }
        assertEquals(DescriptorLimits.MAX_VISITS_PER_ROW, budget.used)
    }

    @Test
    fun aRowPastTheBudgetIsReadAsNothingAndSaysSo() {
        val descriptor = assertIs<DescriptorLoadResult.Loaded>(
            DescriptorLoader.load(
                treeOf(
                    """
                    {"apiVersion": "descriptors.pock8s.johnnycube.github.io/v1alpha1", "kind": "ResourceDescriptor",
                     "metadata": {"name": "wide"},
                     "spec": {"match": {"group": "example.com", "kind": "Wide"},
                              "columns": [{"name": "First", "path": ".items[0].k"}, {"name": "Last", "path": ".items[?(@.n==9999)].k"}]}}
                    """.trimIndent(),
                ),
                DescriptorOrigin.USER,
            ),
        ).descriptor
        val reading = DescriptorEngine.read(descriptor, ObjectDocument(wide))
        assertTrue(reading.overBudget)
        assertEquals(emptyList(), reading.cells, "nothing half read")
        assertTrue(DescriptorEngine.readRow(descriptor, ObjectDocument(wide)).overBudget, "a row's reading alike")
        val small = ObjectDocument(json("""{"items": [{"k": "a", "n": 9999}]}"""))
        val fine = DescriptorEngine.read(descriptor, small)
        assertEquals(listOf("a", "a"), fine.cells)
        assertTrue(!fine.overBudget)
    }

    @Test
    fun indexesStayCheap() {
        assertNull(JsonPath.parse(".items[-10001].k").firstText(wide))
        assertEquals("v9999", JsonPath.parse(".items[-1].k").firstText(wide))
    }
}
