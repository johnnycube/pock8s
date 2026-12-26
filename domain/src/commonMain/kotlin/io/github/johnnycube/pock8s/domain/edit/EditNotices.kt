package io.github.johnnycube.pock8s.domain.edit

import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SecretMasking

/**
 * Why an edit may not last, said above the editor without adding friction. Every name in it is text from the cluster.
 */
sealed interface EditNotice {
    /** A controller owns the object and sets back what its template says: "Deployment web owns this ReplicaSet". */
    data class ControlledBy(val owner: ObjectRef) : EditNotice

    /**
     * A GitOps tool applies the object from a repository, and its next sync or reconcile sets a manual change back.
     * [source] names what applies it where the object says (a Flux Kustomization or HelmRelease, an Argo CD
     * application), else null.
     */
    data class GitOps(val tool: GitOpsTool, val source: String?) : EditNotice

    /** The object carries `kubectl apply`'s last applied configuration: the next apply may undo this edit. */
    data object KubectlApply : EditNotice
}

enum class GitOpsTool { FLUX, ARGO_CD }

/**
 * The notices of an object opened for editing, read from its masked tree and its field managers. Pure; never throws on
 * an object that does not follow the conventions.
 */
object EditNotices {
    fun of(base: EditBase): List<EditNotice> = buildList {
        controller(base)?.let(::add)
        gitOps(base)?.let(::add)
        if (base.content.at("metadata", "annotations", SecretMasking.LAST_APPLIED) != null) add(EditNotice.KubectlApply)
    }

    private fun controller(base: EditBase): EditNotice? {
        val owners = base.content.at("metadata", "ownerReferences") as? FieldNode.Items ?: return null
        val owner = owners.values.filterIsInstance<FieldNode.Fields>()
            .firstOrNull { it["controller"] == FieldNode.Bool(true) } ?: return null
        val apiVersion = text(owner["apiVersion"]) ?: return null
        val kind = text(owner["kind"]) ?: return null
        val name = text(owner["name"]) ?: return null
        return EditNotice.ControlledBy(ObjectRef(GroupKind.fromApiVersion(apiVersion, kind), base.ref.namespace, name))
    }

    private fun gitOps(base: EditBase): EditNotice? {
        val labels = base.content.at("metadata", "labels") as? FieldNode.Fields
        val annotations = base.content.at("metadata", "annotations") as? FieldNode.Fields
        FLUX_LABELS.firstNotNullOfOrNull { label -> text(labels?.get(label)) }?.let { return EditNotice.GitOps(GitOpsTool.FLUX, it) }
        text(annotations?.get(ARGO_TRACKING))?.let { return EditNotice.GitOps(GitOpsTool.ARGO_CD, it.substringBefore(':')) }
        text(labels?.get(ARGO_INSTANCE))?.let { return EditNotice.GitOps(GitOpsTool.ARGO_CD, it) }
        // A Secret's annotation values are masked: that Argo CD tracks it still shows, by which application does not.
        if (annotations?.get(ARGO_TRACKING) is FieldNode.Masked) return EditNotice.GitOps(GitOpsTool.ARGO_CD, null)
        val managers = base.ownership.byPath.values.flatten().map { it.manager }.toSet()
        return when {
            managers.any { it in FLUX_MANAGERS } -> EditNotice.GitOps(GitOpsTool.FLUX, null)
            managers.any { it in ARGO_MANAGERS } -> EditNotice.GitOps(GitOpsTool.ARGO_CD, null)
            else -> null
        }
    }

    private fun text(node: FieldNode?): String? = (node as? FieldNode.Text)?.value?.takeIf { it.isNotEmpty() }

    /** The labels Flux's controllers put on what they apply, naming the Kustomization or HelmRelease. */
    private val FLUX_LABELS = listOf("kustomize.toolkit.fluxcd.io/name", "helm.toolkit.fluxcd.io/name")

    /** Argo CD's annotation tracking, `<app>:<group>/<kind>:<namespace>/<name>`. */
    private const val ARGO_TRACKING = "argocd.argoproj.io/tracking-id"

    /**
     * Argo CD's own label. Its default label tracking uses `app.kubernetes.io/instance`, which Helm and many charts set
     * as well, so that one is no sign of Argo CD; its field manager is.
     */
    private const val ARGO_INSTANCE = "argocd.argoproj.io/instance"

    private val FLUX_MANAGERS = setOf("kustomize-controller", "helm-controller")
    private val ARGO_MANAGERS = setOf("argocd-controller", "argocd-application-controller")
}
