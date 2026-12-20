package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.yaml.KubeYaml
import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.Rig
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestProblem.Kind
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.ManifestSealing
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SealedEntry
import io.github.johnnycube.pock8s.domain.model.SealedValues
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A manifest's Secret values sealed at entry by the gateway (M4-8 design 6.1, step A6): every way YAML writes a value, in
 * every Secret of the text, comes out as a token in the value's place, the text read again to the same objects; what the
 * gateway cannot seal for sure is refused whole; and the values go back only into the body.
 */
class SecretSealingTest {
    private fun sealed(text: String): SecretSealing.Result.Sealed = when (val result = SecretSealing.seal(text, NONCE)) {
        is SecretSealing.Result.Sealed -> result
        is SecretSealing.Result.Refused -> fail("${result.problem} for\n$text")
        SecretSealing.Result.Unchanged -> fail("unchanged:\n$text")
    }

    private fun refused(text: String): ManifestProblem = assertIs<SecretSealing.Result.Refused>(
        SecretSealing.seal(text, NONCE),
        text,
    ).problem

    private fun token(n: Int) = EditTexts.token(NONCE, n)

    @Test
    fun everyStyleOfAValueBecomesATokenInItsPlace() {
        val text = """
            |apiVersion: v1
            |kind: Secret
            |metadata:
            |  name: db
            |data:
            |  plain: ZmFrZS1wbGFpbg==   # kept comment
            |  double: "ZmFrZS1kb3VibGU="
            |  single: 'ZmFrZS1zaW5nbGU='
            |stringData:
            |  literal: |
            |    FAKE-line-one
            |    FAKE-line-two
            |
            |  folded: >-
            |    FAKE folded
            |    words
            |  multi: FAKE plain
            |    continued here
            |  escaped: "FAKE \"quoted\" é"
            |  quotes: 'FAKE it''s'
            |  number: 12345678
            |  flag: true
            |  empty: ""
            |  none: null
            |type: Opaque
            |
        """.trimMargin()
        val result = sealed(text)
        val expected = """
            |apiVersion: v1
            |kind: Secret
            |metadata:
            |  name: db
            |data:
            |  plain: ${token(0)}   # kept comment
            |  double: "${token(1)}"
            |  single: '${token(2)}'
            |stringData:
            |  literal: ${token(3)}
            |
            |  folded: ${token(4)}
            |  multi: ${token(5)}
            |  escaped: "${token(6)}"
            |  quotes: '${token(7)}'
            |  number: ${token(8)}
            |  flag: ${token(9)}
            |  empty: ""
            |  none: null
            |type: Opaque
            |
        """.trimMargin()
        assertEquals(expected, result.text)
        assertEquals(
            listOf(
                "ZmFrZS1wbGFpbg==", "ZmFrZS1kb3VibGU=", "ZmFrZS1zaW5nbGU=", "FAKE-line-one\nFAKE-line-two\n", "FAKE folded words",
                "FAKE plain continued here", "FAKE \"quoted\" é", "FAKE it's", "12345678", "true",
            ),
            result.values.map { it.text },
        )
        assertEquals(listOf(true, true, true, true, true, true, true, true, false, false), result.values.map { it.quoted })
        assertEquals(ObjectPath.of("stringData", "literal"), result.values[3].path)
        assertFalse(result.values.any { it.text in result.toString() })
    }

    @Test
    fun aFlowMappingAndAKeyOutsideTheBasicPlaneAreSealedInPlace() {
        val text = "apiVersion: v1\nkind: Secret\nmetadata: {name: db}\nstringData: {\"🔑\": FAKE-flow-one, b: \"FAKE-flow-two\"}\n"
        assertEquals(
            "apiVersion: v1\nkind: Secret\nmetadata: {name: db}\nstringData: {\"🔑\": ${token(0)}, b: \"${token(1)}\"}\n",
            sealed(text).text,
        )
        // Windows line ends and a byte order mark: the editor gets the text without the mark, its line ends kept.
        val crlf = "\uFEFFapiVersion: v1\r\nkind: Secret\r\nmetadata:\r\n  name: db\r\ndata:\r\n  k: RkFLRQ==\r\n"
        assertEquals("apiVersion: v1\r\nkind: Secret\r\nmetadata:\r\n  name: db\r\ndata:\r\n  k: ${token(0)}\r\n", sealed(crlf).text)
    }

    @Test
    fun everySecretOfTheTextIsSealedInOrderAndOtherKindsAreLeftAsTheyAre() {
        val text = """
            |apiVersion: v1
            |kind: ConfigMap
            |metadata:
            |  name: settings
            |data:
            |  password: FAKE-not-a-secret
            |---
            |apiVersion: v1
            |kind: Secret
            |metadata:
            |  name: one
            |stringData:
            |  a: FAKE-value-one
            |---
            |apiVersion: v1
            |kind: List
            |items:
            |- apiVersion: v1
            |  kind: " secret "
            |  metadata:
            |    name: two
            |  data:
            |    b: RkFLRS12YWx1ZS10d28=
            |- apiVersion: bitnami.com/v1alpha1
            |  kind: SealedSecret
            |  metadata:
            |    name: three
            |  spec:
            |    encryptedData:
            |      c: FAKE-encrypted
            |
        """.trimMargin()
        val result = sealed(text)
        assertEquals(listOf("FAKE-value-one", "RkFLRS12YWx1ZS10d28="), result.values.map { it.text })
        assertTrue("password: FAKE-not-a-secret" in result.text, "a ConfigMap is no Secret")
        assertTrue("c: FAKE-encrypted" in result.text, "a SealedSecret is not widened into")
        assertTrue("  a: ${token(0)}\n" in result.text && "    b: ${token(1)}\n" in result.text)
    }

    @Test
    fun theLastAppliedCopyIsSealedToo() {
        val copy = """{"apiVersion":"v1","data":{"k":"RkFLRS1jb3B5"},"kind":"Secret"}"""
        val text = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\n  annotations:\n" +
            "    kubectl.kubernetes.io/last-applied-configuration: '$copy'\n"
        val result = sealed(text)
        assertEquals(listOf(copy), result.values.map { it.text })
        assertFalse("RkFLRS1jb3B5" in result.text)
    }

    @Test
    fun whatCannotBeSealedForSureRefusesTheWholeTextWithItsOwnReasonAndLine() {
        val head = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\n"
        val cases = listOf(
            Triple("an anchor", "${head}stringData:\n  a: &x FAKE-anchored\n", Kind.SECRET_VALUE_REFERENCED),
            Triple("an alias", "${head}stringData:\n  a: &x FAKE\n  b: *x\n", Kind.SECRET_VALUE_REFERENCED),
            Triple("a tag", "${head}stringData:\n  a: !!str FAKE-tagged\n", Kind.SECRET_VALUE_REFERENCED),
            Triple("a merge key", "${head}stringData:\n  <<: {a: FAKE-merged}\n", Kind.SECRET_VALUE_REFERENCED),
            Triple("data that is no mapping", "${head}data: RkFLRQ==\n", Kind.SECRET_VALUE_NOT_PLAIN),
            Triple("a value that is no scalar", "${head}stringData:\n  a: [FAKE]\n", Kind.SECRET_VALUE_NOT_PLAIN),
            Triple(
                "a value holding the marker",
                "${head}stringData:\n  a: \"x ⟪masked:0123456789abcdef0123456789abcdef:0⟫\"\n",
                Kind.SECRET_VALUE_HOLDS_MARKER,
            ),
            Triple(
                "a token of another import",
                "${head}stringData:\n  a: \"⟪masked:0123456789abcdef0123456789abcdef:0⟫\"\n",
                Kind.SECRET_VALUE_HOLDS_MARKER,
            ),
        )
        for ((case, text, kind) in cases) {
            val problem = refused(text)
            assertEquals(kind, problem.kind, case)
            assertEquals(if (case == "data that is no mapping") 5 else 6, problem.line, case)
            assertFalse("FAKE" in problem.toString(), case)
        }
        assertEquals(
            ManifestProblem(Kind.SECRET_VALUE_REFERENCED, 6, 6, "stringData.a"),
            refused("${head}stringData:\n  a: !!str FAKE-tagged\n"),
        )
    }

    @Test
    fun aValueThatAlsoStandsElsewhereIsSealedInItsSecretAndTheRestStaysAsWritten() {
        val text =
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\nstringData:\n  user: postgres\n  a: FAKE-in-comment\n" +
                "# was FAKE-in-comment\n" +
                "---\napiVersion: v1\nkind: Pod\nmetadata:\n  name: p\nspec:\n  containers:\n  - name: db\n    image: postgres:16\n"
        val result = sealed(text)
        assertEquals(listOf("postgres", "FAKE-in-comment"), result.values.map { it.text })
        assertTrue("# was FAKE-in-comment\n" in result.text && "image: postgres:16" in result.text, "what the user wrote outside stays")
    }

    @Test
    fun secretsInAnyListAreSealedAsTheReadFindsObjectsAndMore() {
        fun item(name: String, indent: String = "") =
            listOf("- apiVersion: v1", "  kind: Secret", "  metadata:", "    name: $name", "  stringData:", "    a: FAKE-$name-value")
                .joinToString("") { "$indent$it\n" }
        val texts = listOf(
            "a SecretList" to "apiVersion: v1\nkind: SecretList\nitems:\n${item("one")}",
            "a list in lower case" to "apiVersion: v1\nkind: list\nitems:\n${item("two")}",
            "a version with a space" to "apiVersion: \"v1 \"\nkind: List\nitems:\n${item("three")}",
            "a List in a List" to "apiVersion: v1\nkind: List\nitems:\n- apiVersion: v1\n  kind: List\n  items:\n${item("four", "  ")}",
        )
        for ((case, text) in texts) {
            val result = sealed(text)
            assertEquals(1, result.values.size, case)
            assertFalse("-value" in result.text, case)
        }
    }

    @Test
    fun aTextThatCannotBeReadIsRefusedWithTheReadersProblemWhenItMayHoldASecret() {
        val broken = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\nstringData:\n  a: {{ .Values.password }}\n"
        assertEquals(Kind.SYNTAX, refused(broken).kind)
        assertEquals(Kind.SYNTAX, refused("{\"kind\": \"Secret\", oops").kind)
        assertEquals(Kind.DUPLICATE_KEY, refused("kind: Secret\nkind: Secret\n").kind)
        assertEquals(2, refused("kind: Secret\nkind: Secret\n").line)
        assertEquals(Kind.SYNTAX, refused("kind: \"Secr\\x65t\"\nbroken: [\n").kind, "an escape could spell it")
        // The kind behind a tag, an anchor, in a block scalar or after a comment: still a text that may hold a Secret.
        for (kind in listOf("!!str Secret", "&k Secret", "|-\n  Secret", "# the kind\n  Secret", "ſecret")) {
            assertIs<SecretSealing.Result.Refused>(SecretSealing.seal("kind: $kind\nstringData:\n  a: [FAKE\n", NONCE), kind)
        }
        assertEquals(SecretSealing.Result.Unchanged, SecretSealing.seal("apiVersion: v1\nkind: ConfigMap\ndata: {{ x }}\n", NONCE))
        // Too large with a Secret in it: refused as too large; too many documents too.
        val large =
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\nstringData:\n  a: " + "x".repeat(ManifestTexts.MAX_TEXT_BYTES) + "\n"
        assertEquals(Kind.TOO_LARGE, refused(large).kind)
        val many = (0..ManifestTexts.MAX_OBJECTS).joinToString("---\n") {
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: s$it\nstringData:\n  a: FAKE-$it\n"
        }
        assertEquals(Kind.TOO_MANY_DOCUMENTS, refused(many).kind)
    }

    /** Whether the gateway takes [text] as holding a Secret: it seals a value of one, or refuses the text. */
    private fun takenAsSecret(text: String): Boolean = SecretSealing.seal(text, NONCE) != SecretSealing.Result.Unchanged

    /** No kind the gateway takes as a Secret escapes the rule (A6 re-review, item 3); the message names the form only. */
    private fun assertCaught(text: String, form: String) {
        if (takenAsSecret(text)) assertTrue(SecretSealing.mayHold(text), "taken as a Secret, yet the rule misses it: $form")
    }

    private val documents: List<(String) -> String> = listOf(
        { kind -> "apiVersion: v1\nkind: $kind\nmetadata:\n  name: db\nstringData:\n  a: FAKE-value\n" },
        { kind -> "{apiVersion: v1, kind: $kind, metadata: {name: db}, stringData: {a: FAKE-value}}\n" },
        { kind -> "{\"apiVersion\":\"v1\",\"kind\":$kind,\"metadata\":{\"name\":\"db\"},\"stringData\":{\"a\":\"FAKE-value\"}}" },
        { kind ->
            "apiVersion: v1\nkind: List\nitems:\n- apiVersion: v1\n  kind: $kind\n  metadata: {name: db}\n  stringData: {a: FAKE-value}\n"
        },
    )

    /**
     * Every character beside the kind's word, in a block mapping, a flow mapping, JSON and a list's item, plain, quoted
     * and doubled: wherever the gateway still takes the kind as a Secret, the character is none of those that make the
     * word part of a longer one, so the rule holds.
     */
    @Test
    fun noCharacterBesideTheKindMakesASecretTheRuleMisses() {
        val beside =
            (0x20..0x7E).map { it.toChar() } +
                listOf('\t', '\n', '\r', '\u0085', '\u00A0', '\u2028', '\u2029', '\uFEFF', '\u200B', '\u3000', 'ſ', 'é', '\u0301', '\u0663')
        var taken = 0
        for ((form, document) in documents.withIndex()) {
            for (c in beside) {
                for (kind in listOf(
                    "${c}Secret",
                    "Secret$c",
                    "$c${c}Secret",
                    "Secret$c$c",
                    "\"${c}Secret\"",
                    "\"Secret$c\"",
                    "'${c}Secret'",
                    "'Secret$c'",
                )) {
                    val text = document(kind)
                    if (takenAsSecret(text) && "kind: List" !in text) taken++
                    assertCaught(
                        text,
                        "document $form, kind ${kind.map {
                            if (it.code in 0x21..0x7E) it.toString() else "U+" + it.code.toString(16).uppercase().padStart(4, '0')
                        }.joinToString("")}",
                    )
                }
            }
        }
        assertTrue(taken > 100, "the gateway took $taken of them as Secrets")
        // Beside a letter, a digit, -, _, . or /, the gateway takes none as a Secret: the rule leaves out only those.
        for (c in "aZſé٣09-_./") {
            for (document in documents.take(3)) {
                assertFalse(takenAsSecret(document("${c}Secret")), "$c before")
                assertFalse(takenAsSecret(document("Secret$c")), "$c after")
            }
        }
    }

    /**
     * The ways YAML can write a kind (tags, anchors and aliases, a merge key, block scalars, comments, escapes, a scalar on
     * several lines, `kind:Secret`, Unicode look-alikes) and each text of the reviewer's round-1 probes: what the gateway
     * takes as a Secret, the rule catches; the look-alikes are no Secret to the gateway, as to the server.
     */
    @Test
    fun everyWayToWriteTheKindThatMakesASecretIsCaught() {
        val head = "apiVersion: v1\n"
        val tail = "metadata:\n  name: db\nstringData:\n  a: FAKE-value\n"
        val secret = listOf(
            "kind: !!str Secret\n", "kind: !<tag:yaml.org,2002:str> Secret\n", "kind: &k Secret\n", "kind: |\n  Secret\n",
            "kind: |-\n  Secret\n",
            "kind: >\n  Secret\n", "kind: >-\n\n  Secret\n", "kind: Secret # a comment\n", "kind: # a comment\n  Secret\n",
            "kind: \"Secret\" # c\n",
            "kind:\n  Secret\n", "kind: \"Secr\\x65t\"\n", "kind: \"\\u0053ecret\"\n", "kind: \"Sec\\\n  ret\"\n", "kind: \" Secret\\t\"\n",
            "kind: ſecret\n", "kind: SECRET\n", "kind:\tSecret\n", "? kind\n: Secret\n", "\"kind\": Secret\n",
        )
        for (kind in secret) {
            val text = head + kind + tail
            assertTrue(takenAsSecret(text), "the gateway takes it as a Secret: ${kind.trim()}")
            assertTrue(SecretSealing.mayHold(text), kind.trim())
        }
        // An alias and a merge key carry the kind from where it is written, and there the word stands alone; kind:Secret
        // is a key of its own in a block or a flow mapping, a kind only after a quoted key; a tag without its scalar is no kind.
        val carried = listOf(
            "${head}kind:Secret\n$tail",
            "{apiVersion: v1, kind:Secret, metadata: {name: db}, stringData: {a: FAKE-value}}",
            "${head}kind: !Secret\n$tail",
            "x: &k Secret\nkind: *k\n$tail",
            "base: &b {apiVersion: v1, kind: Secret}\n<<: *b\n$tail",
            "{\"kind\":Secret,\"apiVersion\":\"v1\",\"metadata\":{\"name\":\"db\"},\"stringData\":{\"a\":\"FAKE-value\"}}",
        )
        for (text in carried) assertCaught(text, text.lineSequence().first())
        // Not a Secret to the gateway, nor to the server, and not caught: a scalar on two lines joins with a space, a
        // binary tag is no text to the reader, and look-alikes are other letters.
        val other = listOf(
            "kind: Sec\n  ret\n", "kind: \"Sec\n  ret\"\n", "kind: !!binary U2VjcmV0\n", "kind: Ѕecret\n", "kind: Ｓecret\n",
            "kind: Seсret\n",
            "kind: Secret-\n", "kind: Secret.\n", "kind: x-Secret\n",
        )
        for (kind in other) {
            val text = head + kind + tail
            assertFalse(takenAsSecret(text), kind.trim())
            assertFalse(SecretSealing.mayHold(text), kind.trim())
        }
        val value = "supersecretpass"
        val b64 = "c3VwZXJzZWNyZXRwYXNz"
        val probe = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\n"
        val round1 = listOf(
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: postgres-credentials\nstringData:\n  username: postgres\n  password: \"S3cr3t-pa55\"\n",
            "${probe}stringData:\n  username: postgres\n  password: \"S3cr3t-pa55\"\n---\napiVersion: v1\nkind: Pod\nmetadata:\n  name: p\nspec:\n  containers:\n  - name: c\n    image: postgres:16\n",
            "${probe}data:\n  password: $b64   # $value\n",
            "${probe}data:\n  password: $b64\n---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: c\ndata:\n  url: postgres://u:$value@h\n",
            "${probe}stringData:\n  password: $value\n# $b64\n",
            "${probe}stringData:\n  a: $value\n  b: $value\n",
            "apiVersion: v1\nkind: SecretList\nitems:\n- apiVersion: v1\n  kind: Secret\n  metadata: {name: a}\n  data: {p: $b64}\n",
            "apiVersion: v1\nkind: list\nitems:\n- apiVersion: v1\n  kind: Secret\n  metadata: {name: a}\n  data: {p: $b64}\n",
            "apiVersion: \"v1 \"\nkind: List\nitems:\n- apiVersion: v1\n  kind: Secret\n  metadata: {name: a}\n  data: {p: $b64}\n",
            "apiVersion: v1\nkind: List\nitems:\n- apiVersion: v1\n  kind: List\n  items:\n  - apiVersion: v1\n    kind: Secret\n    metadata: {name: a}\n    data: {p: $b64}\n",
            "apiVersion: v1\nkind: List\nitems:\n- apiVersion: v1\n  kind: Secret\n  metadata: {name: a}\n  data: {p: $b64}\n",
            "apiVersion: v1\nkind: !!str Secret\nmetadata:\n  name: a\nstringData:\n  p: $value\nbad: [\n",
            "apiVersion: v1\nkind: &k Secret\nmetadata:\n  name: a\nstringData:\n  p: $value\nbad: [\n",
            "apiVersion: v1\nkind: >-\n  Secret\nmetadata:\n  name: a\nstringData:\n  p: $value\nbad: [\n",
            "apiVersion: v1\nkind: # c\n  Secret\nmetadata:\n  name: a\nstringData:\n  p: $value\nbad: [\n",
            "apiVersion: v1\nkind: Secret\nmetadata:\n\tname: a\nstringData:\n  p: $value\n",
            "${probe}stringData:\n  p: \"$value \u27EAmasked:\"\n  q: other-value-123\n",
            "$probe  annotations:\n    kubectl.kubernetes.io/last-applied-configuration: '{\"stringData\":{\"p\":\"$value\",\"q\":\"\u27EAmasked:x\"}}'\nstringData:\n  p: $value\n",
            "\uFEFF${probe.replace("\n", "\r\n")}stringData:\r\n  p: |\r\n    $value\r\n    line2\r\n",
            "${probe}stringData:\n  p: |+\n    $value\n\n\n  q: x\n",
            "${probe}stringData:\n  p: |2-\n      $value\n     x\n  q: y\n",
            "${probe}stringData:\n  p: |\n      $value\n    # note between\n  q: y\n",
            "${probe}stringData:\n  p: >\n    $value\n    more\n\n    para\n",
            "${probe}stringData:\n  p: \"supersec\\\n    retpass \\x41\"\n",
            "${probe}data: {a: \"x,y}\", p: $b64, 'q': 'it''s'}\n",
            "${probe}data: {p: ${b64.substring(0, 8)}\n  ${b64.substring(8)}}\n",
            "{\"apiVersion\":\"v1\",\"kind\":\"Secret\",\"metadata\":{\"name\":\"a\"},\"stringData\":{\"p\":\"$value\\u0041\"}}",
            "apiVersion: v1\nmetadata:\n  name: a\nstringData:\n  p: $value\nkind: Secret\n",
            "apiVersion: v1\nkind: ' sEcReT '\nmetadata:\n  name: a\nstringData:\n  p: $value\n",
            "apiVersion: example.com/v1\nkind: Secret\nmetadata:\n  name: a\nstringData:\n  p: $value\n",
            "${probe}stringData:\n  ? p\n  : $value\n",
            "${probe}stringData:\n  \"p\": $value\n",
            "${probe}stringData:\n  p: $value # hi\n",
            "${probe}stringData:\n  p: \"\u27EAmasked:$NONCE:0\u27EB\"\n  q: $value\n",
            "${probe}data: &d\n  p: $b64\n---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: c\ndata: *d\n",
            "${probe}data: !!map {p: $b64}\n",
            "${probe}data: !!map\n  p: $b64\n",
            "${probe}data:\n  p: $b64\ndata:\n  q: x\n",
            "${probe}stringData:\n  p: |\n    ---\n    $value\n",
            "${probe}stringData:\n  p: $value\n    second #part\n",
            "${probe}stringData:\n  p: hunter2\n# hunter2\n",
            "${probe}stringData:\n  p: $value\n---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: c\ndata:\n  $value: x\n",
            "${probe}stringData:\n  p: 0x1F\n  q: 1e3\n  r: .inf\n  s: ~\n  t: yes\n  u: 012\n",
            "${probe}stringData:\n  p:\t$value\n",
            "${probe}stringData:\n  p:\n    $value\n    more\n",
            "${probe.replace("\n", "\r")}stringData:\r  p: $value\r",
        )
        for ((n, text) in round1.withIndex()) {
            assertTrue(takenAsSecret(text), "round-1 probe $n is taken as a Secret")
            assertTrue(SecretSealing.mayHold(text), "round-1 probe $n")
        }
        // The probe whose kind is no word: no Secret to the gateway, now taken as written (it was refused before).
        val typo = "apiVersion: v1\nkind: Secrett\nstringData:\n  p: $value\nbad: [\n"
        assertFalse(SecretSealing.mayHold(typo))
        assertEquals(SecretSealing.Result.Unchanged, SecretSealing.seal(typo, NONCE))
    }

    /** What the narrowing is for: a Deployment, an Ingress, a Pod and a name that only mention a Secret, with a syntax error. */
    @Test
    fun aTextThatOnlyMentionsASecretIsTakenAsWrittenEvenWhenItCannotBeRead() {
        for (text in listOf(
            "apiVersion: apps/v1\nkind: Deployment\nmetadata:\n  name: web\nspec:\n  template:\n    spec:\n      containers:\n      - name: web\n        env:\n        - name: PW\n          valueFrom:\n            secretKeyRef: {name: db, key: password}\n      broken: [\n",
            "apiVersion: networking.k8s.io/v1\nkind: Ingress\nmetadata:\n  name: web\nspec:\n  tls:\n  - secretName: web-tls\n    hosts: [\n",
            "apiVersion: v1\nkind: Pod\nmetadata:\n  name: p\nspec:\n  imagePullSecrets:\n  - name: registry\n  containers: {{ .Values.c }}\n",
            "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: db-secret\ndata:\n  a: {{ x }}\n",
        )) {
            assertFalse(SecretSealing.mayHold(text), text.lineSequence().elementAt(1))
            assertEquals(SecretSealing.Result.Unchanged, SecretSealing.seal(text, NONCE))
        }
    }

    /** Short values, each a token of about 45 characters: within 512 KiB as written, over it sealed. */
    @Test
    fun aTextThatGrowsPastTheCapOnceSealedIsRefusedAndSaysSo() {
        val keys = (0 until 12_000).joinToString("") { "  k$it: v\n" }
        val text = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\nstringData:\n$keys"
        assertTrue(ManifestTexts.utf8Size(text) < ManifestTexts.MAX_TEXT_BYTES)
        assertEquals(Kind.SEALED_TEXT_TOO_LARGE, refused(text).kind)
    }

    @Test
    fun theCapHoldsWithSecrets() {
        val hundred = (0 until ManifestTexts.MAX_OBJECTS).joinToString("---\n") {
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: s$it\nstringData:\n  a: FAKE-value-$it\n"
        }
        val result = sealed(hundred)
        assertEquals(ManifestTexts.MAX_OBJECTS, result.values.size)
        assertFalse("FAKE-value-" in result.text)
    }

    @Test
    fun aTextWithoutSecretValuesComesBackUnchanged() {
        listOf(
            "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: c\ndata:\n  a: b\n",
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\ndata: {}\ntype: Opaque\n",
            "",
        ).forEach { assertEquals(SecretSealing.Result.Unchanged, SecretSealing.seal(it, NONCE), it) }
    }

    // The port: seal, read with the seal, prepare with the values back in the body only.

    private val authority = TestWriteAuthority()

    private suspend fun Rig.seal(text: String): ManifestSealing.Sealed = when (val sealing = port.seal(text, authority.seals)) {
        is ManifestSealing.Sealed -> sealing
        is ManifestSealing.Refused -> fail("${sealing.problem}")
    }

    private suspend fun Rig.readSealed(text: String, sealed: SealedValues?): ManifestReading =
        assertIs<Outcome.Success<ManifestReading>>(port.read(text, "team-a", sealed, factory)).value

    @Test
    fun theValuesGoBackIntoTheBodyAloneExactlyAsTheyCameIn() = runTest {
        val rig = Rig()
        val sealing = rig.seal(SECRET)
        val sealed = checkNotNull(sealing.sealed)
        assertEquals(32, sealed.nonce.length)
        val document = rig.readSealed(sealing.text, sealed).documents.single()
        assertEquals(emptyList(), document.problems)
        assertEquals(
            listOf(
                SealedEntry(0, ObjectPath.of("data", "password")),
                SealedEntry(1, ObjectPath.of("stringData", "token")),
                SealedEntry(2, ObjectPath.of("stringData", "pin")),
            ),
            document.sealedValues,
        )
        assertTrue(document.sealed === sealed)
        val body = assertIs<RenderedManifest.Body>(rig.port.rendered(document, rig.factory))
        val tree = Json.parseToJsonElement(body.body).jsonObject
        assertEquals(PASSWORD, tree["data"]!!.jsonObject["password"]!!.jsonPrimitive.content)
        assertEquals(TOKEN, tree["stringData"]!!.jsonObject["token"]!!.jsonPrimitive.content)
        assertEquals(JsonPrimitive(1234), (tree["stringData"] as JsonObject)["pin"], "a number goes back as the number it was")
        // The text, the problems, the masked tree and the document's toString hold none of them.
        val said = listOf(sealing.text, document.text, body.manifest.content.toString(), document.toString(), body.manifest.toString())
        said.forEach { text -> listOf(PASSWORD, TOKEN).forEach { assertFalse(it in text, text) } }
        assertFalse(EditTexts.MARKER in body.body)
    }

    @Test
    fun aTokenGoesBackOnlyWhereItWasSealedAndOnlyOnce() = runTest {
        val rig = Rig()
        val sealing = rig.seal(SECRET)
        val sealed = checkNotNull(sealing.sealed)
        val password = EditTexts.token(sealed.nonce, 0)
        val moved = sealing.text.replace("  password: $password\n", "  other: $password\n")
        assertEquals(listOf(Kind.SEALED_VALUE_MOVED), rig.readSealed(moved, sealed).documents.single().problems.map { it.kind })
        val copied = sealing.text + "---\napiVersion: v1\nkind: Secret\nmetadata:\n  name: copy\ndata:\n  password: $password\n"
        val reading = rig.readSealed(copied, sealed)
        assertEquals(emptyList(), reading.documents[0].problems)
        assertEquals(listOf(Kind.SEALED_VALUE_MOVED), reading.documents[1].problems.map { it.kind }, "the copy")
        val configMap = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: c\ndata:\n  password: \"$password\"\n"
        assertEquals(listOf(Kind.SEALED_VALUE_MOVED), rig.readSealed(configMap, sealed).documents.single().problems.map { it.kind })
        // Another import's token is no token of this seal; a value typed in its place is a typed value.
        val other = sealing.text.replace(sealed.nonce, "fedcba9876543210fedcba9876543210")
        assertEquals(setOf(Kind.MASKED_TOKEN), rig.readSealed(other, sealed).documents.single().problems.map { it.kind }.toSet())
        val typed = sealing.text.replace(password, "dHlwZWQ=")
        assertEquals(
            listOf(ManifestProblem(Kind.SECRET_VALUES, 6, 13, "data.password")),
            rig.readSealed(typed, sealed).documents.single().problems,
        )
        // Read without its seal: every token is one of no seal.
        assertEquals(setOf(Kind.MASKED_TOKEN), rig.readSealed(sealing.text, null).documents.single().problems.map { it.kind }.toSet())
    }

    /** A6 review, item 7: two Secrets with the same key cannot swap their tokens; each goes back only into its own Secret. */
    @Test
    fun aTokenGoesBackOnlyIntoTheSecretItWasSealedIn() = runTest {
        val rig = Rig()
        val two = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: one\ndata:\n  password: UEFTUy1vbmU=\n---\n" +
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: two\ndata:\n  password: UEFTUy10d28=\n"
        val sealing = rig.seal(two)
        val sealed = checkNotNull(sealing.sealed)
        assertEquals("one", sealed.ownerOf(0)?.name)
        assertEquals("two", sealed.ownerOf(1)?.name)
        val (first, second) = EditTexts.token(sealed.nonce, 0) to EditTexts.token(sealed.nonce, 1)
        val swapped = sealing.text.replace(first, "SWAP").replace(second, first).replace("SWAP", second)
        val reading = rig.readSealed(swapped, sealed)
        reading.documents.forEach { assertEquals(listOf(Kind.SEALED_VALUE_MOVED), it.problems.map { p -> p.kind }) }
        // Renamed, the Secret is another one: its token no longer goes in, and the problem names the Secret it belongs to
        // (A6 re-review, item 4); so does a move to another namespace.
        val renamed = sealing.text.replace("name: two", "name: three")
        val said = rig.readSealed(renamed, sealed).documents[1].problems.single()
        assertEquals(Kind.SEALED_SECRET_RENAMED, said.kind)
        assertEquals("two", said.secret)
        assertEquals("data.password", said.path)
        val moved = sealing.text.replace("name: two\n", "name: two\n  namespace: other\n")
        assertEquals(
            listOf(Kind.SEALED_SECRET_RENAMED to "two"),
            rig.readSealed(moved, sealed).documents[1].problems.map {
                it.kind to
                    it.secret
            },
        )
        // A copy of a Secret that is still in the text, renamed: its tokens were copied, not renamed.
        val copied = sealing.text + "---\n" + sealing.text.substringAfter("---\n").replace("name: two", "name: copy")
        val copy = rig.readSealed(copied, sealed).documents[2].problems.single()
        assertEquals(Kind.SEALED_VALUE_MOVED, copy.kind)
        assertNull(copy.secret)
        assertEquals(emptyList(), rig.readSealed(sealing.text, sealed).documents.flatMap { it.problems })
    }

    /** A6 review, items 2 and 3: a value that also stands in clear outside its Secret is a hint at each place, never quoted. */
    @Test
    fun aValueThatStandsElsewhereInEitherEncodingIsAHintWhereItStands() = runTest {
        val rig = Rig()
        val text =
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\ndata:\n  password: RkFLRS1wYXNzd29yZA==\nstringData:\n" +
                "  user: postgres-admin\n" +
                "---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: c\ndata:\n  # FAKE-password\n  copy: RkFLRS1wYXNzd29yZA==\n" +
                "  user: postgres-admin\n  encoded: cG9zdGdyZXMtYWRtaW4=\n"
        val sealing = rig.seal(text)
        val reading = rig.readSealed(sealing.text, sealing.sealed)
        val hints = reading.documents.flatMap { it.problems }.filter { it.kind == Kind.SEALED_VALUE_REPEATED }
        assertEquals(listOf(15, 16, 17, 18), hints.map { it.line }, "decoded, as written, as written, as base64")
        assertTrue(hints.all { it.document == 0 && it.count == null }, "each names the Secret")
        assertTrue(
            reading.documents[1].problems.all {
                it.kind == Kind.SEALED_VALUE_REPEATED
            },
            "the hints stand in the document where the value stands",
        )
        assertTrue(reading.documents[0].ready && !hints.any { it.kind.blocking })
        hints.forEach { assertFalse("FAKE" in "$it" || "postgres" in "$it") }
        // Capped: the last one shown says how many more.
        val many =
            sealing.text +
                (0 until 30).joinToString("", prefix = "---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: d\ndata:\n") {
                    "  k$it: postgres-admin\n"
                }
        val capped = rig.readSealed(many, sealing.sealed).documents.flatMap { it.problems }.filter { it.kind == Kind.SEALED_VALUE_REPEATED }
        assertEquals(KubeManifestPort.REPEATS_SHOWN, capped.size)
        assertEquals(capped.size + 0, capped.count { it.document == 0 })
        assertEquals(4 + 30 - KubeManifestPort.REPEATS_SHOWN, capped.last().count)
    }

    /**
     * A6 third review: a value that equals its own key or its Secret's name stands in clear on that line, inside the
     * Secret, and the hint says so there. It stays: the screen shows that text, the server stores it as a key or a name,
     * and a hint that kept quiet inside the Secret would let a masked Secret show its value unremarked.
     */
    @Test
    fun aValueThatEqualsItsKeyOrItsSecretsNameIsAHintOnThatLine() = runTest {
        val rig = Rig()
        val text = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db-password\nstringData:\n  db-password: db-password\n" +
            "  api-token-x: api-token-x\n"
        val sealing = rig.seal(text)
        val hints = rig.readSealed(sealing.text, sealing.sealed).documents.flatMap { it.problems }
            .filter { it.kind == Kind.SEALED_VALUE_REPEATED }
        assertEquals(listOf(4, 6, 7), hints.map { it.line }, "the name's line, and each key's own line")
        assertTrue(hints.all { it.document == 0 && !it.kind.blocking })
    }

    /** A6 review, item 8: the value that goes back is the value entered, to the byte, in every way YAML writes one. */
    @Test
    fun theValueSentIsExactlyTheValueEnteredInEveryForm() = runTest {
        val rig = Rig()
        val forms = listOf(
            "plain: FAKE plain   ",
            "trailing: \"FAKE trailing newline\\n\"",
            "spaces: \"  FAKE spaced  \"",
            "literal: |\n    FAKE line one\n    FAKE line two\n",
            "strip: |-\n    FAKE stripped\n",
            "keep: |+\n    FAKE kept\n\n",
            "folded: >\n    FAKE folded\n    words\n",
            "escapes: \"FAKE \\t tab \\\" quote \\u00e9 \\\\ backslash\"",
            "single: 'FAKE it''s'",
            "empty: \"\"",
            "number: 0012",
        )
        val stringData = forms.joinToString("") { "  $it\n" }
        val text =
            "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\ndata:\n  padded: RkE=\n  unpadded: RkFLRQ==\nstringData:\n$stringData" +
                "type: Opaque\n"
        val entered = ((KubeYaml.decodeAllWithPositions(text, ManifestTexts.LIMITS).single().element) as JsonObject)
        val sealing = rig.seal(text)
        val document = rig.readSealed(sealing.text, sealing.sealed).documents.single()
        val body = Json.parseToJsonElement(assertIs<RenderedManifest.Body>(rig.port.rendered(document, rig.factory)).body).jsonObject
        assertEquals(entered["data"], body["data"])
        assertEquals(entered["stringData"], body["stringData"])
    }

    /** A6 review, item 5: a paste into the editor seals its values under the screen's nonce and keeps the tokens there. */
    @Test
    fun aPasteIntoTheEditorAddsItsValuesToTheScreensSeal() = runTest {
        val rig = Rig()
        val sealing = rig.seal(SECRET)
        val base = checkNotNull(sealing.sealed)
        val pin = "  pin: ${EditTexts.token(base.nonce, 2)}\n"
        val pasted = sealing.text.replace(pin, "$pin  extra: FAKE-added-value\n")
        assertTrue(pasted != sealing.text)
        val again = assertIs<ManifestSealing.Sealed>(rig.port.seal(pasted, authority.seals, base, inEditor = true))
        val extended = checkNotNull(again.sealed)
        assertEquals(base.nonce, extended.nonce)
        assertEquals(base.size + 1, extended.size)
        assertFalse("FAKE-added-value" in again.text)
        assertTrue("extra: ${EditTexts.token(base.nonce, 3)}" in again.text)
        assertTrue(EditTexts.token(base.nonce, 0) in again.text, "the screen's tokens stay")
        val document = rig.readSealed(again.text, extended).documents.single()
        assertEquals(emptyList(), document.problems)
        val body = Json.parseToJsonElement(assertIs<RenderedManifest.Body>(rig.port.rendered(document, rig.factory)).body).jsonObject
        assertEquals("FAKE-added-value", body["stringData"]!!.jsonObject["extra"]!!.jsonPrimitive.content)
        assertEquals(PASSWORD, body["data"]!!.jsonObject["password"]!!.jsonPrimitive.content)
        // Nothing new in clear: nothing sealed.
        assertNull(assertIs<ManifestSealing.Sealed>(rig.port.seal(sealing.text, authority.seals, base, inEditor = true)).sealed)
    }

    @Test
    fun aValueThatIsNoBase64OrLooksLikeAPlaceholderIsSaid() = runTest {
        val rig = Rig()
        val text = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\ndata:\n  a: not base64!\n  b: JHtQQVNTV09SRH0=\nstringData:\n" +
            "  c: \"{{ .Values.c }}\"\n  d: <your-token>\n"
        val sealing = rig.seal(text)
        val document = rig.readSealed(sealing.text, sealing.sealed).documents.single()
        assertEquals(
            listOf(
                Kind.SEALED_VALUE_NOT_BASE64,
                Kind.SEALED_VALUE_PLACEHOLDER,
                Kind.SEALED_VALUE_PLACEHOLDER,
                Kind.SEALED_VALUE_PLACEHOLDER,
            ),
            document.problems.map { it.kind },
        )
        assertEquals(listOf("data.a", "data.b", "stringData.c", "stringData.d"), document.problems.map { it.path })
        assertFalse(document.ready, "no base64 blocks; a placeholder alone does not")
    }

    @Test
    fun droppedValuesAreNeverSentAndNeverTypedBack() = runTest {
        val rig = Rig()
        val sealing = rig.seal(SECRET)
        val sealed = checkNotNull(sealing.sealed)
        val document = rig.readSealed(sealing.text, sealed).documents.single()
        sealed.drop()
        val refused = assertIs<ManifestPreparation.Invalid>(rig.prepare(document)).problems
        assertTrue(refused.all { it.kind == Kind.SEALED_VALUES_DROPPED }, "$refused")
        assertTrue(rig.client.calls.isEmpty(), "nothing read for it")
        assertTrue(rig.readSealed(sealing.text, sealed).documents.single().problems.any { it.kind == Kind.SEALED_VALUES_DROPPED })
        assertNull(rig.factory.unseal(sealed, 0))
    }

    @Test
    fun aDocumentReadWithAnotherSealIsNotPrepared() = runTest {
        val rig = Rig()
        val sealing = rig.seal(SECRET)
        val document: ManifestDocument = rig.readSealed(sealing.text, sealing.sealed).documents.single()
        // The same text with the seal of another import: its tokens are none of that seal's.
        val again = rig.seal(SECRET)
        val forged = rig.factory.manifestDocument(
            document.text, document.defaultNamespace, 0, document.lines, document.apiVersion, document.target,
            document.namespaceFromDefault,
            sealed = again.sealed, sealedValues = document.sealedValues,
        )
        assertIs<ManifestPreparation.Invalid>(rig.prepare(forged))
    }

    private companion object {
        const val NONCE = "0123456789abcdef0123456789abcdef"
        const val PASSWORD = "RkFLRS1wYXNzd29yZA=="
        const val TOKEN = "FAKE-token-value"
        val SECRET = """
            |apiVersion: v1
            |kind: Secret
            |metadata:
            |  name: db
            |data:
            |  password: $PASSWORD
            |stringData:
            |  token: "$TOKEN"
            |  pin: 1234
            |type: Opaque
            |
        """.trimMargin()
    }
}
