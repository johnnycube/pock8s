package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.data.kube.KubeDescriptorTexts
import io.github.johnnycube.pock8s.descriptors.DescriptorsInspector
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.FakeSecurityLog
import io.github.johnnycube.pock8s.domain.testing.FakeUserDescriptorStore
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ImportDescriptorFile
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ImportOutcome
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.security.MessageDigest
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The import of a user's descriptor end to end: read by the gateway's real YAML reader and checked by the real parser,
 * with the bombs and edges a hostile file brings. Nothing that fails is stored or logged.
 */
class UserDescriptorImportTest {
    private val log = FakeSecurityLog()
    private val store = FakeUserDescriptorStore(log = log)
    private val sha256 = Sha256 { MessageDigest.getInstance("SHA-256").digest(it) }
    private val import =
        ImportDescriptorFile(KubeDescriptorTexts(), DescriptorsInspector(), sha256, store, FakeDescriptorRuntime(), TestTime())

    private fun descriptor(kind: String) =
        """
        apiVersion: descriptors.pock8s.johnnycube.github.io/v1alpha1
        kind: ResourceDescriptor
        metadata:
          name: my-${kind.lowercase()}
        spec:
          match:
            group: example.com
            kind: $kind
          columns:
            - name: Ready
              path: .status.ready
        """.trimIndent()

    private fun documents(count: Int) = (1..count).joinToString("\n---\n") { descriptor("Kind$it") }

    private suspend fun refused(text: String): DescriptorProblem.Code {
        val outcome = assertIs<ImportOutcome.Refused>(import(text))
        assertTrue(store.files.isEmpty(), "a refused file is never stored")
        assertTrue(log.events.isEmpty(), "nor logged")
        return outcome.issues.first().problem.code
    }

    @Test
    fun aValidFileIsStoredPendingWithItsLine() = runTest {
        val review = assertIs<ImportOutcome.Review>(import(descriptor("Widget"))).review
        assertEquals(listOf("my-widget"), review.descriptors.map { it.preview.name })
        assertEquals(DescriptorTrust.PENDING, store.files.single().trust)
        assertEquals(64, store.files.single().sha256.length)
        assertEquals(SecurityEventKind.DESCRIPTOR_IMPORTED, log.events.single().kind)
    }

    @Test
    fun sixteenDocumentsPassAndSeventeenDoNot() = runTest {
        assertEquals(DescriptorProblem.Code.TOO_MANY, refused(documents(17)))
        val review = assertIs<ImportOutcome.Review>(import(documents(16))).review
        assertEquals(16, review.descriptors.size)
    }

    /** A billion laughs: aliases that would expand into far more nodes than the text holds. */
    @Test
    fun anAliasBombIsRefusedByTheReader() = runTest {
        val bomb = buildString {
            append("a: &a [x, x, x, x, x, x, x, x, x, x]\n")
            ('b'..'j').forEach { name -> append("$name: &$name [${List(10) { "*${name - 1}" }.joinToString(", ")}]\n") }
        }
        val code = refused(bomb)
        assertTrue(code == DescriptorProblem.Code.YAML_LIMIT || code == DescriptorProblem.Code.YAML_UNSUPPORTED, "was $code")
    }

    /**
     * 256 KiB is the limit of the stored text, byte for byte: a file of exactly 256 KiB passes, the same with a byte-order
     * mark before it is 3 bytes over and is refused as too large, as the database would refuse it.
     */
    @Test
    fun theSizeLimitCountsEveryByteTheBomIncluded() = runTest {
        val body = descriptor("Widget") + "\n# "
        val exact = body + "x".repeat(256 * 1024 - body.encodeToByteArray().size)
        assertEquals(256 * 1024, exact.encodeToByteArray().size)
        assertIs<ImportOutcome.Review>(import(exact))
        store.files.single().let { assertEquals(256 * 1024, it.bytes) }
        val withBom = "\uFEFF" + exact
        assertEquals(DescriptorProblem.Code.TEXT_TOO_LARGE, assertIs<ImportOutcome.Refused>(import(withBom)).issues.single().problem.code)
        assertEquals(1, store.files.size)
    }
}
