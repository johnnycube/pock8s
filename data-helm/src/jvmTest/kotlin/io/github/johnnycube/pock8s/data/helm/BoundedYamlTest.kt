package io.github.johnnycube.pock8s.data.helm

import io.github.johnnycube.pock8s.domain.model.HelmLimits
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The YAML of a release's values and chart defaults (M7-5): exact output on fixtures, every string that YAML could read as
 * something else quoted, and the cap kept before the text is made, as the JSON renderer before it kept it.
 */
class BoundedYamlTest {
    private fun yaml(
        json: String,
        cap: Int = HelmLimits.MAX_REVEALED_CHARS,
    ): String? = BoundedYaml.render(Json.parseToJsonElement(json), cap)

    @Test
    fun nestedValuesPrintAsHelmPrintsThem() {
        val json = """{"image":{"repository":"nginx","tag":"1.27"},"ports":[80,443],"empty":{},"none":[],"enabled":true,
            |"limit":null,"hosts":[{"host":"a.example","paths":["/","/api"]},{}],"matrix":[[1,2],[]]}
        """.trimMargin()
        assertEquals(
            """
            image:
              repository: nginx
              tag: "1.27"
            ports:
            - 80
            - 443
            empty: {}
            none: []
            enabled: true
            limit: null
            hosts:
            - host: a.example
              paths:
              - /
              - /api
            - {}
            matrix:
            - - 1
              - 2
            - []

            """.trimIndent(),
            yaml(json),
        )
        assertEquals("{}\n", yaml("{}"))
        assertEquals("[]\n", yaml("[]"))
    }

    /** Words YAML reads as a number, a boolean, null, a comment, an alias, a key or a flow collection stay text. */
    @Test
    fun ambiguousStringsAreQuoted() {
        val words = listOf(
            "true", "False", "yes", "NO", "on", "off", "y", "n", "null", "~", "", "1", "1.0", "1e3", "0x1F", "0o17", ".inf",
            "-1", "+1", "2026-12-22", "1:20", "#comment", "&anchor", "*alias", "!tag", "|", ">", "%x", "@x", "`x", "{a}",
            "[a]", "'a'", "\"a\"", "- item", "? x", "a: b", "a #b", "trailing ", " leading", "key:", ",x", "-",
        )
        for (word in words) {
            val out = checkNotNull(BoundedYaml.render(JsonObject(mapOf("k" to JsonPrimitive(word))), 1000))
            assertTrue(out.startsWith("k: \""), "$word must be quoted: $out")
        }
        listOf("nginx", "a.example", "/api", "http://x.example/a", "Ünïcode", "a b", "x-1_2", "y2").forEach { word ->
            assertEquals("k: $word\n", BoundedYaml.render(JsonObject(mapOf("k" to JsonPrimitive(word))), 1000), word)
        }
        assertEquals("\"\": 1\n\"a: b\": 2\n\"#\": 3\n", yaml("""{"":1,"a: b":2,"#":3}"""), "keys follow the same rule")
    }

    /**
     * The YAML 1.1 and 1.2 edge cases one by one, as a reader of either version would take them if written plain: booleans
     * in every casing, octal and leading zeros, sexagesimal and other numbers, special floats, merge keys, a colon or a hash
     * that starts a mapping or a comment. Each is double-quoted; the same characters inside a word that cannot be misread
     * stay plain.
     */
    @Test
    fun yamlEdgeCasesAreQuotedExactly() {
        val quoted = mapOf(
            "no" to "\"no\"", "No" to "\"No\"", "NO" to "\"NO\"", "On" to "\"On\"", "OFF" to "\"OFF\"", "Yes" to "\"Yes\"",
            "Y" to "\"Y\"", "TRUE" to "\"TRUE\"", "Null" to "\"Null\"", "NULL" to "\"NULL\"",
            "0123" to "\"0123\"", "007" to "\"007\"", "00" to "\"00\"", "0" to "\"0\"", "0777" to "\"0777\"", "0b101" to "\"0b101\"",
            "1_000" to "\"1_000\"", "190:20:30" to "\"190:20:30\"", "1.20" to "\"1.20\"", ".5" to "\".5\"", ".nan" to "\".nan\"",
            "-.inf" to "\"-.inf\"", "<<" to "\"<<\"", "=" to "\"=\"", "a: b" to "\"a: b\"", "a:" to "\"a:\"", ":a" to "\":a\"",
            "a #b" to "\"a #b\"", "#a" to "\"#a\"", "a#b" to "\"a#b\"", "a\tb" to "\"a\\tb\"",
        )
        for ((word, expected) in quoted) {
            assertEquals("k: $expected\n", BoundedYaml.render(JsonObject(mapOf("k" to JsonPrimitive(word))), 1000), word)
            assertEquals("$expected: 1\n", BoundedYaml.render(JsonObject(mapOf(word to JsonPrimitive(1))), 1000), "key $word")
        }
        // Inside a word that starts with a letter a colon without a space, a number and a dot are plain: YAML reads text.
        for (word in listOf("a:b", "http://x.example:8080/a", "v1.2.3", "noon", "yesterday", "online", "nullable", "Norway", "x0123")) {
            assertEquals("k: $word\n", BoundedYaml.render(JsonObject(mapOf("k" to JsonPrimitive(word))), 1000), word)
        }
        // Numbers, booleans and null of the JSON itself stay what they are.
        assertEquals("a: 0\nb: 1.5\nc: false\nd: null\n", yaml("""{"a":0,"b":1.5,"c":false,"d":null}"""))
    }

    /** A key longer than an implicit key may be (1024 characters) takes the explicit `? ` form, its value under `:`. */
    @Test
    fun aKeyLongerThanYamlAllowsIsExplicit() {
        val long = "k".repeat(1025)
        assertEquals("? \"$long\"\n: 1\n", BoundedYaml.render(JsonObject(mapOf(long to JsonPrimitive(1))), 10_000))
        assertEquals(
            "? \"$long\"\n:\n  a: 1\nb:\n- 2\n",
            yaml("""{"$long":{"a":1},"b":[2]}""", 10_000),
        )
        assertEquals("list:\n- ? \"$long\"\n  :\n    - x\n", yaml("""{"list":[{"$long":["x"]}]}""", 10_000))
        // Exactly 1024 characters is still an implicit key, plain.
        val most = "k".repeat(1024)
        assertEquals("$most: 1\n", BoundedYaml.render(JsonObject(mapOf(most to JsonPrimitive(1))), 10_000))
        // An escape counts its characters: 300 control characters make a quoted key of 1802.
        assertTrue(checkNotNull(yaml("""{"${"\\u0001".repeat(300)}":1}""", 10_000)).startsWith("? \""))
    }

    /** Control, format and line-separator characters never reach the text as they are: no line or direction can move. */
    @Test
    fun hostileCharactersAreEscaped() {
        val hostile = "a\u0000b\u0007c\u001b[31md\u202ee\u2028f\u2029g\u200bh\u0085i\u007fj\r\tk\"l\\m"
        assertEquals(
            "k: \"a\\u0000b\\u0007c\\u001b[31md\\u202ee\\u2028f\\u2029g\\u200bh\\u0085i\\u007fj\\r\\tk\\\"l\\\\m\"\n",
            BoundedYaml.render(JsonObject(mapOf("k" to JsonPrimitive(hostile))), 1000),
        )
        assertEquals("\"\\u202ekey\": 1\n", yaml("""{"\u202ekey":1}"""))
        // Every space but the plain one: no-break, em, ideographic.
        assertEquals("p: \"admin\\u2003\"\n", yaml("""{"p":"admin\u2003"}"""))
        assertEquals("\"a\\u3000b\": \"x\\u00a0y\"\n", yaml("""{"a\u3000b":"x\u00a0y"}"""))
        assertEquals("c: |-\n  a b\n  c\n", yaml("""{"c":"a b\nc"}"""))
        assertEquals("c: \"a\\u2007b\\nc\"\n", yaml("""{"c":"a\u2007b\nc"}"""))
    }

    @Test
    fun stringsOfSeveralLinesAreLiteralBlocksWhenTheyCanBe() {
        assertEquals("conf: |\n  a: 1\n  b: 2\n", yaml("""{"conf":"a: 1\nb: 2\n"}"""))
        assertEquals("conf: |-\n  line one\n\n  line three\n", yaml("""{"conf":"line one\n\nline three"}"""))
        assertEquals("conf: |+\n  x\n\n", yaml("""{"conf":"x\n\n"}"""))
        assertEquals("list:\n- |-\n  a\n  b\n", yaml("""{"list":["a\nb"]}"""))
        // A first line led by a space, a line of blanks, a tab or a control character: quoted instead.
        assertEquals("c: \" a\\nb\"\n", yaml("""{"c":" a\nb"}"""))
        assertEquals("c: \"a\\n  \\nb\"\n", yaml("""{"c":"a\n  \nb"}"""))
        assertEquals("c: \"a\\tb\\nc\"\n", yaml("""{"c":"a\tb\nc"}"""))
        assertEquals("c: \"a\\u001bb\\nc\"\n", yaml("""{"c":"a\u001bb\nc"}"""))
    }

    @Test
    fun theCapHoldsExactly() {
        val json = """{"a":{"b":["x","y z",{"c":"line\nnext\n"}]},"d":"1.0"}"""
        val full = checkNotNull(yaml(json))
        assertEquals(full, yaml(json, full.length))
        for (cap in 0 until full.length) assertNull(yaml(json, cap), "cap $cap")
    }

    /** Indentation grows with depth: a list nested to the depth cap around many numbers is refused while it renders. */
    @Test
    fun deepNestingIsRefusedBeforeTheTextIsMade() {
        var tree: JsonElement = JsonArray(List(10_000) { JsonPrimitive(1) })
        repeat(HelmLimits.MAX_JSON_DEPTH - 3) { tree = JsonArray(listOf(tree)) }
        val started = System.nanoTime()
        assertNull(BoundedYaml.render(JsonObject(mapOf("deep" to tree)), HelmLimits.MAX_REVEALED_CHARS))
        assertTrue(System.nanoTime() - started < 10_000_000_000, "refused at the cap, not after making the text")
    }

    /** A literal block costs its indentation on every line: measured whole before a character is added. */
    @Test
    fun aBlockOfManyLinesIsMeasuredWithItsIndentation() {
        var tree: JsonElement = JsonPrimitive("x\n".repeat(200_000))
        repeat(60) { tree = JsonObject(mapOf("k" to tree)) }
        assertNull(BoundedYaml.render(tree, HelmLimits.MAX_REVEALED_CHARS))
        val controls = JsonPrimitive("\u0001".repeat(200_000))
        assertNull(BoundedYaml.render(JsonObject(mapOf("k" to controls)), HelmLimits.MAX_REVEALED_CHARS), "1.2 Mi characters quoted")
    }
}
