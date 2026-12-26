package io.github.johnnycube.pock8s.domain.edit

import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldOwner
import io.github.johnnycube.pock8s.domain.model.FieldOwnership
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import kotlin.test.Test
import kotlin.test.assertEquals

class EditNoticesTest {
    private val ref = ObjectRef(GroupKind.REPLICA_SET, "shop", "web-7d9f")

    private fun base(metadata: FieldNode.Fields, ownership: FieldOwnership = FieldOwnership.NONE) = EditBase.of(
        ref,
        "apps/v1",
        "u-1",
        "1",
        "",
        obj("metadata" to metadata),
        ownership,
    )

    @Test
    fun aPlainObjectHasNoNotice() {
        val helm = obj("app.kubernetes.io/instance" to text("web"))
        assertEquals(emptyList(), EditNotices.of(base(obj("name" to text("web-7d9f"), "labels" to helm))))
    }

    @Test
    fun theControllingOwnerIsNamedAndOtherOwnersAreNot() {
        val owners = list(
            obj("apiVersion" to text("v1"), "kind" to text("ConfigMap"), "name" to text("cm"), "uid" to text("u-2")),
            obj("apiVersion" to text("apps/v1"), "kind" to text("Deployment"), "name" to text("web"), "controller" to FieldNode.Bool(true)),
        )
        assertEquals(
            listOf(EditNotice.ControlledBy(ObjectRef(GroupKind.DEPLOYMENT, "shop", "web"))),
            EditNotices.of(base(obj("ownerReferences" to owners))),
        )
    }

    @Test
    fun gitOpsIsReadFromFluxLabelsArgoTrackingAndTheirManagers() {
        assertEquals(
            listOf(EditNotice.GitOps(GitOpsTool.FLUX, "apps")),
            EditNotices.of(base(obj("labels" to obj("kustomize.toolkit.fluxcd.io/name" to text("apps"))))),
        )
        assertEquals(
            listOf(EditNotice.GitOps(GitOpsTool.ARGO_CD, "shop")),
            EditNotices.of(base(obj("annotations" to obj("argocd.argoproj.io/tracking-id" to text("shop:apps/ReplicaSet:shop/web"))))),
        )
        val synced = FieldOwnership(mapOf(path("spec", "replicas") to listOf(FieldOwner("argocd-controller", "Apply"))))
        assertEquals(listOf(EditNotice.GitOps(GitOpsTool.ARGO_CD, null)), EditNotices.of(base(obj(), synced)))
    }

    /** A Secret's annotation values are masked, so its Argo CD application is named only where a label names it. */
    @Test
    fun aMaskedArgoTrackingStillSaysArgoCd() {
        val annotations = obj("argocd.argoproj.io/tracking-id" to FieldNode.Masked(27))
        assertEquals(listOf(EditNotice.GitOps(GitOpsTool.ARGO_CD, null)), EditNotices.of(base(obj("annotations" to annotations))))
        val labels = obj("argocd.argoproj.io/instance" to text("shop"))
        assertEquals(
            listOf(EditNotice.GitOps(GitOpsTool.ARGO_CD, "shop")),
            EditNotices.of(base(obj("annotations" to annotations, "labels" to labels))),
        )
    }

    @Test
    fun theLastAppliedConfigurationSaysKubectlApplyManagesIt() {
        val annotations = obj(SecretMasking.LAST_APPLIED to FieldNode.Masked(), "helm.toolkit.fluxcd.io/x" to text("y"))
        assertEquals(listOf(EditNotice.KubectlApply), EditNotices.of(base(obj("annotations" to annotations))))
    }
}
