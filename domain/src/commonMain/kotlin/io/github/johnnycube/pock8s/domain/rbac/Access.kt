package io.github.johnnycube.pock8s.domain.rbac

import io.github.johnnycube.pock8s.domain.model.GroupKind

/**
 * One permission question, as `kubectl auth can-i <verb> <resource>` asks it.
 *
 * Not a data class, because [group] is normalised: `core` and `""` must ask, match and cache as the
 * same question.
 */
class AccessQuery(
    val verb: String,
    group: String,
    /** Plural resource name, for example `deployments`. */
    val resource: String,
    val subresource: String? = null,
    /** The object asked about. Null asks about the collection (a list, a create), or see [anyName]. */
    val name: String? = null,
    /**
     * The question is about objects whose names are not known here, for example the log of a workload's pods. A rule
     * limited to `resourceNames` may then cover them or not: the answer is unknown, never "denied".
     */
    val anyName: Boolean = false,
) {
    /** API group, `""` for the core group. */
    val group: String = GroupKind.normaliseGroup(group)

    /**
     * What the verb acts on, spelled as `kubectl auth can-i --list` and My Access spell it: `pods`, `pods/log`,
     * `deployments.apps/scale`. An identifier, not a sentence; the UI puts the words around it.
     */
    val target: String = buildString {
        append(resource)
        if (this@AccessQuery.group.isNotEmpty()) append('.').append(this@AccessQuery.group)
        if (subresource != null) append('/').append(subresource)
    }

    /** The same question about one object. */
    fun named(name: String): AccessQuery = AccessQuery(verb, group, resource, subresource, name)

    /** The kubectl command that asks this for [subject], or null when there is none to offer; see [KubectlCommand]. */
    fun asKubectl(namespace: String?, subject: AccessSubject?): String? = KubectlCommand.canI(this, namespace, subject)

    override fun equals(other: Any?): Boolean = other is AccessQuery &&
        other.verb == verb && other.group == group && other.resource == resource && other.subresource == subresource &&
        other.name == name && other.anyName == anyName

    override fun hashCode(): Int = listOf(verb, group, resource, subresource, name, anyName).hashCode()

    override fun toString(): String = "AccessQuery($verb $target${name?.let { ", name=$it" } ?: ""}${if (anyName) ", any name" else ""})"
}

/**
 * The permission an action lacks. A forbidden action stays visible and shows this; the UI words it ("needs patch on
 * deployments.apps/scale in namespace shop") from its string resources.
 */
data class MissingPermission(
    val query: AccessQuery,
    val namespace: String?,
    /** Whom it was denied to, when the server said who the credential is. The permission cache fills it in. */
    val subject: AccessSubject? = null,
) {
    /**
     * The command an admin checks it with, to copy. Null when the subject is not known or a word of the cluster is
     * not plain; see [KubectlCommand].
     */
    fun kubectl(): String? = KubectlCommand.canI(query, namespace, subject)
}

/**
 * What the app believes about one permission. Comfort only: the API server stays the authority.
 *
 * [Unknown] is not "denied". The UI keeps the action enabled and lets the server decide, because a
 * webhook authorizer or a failed review must not lock the user out of an action they may run.
 */
sealed interface AccessAnswer {
    data object Allowed : AccessAnswer

    data class Denied(val missing: MissingPermission) : AccessAnswer

    data object Unknown : AccessAnswer
}

/** One entry of `status.resourceRules` of a `SelfSubjectRulesReview`. */
data class ResourceRule(
    val verbs: Set<String>,
    val apiGroups: Set<String>,
    val resources: Set<String>,
    val resourceNames: Set<String> = emptySet(),
)

/** One entry of `status.nonResourceRules`: paths outside the resource model, for example `/healthz` or `/version`. */
data class NonResourceRule(val verbs: Set<String>, val urls: Set<String>)

/**
 * The permissions of the current user in one namespace.
 *
 * [incomplete] is set by the server when an authorizer, typically a webhook, cannot list its rules. A
 * missing rule then means unknown, not denied. [evaluationError] is the server's reason for it, in the server's
 * words. [nonResourceRules] are listed by My Access like `kubectl auth can-i --list` does; no check uses them.
 */
data class AccessRules(
    val rules: List<ResourceRule>,
    val incomplete: Boolean = false,
    val nonResourceRules: List<NonResourceRule> = emptyList(),
    val evaluationError: String? = null,
) {
    fun check(query: AccessQuery, namespace: String?): AccessAnswer = when {
        rules.any { it.matches(query) } -> AccessAnswer.Allowed
        incomplete || grantsSomeName(query) -> AccessAnswer.Unknown
        else -> AccessAnswer.Denied(MissingPermission(query, namespace))
    }

    /**
     * True when [query] is about objects whose names are not known ([AccessQuery.anyName]) and a rule limited to
     * `resourceNames` covers everything else of it. No review can say more without the names, so nobody should ask.
     */
    fun grantsSomeName(query: AccessQuery): Boolean = query.anyName && rules.any { it.covers(query) && it.resourceNames.isNotEmpty() }

    private fun ResourceRule.matches(query: AccessQuery): Boolean {
        if (!covers(query)) return false
        if (resourceNames.isEmpty()) return true
        // A rule restricted to names cannot grant access to a whole collection.
        return query.name != null && query.name in resourceNames
    }

    private fun ResourceRule.covers(query: AccessQuery): Boolean {
        if (WILDCARD !in verbs && query.verb !in verbs) return false
        if (WILDCARD !in apiGroups && apiGroups.none { GroupKind.normaliseGroup(it) == query.group }) return false
        return resources.any { matchesResource(it, query) }
    }

    /**
     * RBAC's own matching: `*` is every resource with every subresource, `pods` the resource alone, `pods/log` that
     * subresource, and a star before the slash every resource with that subresource. A star after the slash is no
     * wildcard to the API server: it would match a subresource literally named "*", so it grants nothing.
     */
    private fun matchesResource(pattern: String, query: AccessQuery): Boolean {
        if (pattern == WILDCARD) return true
        val slash = pattern.indexOf('/')
        val patternResource = if (slash < 0) pattern else pattern.substring(0, slash)
        val patternSubresource = if (slash < 0) null else pattern.substring(slash + 1)
        return ((patternResource == WILDCARD && patternSubresource != null) || patternResource == query.resource) &&
            patternSubresource == query.subresource
    }

    private companion object {
        const val WILDCARD = "*"
    }
}
