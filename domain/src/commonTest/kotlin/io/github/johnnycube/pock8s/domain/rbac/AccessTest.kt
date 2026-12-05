package io.github.johnnycube.pock8s.domain.rbac

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class AccessRulesTest {
    private val rules = AccessRules(
        listOf(
            ResourceRule(setOf("get", "list", "watch"), setOf(""), setOf("pods", "pods/log")),
            ResourceRule(setOf("patch"), setOf("apps"), setOf("deployments/scale")),
            ResourceRule(setOf("get"), setOf(""), setOf("secrets"), resourceNames = setOf("tls-cert")),
            ResourceRule(setOf("*"), setOf("helm.toolkit.fluxcd.io"), setOf("*")),
            ResourceRule(setOf("get"), setOf("*"), setOf("*/status")),
        ),
    )

    private fun check(query: AccessQuery) = rules.check(query, "shop")

    private fun denied(query: AccessQuery) = AccessAnswer.Denied(MissingPermission(query, "shop"))

    @Test
    fun matchesVerbsGroupsAndResources() {
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("list", "", "pods")))
        assertEquals(denied(AccessQuery("delete", "", "pods")), check(AccessQuery("delete", "", "pods")))
        assertEquals(denied(AccessQuery("list", "apps", "pods")), check(AccessQuery("list", "apps", "pods")))
    }

    @Test
    fun theCoreGroupHasOneSpelling() {
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("list", "core", "pods")))
        assertEquals("", AccessQuery("list", "core", "pods").group)
    }

    @Test
    fun subresourcesAreSeparatePermissions() {
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("get", "", "pods", subresource = "log")))
        assertTrue(check(AccessQuery("create", "", "pods", subresource = "exec")) is AccessAnswer.Denied)
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("patch", "apps", "deployments", subresource = "scale")))
        assertTrue(check(AccessQuery("patch", "apps", "deployments")) is AccessAnswer.Denied)
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("get", "batch", "jobs", subresource = "status")))
    }

    @Test
    fun wildcardsCoverResourcesButNotSubresources() {
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("delete", "helm.toolkit.fluxcd.io", "helmreleases")))
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("patch", "helm.toolkit.fluxcd.io", "helmreleases", "status")))
    }

    @Test
    fun resourceNamesNeverGrantTheCollection() {
        assertEquals(AccessAnswer.Allowed, check(AccessQuery("get", "", "secrets", name = "tls-cert")))
        assertTrue(check(AccessQuery("get", "", "secrets", name = "db-password")) is AccessAnswer.Denied)
        assertTrue(check(AccessQuery("get", "", "secrets")) is AccessAnswer.Denied)
    }

    @Test
    fun incompleteRulesMeanUnknown() {
        val incomplete = rules.copy(incomplete = true)
        assertEquals(AccessAnswer.Unknown, incomplete.check(AccessQuery("delete", "", "pods"), "shop"))
        assertEquals(AccessAnswer.Allowed, incomplete.check(AccessQuery("list", "", "pods"), "shop"))
    }

    @Test
    fun aDenialNamesTheMissingPermission() {
        val query = AccessQuery("patch", "apps", "deployments", subresource = "scale")
        val missing = MissingPermission(query, "shop")
        assertEquals("kubectl auth can-i patch deployments.apps --subresource=scale -n shop", missing.kubectl())
        assertEquals("needs patch on deployments/scale.apps in namespace shop", missing.describe())
        assertEquals("kubectl auth can-i list nodes", MissingPermission(AccessQuery("list", "", "nodes"), null).kubectl())
    }
}

private class FakeReviews(var rules: AccessRules) : AccessReviewPort {
    var identity = AccessIdentity("alice")
    var rulesCalls = 0
    val preciseCalls = mutableListOf<AccessQuery>()
    var preciseAnswer = true
    var rulesFail = false
    var preciseFails = false

    /** When set, every rules review waits for it, so a test can pile up concurrent callers. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun identity(): AccessIdentity = identity

    override suspend fun rules(namespace: String): AccessRules {
        rulesCalls++
        gate?.await()
        if (rulesFail) throw IllegalStateException("network down")
        return rules
    }

    override suspend fun canI(namespace: String?, query: AccessQuery): Boolean {
        preciseCalls += query
        if (preciseFails) throw IllegalStateException("network down")
        return preciseAnswer
    }
}

class AccessCacheTest {
    private val listPods = AccessQuery("list", "", "pods")
    private val deletePods = AccessQuery("delete", "", "pods")
    private val podRules = AccessRules(listOf(ResourceRule(setOf("list"), setOf(""), setOf("pods"))))
    private val time = TestTimeSource()

    @Test
    fun answersFromOneCachedRulesReview() = runTest {
        val reviews = FakeReviews(podRules)
        val cache = AccessCache(reviews, time)
        assertEquals(AccessAnswer.Allowed, cache.answer("shop", listPods))
        assertEquals(AccessAnswer.Denied(MissingPermission(deletePods, "shop")), cache.answer("shop", deletePods))
        assertEquals(1, reviews.rulesCalls)
        assertTrue(reviews.preciseCalls.isEmpty())
    }

    @Test
    fun expiresOnTheMonotonicClockAndIsPerNamespace() = runTest {
        val reviews = FakeReviews(podRules)
        val cache = AccessCache(reviews, time)
        cache.answer("shop", listPods)
        cache.answer("other", listPods)
        assertEquals(2, reviews.rulesCalls)
        time += 5.minutes - 1.seconds
        cache.answer("shop", listPods)
        assertEquals(2, reviews.rulesCalls)
        time += 1.seconds
        cache.answer("shop", listPods)
        assertEquals(3, reviews.rulesCalls)
    }

    @Test
    fun incompleteRulesFallBackToOneCachedPreciseReview() = runTest {
        val reviews = FakeReviews(podRules.copy(incomplete = true)).apply { preciseAnswer = false }
        val cache = AccessCache(reviews, time)
        assertEquals(AccessAnswer.Denied(MissingPermission(deletePods, "shop")), cache.answer("shop", deletePods))
        assertEquals(AccessAnswer.Denied(MissingPermission(deletePods, "shop")), cache.answer("shop", deletePods))
        assertEquals(listOf(deletePods), reviews.preciseCalls)
    }

    @Test
    fun clusterScopeSkipsTheRulesReview() = runTest {
        val reviews = FakeReviews(podRules)
        val cache = AccessCache(reviews, time)
        assertEquals(AccessAnswer.Allowed, cache.answer(null, AccessQuery("list", "", "nodes")))
        assertEquals(0, reviews.rulesCalls)
        assertEquals(1, reviews.preciseCalls.size)
    }

    @Test
    fun aFailingRulesReviewIsUnknownAndCachedBriefly() = runTest {
        val reviews = FakeReviews(podRules).apply { rulesFail = true }
        val cache = AccessCache(reviews, time)
        assertEquals(AccessAnswer.Unknown, cache.answer("shop", listPods))
        assertEquals(AccessAnswer.Unknown, cache.answer("shop", listPods))
        assertEquals(1, reviews.rulesCalls)
        reviews.rulesFail = false
        time += 15.seconds
        assertEquals(AccessAnswer.Allowed, cache.answer("shop", listPods))
        assertEquals(2, reviews.rulesCalls)
    }

    @Test
    fun aFailingPreciseReviewIsUnknownAndCachedBriefly() = runTest {
        val reviews = FakeReviews(podRules.copy(incomplete = true)).apply { preciseFails = true }
        val cache = AccessCache(reviews, time)
        assertEquals(AccessAnswer.Unknown, cache.answer("shop", deletePods))
        assertEquals(AccessAnswer.Unknown, cache.answer("shop", deletePods))
        assertEquals(1, reviews.preciseCalls.size)
        time += 15.seconds
        reviews.preciseFails = false
        assertEquals(AccessAnswer.Allowed, cache.answer("shop", deletePods))
    }

    @Test
    fun theIdentityIsPartOfTheKey() = runTest {
        val reviews = FakeReviews(podRules)
        val cache = AccessCache(reviews, time)
        assertEquals(AccessAnswer.Allowed, cache.answer("shop", listPods))
        reviews.identity = AccessIdentity("bob")
        reviews.rules = AccessRules(emptyList())
        assertTrue(cache.answer("shop", listPods) is AccessAnswer.Denied)
        assertEquals(2, reviews.rulesCalls)
    }

    @Test
    fun invalidateAfterA403AndOnCredentialChange() = runTest {
        val reviews = FakeReviews(podRules)
        val cache = AccessCache(reviews, time)
        cache.answer("shop", listPods)
        cache.invalidate("shop")
        cache.answer("shop", listPods)
        assertEquals(2, reviews.rulesCalls)
        cache.invalidateAll()
        cache.answer("shop", listPods)
        assertEquals(3, reviews.rulesCalls)
    }

    @Test
    fun concurrentQuestionsShareOneRulesReview() = runTest {
        val gate = CompletableDeferred<Unit>()
        val reviews = FakeReviews(podRules).apply { this.gate = gate }
        val cache = AccessCache(reviews, time)
        val answers = withContext(Dispatchers.Default) {
            val pending = (1..100).map { index -> async { cache.answer("shop", if (index % 2 == 0) listPods else deletePods) } }
            gate.complete(Unit)
            pending.awaitAll()
        }
        assertEquals(1, reviews.rulesCalls)
        assertEquals(50, answers.count { it == AccessAnswer.Allowed })
        assertEquals(50, answers.count { it is AccessAnswer.Denied })
    }
}

class CheckAccessTest {
    @Test
    fun asksTheClusterCache() = runTest {
        val reviews = FakeReviews(AccessRules(listOf(ResourceRule(setOf("list"), setOf(""), setOf("pods")))))
        val check = CheckAccess(AccessCache(reviews, TestTimeSource()))
        assertEquals(AccessAnswer.Allowed, check("shop", AccessQuery("list", "", "pods")))
        assertTrue(check("shop", AccessQuery("delete", "", "pods")) is AccessAnswer.Denied)
    }
}

class InvalidateAccessTest {
    @Test
    fun aRuntime403MakesTheNextQuestionAskTheServer() = runTest {
        val reviews = FakeReviews(AccessRules(listOf(ResourceRule(setOf("list"), setOf(""), setOf("pods")))))
        val cache = AccessCache(reviews, TestTimeSource())
        val check = CheckAccess(cache)
        check("shop", AccessQuery("list", "", "pods"))
        InvalidateAccess(cache)("shop")
        check("shop", AccessQuery("list", "", "pods"))
        assertEquals(2, reviews.rulesCalls)
    }
}
