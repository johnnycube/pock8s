package io.github.johnnycube.pock8s.domain.usecase.manifest

import io.github.johnnycube.pock8s.domain.edit.list
import io.github.johnnycube.pock8s.domain.edit.obj
import io.github.johnnycube.pock8s.domain.edit.text
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestPreparation
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.ManifestProblem.Kind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.SETTINGS
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.document
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.live
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.prepared
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.tree
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The domain's own checks of a prepared manifest (M4-8 design 4.5): what it can see in the tree, without JSON. */
class PrepareManifestTest {
    private val h = ManifestHarness()
    private val document = document()

    private suspend fun problems(): List<Kind> =
        assertIs<ManifestPreparation.Invalid>(h.prepare(h.lab.id, document)).problems.map { it.kind }

    @Test
    fun aNewObjectIsPreparedWithoutAVersion() = runTest {
        h.preparesAs { prepared(it) }
        val ready = assertIs<ManifestPreparation.Ready>(h.prepare(h.lab.id, document))
        assertTrue(ready.manifest.isNew)
        assertSame(document, h.manifests().prepares.single())
        // A version where the gateway read no object would make the apply stale or blind for a reason nobody sees.
        h.preparesAs { prepared(it, content = tree(metadata = listOf("resourceVersion" to text("7")))) }
        assertEquals(listOf(Kind.VERSION_CHANGED), problems())
    }

    @Test
    fun anExistingObjectCarriesTheVersionTheGatewayRead() = runTest {
        val live = live(resourceVersion = "7")
        h.preparesAs { prepared(it, live) }
        val ready = assertIs<ManifestPreparation.Ready>(h.prepare(h.lab.id, document))
        assertSame(live, ready.manifest.live)
        for (version in listOf(null, "6")) {
            val metadata = version?.let { listOf("resourceVersion" to text(it)) }.orEmpty()
            h.preparesAs { prepared(it, live, content = tree(metadata = metadata)) }
            assertEquals(listOf(Kind.VERSION_CHANGED), problems(), "$version")
        }
        // The live object of another name, or one that was cut when it was read, cannot be the diff's base.
        h.preparesAs { prepared(it, live(ref = SETTINGS.copy(name = "other"))) }
        assertEquals(listOf(Kind.IDENTITY_CHANGED), problems())
        h.preparesAs { prepared(it, live(truncated = true)) }
        assertEquals(listOf(Kind.LIVE_OBJECT_CUT), problems())
    }

    @Test
    fun theTreeNamesTheDocumentsObjectWithTheDefaultNamespace() = runTest {
        val others = listOf(
            tree(ref = SETTINGS.copy(name = "other")),
            tree(ref = SETTINGS.copy(namespace = "default")),
            // The manifest named no namespace: the body must carry the default the review names.
            tree(ref = SETTINGS.copy(namespace = null)),
            tree(ref = ObjectRef(GroupKind.SECRET, "shop", "settings")),
            tree(apiVersion = "v2"),
        )
        for (other in others) {
            h.preparesAs { prepared(it, content = other) }
            assertEquals(listOf(Kind.IDENTITY_CHANGED), problems(), "$other")
        }
        // A manifest of another document, of another object, or with another apiVersion than the document's.
        h.preparesAs { prepared(document(index = 1)) }
        assertEquals(listOf(Kind.IDENTITY_CHANGED), problems())
        h.preparesAs { prepared(it, ref = SETTINGS.copy(name = "other")) }
        assertEquals(listOf(Kind.IDENTITY_CHANGED), problems())
        h.preparesAs { prepared(it, apiVersion = "v2") }
        assertEquals(listOf(Kind.IDENTITY_CHANGED), problems())
        h.preparesAs { prepared(it, body = " ") }
        assertEquals(listOf(Kind.IDENTITY_CHANGED), problems())
    }

    @Test
    fun aServersFieldOrATokenNeverReachesTheDryRun() = runTest {
        val fields = mapOf(
            "metadata.uid" to tree(metadata = listOf("uid" to text("u-1"))),
            "metadata.managedFields" to tree(metadata = listOf("managedFields" to list())),
            "status" to tree(SETTINGS, "v1", obj("mode" to text("fast")), emptyList(), "status" to obj()),
        )
        for ((path, content) in fields) {
            h.preparesAs { prepared(it, content = content) }
            assertEquals(
                listOf(ManifestProblem(Kind.SERVER_FIELD, path = path)),
                assertIs<ManifestPreparation.Invalid>(h.prepare(h.lab.id, document)).problems,
            )
        }
        h.preparesAs { prepared(it, body = """{"data":{"a":"⟪masked:n1:0⟫"}}""") }
        assertEquals(listOf(Kind.MASKED_TOKEN), problems())
        h.preparesAs { prepared(it, body = "{\"data\":\"${"ä".repeat(PrepareManifest.MAX_BODY_BYTES / 2)}\"}") }
        assertEquals(listOf(Kind.BODY_TOO_LARGE), problems())
    }

    @Test
    fun aDocumentWithAProblemIsNotPrepared() = runTest {
        val unknown = ManifestProblem(Kind.UNKNOWN_KIND, line = 1, column = 1)
        val hint = ManifestProblem(Kind.UNKNOWN_FIELD, line = 5)
        val withProblems = document(problems = listOf(unknown, hint))
        assertEquals(ManifestPreparation.Invalid(listOf(unknown)), h.prepare(h.lab.id, withProblems))
        assertEquals(
            listOf(Kind.IDENTITY_MISSING),
            assertIs<ManifestPreparation.Invalid>(h.prepare(h.lab.id, document(target = null))).problems.map {
                it.kind
            },
        )
        assertTrue(h.manifests().prepares.isEmpty(), "nothing was read for them")
        // A hint alone does not stop it.
        h.preparesAs { prepared(it) }
        assertIs<ManifestPreparation.Ready>(h.prepare(h.lab.id, document(problems = listOf(hint))))
    }

    @Test
    fun aFailedReadPassesThrough() = runTest {
        val failure = KubeFailure.Unexpected("read refused")
        h.manifests().prepared = { ManifestPreparation.Failed(failure) }
        assertEquals(ManifestPreparation.Failed(failure), h.prepare(h.lab.id, document))
        h.sessions.failures[h.lab.id] = KubeFailure.Timeout
        assertEquals(ManifestPreparation.Failed(KubeFailure.Timeout), h.prepare(h.lab.id, document))
    }

    /** A document is prepared only on the cluster it was read on (review M2): its namespace and discovery are that one's. */
    @Test
    fun aDocumentIsPreparedOnlyOnTheClusterItWasReadOn() = runTest {
        h.preparesAs(h.prod.id) { prepared(it) }
        for (other in listOf(document(cluster = h.lab.id), document(cluster = null))) {
            assertEquals(ManifestPreparation.Failed(KubeFailure.Unexpected(OTHER_CLUSTER)), h.prepare(h.prod.id, other))
        }
        assertEquals(ManifestPreparation.Failed(KubeFailure.Unexpected(OTHER_CLUSTER)), h.prepare(h.lab.id, document(cluster = null)))
        assertTrue(h.manifests(h.prod.id).prepares.isEmpty() && h.manifests().prepares.isEmpty(), "nothing was read for them")
        assertIs<ManifestPreparation.Ready>(h.prepare(h.prod.id, document(cluster = h.prod.id)))
    }
}
