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
    val name: String? = null,
) {
    /** API group, `""` for the core group. */
    val group: String = GroupKind.normaliseGroup(group)

    /** The matching kubectl command. Shown with a copy button next to a disabled action. */
    fun asKubectl(namespace: String?): String = buildString {
        append("kubectl auth can-i ").append(verb).append(' ').append(resource)
        if (group.isNotEmpty()) append('.').append(group)
        if (name != null) append('/').append(name)
        if (subresource != null) append(" --subresource=").append(subresource)
        if (namespace != null) append(" -n ").append(namespace)
    }

    /** For example `patch on deployments/scale.apps`. */
    fun describe(): String = buildString {
        append(verb).append(" on ").append(resource)
        if (subresource != null) append('/').append(subresource)
        if (group.isNotEmpty()) append('.').append(group)
    }

    override fun equals(other: Any?): Boolean = other is AccessQuery &&
        other.verb == verb && other.group == group && other.resource == resource && other.subresource == subresource && other.name == name

    override fun hashCode(): Int = listOf(verb, group, resource, subresource, name).hashCode()

    override fun toString(): String = "AccessQuery(${describe()}${name?.let { ", name=$it" } ?: ""})"
}

/** The permission an action lacks. A forbidden action stays visible and shows this. */
data class MissingPermission(val query: AccessQuery, val namespace: String?) {
    /** For example `needs patch on deployments/scale.apps in namespace shop`. */
    fun describe(): String = "needs ${query.describe()}" + (namespace?.let { " in namespace $it" } ?: "")

    fun kubectl(): String = query.asKubectl(namespace)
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

/**
 * The permissions of the current user in one namespace.
 *
 * [incomplete] is set by the server when an authorizer, typically a webhook, cannot list its rules. A
 * missing rule then means unknown, not denied.
 */
data class AccessRules(val rules: List<ResourceRule>, val incomplete: Boolean = false) {
    fun check(query: AccessQuery, namespace: String?): AccessAnswer = when {
        rules.any { it.matches(query) } -> AccessAnswer.Allowed
        incomplete -> AccessAnswer.Unknown
        else -> AccessAnswer.Denied(MissingPermission(query, namespace))
    }

    private fun ResourceRule.matches(query: AccessQuery): Boolean {
        if (WILDCARD !in verbs && query.verb !in verbs) return false
        if (WILDCARD !in apiGroups && apiGroups.none { GroupKind.normaliseGroup(it) == query.group }) return false
        if (!resources.any { matchesResource(it, query) }) return false
        if (resourceNames.isEmpty()) return true
        // A rule restricted to names cannot grant access to a whole collection.
        return query.name != null && query.name in resourceNames
    }

    private fun matchesResource(pattern: String, query: AccessQuery): Boolean {
        if (pattern == WILDCARD) return true
        val slash = pattern.indexOf('/')
        val patternResource = if (slash < 0) pattern else pattern.substring(0, slash)
        val patternSubresource = if (slash < 0) null else pattern.substring(slash + 1)
        val resourceMatches = patternResource == WILDCARD || patternResource == query.resource
        val subresourceMatches = when {
            patternSubresource == null -> query.subresource == null
            patternSubresource == WILDCARD -> query.subresource != null
            else -> patternSubresource == query.subresource
        }
        return resourceMatches && subresourceMatches
    }

    private companion object {
        const val WILDCARD = "*"
    }
}
