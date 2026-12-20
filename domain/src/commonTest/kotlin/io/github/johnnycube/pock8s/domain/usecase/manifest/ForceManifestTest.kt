package io.github.johnnycube.pock8s.domain.usecase.manifest

import io.github.johnnycube.pock8s.domain.edit.ChangeOrigin
import io.github.johnnycube.pock8s.domain.edit.obj
import io.github.johnnycube.pock8s.domain.edit.text
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.WriteAnswer
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.document
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.live
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.prepared
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.tree
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** `force` only as its own T3 step after a field-manager conflict (M4-8 design 5.4). */
class ForceManifestTest {
    private val h = ManifestHarness()
    private val live = live()
    private val manifest =
        prepared(document(), live, content = tree(data = obj("mode" to text("slow")), metadata = listOf("resourceVersion" to text("7"))))
    private val fields = listOf(FieldManagerConflict(".data.mode", "kubectl-create", "Update", apiVersion = "v1"))

    /** The dry run conflicts unless it forces; a forced one stores the manifest's value. */
    private suspend fun conflict(): ManifestConflict {
        h.writes().result = { request ->
            if (request.force) {
                WriteResult.Accepted(
                    answer = WriteAnswer(tree(data = obj("mode" to text("slow")), metadata = listOf("uid" to text("u-1"))), "8"),
                )
            } else {
                WriteResult.Failed(KubeFailure.Conflict(ConflictReason.FieldManagers(fields)))
            }
        }
        return assertIs<ManifestPreview.Conflict>(h.preview(h.lab.id, manifest)).conflict
    }

    @Test
    fun aForcedDryRunTakesTheConflictsFieldsAtT3() = runTest {
        val forced = assertIs<ManifestPreview.Ready>(h.force(h.lab.id, conflict()))
        assertTrue(forced.forced)
        assertTrue(forced.request.force)
        assertSame(manifest, forced.manifest)
        assertEquals(manifest.body, forced.request.body)
        assertEquals(fields, forced.takesOver)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, forced.tier)
        assertEquals(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "settings", false), forced.friction)
        assertEquals(ChangeOrigin.YOURS, forced.diff.entries.single().origin)
        // The first dry run without force, the second with it: both went out as dry runs, nothing was sent.
        assertEquals(listOf(false, true), h.writes().dryRuns.map { it.force })
        assertTrue(h.writes().sent.isEmpty())
        assertTrue(forced.receipt.force, "the receipt binds force")
    }

    @Test
    fun theForcedApplyIsConfirmedByTheTypedNameWithItsReceipt() = runTest {
        val forced = assertIs<ManifestPreview.Ready>(h.force(h.lab.id, conflict()))
        assertEquals(
            ManifestApplying.Ended(WriteProgress.Rejected(ActionGuard.DRY_RUN_AGAIN)),
            h.apply(h.lab.id, forced, Confirmation.Typed("settings")).last(),
        )
        assertIs<ManifestApplying.Ended>(h.apply(h.lab.id, forced, Confirmation.DiffAccepted(forced.receipt)).last())
        assertTrue(h.writes().sent.isEmpty())
        assertIs<ManifestApplying.Applied>(h.apply(h.lab.id, forced, Confirmation.Typed("settings", forced.receipt)).last())
        assertTrue(h.writes().sent.single().force)
        assertTrue(h.log.entries.last().detail.orEmpty().endsWith(" force"), "${h.log.entries.last()}")
    }

    /** A conflict at the send, after a preview without one, is a conflict of that manifest too, and forced the same way. */
    @Test
    fun aConflictAtTheSendOffersForceAsWell() = runTest {
        h.writes().result = { request ->
            when {
                request.force || (h.writes().sent.isEmpty() && h.writes().dryRuns.size == 1) ->
                    WriteResult.Accepted(answer = WriteAnswer(tree(data = obj("mode" to text("slow"))), "8"))
                else -> WriteResult.Failed(KubeFailure.Conflict(ConflictReason.FieldManagers(fields)))
            }
        }
        val ready = assertIs<ManifestPreview.Ready>(h.preview(h.lab.id, manifest))
        val conflict = assertIs<ManifestApplying.Conflict>(
            h.apply(h.lab.id, ready, Confirmation.DiffAccepted(ready.receipt)).last(),
        ).conflict
        assertSame(manifest, conflict.manifest)
        assertEquals(fields, conflict.owned)
        assertTrue(assertIs<ManifestPreview.Ready>(h.force(h.lab.id, conflict)).forced)
    }

    /** A conflict of one cluster forces nothing on another (review M2). */
    @Test
    fun aConflictIsForcedOnlyOnItsCluster() = runTest {
        val conflict = conflict()
        h.openWindow()
        assertEquals(ManifestPreview.Rejected(OTHER_CLUSTER), h.force(h.prod.id, conflict))
        assertTrue(h.writes(h.prod.id).dryRuns.isEmpty())
    }
}
