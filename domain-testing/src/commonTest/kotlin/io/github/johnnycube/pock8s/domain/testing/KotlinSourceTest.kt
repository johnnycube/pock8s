package io.github.johnnycube.pock8s.domain.testing

import kotlin.test.Test
import kotlin.test.assertEquals

/** What the architecture scans see of a source: the code the compiler runs, nothing that only talks about it. */
class KotlinSourceTest {
    private fun code(source: String) = KotlinSource.code(source)

    @Test
    fun commentsAndStringContentsGo() {
        assertEquals("val a = \"\" ", code("val a = \"client.delete(ref)\" // client.delete(ref)"))
        assertEquals("val a = 1", code("val a = /* one /* nested */ client.delete(ref) */1"))
        assertEquals("val a = \"\"", code("val a = \"\"\"client.delete(\"ref\")\"\"\""))
        assertEquals("val a = \"\" + 1", code("val a = \"say \\\"client.delete()\\\"\" + 1"))
    }

    @Test
    fun theCodeOfATemplateStays() {
        assertEquals("val a = \"\" client.delete(ref) ", code("val a = \"gone: \${client.delete(ref)}\""))
        assertEquals("val a = \"\" writes ", code("val a = \"port: \$writes\""))
        assertEquals("val a = \"\" writes ", code("val a = \"port: \$`writes`\""))
        assertEquals("val a = \"\" session.writes ", code("val a = \"\"\"\${session.writes}\"\"\""))
        // A template that holds a string that holds a template, and a lambda's braces inside one.
        assertEquals("\"\" f(\"\" ticket ) ", code("\"\${f(\"\${ticket}\")}\""))
        assertEquals("\"\" list.map { it.delete() } ", code("\"\${list.map { it.delete() }}\""))
    }

    @Test
    fun backticksGo() {
        assertEquals("client.delete(ref); ::WriteTicket", code("client.`delete`(ref); ::`WriteTicket`"))
    }

    @Test
    fun aQuoteInACharacterLiteralOpensNoString() {
        assertEquals("val q = ' '; client.delete(ref)", code("val q = '\"'; client.delete(ref)"))
        assertEquals("val q = ' '; client.delete(ref)", code("val q = '\\''; client.delete(ref)"))
    }

    @Test
    fun aRawStringEndsAtTheLastQuoteOfItsClosingRun() {
        assertEquals("val a = \"\"; client.delete(ref)", code("val a = \"\"\"say \"\"\"\"; client.delete(ref)"))
    }

    @Test
    fun lineBreaksOutsideCommentsStay() {
        assertEquals("import a.b\n\nval c = 1\n", code("import a.b\n// note\nval c = 1\n"))
    }

    @Test
    fun withoutCommentsKeepsTheStrings() {
        assertEquals(
            "kotlin { sourceSets.create(\"sneakTest\") } \nval c = '\"'  \nval t = \"${'$'}{a /* b */}\"",
            KotlinSource.withoutComments(
                "kotlin { sourceSets.create(\"sneakTest\") } // no\nval c = '\"' /* \"x\" */ \nval t = \"${'$'}{a /* b */}\"",
            ),
        )
        assertEquals("val s = \"open", KotlinSource.withoutComments("val s = \"open"))
    }
}
