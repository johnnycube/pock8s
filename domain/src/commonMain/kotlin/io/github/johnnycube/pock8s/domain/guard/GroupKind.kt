package io.github.johnnycube.pock8s.domain.guard

/**
 * An API group and kind, the identity every guard rule compares.
 *
 * Kubernetes spells the core group as the empty string (`apiVersion: v1`), while RBAC tooling, kubectl
 * output and hand-written descriptors often say `core`. Comparing raw strings would let `core/Secret` slip
 * past a rule written for `""/Secret`, so the group is normalised once, here, and nowhere else.
 *
 * It lives in the guard package because the guard is its first user. It may move to the domain model.
 */
class GroupKind(group: String, val kind: String) {
    /** Lower case, `""` for the core group. API groups are DNS names, so case carries no meaning. */
    val group: String = normaliseGroup(group)

    val isCore: Boolean get() = group == CORE_GROUP

    override fun equals(other: Any?): Boolean = other is GroupKind && other.group == group && other.kind == kind

    override fun hashCode(): Int = 31 * group.hashCode() + kind.hashCode()

    /** The form kubectl accepts, for example `Deployment.apps`, or `Pod` for the core group. */
    override fun toString(): String = if (isCore) kind else "$kind.$group"

    companion object {
        const val CORE_GROUP: String = ""

        val POD: GroupKind = GroupKind(CORE_GROUP, "Pod")
        val SECRET: GroupKind = GroupKind(CORE_GROUP, "Secret")

        fun normaliseGroup(group: String): String {
            val trimmed = group.trim().lowercase()
            return if (trimmed == "core") CORE_GROUP else trimmed
        }

        /** `v1` is the core group, `apps/v1` is `apps`. */
        fun fromApiVersion(apiVersion: String, kind: String): GroupKind {
            val slash = apiVersion.indexOf('/')
            return GroupKind(if (slash < 0) CORE_GROUP else apiVersion.substring(0, slash), kind)
        }
    }
}
