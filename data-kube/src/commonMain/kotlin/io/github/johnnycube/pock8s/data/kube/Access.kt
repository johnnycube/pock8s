package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.rbac.AccessIdentity
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessReviewPort
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.rbac.NonResourceRule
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
    /** What the SelfSubjectReview of the session said; [subject] is null when the server will not say. */
    private class WhoAmI(val identity: AccessIdentity, val subject: AccessSubject?)

    private val mutex = Mutex()
    private var whoAmI: WhoAmI? = null

    /** Never throws: the cache needs a key even when the review is not available. */
    override suspend fun identity(): AccessIdentity = whoAmI().identity

    override suspend fun subject(): AccessSubject? = whoAmI().subject

    /**
     * One review answers for the session once the server has answered: with a subject, or with a definite no (403: not
     * allowed to ask, 404: the API is not served). A review that failed for any other reason (a timeout, a dropped
     * connection) is not an answer and is asked again by the next caller, so one bad moment does not leave My Access
     * without a name until the next lock.
     */
    private suspend fun whoAmI(): WhoAmI = mutex.withLock {
        whoAmI ?: try {
            val review = holder.get().create(SELF_SUBJECT_REVIEWS.clusterWide(), review("SelfSubjectReview", "authentication.k8s.io/v1"))
            val user = review.objectAt("status", "userInfo")
            val name = review.string("status", "userInfo", "username")?.takeIf { it.isNotEmpty() }
            val groups = user?.stringList("groups").orEmpty()
            val answer = if (name == null) {
                WhoAmI(fallbackIdentity, null)
            } else {
                WhoAmI(AccessIdentity("user:$name;groups:${groups.sorted().joinToString(",")}"), AccessSubject(name, groups))
            }
            answer.also { whoAmI = it }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            val unknown = WhoAmI(fallbackIdentity, null)
            when (KubeFailures.of(error, WHOAMI_SUBJECT, auth)) {
                is KubeFailure.Forbidden, is KubeFailure.NotFound -> unknown.also { whoAmI = it }
                else -> unknown
            }
        }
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
            nonResourceRules = answer.arrayAt("status", "nonResourceRules").orEmpty().mapNotNull { element ->
                val rule = element.asObjectOrNull() ?: return@mapNotNull null
                NonResourceRule(verbs = rule.stringList("verbs").toSet(), urls = rule.stringList("nonResourceURLs").toSet())
            },
            evaluationError = answer.string("status", "evaluationError")?.takeIf { it.isNotBlank() }?.take(MAX_EVALUATION_ERROR),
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
        /** The server's reason for an incomplete review is shown on My Access; a bound keeps a hostile one small. */
        const val MAX_EVALUATION_ERROR = 512
        val SELF_SUBJECT_REVIEWS =
            ResourceRef(GroupVersionResource("authentication.k8s.io", "v1", "selfsubjectreviews"), namespaced = false)
        val WHOAMI_SUBJECT = RequestSubject("create", "authentication.k8s.io", "selfsubjectreviews", null)
        val RULES_SUBJECT = RequestSubject("create", "authorization.k8s.io", "selfsubjectrulesreviews", null)
        val ACCESS_SUBJECT = RequestSubject("create", "authorization.k8s.io", "selfsubjectaccessreviews", null)
        val SELF_SUBJECT_RULES_REVIEWS =
            ResourceRef(GroupVersionResource("authorization.k8s.io", "v1", "selfsubjectrulesreviews"), namespaced = false)
        val SELF_SUBJECT_ACCESS_REVIEWS =
            ResourceRef(GroupVersionResource("authorization.k8s.io", "v1", "selfsubjectaccessreviews"), namespaced = false)
    }
}
