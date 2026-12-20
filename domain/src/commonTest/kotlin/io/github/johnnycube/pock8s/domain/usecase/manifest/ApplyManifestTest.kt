package io.github.johnnycube.pock8s.domain.usecase.manifest

import io.github.johnnycube.pock8s.domain.edit.obj
import io.github.johnnycube.pock8s.domain.edit.text
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.AnswerManager
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PreparedManifest
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteAnswer
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.SETTINGS
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.document
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.live
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.prepared
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.tree
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ApplyManifestTest {
    private val h = ManifestHarness()

    /**
     * The server answers every request with [content] at version "8", written by [managers]. As the real channel hands it
     * over: the managers named, the content without `managedFields` (review H1).
     */
    private fun answers(content: FieldNode.Fields = tree(), vararg managers: String = arrayOf("pock8s")) {
        val named = managers.map { AnswerManager(it, "Apply") }
        h.writes().result = { WriteResult.Accepted(answer = WriteAnswer(content, "8", managers = named)) }
    }

    private suspend fun previewed(manifest: PreparedManifest) =
        assertIs<ManifestPreview.Ready>(h.preview(h.lab.id, manifest))

    @Test
    fun aNewObjectIsAppliedExactlyAsPreviewedAndLoggedAsNew() = runTest {
        answers()
        val ready = previewed(prepared(document()))
        val steps = h.apply(h.lab.id, ready, Confirmation.DiffAccepted(ready.receipt)).toList()
        assertIs<ManifestApplying.Sending>(steps.first())
        val applied = assertIs<ManifestApplying.Applied>(steps.last())
        assertFalse(applied.appearedSincePreview)
        assertEquals(listOf(ready.request), h.writes().sent)
        assertEquals(h.writes().dryRuns.single().body, h.writes().sent.single().body)
        val (dryRun, started, outcome) = h.log.entries
        assertTrue(dryRun.dryRun)
        assertEquals(ActionOutcome.STARTED, started.outcome)
        assertEquals(ActionOutcome.SUCCEEDED, outcome.outcome)
        val hash = "sha256=${ready.receipt.bodyDigest}"
        assertEquals("$hash fields=${ready.diff.entries.size} rv=new→8", outcome.detail)
        assertEquals("$hash fields=${ready.diff.entries.size} rv=new", started.detail)
        h.log.entries.forEach { entry -> assertTrue("mode" !in entry.toString() && "fast" !in entry.toString(), "$entry") }
    }

    @Test
    fun anExistingObjectIsLoggedWithTheVersionItWasBasedOn() = runTest {
        answers(tree(data = obj("mode" to text("slow")), metadata = listOf("uid" to text("u-1"))))
        val live = live(resourceVersion = "7")
        val ready =
            previewed(
                prepared(
                    document(),
                    live,
                    content = tree(data = obj("mode" to text("slow")), metadata = listOf("resourceVersion" to text("7"))),
                ),
            )
        h.apply(h.lab.id, ready, Confirmation.DiffAccepted(ready.receipt)).last()
        assertEquals("sha256=${ready.receipt.bodyDigest} fields=1 rv=7→8", h.log.entries.last().detail)
    }

    /** For a Secret the log keeps no hash of the body: of a short value it would be a guessing oracle. */
    @Test
    fun aSecretsApplyIsLoggedWithoutAHash() = runTest {
        val secret = ObjectRef(GroupKind.SECRET, "shop", "db")
        answers(tree(secret))
        val ready = previewed(prepared(document(secret), content = tree(secret)))
        assertIs<ManifestApplying.Applied>(h.apply(h.lab.id, ready, Confirmation.Typed("db", ready.receipt)).last())
        h.log.entries.forEach { entry -> assertTrue("sha256" !in entry.detail.orEmpty(), "$entry") }
        assertEquals("fields=${ready.diff.entries.size} rv=new→8", h.log.entries.last().detail)
    }

    @Test
    fun withoutTheReceiptOfItsDryRunNothingIsSent() = runTest {
        answers()
        val ready = previewed(prepared(document()))
        assertEquals(
            ManifestApplying.Ended(WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN)),
            h.apply(h.lab.id, ready, Confirmation.DiffAccepted()).last(),
        )
        // Another manifest's receipt does not confirm this one.
        val other = previewed(prepared(document(SETTINGS.copy(name = "other")), content = tree(SETTINGS.copy(name = "other"))))
        assertEquals(
            ManifestApplying.Ended(WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN)),
            h.apply(h.lab.id, ready, Confirmation.DiffAccepted(other.receipt)).last(),
        )
        assertTrue(h.writes().sent.isEmpty())
    }

    /** An object created by someone else between the channel's read and the attempt that applied (design 4.3). */
    @Test
    fun anObjectThatAppearedSinceThePreviewIsNamedAfterTheApply() = runTest {
        answers()
        val ready = previewed(prepared(document()))
        answers(tree(), "kubectl-create", "pock8s")
        val applied = assertIs<ManifestApplying.Applied>(h.apply(h.lab.id, ready, Confirmation.DiffAccepted(ready.receipt)).last())
        assertTrue(applied.appearedSincePreview)
    }

    /** A field-manager conflict at the send of a new object: someone created it since the preview (M4-8 review M1). */
    @Test
    fun aFieldManagerConflictAtTheSendOfANewObjectMeansItExistsNow() = runTest {
        answers()
        val ready = previewed(prepared(document()))
        val fields = listOf(FieldManagerConflict(".data.mode", "kubectl-create", "Update"))
        h.writes().result = { WriteResult.Failed(KubeFailure.Conflict(ConflictReason.FieldManagers(fields))) }
        assertEquals(ManifestApplying.ExistsNow, h.apply(h.lab.id, ready, Confirmation.DiffAccepted(ready.receipt)).last())
    }

    /**
     * The kind a CustomResourceDefinition defines may be served once it is applied: an accepted apply of one, and one
     * whose outcome is unknown, tells the session's manifest port its name, so reading the text refreshes discovery for
     * it again (M4-8 A2 re-review). Its dry run, and an apply that ended stale, exists now or in a conflict, note nothing.
     */
    @Test
    fun anAppliedCrdIsNotedInTheClustersSession() = runTest {
        val crd = ObjectRef(GroupKind.CUSTOM_RESOURCE_DEFINITION, null, "widgets.example.com")
        answers(tree(crd, apiVersion = "apiextensions.k8s.io/v1"))
        val ready =
            previewed(prepared(document(crd, "apiextensions.k8s.io/v1"), content = tree(crd, apiVersion = "apiextensions.k8s.io/v1")))
        assertEquals(emptyList(), h.manifests().definitionsApplied, "a dry run notes nothing")
        assertIs<ManifestApplying.Applied>(h.apply(h.lab.id, ready, Confirmation.Typed(crd.name, ready.receipt)).last())
        assertEquals(listOf("widgets.example.com"), h.manifests().definitionsApplied)

        h.writes().result = { WriteResult.Unknown(UnknownReason.READ_TIMEOUT) }
        assertIs<ManifestApplying.Ended>(h.apply(h.lab.id, ready, Confirmation.Typed(crd.name, ready.receipt)).last())
        assertEquals(listOf("widgets.example.com", "widgets.example.com"), h.manifests().definitionsApplied, "it may have been applied")

        val ends = listOf(
            WriteResult.Failed(KubeFailure.Changed(crd)) to ManifestApplying.ExistsNow,
            WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Stale)) to ManifestApplying.Stale,
            WriteResult.Lapsed to ManifestApplying.Ended(WriteProgress.Finished(WriteResult.Lapsed)),
            WriteResult.Failed(
                KubeFailure.Conflict(ConflictReason.FieldManagers(listOf(FieldManagerConflict(".spec", "other", "Apply")))),
            ) to
                ManifestApplying.ExistsNow,
            WriteResult.Failed(KubeFailure.Unreachable()) to null,
        )
        for ((result, end) in ends) {
            h.writes().result = { result }
            val last = h.apply(h.lab.id, ready, Confirmation.Typed(crd.name, ready.receipt)).last()
            end?.let { assertEquals(it, last) }
        }
        assertEquals(2, h.manifests().definitionsApplied.size, "applied or unknown only")
    }

    /** A ConfigMap's apply is no CRD's; its dry run neither. */
    @Test
    fun anotherKindsApplyNotesNothing() = runTest {
        answers()
        val ready = previewed(prepared(document()))
        assertIs<ManifestApplying.Applied>(h.apply(h.lab.id, ready, Confirmation.DiffAccepted(ready.receipt)).last())
        assertEquals(emptyList(), h.manifests().definitionsApplied)
    }

    @Test
    fun aChangeSinceThePreviewIsStaleOrExistsNowAndNeverSentAgain() = runTest {
        answers()
        val new = previewed(prepared(document()))
        h.writes().result = { WriteResult.Failed(KubeFailure.Changed(SETTINGS)) }
        assertEquals(ManifestApplying.ExistsNow, h.apply(h.lab.id, new, Confirmation.DiffAccepted(new.receipt)).last())
        answers(tree(data = obj("mode" to text("slow")), metadata = listOf("uid" to text("u-1"))))
        val existing =
            previewed(
                prepared(
                    document(),
                    live(),
                    content = tree(data = obj("mode" to text("slow")), metadata = listOf("resourceVersion" to text("7"))),
                ),
            )
        h.writes().result = { WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Stale)) }
        assertEquals(ManifestApplying.Stale, h.apply(h.lab.id, existing, Confirmation.DiffAccepted(existing.receipt)).last())
        h.writes().result = { WriteResult.Unknown(UnknownReason.READ_TIMEOUT) }
        val unknown = h.apply(h.lab.id, existing, Confirmation.DiffAccepted(existing.receipt)).last()
        assertEquals(ManifestApplying.Ended(WriteProgress.Finished(WriteResult.Unknown(UnknownReason.READ_TIMEOUT))), unknown)
        assertEquals(3, h.writes().sent.size, "each confirmed once, none sent again by itself")
    }
}
