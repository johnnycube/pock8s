package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.pock8s.domain.rbac.AccessIdentity
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessReviewPort
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.coroutines.cancellation.CancellationException

/**
 * Self-subject reviews: what the current credential may do, asked of the API server, which stays the authority. They
 * are POSTs that change nothing, so the read-only release allows them. Failures throw [KubeFailureException], as the
 * port's contract says; `AccessCache` and `ObserveKinds` turn them into "unknown".
 */
internal class KubeAccessReviewPort(
    private val holder: ClientHolder,
    private val auth: AuthContext,
    /** Used when the server cannot say who we are (SelfSubjectReview is GA since 1.28), so answers still key apart. */
    private val fallbackIdentity: AccessIdentity,
) : AccessReviewPort {
    private val mutex = Mutex()
    private var identity: AccessIdentity? = null

    /** Never throws: the cache needs a key even when the review is not available. */
    override suspend fun identity(): AccessIdentity = mutex.withLock {
        identity ?: try {
            val review = holder.get().create(SELF_SUBJECT_REVIEWS.clusterWide(), review("SelfSubjectReview", "authentication.k8s.io/v1"))
            val user = review.objectAt("status", "userInfo")
            val name = review.string("status", "userInfo", "username")?.takeIf { it.isNotEmpty() }
            val groups = user?.stringList("groups").orEmpty().sorted()
            name?.let { AccessIdentity("user:$it;groups:${groups.joinToString(",")}") } ?: fallbackIdentity
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            fallbackIdentity
        }.also { identity = it }
    }

    override suspend fun rules(namespace: String): AccessRules = call(RULES_SUBJECT) {
        val body = review("SelfSubjectRulesReview", "authorization.k8s.io/v1") { put("namespace", namespace) }
        val answer = holder.get().create(SELF_SUBJECT_RULES_REVIEWS.clusterWide(), body)
        AccessRules(
            rules = answer.arrayAt("status", "resourceRules").orEmpty().mapNotNull { element ->
                val rule = element.asObjectOrNull() ?: return@mapNotNull null
                ResourceRule(
                    verbs = rule.stringList("verbs").toSet(),
                    apiGroups = rule.stringList("apiGroups").toSet(),
                    resources = rule.stringList("resources").toSet(),
                    resourceNames = rule.stringList("resourceNames").toSet(),
                )
            },
            incomplete = answer.boolean("status", "incomplete") == true,
        )
    }

    override suspend fun canI(namespace: String?, query: AccessQuery): Boolean =
        call(ACCESS_SUBJECT) {
            val body = review("SelfSubjectAccessReview", "authorization.k8s.io/v1") {
                putJsonObject("resourceAttributes") {
                    namespace?.let { put("namespace", it) }
                    put("verb", query.verb)
                    put("group", query.group)
                    put("resource", query.resource)
                    query.subresource?.let { put("subresource", it) }
                    query.name?.let { put("name", it) }
                }
            }
            holder.get().create(SELF_SUBJECT_ACCESS_REVIEWS.clusterWide(), body).boolean("status", "allowed") == true
        }

    private suspend fun <T> call(subject: RequestSubject, block: suspend () -> T): T = try {
        block()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        throw KubeFailureException(KubeFailures.of(error, subject, auth))
    }

    private fun review(kind: String, apiVersion: String, spec: (JsonObjectBuilder.() -> Unit)? = null): KubeObject =
        KubeObject(
            buildJsonObject {
                put("apiVersion", apiVersion)
                put("kind", kind)
                put("metadata", JsonObject(emptyMap()))
                if (spec != null) putJsonObject("spec", spec) else put("spec", JsonObject(emptyMap<String, JsonPrimitive>()))
            },
        )

    private companion object {
        val SELF_SUBJECT_REVIEWS =
            ResourceRef(GroupVersionResource("authentication.k8s.io", "v1", "selfsubjectreviews"), namespaced = false)
        val RULES_SUBJECT = RequestSubject("create", "authorization.k8s.io", "selfsubjectrulesreviews", null)
        val ACCESS_SUBJECT = RequestSubject("create", "authorization.k8s.io", "selfsubjectaccessreviews", null)
        val SELF_SUBJECT_RULES_REVIEWS =
            ResourceRef(GroupVersionResource("authorization.k8s.io", "v1", "selfsubjectrulesreviews"), namespaced = false)
        val SELF_SUBJECT_ACCESS_REVIEWS =
            ResourceRef(GroupVersionResource("authorization.k8s.io", "v1", "selfsubjectaccessreviews"), namespaced = false)
    }
}
