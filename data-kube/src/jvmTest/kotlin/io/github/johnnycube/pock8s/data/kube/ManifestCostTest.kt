package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.pock8s.data.kube.ManifestFixtures.Rig
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.ManifestProblem.Kind
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SealedEntry
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.testing.WallBudget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject

/**
 * A manifest at the caps (M4-8 design 3.1, 11.2): about 512 KiB in 100 documents is read and checked, and has its
 * server's fields taken out, in time that grows with the text, not faster. Measured as `WallBudget` measures, against the
 * same work on a tenth of the text, so a machine busy with other builds does not fail it.
 */
class ManifestCostTest {
    /** [documents] ConfigMaps of some 4.6 KiB each, copied from `kubectl get -o yaml` with their server's fields. */
    private fun text(documents: Int): String = (0 until documents).joinToString("---\n") { index ->
        buildString {
            append("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: settings-$index\n  uid: u-$index\n  resourceVersion: \"$index\"\n")
            append("  creationTimestamp: \"2026-12-01T08:00:00Z\"\n  labels:\n    app: web\ndata:\n")
            for (key in 0 until 80) append("  key-$key: \"value $index-$key with some text to fill the line\"\n")
            append("status: {}\n")
        }
    }

    @Test
    fun aManifestAtTheCapsIsReadAndItsServersFieldsRemovedInTimeThatGrowsWithIt(): Unit = runBlocking {
        val rig = Rig()
        val big = text(100)
        val small = text(10)
        assertTrue(big.length in 400_000..ManifestTexts.MAX_TEXT_BYTES, "${big.length} chars")
        // Warm up: the first run in a JVM loads and compiles the reader.
        repeat(2) { rig.read(small) }
        val readSmall = WallBudget.bestOf { rig.read(small) }
        val readBig = WallBudget.bestOf { assertEquals(100, rig.read(big).documents.size) }
        WallBudget.assertScalesLikeReference("read 100 documents", readSmall, readBig, maxRatio = 30.0)

        repeat(2) { rig.withoutServerFields(small) }
        val cutSmall = WallBudget.bestOf(runs = 3) { rig.withoutServerFields(small) }
        val cutBig = WallBudget.bestOf(runs = 3) { assertEquals(emptyList(), rig.withoutServerFields(big).unplaced) }
        WallBudget.assertScalesLikeReference("remove the server's fields of 100 documents", cutSmall, cutBig, maxRatio = 30.0)
    }

    /**
     * A6 review, item 13: sealing a Secret of many values and putting them back into its body grow with the number of
     * values, not with its square (one rebuild of the tree, not one per value): 8,000 values against 800.
     */
    @Test
    fun sealingAndPuttingBackManyValuesGrowsWithTheirNumber() {
        val authority = TestWriteAuthority()
        fun text(values: Int) = "apiVersion: v1\nkind: Secret\nmetadata:\n  name: db\nstringData:\n" +
            (0 until values).joinToString("") { "  k$it: FAKE-$it\n" }
        fun sealAndRestore(text: String) {
            val sealed = SecretSealing.seal(text, NONCE) as SecretSealing.Result.Sealed
            val values = authority.seals.sealed(NONCE, sealed.values)
            val root = (ManifestTexts.decode(sealed.text) as ManifestTexts.Decoded.Stream).documents.single().element as JsonObject
            val entries = sealed.values.mapIndexed { n, value -> SealedEntry(n, value.path) }
            checkNotNull(SecretSealing.restored(root, entries, values, authority.edits))
            values.drop()
        }
        val small = text(800)
        val big = text(8_000)
        repeat(2) { sealAndRestore(small) }
        val reference = WallBudget.bestOf(runs = 3) { sealAndRestore(small) }
        val measured = WallBudget.bestOf(runs = 3) { sealAndRestore(big) }
        WallBudget.assertScalesLikeReference("seal and put back 8,000 values", reference, measured, maxRatio = 30.0)
    }

    /** A text built so that no cut can be kept still reads the text a bounded number of times. */
    @Test
    fun aTextThatRefusesEveryCutCostsABoundedNumberOfReads(): Unit = runBlocking {
        val rig = Rig()
        // Every server's field in a flow mapping: none can go as lines, each is tried.
        val stubborn = (0 until 100).joinToString("---\n") {
            "apiVersion: v1\nkind: ConfigMap\nmetadata: {name: s-$it, uid: u, generation: 1}\nstatus: {a: 1}\ndata:\n" +
                (0 until 40).joinToString("") { k -> "  k$k: v\n" }
        }
        val single = stubborn.substringBefore("---\n")
        repeat(2) { rig.withoutServerFields(single) }
        val one = WallBudget.bestOf(runs = 3) { rig.withoutServerFields(single) }
        val all = WallBudget.bestOf(runs = 3) { assertTrue(rig.withoutServerFields(stubborn).unplaced.size == 200) }
        // 100 times the text, and at most a fixed number of reads of it, never one per field.
        WallBudget.assertScalesLikeReference("refused cuts of 100 documents", one, all, maxRatio = 100.0 * 40)
        val document = rig.read(stubborn).documents[0]
        val fields = List(200) { FieldManagerConflict(".data.k$it", "other", "Apply") }
        assertIs<Outcome.Success<*>>(rig.port.leave(document, fields))
    }

    /**
     * The review's probe (M1): about 380 KB of one non-Latin text, anchored, and as many aliases of it as the rest of the
     * 512 KiB holds. Its expansion is refused while it is counted, so the read costs about what the text with one alias
     * costs, not a walk over every copy (which took seconds on a desktop and would take tens of them on a phone).
     */
    @Test
    fun manyAliasesOfALongTextCostAboutWhatOneDoes(): Unit = runBlocking {
        val rig = Rig()
        val head = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: amp\ndata:\n  s: &s \"${"Ā".repeat(190_000)}\"\n  x: [*s"
        val one = "$head]\n"
        val aliases = (ManifestTexts.MAX_TEXT_BYTES - ManifestTexts.utf8Size(head) - 200) / 3
        val many = head + ",*s".repeat(aliases) + "]\n"
        assertTrue(aliases > 40_000 && ManifestTexts.utf8Size(many) <= ManifestTexts.MAX_TEXT_BYTES, "$aliases aliases")
        assertEquals(listOf(Kind.TOO_COMPLEX), rig.read(many).problems.map { it.kind })
        assertTrue(rig.read(one).documents.single().ready)
        repeat(2) { rig.read(one) }
        val reference = WallBudget.bestOf(runs = 5) { rig.read(one) }
        val measured = WallBudget.bestOf(runs = 5) { rig.read(many) }
        WallBudget.assertScalesLikeReference("read 48,000 aliases of 380 KB", reference, measured, maxRatio = 10.0)
        val removedOne = WallBudget.bestOf(runs = 3) { rig.withoutServerFields(one) }
        val removedMany = WallBudget.bestOf(runs = 3) { rig.withoutServerFields(many) }
        WallBudget.assertScalesLikeReference("remove the server's fields of 48,000 aliases", removedOne, removedMany, maxRatio = 10.0)
    }

    private companion object {
        const val NONCE = "0123456789abcdef0123456789abcdef"
    }
}
