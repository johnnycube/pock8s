package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.CONFIG_MAP
import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.Rig
import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.SECRET_VALUE
import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.kinds
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestProblem.Kind
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Text from a clipboard or a file is hostile until read (M4-8 design 3.1, S29): too large, too deep, too many documents,
 * aliases that expand, tags, control and bidi characters, duplicate keys, characters UTF-8 cannot carry. Each is refused
 * with a kind and a place, the reader stays within its bounds, and no problem, failure or `toString` quotes the text.
 */
class ManifestHostileTextTest {
    private fun ManifestReading.only(): ManifestProblem {
        assertTrue(documents.isEmpty(), "nothing of the text is a document: $documents")
        return problems.single()
    }

    /** Every text a reading, its documents and their problems show, which must not quote the manifest. */
    private fun ManifestReading.shown(): String =
        (
            listOf(toString()) + problems.map { it.toString() } +
                documents.flatMap { d -> listOf(d.toString()) + d.problems.map { it.toString() } }
            )
            .joinToString("\n")

    @Test
    fun aTextOverTheCapIsRefusedBeforeTheReaderSeesIt() = runTest {
        val rig = Rig()
        val padding = "# " + "x".repeat(ManifestTexts.MAX_TEXT_BYTES) + "\n"
        assertEquals(ManifestProblem(Kind.TOO_LARGE), rig.read(CONFIG_MAP + padding).only())
        // The cap is in bytes: fewer characters than the cap, but more bytes.
        val wide = CONFIG_MAP + "# " + "é".repeat(ManifestTexts.MAX_TEXT_BYTES / 2 + 10) + "\n"
        assertTrue(wide.length < ManifestTexts.MAX_TEXT_BYTES)
        assertEquals(ManifestProblem(Kind.TOO_LARGE), rig.read(wide).only())
        // Just under the cap is read.
        val under = CONFIG_MAP + "# " + "x".repeat(ManifestTexts.MAX_TEXT_BYTES - CONFIG_MAP.length - 10) + "\n"
        assertEquals(1, rig.read(under).documents.size)
    }

    @Test
    fun moreThanAHundredObjectsAreRefusedAndAListsItemsCountOneEach() = runTest {
        val rig = Rig()
        fun named(i: Int) = CONFIG_MAP.replace("name: settings", "name: settings-$i")
        assertEquals(100, rig.read((0 until 100).joinToString("---\n") { named(it) }).documents.size)
        assertEquals(Kind.TOO_MANY_DOCUMENTS, rig.read((0..100).joinToString("---\n") { named(it) }).only().kind)
        val items = (0..100).joinToString("") { "- apiVersion: v1\n  kind: ConfigMap\n  metadata:\n    name: s-$it\n" }
        assertEquals(ManifestProblem(Kind.TOO_MANY_DOCUMENTS), rig.read("apiVersion: v1\nkind: List\nitems:\n$items").only())
    }

    @Test
    fun deepNestingIsRefusedWithItsPlace() = runTest {
        val deep = CONFIG_MAP.replace("mode: fast", "mode: " + "[".repeat(400) + "]".repeat(400))
        val problem = Rig().read(deep).only()
        assertEquals(Kind.TOO_COMPLEX, problem.kind)
        assertEquals(6, problem.line)
    }

    @Test
    fun aBillionLaughsIsRefusedByTheReadersAliasBound() = runTest {
        val laughs = buildString {
            append(
                "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: lol\ndata:\n  a0: &a0 [\"lol\", \"lol\", \"lol\", \"lol\", \"lol\", \"lol\", \"lol\", \"lol\", \"lol\"]\n",
            )
            for (i in 1..9) append("  a$i: &a$i [" + List(9) { "*a${i - 1}" }.joinToString(", ") + "]\n")
        }
        assertEquals(Kind.TOO_COMPLEX, Rig().read(laughs).only().kind)
    }

    /** Few aliases of a long text are a few bytes of YAML and megabytes of body: refused before any body is written. */
    @Test
    fun aliasesThatWouldMakeTheBodyTooLargeAreRefusedBeforeItIsWritten() = runTest {
        val text = buildString {
            append("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: big\ndata:\n  a: &long \"${"y".repeat(8_000)}\"\n")
            for (i in 0 until 200) append("  k$i: *long\n")
        }
        assertTrue(text.length < 20_000)
        val document = Rig().read(text).documents.single()
        assertEquals(listOf(Kind.BODY_TOO_LARGE), document.problems.map { it.kind })
        assertEquals(1, document.problems.single().line)
        // Over the body's bound, the values are not walked: a marker in them is not looked for (review M1).
        val marked = Rig().read(text.replace("\"${"y".repeat(8_000)}\"", "\"⟪masked:${"y".repeat(8_000)}\"")).documents.single()
        assertEquals(listOf(Kind.BODY_TOO_LARGE), marked.problems.map { it.kind })
        // More than 4 MiB in all once expanded: the whole text is too complex, however small.
        val more = text + (200 until 600).joinToString("") { "  k$it: *long\n" }
        assertEquals(listOf(ManifestProblem(Kind.TOO_COMPLEX)), Rig().read(more).problems)
    }

    @Test
    fun aFewAnchorsAndAMergeKeyAreFine() = runTest {
        val text = """
            apiVersion: apps/v1
            kind: Deployment
            metadata:
              name: web
              labels: &labels
                app: web
            spec:
              selector:
                matchLabels: *labels
              template:
                metadata:
                  labels:
                    <<: *labels
                    tier: front
                spec:
                  containers:
                  - name: web
                    image: registry.example.com/web:1
        """.trimIndent() + "\n"
        val body = Rig().ready(text).body
        assertTrue("\"matchLabels\":{\"app\":\"web\"}" in body, body)
        assertTrue("\"labels\":{\"app\":\"web\",\"tier\":\"front\"}" in body, body)
    }

    @Test
    fun tagsBeyondTheCoreSchemaAreRefusedAtTheirPlace() = runTest {
        val rig = Rig()
        for (tag in listOf("!foo", "!!python/object:os.system", "!<tag:example.com,2000:x>")) {
            val problem = rig.read(CONFIG_MAP.replace("mode: fast", "mode: $tag fast")).only()
            assertEquals(Kind.SYNTAX, problem.kind, tag)
            assertEquals(6, problem.line, tag)
        }
        // The core tags are values like any other.
        assertTrue(rig.read(CONFIG_MAP.replace("mode: fast", "mode: !!str 0777")).documents.single().ready)
    }

    @Test
    fun controlCharactersAreRefusedAtTheirLineAndColumn() = runTest {
        val rig = Rig()
        for (control in listOf('\u0000', '\u0007', '\u001b', '\u007f', '\u009b')) {
            val problem = rig.read(CONFIG_MAP.replace("mode: fast", "mode: fa${control}st")).only()
            assertEquals(Kind.SYNTAX, problem.kind, "U+${control.code.toString(16)}")
            assertEquals(6, problem.line)
        }
    }

    /** Bidi and zero-width characters are text: in a value they go as they are; in a kind they name a kind nobody serves. */
    @Test
    fun bidiAndZeroWidthCharactersAreTextAndNeverQuoted() = runTest {
        val rig = Rig()
        val value = rig.read(CONFIG_MAP.replace("mode: fast", "mode: \"admin\u202Egnp.exe\u200B\"")).documents.single()
        assertTrue(value.ready, "${value.problems}")
        val kind = rig.read(CONFIG_MAP.replace("kind: ConfigMap", "kind: Config\u202EMap")).documents.single()
        assertEquals(listOf(Kind.UNKNOWN_KIND), kind.problems.map { it.kind })
        assertFalse('\u202E' in kind.problems.toString())
    }

    @Test
    fun aDuplicateKeyIsRefusedAtTheSecondOne() = runTest {
        val problem = Rig().read(CONFIG_MAP + "  mode: slow\n").only()
        assertEquals(Kind.DUPLICATE_KEY, problem.kind)
        assertEquals(7, problem.line)
    }

    @Test
    fun aLoneSurrogateCannotBeSentAndIsRefusedAtItsPlace() = runTest {
        val rig = Rig()
        val escaped = rig.read(CONFIG_MAP.replace("mode: fast", "mode: \"\\ud800\""))
        val problem = (escaped.problems + escaped.documents.flatMap { it.problems }).single()
        assertEquals(Kind.SYNTAX, problem.kind)
        assertEquals(6, problem.line)
        // Typed or pasted raw, the reader would make it U+FFFD: the text would say one thing and the body another.
        val raw = rig.read(CONFIG_MAP.replace("mode: fast", "mode: fa\uD800st")).only()
        assertEquals(ManifestProblem(Kind.SYNTAX, 6, 11), raw)
        assertEquals(ManifestProblem(Kind.SYNTAX, 6, 10), rig.read(CONFIG_MAP.replace("mode: fast", "mode: 🚀\uDC00")).only())
        // A pair of surrogates is one character outside the basic plane.
        assertTrue(rig.read(CONFIG_MAP.replace("mode: fast", "mode: \"\\ud83d\\ude80\"")).documents.single().ready)
    }

    /** Line breaks as the reader counts them: `\r\n` and a lone `\r` are one break each. */
    @Test
    fun linesAreCountedAsTheReaderCountsThem() = runTest {
        val rig = Rig()
        val text = "a: 1\n---\n" + CONFIG_MAP
        for (breaks in listOf("\n", "\r\n", "\r")) {
            val reading = rig.read(text.replace("\n", breaks) + "data2: [\n".replace("\n", breaks))
            assertEquals(listOf(Kind.SYNTAX), reading.kinds(), breaks)
        }
        for (breaks in listOf("\n", "\r\n", "\r")) {
            val documents = rig.read((CONFIG_MAP + "---\n" + CONFIG_MAP.replace("settings", "other")).replace("\n", breaks)).documents
            assertEquals(listOf(1..6, 8..13), documents.map { it.lines }, breaks)
        }
    }

    /** Unicode's own line breaks are no line breaks of YAML 1.2: the lines after them keep their numbers. */
    @Test
    fun unicodeLineSeparatorsDoNotMoveTheLines() = runTest {
        for (separator in listOf('\u2028', '\u2029', '\u0085')) {
            val text = CONFIG_MAP.replace("mode: fast", "mode: \"a${separator}b\"") + "  size: {\n"
            val problem = Rig().read(text).only()
            assertEquals(Kind.SYNTAX, problem.kind)
            assertTrue((problem.line ?: 0) >= 7, "U+${separator.code.toString(16)}: $problem")
        }
    }

    /** The keys a problem's path names are text of the manifest (review L1): what a screen could misread is escaped. */
    @Test
    fun aPathNamesNoMarkerAndEscapesWhatAScreenCouldMisread() = runTest {
        val rig = Rig()
        val marker = rig.document(CONFIG_MAP.replace("mode: fast", "\"⟪masked:deadbeefcafe:0⟫\": fast"))
        assertEquals(listOf(ManifestProblem(Kind.MASKED_TOKEN, 6, 3, "data")), marker.problems)
        val secret = rig.document(
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\ndata:\n  \"pass\u202Eword\": eA==\n  \"a\\tb\\u200Bc\": eA==\n" +
                "  \"${"k".repeat(300)}\": eA==\n",
        )
        assertEquals(
            listOf("data.pass\\u202Eword", "data.a\\u0009b\\u200Bc", "data.${"k".repeat(128)}…"),
            secret.problems.map { it.path },
        )
        val shown = secret.problems.toString()
        assertFalse('\u202E' in shown || '\u200B' in shown || '\t' in shown, shown)
        // An escaped lone surrogate in a key is refused where it stands and named escaped.
        val lone = rig.read(CONFIG_MAP.replace("mode: fast", "\"k\\ud800\": fast"))
        val problem = (lone.problems + lone.documents.flatMap { it.problems }).single()
        assertEquals(Kind.SYNTAX to 6, problem.kind to problem.line)
        assertEquals("data.k\\uD800", problem.path)
    }

    /**
     * A path's key is escaped by code point (A2 re-review): format characters of every plane, the tag characters U+E0001
     * to U+E007F among them, which render as nothing; combining and enclosing marks, which draw over their neighbours;
     * variation selectors of both planes; the Hangul fillers, the blank Braille pattern and spaces other than the ASCII
     * one, which look like nothing or like a space; the marks and isolates that turn the direction of a line; private use
     * and unassigned code points. A code point outside the basic plane is written as its two `\uXXXX` halves, as JSON
     * writes it. Letters, digits, emoji and CJK ideographs of every plane stay.
     */
    @Test
    fun aPathEscapesByCodePoint() {
        fun shown(key: String) = ManifestTexts.pathText(ObjectPath.of("data", key)).removePrefix("data.")
        fun of(codePoint: Int): String = if (codePoint < 0x10000) {
            codePoint.toChar().toString()
        } else {
            val offset = codePoint - 0x10000
            charArrayOf((0xD800 + (offset shr 10)).toChar(), (0xDC00 + (offset and 0x3FF)).toChar()).concatToString()
        }
        val escaped = mapOf(
            "tag LATIN CAPITAL LETTER A" to (of(0xE0041) to "\\uDB40\\uDC41"),
            "language tag" to (of(0xE0001) to "\\uDB40\\uDC01"),
            "cancel tag" to (of(0xE007F) to "\\uDB40\\uDC7F"),
            "musical symbol begin beam (Cf)" to (of(0x1D173) to "\\uD834\\uDD73"),
            "Kaithi number sign (Cf)" to (of(0x110BD) to "\\uD804\\uDCBD"),
            "Egyptian hieroglyph joiner (Cf)" to (of(0x13430) to "\\uD80D\\uDC30"),
            "combining acute accent (Mn)" to (of(0x0301) to "\\u0301"),
            "combining grapheme joiner (Mn)" to (of(0x034F) to "\\u034F"),
            "a supplementary combining mark (Mn)" to (of(0x1D167) to "\\uD834\\uDD67"),
            "combining enclosing circle (Me)" to (of(0x20DD) to "\\u20DD"),
            "variation selector 16" to (of(0xFE0F) to "\\uFE0F"),
            "variation selector 17" to (of(0xE0100) to "\\uDB40\\uDD00"),
            "Mongolian free variation selector" to (of(0x180B) to "\\u180B"),
            "Hangul filler" to (of(0x3164) to "\\u3164"),
            "Hangul choseong filler" to (of(0x115F) to "\\u115F"),
            "Hangul jungseong filler" to (of(0x1160) to "\\u1160"),
            "halfwidth Hangul filler" to (of(0xFFA0) to "\\uFFA0"),
            "no-break space" to (of(0x00A0) to "\\u00A0"),
            "ideographic space" to (of(0x3000) to "\\u3000"),
            "Braille pattern blank (So)" to (of(0x2800) to "\\u2800"),
            "left-to-right mark" to (of(0x200E) to "\\u200E"),
            "right-to-left mark" to (of(0x200F) to "\\u200F"),
            "Arabic letter mark" to (of(0x061C) to "\\u061C"),
            "left-to-right isolate" to (of(0x2066) to "\\u2066"),
            "right-to-left isolate" to (of(0x2067) to "\\u2067"),
            "first strong isolate" to (of(0x2068) to "\\u2068"),
            "pop directional isolate" to (of(0x2069) to "\\u2069"),
            "soft hyphen (Cf)" to (of(0x00AD) to "\\u00AD"),
            "private use" to (of(0xE000) to "\\uE000"),
            "supplementary private use" to (of(0xF0000) to "\\uDB80\\uDC00"),
            "unassigned" to (of(0x0378) to "\\u0378"),
        )
        for ((what, pair) in escaped) {
            val (character, written) = pair
            assertEquals("a${written}b", shown("a${character}b"), what)
        }
        for (kept in listOf("size", "größe", "名前", "한국", "⠁", "data_1", "a b", "🚀", of(0x20000), of(0x1F600) + of(0x1F3FB))) {
            assertEquals(kept, shown(kept), kept)
        }
        // A key is cut by code points, a pair counting one.
        assertEquals("🚀".repeat(128) + "…", shown("🚀".repeat(200)))
    }

    /** One byte order mark at the start, as an editor on another system writes it, is no part of the text (review L2). */
    @Test
    fun aLeadingByteOrderMarkIsSkipped() = runTest {
        val rig = Rig()
        val document = rig.document("\uFEFF" + CONFIG_MAP)
        assertTrue(document.ready, "${document.problems}")
        assertEquals(1..6, document.lines)
        assertEquals(
            """{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"settings","namespace":"team-a"},"data":{"mode":"fast"}}""",
            rig.ready("\uFEFF" + CONFIG_MAP).body,
        )
        val removed = rig.withoutServerFields("\uFEFF" + CONFIG_MAP + "status: {}\n")
        assertEquals(CONFIG_MAP, removed.text)
        assertEquals(listOf(7..7), removed.removed)
        // A second one is text: the first key is then no `apiVersion`.
        assertEquals(listOf(ManifestProblem(Kind.IDENTITY_MISSING, 1, 1, "apiVersion")), rig.document("\uFEFF\uFEFF" + CONFIG_MAP).problems)
    }

    @Test
    fun noProblemOrFailureQuotesTheText() = runTest {
        val rig = Rig()
        val marker = "hunter2-pa55"
        val texts = listOf(
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\ndata:\n  password: $SECRET_VALUE\nstringData:\n  token: $marker\n",
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\n  uid: $marker\ndata:\n  password: \"$SECRET_VALUE\n",
            "apiVersion: v1\nkind: Widget\nmetadata:\n  name: x\n  namespace: \" $marker\"\n",
            "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: x\n  annotations:\n    kubectl.kubernetes.io/last-applied-configuration: '{\"$marker\":1}'\ndata:\n  note: ⟪masked:$marker\n",
            "$marker: [\n",
            "{ \"$marker\": 1, \"$marker\": 2 }\n",
            "a: !$marker x\n",
            "- $marker\n- $SECRET_VALUE\n",
        )
        for (text in texts) {
            val reading = rig.read(text)
            val shown = reading.shown()
            assertFalse(marker in shown || SECRET_VALUE in shown, shown)
            for (document in reading.documents) {
                val prepared = rig.prepare(document)
                assertFalse(marker in prepared.toString() || SECRET_VALUE in prepared.toString(), prepared.toString())
                if (prepared is ManifestPreparation.Failed) assertFalse(marker in prepared.failure.toString())
            }
        }
    }
}
