package io.github.johnnycube.pock8s.domain.rbac

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailureException
import io.github.johnnycube.pock8s.domain.model.Outcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

/** Who the API server says the credential is, as `kubectl auth whoami` shows it. The server's text. */
data class AccessSubject(val username: String, val groups: List<String> = emptyList())

/**
 * Access reviews against the API server of the cluster this instance belongs to. Cluster scoped: one
 * instance per cluster session, so no call can mix up clusters.
 */
interface AccessReviewPort {
    /** The identity the next reviews run as. */
    suspend fun identity(): AccessIdentity

    /** The user and groups behind [identity], for My Access. Null when the server cannot say; never throws. */
    suspend fun subject(): AccessSubject? = null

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
 * - A denial is believed for [denialTtl] only: an admin who grants a permission is the common case, and nothing tells
 *   the app, so a "no" older than that is asked again. A grant that was taken away shows as a 403, which invalidates.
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
    val ttl: Duration = DEFAULT_TTL,
    val denialTtl: Duration = DEFAULT_DENIAL_TTL,
    val failureTtl: Duration = DEFAULT_FAILURE_TTL,
) {
    private data class Scope(val identity: AccessIdentity, val namespace: String?)

    private data class PreciseKey(val scope: Scope, val query: AccessQuery)

    /** [rules] is null when the review failed; [failure] says why. */
    private class RulesEntry(
        val rules: AccessRules?,
        val failure: KubeFailure?,
        val loadedAt: ComparableTimeMark,
        val expiresAt: ComparableTimeMark,
    ) {
        fun usable(maxAge: Duration): Boolean = expiresAt.hasNotPassedNow() && loadedAt.elapsedNow() <= maxAge
    }

    private class PreciseEntry(val answer: AccessAnswer, val expiresAt: ComparableTimeMark)

    private val mutex = Mutex()
    private val rules = HashMap<Scope, RulesEntry>()
    private val precise = HashMap<PreciseKey, PreciseEntry>()
    private val loads = HashMap<Any, Mutex>()

    /** Bumped by every invalidation, so a load that started before it does not store a stale answer. */
    private val generation = MutableStateFlow(0L)

    /**
     * Moves with every invalidation. What was derived from the rules (the kind picker's counter row, My Access)
     * observes it and asks again, so a 403 at runtime corrects the screens that showed the stale answer.
     */
    val invalidations: StateFlow<Long> = generation.asStateFlow()

    /**
     * A null [namespace] asks about cluster scope or all namespaces. Those questions always go to a precise
     * review, because a rules review only describes a single namespace.
     */
    suspend fun answer(namespace: String?, query: AccessQuery): AccessAnswer = when (val answer = answerOf(namespace, query)) {
        // The command an admin checks the denial with asks for this subject; the entries are keyed by its identity.
        is AccessAnswer.Denied -> AccessAnswer.Denied(answer.missing.copy(subject = reviews.subject()))
        AccessAnswer.Allowed, AccessAnswer.Unknown -> answer
    }

    private suspend fun answerOf(namespace: String?, query: AccessQuery): AccessAnswer {
        val scope = Scope(reviews.identity(), namespace)
        if (namespace != null) {
            var entry = rulesFor(scope, namespace)
            var rulesAnswer = entry.rules?.check(query, namespace) ?: return AccessAnswer.Unknown
            if (rulesAnswer is AccessAnswer.Denied && !entry.usable(denialTtl)) {
                entry = rulesFor(scope, namespace, maxAge = denialTtl)
                rulesAnswer = entry.rules?.check(query, namespace) ?: return AccessAnswer.Unknown
            }
            if (rulesAnswer != AccessAnswer.Unknown) return rulesAnswer
            // A grant by name for objects whose names are not known: a review without a name would say no, wrongly.
            if (entry.rules?.grantsSomeName(query) == true) return AccessAnswer.Unknown
        }
        return preciseFor(PreciseKey(scope, query))
    }

    /**
     * True when the cache holds a denial of [query] right now. Asks nothing. A call that then succeeds proves the
     * cache wrong, and its caller invalidates.
     */
    suspend fun holdsDenial(namespace: String?, query: AccessQuery): Boolean {
        val scope = Scope(reviews.identity(), namespace)
        return mutex.withLock {
            val byRules = namespace?.let { rules[scope]?.rules?.check(query, it) }
            byRules is AccessAnswer.Denied || precise[PreciseKey(scope, query)]?.answer is AccessAnswer.Denied
        }
    }

    /**
     * The whole rules review of [namespace], from the same cache entry [answer] uses, so the kind picker, the action
     * checks and My Access share one review per namespace. A failed review is a failure here, not "unknown".
     */
    suspend fun rules(namespace: String, maxAge: Duration = ttl): Outcome<AccessRules> {
        val entry = rulesFor(Scope(reviews.identity(), namespace), namespace, maxAge)
        return entry.rules?.let { Outcome.Success(it) } ?: Outcome.Failure(entry.failure ?: KubeFailure.Unexpected("rules review failed"))
    }

    /**
     * After a 403 at runtime, so the next question asks the server again. A denial without a namespace (a
     * cluster-scoped kind, or a list across all namespaces) forgets everything: the rules of every namespace had
     * claimed to cover it.
     */
    suspend fun invalidate(namespace: String?) {
        if (namespace == null) return invalidateAll()
        mutex.withLock {
            rules.keys.removeAll { it.namespace == namespace }
            precise.keys.removeAll { it.scope.namespace == namespace }
            generation.value++
        }
    }

    /** When the credential of the cluster changes. */
    suspend fun invalidateAll() {
        mutex.withLock {
            rules.clear()
            precise.clear()
            generation.value++
        }
    }

    private suspend fun rulesFor(scope: Scope, namespace: String, maxAge: Duration = ttl): RulesEntry = singleFlight(
        key = scope,
        cached = { rules[scope]?.takeIf { it.usable(maxAge) } },
        load = {
            var failure: KubeFailure? = null
            val loaded = attempt({ failure = it }) { reviews.rules(namespace) }
            val now = timeSource.markNow()
            RulesEntry(loaded, failure, now, now + if (loaded == null) failureTtl else ttl)
        },
        store = {
            rules.values.removeAll { old -> old.expiresAt.hasPassedNow() }
            rules[scope] = it
        },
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
            val lives = when (allowed) {
                null -> failureTtl
                true -> ttl
                false -> denialTtl
            }
            PreciseEntry(answer, timeSource.markNow() + lives)
        },
        store = {
            // Nothing else ever removes an answer nobody asks for again.
            precise.values.removeAll { old -> old.expiresAt.hasPassedNow() }
            precise[key] = it
        },
    ).answer

    private suspend fun <T : Any> singleFlight(key: Any, cached: () -> T?, load: suspend () -> T, store: (T) -> Unit): T {
        mutex.withLock { cached() }?.let { return it }
        val lock = mutex.withLock { loads.getOrPut(key) { Mutex() } }
        return lock.withLock {
            mutex.withLock { cached() }?.let { return@withLock it }
            val startedIn = mutex.withLock { generation.value }
            val value = load()
            mutex.withLock {
                if (generation.value == startedIn) store(value)
                if (loads[key] === lock) loads.remove(key)
            }
            value
        }
    }

    /** Null when the review failed, with the reason in [onFailure]. Cancellation is never swallowed. */
    private suspend fun <T : Any> attempt(onFailure: (KubeFailure) -> Unit = {}, review: suspend () -> T): T? = try {
        review()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        onFailure((error as? KubeFailureException)?.failure ?: KubeFailure.Unexpected("access review failed: ${error::class.simpleName}"))
        null
    }

    companion object {
        val DEFAULT_TTL: Duration = 5.minutes
        val DEFAULT_DENIAL_TTL: Duration = 60.seconds
        val DEFAULT_FAILURE_TTL: Duration = 15.seconds
    }
}
