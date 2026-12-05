package io.github.johnnycube.pock8s.domain.rbac

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException
import kotlin.jvm.JvmInline
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Who the reviews speak for, for example a hash of the credential reference. Part of every cache key, so
 * answers for one credential are never served to another after a switch.
 */
@JvmInline
value class AccessIdentity(val value: String)

/**
 * Access reviews against the API server of the cluster this instance belongs to. Cluster scoped: one
 * instance per cluster session, so no call can mix up clusters.
 */
interface AccessReviewPort {
    /** The identity the next reviews run as. */
    suspend fun identity(): AccessIdentity

    /** One `SelfSubjectRulesReview` for the namespace. */
    suspend fun rules(namespace: String): AccessRules

    /** One `SelfSubjectAccessReview` for a precise question. A null namespace asks about cluster scope. */
    suspend fun canI(namespace: String?, query: AccessQuery): Boolean
}

/**
 * Cluster-scoped cache of permission answers. Lives in the cluster graph and dies with it.
 *
 * - One rules review per identity and namespace, valid for [ttl] on a monotonic clock.
 * - Questions the rules cannot answer go to a precise review, lazily, cached the same way.
 * - A failed review answers [AccessAnswer.Unknown] and is cached for [failureTtl], so a broken
 *   authorizer is not hammered by every menu that opens.
 * - Concurrent questions for the same scope share one review (single flight).
 *
 * The maps are guarded by one [Mutex] that is never held across a network call. Loads hold a per-key
 * mutex instead, and check the cache again once they get it.
 */
class AccessCache(
    private val reviews: AccessReviewPort,
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    private val ttl: Duration = DEFAULT_TTL,
    private val failureTtl: Duration = DEFAULT_FAILURE_TTL,
) {
    private data class Scope(val identity: AccessIdentity, val namespace: String?)

    private data class PreciseKey(val scope: Scope, val query: AccessQuery)

    /** [rules] is null when the review failed. */
    private class RulesEntry(val rules: AccessRules?, val expiresAt: ComparableTimeMark)

    private class PreciseEntry(val answer: AccessAnswer, val expiresAt: ComparableTimeMark)

    private val mutex = Mutex()
    private val rules = HashMap<Scope, RulesEntry>()
    private val precise = HashMap<PreciseKey, PreciseEntry>()
    private val loads = HashMap<Any, Mutex>()

    /** Bumped by every invalidation, so a load that started before it does not store a stale answer. */
    private var generation = 0L

    /**
     * A null [namespace] asks about cluster scope or all namespaces. Those questions always go to a precise
     * review, because a rules review only describes a single namespace.
     */
    suspend fun answer(namespace: String?, query: AccessQuery): AccessAnswer {
        val scope = Scope(reviews.identity(), namespace)
        if (namespace != null) {
            val entry = rulesFor(scope, namespace)
            val rulesAnswer = entry.rules?.check(query, namespace) ?: return AccessAnswer.Unknown
            if (rulesAnswer != AccessAnswer.Unknown) return rulesAnswer
        }
        return preciseFor(PreciseKey(scope, query))
    }

    /** After a 403 at runtime, so the next question asks the server again. */
    suspend fun invalidate(namespace: String?) {
        mutex.withLock {
            generation++
            rules.keys.removeAll { it.namespace == namespace }
            precise.keys.removeAll { it.scope.namespace == namespace }
        }
    }

    /** When the credential of the cluster changes. */
    suspend fun invalidateAll() {
        mutex.withLock {
            generation++
            rules.clear()
            precise.clear()
        }
    }

    private suspend fun rulesFor(scope: Scope, namespace: String): RulesEntry = singleFlight(
        key = scope,
        cached = { rules[scope]?.takeIf { it.expiresAt.hasNotPassedNow() } },
        load = {
            val loaded = attempt { reviews.rules(namespace) }
            RulesEntry(loaded, timeSource.markNow() + if (loaded == null) failureTtl else ttl)
        },
        store = { rules[scope] = it },
    )

    private suspend fun preciseFor(key: PreciseKey): AccessAnswer = singleFlight(
        key = key,
        cached = { precise[key]?.takeIf { it.expiresAt.hasNotPassedNow() } },
        load = {
            val allowed = attempt { reviews.canI(key.scope.namespace, key.query) }
            val answer = when (allowed) {
                null -> AccessAnswer.Unknown
                true -> AccessAnswer.Allowed
                false -> AccessAnswer.Denied(MissingPermission(key.query, key.scope.namespace))
            }
            PreciseEntry(answer, timeSource.markNow() + if (allowed == null) failureTtl else ttl)
        },
        store = { precise[key] = it },
    ).answer

    private suspend fun <T : Any> singleFlight(key: Any, cached: () -> T?, load: suspend () -> T, store: (T) -> Unit): T {
        mutex.withLock { cached() }?.let { return it }
        val lock = mutex.withLock { loads.getOrPut(key) { Mutex() } }
        return lock.withLock {
            mutex.withLock { cached() }?.let { return@withLock it }
            val startedIn = mutex.withLock { generation }
            val value = load()
            mutex.withLock {
                if (generation == startedIn) store(value)
                if (loads[key] === lock) loads.remove(key)
            }
            value
        }
    }

    /** Null when the review failed. Cancellation is never swallowed. */
    private suspend fun <T : Any> attempt(review: suspend () -> T): T? = try {
        review()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }

    companion object {
        val DEFAULT_TTL: Duration = 5.minutes
        val DEFAULT_FAILURE_TTL: Duration = 15.seconds
    }
}

/** Answers one permission question for the UI. Stateless; the cluster's [AccessCache] holds the state. */
class CheckAccess(private val cache: AccessCache) {
    suspend operator fun invoke(namespace: String?, query: AccessQuery): AccessAnswer = cache.answer(namespace, query)
}

/** Forgets the cached permissions of a namespace after the server answered 403, so the next check asks again. */
class InvalidateAccess(private val cache: AccessCache) {
    suspend operator fun invoke(namespace: String?) = cache.invalidate(namespace)
}
