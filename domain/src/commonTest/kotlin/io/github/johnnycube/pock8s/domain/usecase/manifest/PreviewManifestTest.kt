package io.github.johnnycube.pock8s.domain.usecase.manifest

import io.github.johnnycube.pock8s.domain.edit.ChangeOrigin
import io.github.johnnycube.pock8s.domain.edit.ControlNotice
import io.github.johnnycube.pock8s.domain.edit.EditNotice
import io.github.johnnycube.pock8s.domain.edit.GitOpsTool
import io.github.johnnycube.pock8s.domain.edit.obj
import io.github.johnnycube.pock8s.domain.edit.text
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.AnswerManager
import io.github.johnnycube.pock8s.domain.model.ConflictReason
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldOwner
import io.github.johnnycube.pock8s.domain.model.FieldOwnership
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WriteAnswer
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.SETTINGS
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.document
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.live
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.prepared
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestHarness.Companion.tree
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PreviewManifestTest {
    private val h = ManifestHarness()
    private val manifest = prepared(document())

    /** What the server stores for the new ConfigMap: the manifest, and the fields a dry-run create makes up. */
    private val created = tree(metadata = listOf("uid" to text("u-new"), "creationTimestamp" to text("2026-12-11T10:00:00Z")))

    /** The server's answer as the real channel hands it over: no `managedFields`, its [managers] named. */
    private fun answers(content: FieldNode.Fields, warnings: List<String> = emptyList(), vararg managers: String = arrayOf("pock8s")) {
        val named = managers.map { AnswerManager(it, "Apply") }
        h.writes().result = { WriteResult.Accepted(answer = WriteAnswer(content, null, warnings, managers = named)) }
    }

    private fun fails(failure: KubeFailure) {
        h.writes().result = { WriteResult.Failed(failure) }
    }

    @Test
    fun aNewObjectsDryRunGivesEveryValueTheReceiptAndTheWarnings() = runTest {
        answers(created, warnings = listOf("data: deprecated"))
        val ready = assertIs<ManifestPreview.Ready>(h.preview(h.lab.id, manifest))
        // Exactly the prepared bytes, as a server-side apply of the one object without force, went out as a dry run.
        assertEquals(listOf(ready.request), h.writes().dryRuns)
        assertTrue(h.writes().sent.isEmpty())
        assertEquals(ActionVerb.APPLY, ready.request.verb)
        assertEquals(manifest.body, ready.request.body)
        assertEquals(GroupKind.CONFIG_MAP, ready.request.target)
        assertEquals("shop", ready.request.namespace)
        assertEquals(listOf("settings"), ready.request.names)
        assertFalse(ready.request.force)
        assertFalse(ready.forced)
        assertEquals(
            listOf("apiVersion", "kind", "metadata.name", "metadata.namespace", "data.mode"),
            ready.diff.entries.map { it.path.text },
        )
        assertTrue(ready.diff.entries.all { it.origin == ChangeOrigin.YOURS && it.before == null })
        assertEquals(created, ready.stored)
        assertTrue(ready.fromServer)
        assertEquals(listOf("data: deprecated"), ready.warnings)
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, ready.tier)
        assertEquals(Friction.DiffConfirm(holdToConfirm = false), ready.friction)
        assertTrue(ready.receipt.issuedBy(h.authority.guard))
        assertEquals("settings", ready.receipt.name)
        assertEquals(null, ready.control)
        assertEquals(emptyList(), ready.notices)
        assertEquals(emptyList(), ready.takesOver)
    }

    @Test
    fun anExistingObjectsChangesNameTheirOwnersAndTheObjectsNotices() = runTest {
        val flux = FieldOwner("kustomize-controller", "Apply")
        val ownership = FieldOwnership(mapOf(ObjectPath.of("data", "mode") to listOf(flux)))
        val live = live(ownership = ownership)
        val changed =
            prepared(
                document(),
                live,
                content = tree(data = obj("mode" to text("slow")), metadata = listOf("resourceVersion" to text("7"))),
            )
        answers(tree(data = obj("mode" to text("slow")), metadata = listOf("uid" to text("u-1"), "resourceVersion" to text("7"))))
        val ready = assertIs<ManifestPreview.Ready>(h.preview(h.lab.id, changed))
        val entry = ready.diff.entries.single()
        assertEquals("data.mode", entry.path.text)
        assertEquals(text("fast"), entry.before)
        assertEquals(ChangeOrigin.YOURS, entry.origin)
        assertEquals(listOf(flux), entry.owners)
        assertEquals(listOf<EditNotice>(EditNotice.GitOps(GitOpsTool.FLUX, null)), ready.notices)
    }

    /** Without the server's object only the manifest is there, whose template lacks the defaults: that is no new template. */
    @Test
    fun aRolloutIsSaidFromTheServersObjectOnly() = runTest {
        val web = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")
        fun deployment(vararg template: Pair<String, FieldNode>) =
            tree(web, "apps/v1", more = arrayOf("spec" to obj("template" to obj(*template))))
        val live = live(web, content = deployment("image" to text("web:1"), "restartPolicy" to text("Always")))
        val manifest = prepared(document(web, "apps/v1"), live, content = deployment("image" to text("web:1")))
        h.writes().result = { WriteResult.Accepted(answer = null) }
        val unanswered = assertIs<ManifestPreview.Ready>(h.preview(h.lab.id, manifest))
        assertFalse(unanswered.fromServer)
        assertFalse(unanswered.diff.startsRollout)
        answers(deployment("image" to text("web:2"), "restartPolicy" to text("Always")))
        assertTrue(assertIs<ManifestPreview.Ready>(h.preview(h.lab.id, manifest)).diff.startsRollout)
    }

    @Test
    fun aDryRunThatChangesNothingOffersNoApply() = runTest {
        val live = live()
        answers(live.content)
        assertEquals(ManifestPreview.NoChange, h.preview(h.lab.id, prepared(document(), live)))
    }

    /** The tier of each kind of object, and the notices of the kinds that control the cluster. */
    @Test
    fun eachKindGetsItsTierAndTheKindsThatControlTheClusterANotice() = runTest {
        fun ref(
            group: String,
            kind: String,
            namespace: String? = null,
            name: String = "x",
        ) = ObjectRef(GroupKind(group, kind), namespace, name)
        val typed = { name: String -> Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, name, false) }
        val cases = listOf(
            Triple(ref("apps", "Deployment", "shop"), RiskTier.T2_DESTRUCTIVE_SMALL, null),
            Triple(ref("", "Service", "shop"), RiskTier.T2_DESTRUCTIVE_SMALL, null),
            Triple(ref("networking.k8s.io", "Ingress", "shop"), RiskTier.T3_DESTRUCTIVE_WIDE, null),
            Triple(ref("", "PersistentVolumeClaim", "shop"), RiskTier.T3_DESTRUCTIVE_WIDE, null),
            Triple(ref("example.com", "Widget", "shop"), RiskTier.T3_DESTRUCTIVE_WIDE, null),
            Triple(ref("", "Secret", "shop"), RiskTier.T3_DESTRUCTIVE_WIDE, null),
            Triple(ref("", "ServiceAccount", "shop"), RiskTier.T3_DESTRUCTIVE_WIDE, null),
            Triple(ref("rbac.authorization.k8s.io", "RoleBinding", "shop"), RiskTier.T3_DESTRUCTIVE_WIDE, null),
            Triple(ref("", "Namespace"), RiskTier.T3_DESTRUCTIVE_WIDE, null),
            Triple(ref("storage.k8s.io", "StorageClass"), RiskTier.T3_DESTRUCTIVE_WIDE, null),
            Triple(ref("apiextensions.k8s.io", "CustomResourceDefinition"), RiskTier.T3_DESTRUCTIVE_WIDE, null),
            Triple(ref("rbac.authorization.k8s.io", "ClusterRole"), RiskTier.T3_DESTRUCTIVE_WIDE, ControlNotice.CLUSTER_WIDE_GRANT),
            Triple(ref("rbac.authorization.k8s.io", "ClusterRoleBinding"), RiskTier.T3_DESTRUCTIVE_WIDE, ControlNotice.CLUSTER_WIDE_GRANT),
            Triple(
                ref("admissionregistration.k8s.io", "MutatingWebhookConfiguration"),
                RiskTier.T3_DESTRUCTIVE_WIDE,
                ControlNotice.WEBHOOK,
            ),
            Triple(
                ref("admissionregistration.k8s.io", "ValidatingWebhookConfiguration"),
                RiskTier.T3_DESTRUCTIVE_WIDE,
                ControlNotice.WEBHOOK,
            ),
            Triple(
                ref("admissionregistration.k8s.io", "ValidatingAdmissionPolicy"),
                RiskTier.T3_DESTRUCTIVE_WIDE,
                ControlNotice.ADMISSION_POLICY,
            ),
            Triple(
                ref("admissionregistration.k8s.io", "ValidatingAdmissionPolicyBinding"),
                RiskTier.T3_DESTRUCTIVE_WIDE,
                ControlNotice.ADMISSION_POLICY,
            ),
            Triple(
                ref("admissionregistration.k8s.io", "MutatingAdmissionPolicy"),
                RiskTier.T3_DESTRUCTIVE_WIDE,
                ControlNotice.ADMISSION_POLICY,
            ),
            Triple(ref("apiregistration.k8s.io", "APIService"), RiskTier.T3_DESTRUCTIVE_WIDE, ControlNotice.API_SERVICE),
        )
        for ((target, tier, notice) in cases) {
            val ready = assertIs<ManifestPreview.Ready>(h.preview(h.lab.id, prepared(document(target), content = tree(target))), "$target")
            assertEquals(tier, ready.tier, "$target")
            assertEquals(if (tier == RiskTier.T3_DESTRUCTIVE_WIDE) typed("x") else Friction.DiffConfirm(false), ready.friction, "$target")
            assertEquals(notice, ready.control, "$target")
        }
        // A new CRD defines a kind; one over an existing CRD changes what every object of the kind is.
        val crd = ref("apiextensions.k8s.io", "CustomResourceDefinition")
        val existing =
            prepared(document(crd), live(crd, content = tree(crd)), content = tree(crd, metadata = listOf("resourceVersion" to text("7"))))
        answers(tree(crd, data = obj("mode" to text("other"))))
        assertEquals(ControlNotice.CUSTOM_RESOURCE_DEFINITION, assertIs<ManifestPreview.Ready>(h.preview(h.lab.id, existing)).control)
    }

    @Test
    fun onProductionTheDryRunNeedsTheWindowAndTheDiffIsHeld() = runTest {
        val onProd = prepared(document(cluster = h.prod.id))
        assertEquals(ManifestPreview.RequiresWriteWindow, h.preview(h.prod.id, onProd))
        assertTrue(h.writes(h.prod.id).dryRuns.isEmpty())
        h.openWindow()
        val ready = assertIs<ManifestPreview.Ready>(h.preview(h.prod.id, onProd))
        assertEquals(Friction.DiffConfirm(holdToConfirm = true), ready.friction)
    }

    @Test
    fun aChangeSinceThePreparationIsStaleOrExistsNow() = runTest {
        fails(KubeFailure.Conflict(ConflictReason.Stale))
        assertEquals(ManifestPreview.Stale, h.preview(h.lab.id, prepared(document(), live())))
        // The channel found the object before an apply without a version.
        fails(KubeFailure.Changed(SETTINGS))
        assertEquals(ManifestPreview.ExistsNow, h.preview(h.lab.id, manifest))
        assertEquals(ManifestPreview.Stale, h.preview(h.lab.id, prepared(document(), live())))
        // The server answered for an object others wrote: it was created since the preparation. The channel names the
        // managers; the content has no `managedFields`. An older creation time the diff would hide as noise.
        val theirs = tree(metadata = listOf("uid" to text("u-other"), "creationTimestamp" to text("2026-01-01T00:00:00Z")))
        answers(theirs, emptyList(), "kubectl-create", "pock8s")
        assertEquals(ManifestPreview.ExistsNow, h.preview(h.lab.id, manifest))
        // An existing object written by others is what an apply over it is for.
        answers(live().content, emptyList(), "kubectl-create", "pock8s")
        assertEquals(ManifestPreview.NoChange, h.preview(h.lab.id, prepared(document(), live())))
    }

    @Test
    fun aFieldManagerConflictIsTheOnlyWayToForce() = runTest {
        val existing = prepared(document(), live())
        val fields = listOf(FieldManagerConflict(".data.mode", "kubectl-create", "Update", apiVersion = "v1"))
        fails(KubeFailure.Conflict(ConflictReason.FieldManagers(fields)))
        val conflict = assertIs<ManifestPreview.Conflict>(h.preview(h.lab.id, existing)).conflict
        assertSame(existing, conflict.manifest)
        assertEquals(fields, conflict.owned)
        // No owner named: nobody can say what force would take, so it is not offered.
        val unlisted = KubeFailure.Conflict(ConflictReason.Unlisted)
        fails(unlisted)
        assertEquals(ManifestPreview.Refused(unlisted), h.preview(h.lab.id, existing))
        val empty = KubeFailure.Conflict(ConflictReason.FieldManagers(emptyList()))
        fails(empty)
        assertEquals(ManifestPreview.Refused(empty), h.preview(h.lab.id, existing))
    }

    /**
     * A new object has no owners: a field-manager conflict says someone created it since it was prepared. Forcing it
     * would take fields of an object the user never saw, so it is "exists now", prepare again.
     */
    @Test
    fun aFieldManagerConflictOfANewObjectMeansItExistsNow() = runTest {
        val fields = listOf(FieldManagerConflict(".data.mode", "kubectl-create", "Update", apiVersion = "v1"))
        fails(KubeFailure.Conflict(ConflictReason.FieldManagers(fields)))
        assertEquals(ManifestPreview.ExistsNow, h.preview(h.lab.id, manifest))
    }

    @Test
    fun everyOtherAnswerIsWorded() = runTest {
        val causes = listOf(InvalidCause("data.mode", "FieldValueInvalid", "bad"))
        fails(KubeFailure.Invalid(causes))
        assertEquals(ManifestPreview.Invalid(causes), h.preview(h.lab.id, manifest))
        val missing = KubeFailure.NotFound(ObjectRef(GroupKind.NAMESPACE, null, "shop"))
        fails(missing)
        assertEquals(ManifestPreview.Refused(missing), h.preview(h.lab.id, manifest))
        h.writes().result = { WriteResult.Unknown(UnknownReason.READ_TIMEOUT) }
        assertEquals(ManifestPreview.NotFinished(WriteResult.Unknown(UnknownReason.READ_TIMEOUT)), h.preview(h.lab.id, manifest))
    }

    @Test
    fun aSecretValueInTheAnswerIsMaskedAgain() = runTest {
        val secret = ObjectRef(GroupKind.SECRET, "shop", "db")
        val sealed = tree(secret, data = obj("password" to FieldNode.Masked(8, "f1")))
        answers(tree(secret, data = obj("password" to text("hunter2"))))
        val ready = assertIs<ManifestPreview.Ready>(h.preview(h.lab.id, prepared(document(secret), content = sealed)))
        assertTrue("hunter2" !in ready.stored.toString() && "hunter2" !in ready.diff.toString())
    }

    /** A manifest prepared on one cluster is not dry-run on another: its object and version are the first one's. */
    @Test
    fun aManifestIsPreviewedOnlyOnTheClusterItWasPreparedFor() = runTest {
        h.openWindow()
        assertEquals(ManifestPreview.Rejected(OTHER_CLUSTER), h.preview(h.prod.id, manifest))
        assertEquals(ManifestPreview.Rejected(OTHER_CLUSTER), h.preview(h.lab.id, prepared(document(cluster = null))))
        assertTrue(h.writes(h.prod.id).dryRuns.isEmpty() && h.writes().dryRuns.isEmpty())
        answers(created)
        assertIs<ManifestPreview.Ready>(h.preview(h.prod.id, prepared(document(cluster = h.prod.id))))
    }
}
