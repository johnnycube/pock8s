package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamePage
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SearchPolicy
import io.github.johnnycube.pock8s.domain.port.NameIndexPort
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlin.time.Duration

/**
 * A cluster's names as the search reads them. [objects] is everything the cluster holds; [names] pages and refuses like
 * an API server: one page of `limit`, the rest reported as remaining, `Forbidden` when [decide] says no, `UnknownKind`
 * for a kind the server does not serve ([unserved]). [requests] records every list.
 */
class FakeNameIndexPort : NameIndexPort {
    data class Request(val kind: GroupKind, val namespace: String?, val limit: Int)

    val objects: MutableList<ObjectRef> = mutableListOf()

    /** What the session's running lists hold. */
    val cache: MutableList<ObjectRef> = mutableListOf()

    val failures: MutableMap<GroupKind, KubeFailure> = mutableMapOf()
    val delays: MutableMap<GroupKind, Duration> = mutableMapOf()
    val unserved: MutableSet<GroupKind> = mutableSetOf()

    /** Lists that never answer. */
    var silent: Boolean = false

    var decide: (namespace: String?, query: AccessQuery) -> Boolean = { _, _ -> true }

    val requests: MutableList<Request> = mutableListOf()
    var cacheReads: Int = 0
        private set

    override fun cached(kinds: Set<GroupKind>): List<ObjectRef> {
        cacheReads++
        return cache.filter { it.kind in kinds }
    }

    override suspend fun names(kind: GroupKind, namespace: String?, limit: Int): Outcome<NamePage> {
        requests += Request(kind, namespace, limit)
        if (silent) awaitCancellation()
        delays[kind]?.let { delay(it) }
        if (kind in unserved || kind !in SearchPolicy.DEFAULT_KINDS) return Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
        failures[kind]?.let { return Outcome.Failure(it) }
        val query = AccessQuery("list", kind.group, SearchPolicy.PLURALS.getValue(kind))
        if (!decide(namespace, query)) return Outcome.Failure(KubeFailure.Forbidden(query, namespace))
        val matching = objects.filter { it.kind == kind && (namespace == null || it.namespace == namespace) }
        val left = (matching.size - limit).coerceAtLeast(0)
        return Outcome.Success(NamePage(matching.take(limit), more = left > 0, remaining = left.toLong().takeIf { it > 0 }))
    }
}
