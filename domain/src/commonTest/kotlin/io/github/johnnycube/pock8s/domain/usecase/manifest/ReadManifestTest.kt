package io.github.johnnycube.pock8s.domain.usecase.manifest

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestReading
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.TEXT
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.document
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ReadManifestTest {
    private val h = ManifestHarness()

    @Test
    fun theTextIsReadIntoItsDocumentsWithTheDefaultNamespace() = runTest {
        // The gateway's documents are bound to no cluster; the use case binds them to the one they were read on.
        val reading = ManifestReading.of(TEXT, "shop", listOf(document(cluster = null), document(index = 1, cluster = null)), emptyList())
        val asked = mutableListOf<Pair<String, String?>>()
        for (cluster in listOf(h.lab.id, h.prod.id)) {
            h.manifests(cluster).reading = { text, namespace ->
                asked += text to namespace
                Outcome.Success(reading)
            }
            val read = assertIs<Outcome.Success<ManifestReading>>(h.read(cluster, TEXT, "shop")).value
            assertEquals(TEXT, read.text)
            assertEquals(listOf(0, 1), read.documents.map { it.index })
            assertEquals(listOf(cluster, cluster), read.documents.map { it.cluster })
            assertEquals(reading.documents.map { it.target to it.lines }, read.documents.map { it.target to it.lines })
        }
        assertEquals(listOf<Pair<String, String?>>(TEXT to "shop", TEXT to "shop"), asked)
        // Problems of the whole text pass through.
        val tooLarge = ManifestReading.of(TEXT, null, emptyList(), listOf(ManifestProblem(ManifestProblem.Kind.TOO_LARGE)))
        h.manifests().reading = { _, _ -> Outcome.Success(tooLarge) }
        assertEquals(tooLarge.problems, assertIs<Outcome.Success<ManifestReading>>(h.read(h.lab.id, TEXT, null)).value.problems)
    }

    @Test
    fun aReadingOfAnotherTextOrNamespaceIsNotBelieved() = runTest {
        val others = listOf(
            ManifestReading.of("other", "shop", emptyList(), emptyList()),
            ManifestReading.of(TEXT, "default", listOf(document(defaultNamespace = "default", cluster = null)), emptyList()),
            ManifestReading.of(TEXT, "shop", listOf(document(text = "other", cluster = null)), emptyList()),
            ManifestReading.of(TEXT, "shop", listOf(document(index = 1, cluster = null)), emptyList()),
        )
        for (reading in others) {
            h.manifests().reading = { _, _ -> Outcome.Success(reading) }
            assertIs<Outcome.Failure>(h.read(h.lab.id, TEXT, "shop"), "$reading")
        }
        h.manifests().reading = { _, _ -> Outcome.Failure(KubeFailure.Timeout) }
        assertEquals<Outcome<ManifestReading>>(Outcome.Failure(KubeFailure.Timeout), h.read(h.lab.id, TEXT, "shop"))
    }
}
