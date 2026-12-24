package io.github.johnnycube.pock8s.domain.edit

import io.github.johnnycube.pock8s.domain.model.GroupKind

/**
 * What an object of a kind that controls the cluster does, said above the review of its apply. Decided: such an apply is
 * allowed, at T3, with a notice and no more friction. These kinds are cluster-scoped, so the guard asks for the typed
 * name already.
 */
enum class ControlNotice {
    /** A mutating or validating webhook: every matching request to the API server goes to it, Secrets included. */
    WEBHOOK,

    /** A validating or mutating admission policy, or its binding: it can refuse or change every matching write. */
    ADMISSION_POLICY,

    /** An APIService: the requests for its group and version go to the service it names. */
    API_SERVICE,

    /** A change of an existing CustomResourceDefinition: its schema or versions affect every object of its kind. */
    CUSTOM_RESOURCE_DEFINITION,

    /** A ClusterRole or ClusterRoleBinding: it grants rights in every namespace. */
    CLUSTER_WIDE_GRANT,
}

/** The [ControlNotice] of a kind; a Namespace and every other kind get none. Pure. */
object ControlNotices {
    fun of(kind: GroupKind, existing: Boolean): ControlNotice? = when (kind) {
        in WEBHOOKS -> ControlNotice.WEBHOOK
        in POLICIES -> ControlNotice.ADMISSION_POLICY
        API_SERVICE -> ControlNotice.API_SERVICE
        CRD -> if (existing) ControlNotice.CUSTOM_RESOURCE_DEFINITION else null
        in GRANTS -> ControlNotice.CLUSTER_WIDE_GRANT
        else -> null
    }

    private const val ADMISSION = "admissionregistration.k8s.io"
    private const val RBAC = "rbac.authorization.k8s.io"

    private val WEBHOOKS =
        setOf(GroupKind(ADMISSION, "MutatingWebhookConfiguration"), GroupKind(ADMISSION, "ValidatingWebhookConfiguration"))
    private val POLICIES = setOf(
        GroupKind(ADMISSION, "ValidatingAdmissionPolicy"),
        GroupKind(ADMISSION, "ValidatingAdmissionPolicyBinding"),
        GroupKind(ADMISSION, "MutatingAdmissionPolicy"),
        GroupKind(ADMISSION, "MutatingAdmissionPolicyBinding"),
    )
    private val API_SERVICE = GroupKind("apiregistration.k8s.io", "APIService")
    private val CRD = GroupKind.CUSTOM_RESOURCE_DEFINITION
    private val GRANTS = setOf(GroupKind(RBAC, "ClusterRole"), GroupKind(RBAC, "ClusterRoleBinding"))
}
