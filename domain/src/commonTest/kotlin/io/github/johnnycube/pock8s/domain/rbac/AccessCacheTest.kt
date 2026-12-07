package io.github.johnnycube.pock8s.domain.rbac

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailureException
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

private class FakeReviews(var rules: AccessRules) : AccessReviewPort {
    var identity = AccessIdentity("alice")
    var rulesCalls = 0
    val preciseCalls = mutableListOf<AccessQuery>()
    var preciseAnswer = true
    var rulesFail = false
    var failure: Exception? = null
    var preciseFails = false

    /** When set, every rules review waits for it, so a test can pile up concurrent callers. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun identity(): AccessIdentity = identity

    override suspend fun rules(namespace: String): AccessRules {
        rulesCalls++
        gate?.await()
        if (rulesFail) throw IllegalStateException("network down")
        failure?.let { throw it }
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
    fun aDenialWithoutANamespaceForgetsEveryNamespace() = runTest {
        val reviews = FakeReviews(podRules)
        val cache = AccessCache(reviews, time)
        cache.answer("shop", listPods)
        cache.answer("payments", listPods)
        // A cluster-scoped kind or a list across all namespaces was denied: every namespace's rules had covered it.
        cache.invalidate(null)
        cache.answer("shop", listPods)
        cache.answer("payments", listPods)
        assertEquals(4, reviews.rulesCalls)
    }

    @Test
    fun everyInvalidationIsAnnounced() = runTest {
        val cache = AccessCache(FakeReviews(podRules), time)
        val before = cache.invalidations.value
        cache.invalidate("shop")
        cache.invalidateAll()
        assertEquals(before + 2, cache.invalidations.value)
    }

    @Test
    fun theWholeReviewComesFromTheSameCacheEntryAndKeepsItsFailure() = runTest {
        val reviews = FakeReviews(podRules)
        val cache = AccessCache(reviews, time)
        cache.answer("shop", listPods)
        assertEquals(Outcome.Success(podRules), cache.rules("shop"))
        assertEquals(1, reviews.rulesCalls)

        reviews.failure = KubeFailureException(KubeFailure.Timeout)
        assertEquals(Outcome.Failure(KubeFailure.Timeout), cache.rules("payments"))
        reviews.failure = IllegalStateException("boom")
        time += AccessCache.DEFAULT_FAILURE_TTL
        assertIs<KubeFailure.Unexpected>(cache.rules("payments").failureOrNull())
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

    /** A lock an admin has lifted must not stay for five minutes: a "no" is believed for one. */
    @Test
    fun aDenialIsAskedAgainAfterAMinuteAndAGrantAfterFive() = runTest {
        val reviews = FakeReviews(podRules)
        val cache = AccessCache(reviews, time)
        assertIs<AccessAnswer.Denied>(cache.answer("shop", deletePods))
        time += 59.seconds
        assertIs<AccessAnswer.Denied>(cache.answer("shop", deletePods))
        assertEquals(1, reviews.rulesCalls)

        reviews.rules = AccessRules(listOf(ResourceRule(setOf("list", "delete"), setOf(""), setOf("pods"))))
        time += 2.seconds
        assertEquals(AccessAnswer.Allowed, cache.answer("shop", listPods), "a grant of the same review is still good")
        assertEquals(1, reviews.rulesCalls)
        assertEquals(AccessAnswer.Allowed, cache.answer("shop", deletePods), "the denial was due")
        assertEquals(2, reviews.rulesCalls)

        time += 4.minutes
        assertEquals(AccessAnswer.Allowed, cache.answer("shop", deletePods))
        assertEquals(2, reviews.rulesCalls)
        time += 2.minutes
        cache.answer("shop", deletePods)
        assertEquals(3, reviews.rulesCalls)
    }

    @Test
    fun aPreciseDenialIsAskedAgainAfterAMinute() = runTest {
        val reviews = FakeReviews(podRules).apply { preciseAnswer = false }
        val cache = AccessCache(reviews, time)
        val listNodes = AccessQuery("list", "", "nodes")
        assertIs<AccessAnswer.Denied>(cache.answer(null, listNodes))
        time += 59.seconds
        cache.answer(null, listNodes)
        assertEquals(1, reviews.preciseCalls.size)
        reviews.preciseAnswer = true
        time += 2.seconds
        assertEquals(AccessAnswer.Allowed, cache.answer(null, listNodes))
        assertEquals(2, reviews.preciseCalls.size)
    }

    /** The generation guard: a review that was on its way when the cache was invalidated must not be stored. */
    @Test
    fun anAnswerLoadedAcrossAnInvalidationIsNotKept() = runTest {
        val gate = CompletableDeferred<Unit>()
        val reviews = FakeReviews(AccessRules(emptyList())).apply { this.gate = gate }
        val cache = AccessCache(reviews, time)
        val early = async { cache.answer("shop", listPods) }
        advanceUntilIdle()
        assertEquals(1, reviews.rulesCalls, "the review is on its way")
        // A 403 elsewhere invalidates while it is: what this review says is older than that.
        cache.invalidate("shop")
        gate.complete(Unit)
        assertIs<AccessAnswer.Denied>(early.await(), "the caller gets what its review said")
        reviews.rules = podRules
        assertEquals(AccessAnswer.Allowed, cache.answer("shop", listPods), "but the cache did not keep it")
        assertEquals(2, reviews.rulesCalls)
    }

    @Test
    fun aGrantByNameAsksNoReviewThatWouldSayNo() = runTest {
        val byName = AccessRules(listOf(ResourceRule(setOf("get"), setOf(""), setOf("pods/log"), resourceNames = setOf("db-0"))))
        val reviews = FakeReviews(byName).apply { preciseAnswer = false }
        val cache = AccessCache(reviews, time)
        assertEquals(AccessAnswer.Unknown, cache.answer("shop", ActionPermissions.logs(ObjectRef(GroupKind.DEPLOYMENT, "shop", "db"))))
        assertEquals(AccessAnswer.Allowed, cache.answer("shop", ActionPermissions.logs(ObjectRef(GroupKind.POD, "shop", "db-0"))))
        assertIs<AccessAnswer.Denied>(cache.answer("shop", ActionPermissions.logs(ObjectRef(GroupKind.POD, "shop", "web-1"))))
        assertTrue(reviews.preciseCalls.isEmpty())
    }

    @Test
    fun holdsADenialOnlyWhileItIsCachedAndAsksNothingForIt() = runTest {
        val reviews = FakeReviews(podRules)
        val cache = AccessCache(reviews, time)
        assertFalse(cache.holdsDenial("shop", deletePods), "nothing cached, nothing asked")
        assertEquals(0, reviews.rulesCalls)
        cache.answer("shop", listPods)
        assertTrue(cache.holdsDenial("shop", deletePods))
        assertFalse(cache.holdsDenial("shop", listPods))
        assertFalse(cache.holdsDenial("other", deletePods))
        cache.invalidate("shop")
        assertFalse(cache.holdsDenial("shop", deletePods))
        assertEquals(1, reviews.rulesCalls)
    }
}
