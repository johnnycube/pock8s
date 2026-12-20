package io.github.johnnycube.pock8s.domain.usecase.edit

import io.github.johnnycube.pock8s.domain.edit.ChangeOrigin
import io.github.johnnycube.pock8s.domain.edit.container
import io.github.johnnycube.pock8s.domain.edit.deployment
import io.github.johnnycube.pock8s.domain.edit.obj
import io.github.johnnycube.pock8s.domain.edit.text
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteAnswer
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.edit.EditHarness.Companion.base
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PreviewEditTest {
    private val h = EditHarness()
    private val base = base()
    private val edited = deployment(containers = listOf(container("web", "nginx:1.27"), container("log", "fluent:2")))
    private val stored = deployment(
        containers = listOf(container("web", "nginx:1.27", "imagePullPolicy" to text("IfNotPresent")), container("log", "fluent:2")),
        resourceVersion = "101",
        generation = 5,
    )

    @Test
    fun theDryRunOfTheBodyGivesTheDiffTheWarningsAndTheReceipt() = runTest {
        val edit = h.prepared(base, edited)
        h.writes().result =
            { WriteResult.Accepted(answer = WriteAnswer(stored, "101", listOf("spec.template: deprecated"), warningsTruncated = true)) }
        val ready = assertIs<EditPreview.Ready>(h.preview(h.lab.id, edit))
        // Exactly the prepared bytes, as an update of the one object, went to the server as a dry run.
        assertEquals(listOf(ready.request), h.writes().dryRuns)
        assertTrue(h.writes().sent.isEmpty())
        assertEquals(ActionVerb.UPDATE, ready.request.verb)
        assertEquals(edit.body, ready.request.body)
        assertEquals(listOf("web"), ready.request.names)
        assertEquals(base.ref.kind, ready.request.target)
        assertEquals(listOf(ChangeOrigin.YOURS, ChangeOrigin.SERVER), ready.diff.entries.map { it.origin })
        assertTrue(ready.diff.startsRollout)
        assertTrue(ready.fromServer)
        // What the line diff draws against the base: the server's object, as it will store it.
        assertEquals(stored, ready.stored)
        assertEquals(listOf("spec.template: deprecated"), ready.warnings)
        assertTrue(ready.warningsTruncated)
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, ready.tier)
        assertEquals(Friction.DiffConfirm(holdToConfirm = false), ready.friction)
        assertTrue(ready.receipt.issuedBy(h.authority.guard))
        assertEquals(base.ref.name, ready.receipt.name)
    }

    @Test
    fun withoutTheServersObjectTheDiffIsTheEditsOwn() = runTest {
        val ready = assertIs<EditPreview.Ready>(h.preview(h.lab.id, h.prepared(base, edited)))
        assertEquals(listOf(ChangeOrigin.YOURS), ready.diff.entries.map { it.origin })
        assertEquals(false, ready.fromServer)
        assertEquals(edited, ready.stored)
    }

    @Test
    fun aSecretValueInTheAnswerIsMaskedAgain() = runTest {
        val secret = ObjectRef(GroupKind.SECRET, "shop", "db")
        fun content(labels: String) = obj(
            "apiVersion" to text("v1"),
            "kind" to text("Secret"),
            "metadata" to obj("name" to text("db"), "namespace" to text("shop"), "labels" to obj("tier" to text(labels))),
            "data" to obj("password" to FieldNode.Masked(8, "f1")),
        )
        val secretBase = EditBase.of(secret, "v1", "u-9", "5", "yaml", content("a"))
        // A channel that slipped and sent the value back in clear.
        val leaked = obj(
            "apiVersion" to text("v1"),
            "kind" to text("Secret"),
            "metadata" to obj("name" to text("db"), "namespace" to text("shop"), "labels" to obj("tier" to text("b"))),
            "data" to obj("password" to text("aHVudGVyMg==")),
        )
        h.writes().result = { WriteResult.Accepted(answer = WriteAnswer(leaked, "6")) }
        val ready = assertIs<EditPreview.Ready>(h.preview(h.lab.id, h.prepared(secretBase, content("b"))))
        assertTrue("aHVudGVyMg" !in ready.diff.toString())
        assertTrue(ready.diff.entries.none { entry -> entry.after == text("aHVudGVyMg==") })
        assertTrue("aHVudGVyMg" !in ready.stored.toString(), "the object the line diff draws is masked too")
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, ready.tier)
    }

    /**
     * The channel masks `last-applied-configuration` with its fingerprint, and the preview masks again: the fingerprint
     * stays, so an object applied with `kubectl apply` shows no change of it by the server (review M2).
     */
    @Test
    fun anUnchangedLastAppliedIsNoChange() = runTest {
        fun annotated(tree: FieldNode.Fields) = FieldNode.Fields(
            tree.entries.map { field ->
                if (field.name != "metadata") return@map field
                val metadata = field.value as FieldNode.Fields
                Field(
                    "metadata",
                    FieldNode.Fields(
                        metadata.entries + Field("annotations", obj(SecretMasking.LAST_APPLIED to FieldNode.Masked(40, "f1"))),
                    ),
                )
            },
        )
        val applied = base(annotated(deployment()))
        h.writes().result =
            { WriteResult.Accepted(answer = WriteAnswer(annotated(deployment(replicas = 3, resourceVersion = "101")), "101")) }
        val ready = assertIs<EditPreview.Ready>(h.preview(h.lab.id, h.prepared(applied, annotated(deployment(replicas = 3)))))
        assertEquals(listOf("spec.replicas" to ChangeOrigin.YOURS), ready.diff.entries.map { it.path.text to it.origin })
    }

    @Test
    fun aStaleDryRunOpensTheConflictView() = runTest {
        h.writes().result = { WriteResult.Failed(KubeFailure.Conflict(ConflictReason.Stale)) }
        assertEquals(EditPreview.Stale, h.preview(h.lab.id, h.prepared(base, edited)))
    }

    @Test
    fun aRefusedDryRunCannotBeConfirmed() = runTest {
        val causes = listOf(InvalidCause("spec.replicas", "FieldValueInvalid", "must be greater than or equal to 0"))
        h.writes().result = { WriteResult.Failed(KubeFailure.Invalid(causes)) }
        assertEquals(EditPreview.Invalid(causes), h.preview(h.lab.id, h.prepared(base, edited)))
        h.writes().result = { WriteResult.Failed(KubeFailure.Server(400, "strict decoding error: unknown field")) }
        assertIs<EditPreview.Refused>(h.preview(h.lab.id, h.prepared(base, edited)))
    }

    @Test
    fun aDryRunWithoutAnAnswerDidNotFinish() = runTest {
        h.writes().result = { WriteResult.Unknown(UnknownReason.READ_TIMEOUT) }
        assertEquals(
            EditPreview.NotFinished(WriteResult.Unknown(UnknownReason.READ_TIMEOUT)),
            h.preview(h.lab.id, h.prepared(base, edited)),
        )
        h.writes().result = { WriteResult.Unsupported(ActionVerb.UPDATE) }
        assertIs<EditPreview.NotFinished>(h.preview(h.lab.id, h.prepared(base, edited)))
    }

    @Test
    fun onProductionTheDryRunNeedsTheWindowAndTheDiffIsHeld() = runTest {
        assertEquals(EditPreview.RequiresWriteWindow, h.preview(h.prod.id, h.prepared(base, edited)))
        assertTrue(h.writes(h.prod.id).dryRuns.isEmpty())
        h.openWindow()
        val ready = assertIs<EditPreview.Ready>(h.preview(h.prod.id, h.prepared(base, edited)))
        assertEquals(Friction.DiffConfirm(holdToConfirm = true), ready.friction)
    }

    @Test
    fun theBasesFloorRaisesTheTier() = runTest {
        val floored = base.raisedTo(RiskTier.T3_DESTRUCTIVE_WIDE)
        val ready = assertIs<EditPreview.Ready>(h.preview(h.lab.id, h.prepared(floored, edited)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, ready.request.minimumTier)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, ready.tier)
        assertEquals(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web", false), ready.friction)
    }

    /**
     * The name to type and the request's object come from the base the edit was opened on, never from the edited
     * content (A4 security review): content that names another object cannot make the user type, or the dry run
     * touch, that object. The edit port refuses such a text before it is prepared; this pins the second line.
     */
    @Test
    fun theTypedNameAndTheTargetComeFromTheBaseNotTheContent() = runTest {
        val metadata = edited.at("metadata") as FieldNode.Fields
        val named = FieldNode.Fields(metadata.entries.map { if (it.name == "name") Field("name", text("payments")) else it })
        val renamed = FieldNode.Fields(edited.entries.map { if (it.name == "metadata") Field("metadata", named) else it })
        val floored = base.raisedTo(RiskTier.T3_DESTRUCTIVE_WIDE)
        val ready = assertIs<EditPreview.Ready>(h.preview(h.lab.id, h.prepared(floored, renamed)))
        assertEquals(Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, "web", false), ready.friction)
        assertEquals(listOf("web"), ready.request.names)
        assertEquals("web", ready.receipt.name)
    }
}
