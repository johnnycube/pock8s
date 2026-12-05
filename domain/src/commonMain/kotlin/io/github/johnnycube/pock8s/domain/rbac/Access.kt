package io.github.johnnycube.pock8s.domain.rbac

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.port.AccessReviewPort
import io.github.johnnycube.pock8s.domain.port.Clock
import kotlin.coroutines.cancellation.CancellationException

/** One permission question, as `kubectl auth can-i <verb> <resource>` asks it. */
data class AccessQuery(
    val verb: String,
    /** API group. Empty for the core group. */
    val group: String,
    /** Plural resource name, for example `deployments`. */
    val resource: String,
    val subresource: String? = null,
    val name: String? = null,
) {
    /** The matching kubectl command. Shown with a copy button next to a disabled action. */
    fun asKubectl(namespace: String?): String = buildString {
        append("kubectl auth can-i ").append(verb).append(' ').append(resource)
        if (group.isNotEmpty()) append('.').append(group)
        if (name != null) append('/').append(name)
        if (subresource != null) append(" --subresource=").append(subresource)
        if (namespace != null) append(" -n ").append(namespace)
    }

    /** Human readable reason for a disabled action, for example `patch on deployments/scale`. */
    fun describe(): String = buildString {
        append(verb).append(" on ").append(resource)
        if (subresource != null) append('/').append(subresource)
        if (group.isNotEmpty()) append('.').append(group)
    }
}

/** One entry of `status.resourceRules` of a `SelfSubjectRulesReview`. */
data class ResourceRule(
    val verbs: Set<String>,
    val apiGroups: Set<String>,
    val resources: Set<String>,
    val resourceNames: Set<String> = emptySet(),
)

enum class AccessAnswer { ALLOWED, DENIED, UNKNOWN }

/**
 * The permissions of the current user in one namespace.
 *
 * [incomplete] is set by the server when an authorizer, typically a webhook, cannot list
 * its rules. A missing rule then means unknown, not denied.
 */
data class AccessRules(val rules: List<ResourceRule>, val incomplete: Boolean = false) {
    fun check(query: AccessQuery): AccessAnswer = when {
        rules.any { it.matches(query) } -> AccessAnswer.ALLOWED
        incomplete -> AccessAnswer.UNKNOWN
        else -> AccessAnswer.DENIED
    }

    private fun ResourceRule.matches(query: AccessQuery): Boolean {
        if (WILDCARD !in verbs && query.verb !in verbs) return false
        if (WILDCARD !in apiGroups && query.group !in apiGroups) return false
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

/**
 * Answers permission questions for the UI. It is a comfort feature only. The API server
 * stays the single authority, and a 403 at runtime always wins.
 *
 * One rules review per cluster and namespace is cached for [ttlSeconds]. Questions the
 * rules cannot answer go to a precise access review, lazily, and are cached as well.
 * If the precise review fails, the answer is "allowed until the server denies it".
 */
class CheckAccess(
    private val reviews: AccessReviewPort,
    private val clock: Clock,
    private val ttlSeconds: Long = DEFAULT_TTL_SECONDS,
) {
    private data class Scope(val cluster: ClusterId, val namespace: String?)

    /** [rules] is null for cluster scope, where a rules review of one namespace would mislead. */
    private class Entry(val rules: AccessRules?, val loadedAt: Long) {
        val precise = HashMap<AccessQuery, Boolean>()
    }

    private val cache = HashMap<Scope, Entry>()

    /**
     * A null [namespace] asks about cluster scope or all namespaces. Those questions always
     * go to a precise review, because a rules review only describes a single namespace.
     */
    suspend operator fun invoke(cluster: ClusterId, namespace: String?, query: AccessQuery): Boolean {
        val scope = Scope(cluster, namespace)
        val now = clock.nowEpochSeconds()
        val entry = cache[scope]?.takeIf { now - it.loadedAt < ttlSeconds }
            ?: Entry(namespace?.let { reviews.rules(cluster, it) }, now).also { cache[scope] = it }
        return when (entry.rules?.check(query) ?: AccessAnswer.UNKNOWN) {
            AccessAnswer.ALLOWED -> true
            AccessAnswer.DENIED -> false
            AccessAnswer.UNKNOWN -> entry.precise[query] ?: askPrecisely(cluster, namespace, query, entry)
        }
    }

    private suspend fun askPrecisely(cluster: ClusterId, namespace: String?, query: AccessQuery, entry: Entry): Boolean =
        try {
            reviews.canI(cluster, namespace, query).also { entry.precise[query] = it }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // Not cached. The next question asks again.
            true
        }

    /** Call after a 403 at runtime, so the next question asks the server again. */
    fun invalidate(cluster: ClusterId, namespace: String?) {
        cache.remove(Scope(cluster, namespace))
    }

    fun invalidateCluster(cluster: ClusterId) {
        cache.keys.removeAll { it.cluster == cluster }
    }

    companion object {
        const val DEFAULT_TTL_SECONDS: Long = 300
    }
}
