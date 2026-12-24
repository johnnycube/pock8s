package io.github.johnnycube.pock8s.data.kube

import app.cash.turbine.test
import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.KubeClientImplementation
import io.github.johnnycube.kubekmp.client.RawResponse
import io.github.johnnycube.kubekmp.client.ReviewResource
import io.github.johnnycube.kubekmp.core.CredentialProblem
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeClientClosedException
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeFenceRefusedException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.TimeoutPhase
import io.github.johnnycube.kubekmp.core.TlsProblem
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.core.UnauthenticatedReason
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KindsState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListQuery
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.MAX_SERVER_TEXT
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.SessionRevisions
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.rbac.AccessIdentity
import io.github.johnnycube.pock8s.domain.rbac.AccessListing
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.rbac.NonResourceRule
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveResourceList
import io.github.johnnycube.pock8s.domain.usecase.resource.ResolveKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val CORE = """
{"kind":"APIGroupDiscoveryList","apiVersion":"apidiscovery.k8s.io/v2","items":[
  {"metadata":{},"versions":[{"version":"v1","resources":[
    {"resource":"pods","responseKind":{"group":"","version":"","kind":"Pod"},"scope":"Namespaced","singularResource":"pod",
     "verbs":["get","list","watch"],"shortNames":["po"],"subresources":[{"subresource":"log","verbs":["get"]}]},
    {"resource":"secrets","responseKind":{"kind":"Secret"},"scope":"Namespaced","singularResource":"secret","verbs":["get","list","watch"]},
    {"resource":"events","responseKind":{"kind":"Event"},"scope":"Namespaced","singularResource":"event","verbs":["get","list","watch"]}
  ]}]}
]}
"""

private const val GROUPS = """
{"kind":"APIGroupDiscoveryList","apiVersion":"apidiscovery.k8s.io/v2","items":[
  {"metadata":{"name":"apps"},"versions":[{"version":"v1","resources":[
    {"resource":"deployments","responseKind":{"kind":"Deployment"},"scope":"Namespaced","singularResource":"deployment",
     "verbs":["get","list","watch"],"subresources":[{"subresource":"scale","verbs":["get"]}]}
  ]}]}
]}
"""

private const val RULES = """
{"apiVersion":"authorization.k8s.io/v1","kind":"SelfSubjectRulesReview","status":{"incomplete":false,"resourceRules":[
  {"verbs":["get","list","watch"],"apiGroups":[""],"resources":["pods","pods/log","events"]}
]}}
"""

private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

private fun raw(text: String) = RawResponse(200, "application/json", text.trimIndent().encodeToByteArray())

/** In memory, keeping what a store keeps: body and ETag per cluster and path. */
private class MemoryDocumentCache : ApiDocumentCache {
    val entries = mutableMapOf<Pair<ClusterId, String>, ApiDocument>()

    override suspend fun get(cluster: ClusterId, path: String): ApiDocument? = entries[cluster to path]

    override suspend fun put(cluster: ClusterId, path: String, etag: String?, body: ByteArray) {
        entries[cluster to path] = ApiDocument(etag, body)
    }
}

/** Answers the self-subject reviews (kube-kmp's `review`, the only POST a read client sends) like an API server. */
@OptIn(KubeClientImplementation::class)
private class ReviewingClient(fake: FakeKubeClient, val answer: (ReviewResource) -> KubeObject) : KubeClient by fake {
    val reviews = mutableListOf<KubeObject>()

    /** Which review each was. */
    val asked = mutableListOf<ReviewResource>()

    /** Thrown by the next review, then cleared. */
    var failNext: Throwable? = null

    override suspend fun review(resource: ReviewResource, body: KubeObject): KubeObject {
        failNext?.let {
            failNext = null
            throw it
        }
        reviews += body
        asked += resource
        return answer(resource)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ClusterPortsTest {
    private val cluster = ClusterId("lab")

    private fun TestScope.session(client: KubeClient, cache: ApiDocumentCache = ApiDocumentCache.None): KubeClusterSession {
        val scope = CoroutineScope(backgroundScope.coroutineContext)
        return KubeClusterSession(
            cluster,
            ClientHolder { client },
            cache,
            TestTime(),
            AuthContext.None,
            scope,
            KubeWriteChannels.forTests(TestWriteAuthority().guard),
            timeSource = testScheduler.timeSource,
            masking = KubeFixtures.editMasking(),
        )
    }

    private fun FakeKubeClient.serveDiscovery() {
        setRaw("/api", raw(CORE))
        setRaw("/apis", raw(GROUPS))
    }

    @Test
    fun discoveryBecomesACatalogAndIsServedFromTheCacheNextTime() = runTest {
        val cache = MemoryDocumentCache()
        val client = FakeKubeClient().apply { serveDiscovery() }
        val ready = session(client, cache).discovery.catalog().first { it is DiscoveryState.Ready }
        val catalog = assertIs<DiscoveryState.Ready>(ready).catalog
        assertEquals(listOf("pods", "secrets", "events", "deployments"), catalog.types.map { it.plural })
        assertEquals(setOf("scale"), catalog.find(GroupKind("apps", "Deployment"))?.subresources)
        assertTrue(cache.entries.keys.map { it.second }.containsAll(listOf("/api", "/apis")))

        // Offline next time: the stored catalog is shown and a failed refresh does not replace it.
        val offline = FakeKubeClient().apply { failNext(Verb.GET_RAW, KubeFixtures.unreachable()) }
        val stored = session(offline, cache).discovery.catalog().first { it !is DiscoveryState.Loading }
        assertEquals(catalog, assertIs<DiscoveryState.Ready>(stored).catalog)
    }

    @Test
    fun discoveryWithoutCacheOrNetworkFails() = runTest {
        val client = FakeKubeClient().apply { failNext(Verb.GET_RAW, KubeFixtures.unreachable()) }
        val state = session(client).discovery.catalog().first { it !is DiscoveryState.Loading }
        assertEquals(DiscoveryState.Failed(KubeFailure.Unreachable()), state)
    }

    /** Review finding M19: a Retry collects the catalog again, and that must reach the server. */
    @Test
    fun aFailedDiscoveryIsAskedAgainByANewCollection() = runTest {
        val client = FakeKubeClient().apply {
            serveDiscovery()
            repeat(2) { failNext(Verb.GET_RAW, KubeFixtures.unreachable()) }
        }
        val discovery = session(client).discovery
        val first = seen(discovery.catalog())
        assertEquals(DiscoveryState.Failed(KubeFailure.Unreachable()), first.last())
        val asked = client.calls.size
        advanceTimeBy(10.minutes)
        assertEquals(asked, client.calls.size, "nothing asks again by itself")

        // Still offline: the new collection waits for its own answer, and one that is there sees no change.
        val again = seen(discovery.catalog())
        assertEquals(listOf(DiscoveryState.Loading, DiscoveryState.Failed(KubeFailure.Unreachable())), again)
        assertEquals(2, first.size, "$first")

        // Back online: two screens that ask at the same time share one answer, and every collector gets the catalog.
        val before = client.calls.size
        val two = List(2) { mutableListOf<DiscoveryState>() }
        for (states in two) backgroundScope.launch { discovery.catalog().toList(states) }
        runCurrent()
        for (states in two + listOf(first, again)) assertIs<DiscoveryState.Ready>(states.last(), "$states")
        assertTrue(two.all { states -> states.none { it is DiscoveryState.Failed } }, "$two")
        assertEquals(listOf("/api", "/apis"), client.calls.drop(before).map { it.path })

        // A catalog that is there is not asked for again.
        seen(discovery.catalog())
        assertEquals(before + 2, client.calls.size)
    }

    /**
     * An action asks for the kinds several times, one after the other. They take over a failure that is a moment old and do
     * not each wait for an attempt of their own (review DW-3); an older one is asked again, for a Retry that ends here.
     */
    @Test
    fun oneShotReadersInARowShareAFailedDiscovery() = runTest {
        val client = FakeKubeClient().apply {
            serveDiscovery()
            repeat(4) { failNext(Verb.GET_RAW, KubeFixtures.unreachable()) }
        }
        val session = session(client)
        val web = ObjectRef(GroupKind("", "Pod"), "team-a", "web-1")
        val resolve = ResolveKind(sessionsOf(session))
        val failed = Outcome.Failure(KubeFailure.Unreachable())
        assertEquals(failed, resolve(cluster, "po"))
        val asked = client.calls.size
        repeat(3) { assertEquals(failed, resolve(cluster, "po")) }
        assertEquals(failed, session.resources.scaleSelector(web))
        assertEquals(asked, client.calls.size, "answered from the failure that was just there")

        // A screen that collects the catalog, its Retry, asks at once.
        assertEquals(DiscoveryState.Failed(KubeFailure.Unreachable()), seen(session.discovery.catalog()).last())
        assertEquals(2 * asked, client.calls.size)

        assertEquals(ObjectState.Failed(KubeFailure.Unreachable()), seen(session.resources.observe(web)).last())
        assertEquals(3 * asked, client.calls.size)

        advanceTimeBy(4.seconds)
        assertEquals(failed, resolve(cluster, "po"))
        assertEquals(4 * asked, client.calls.size, "an old failure is asked again, once")
        advanceTimeBy(4.seconds)
        assertIs<Outcome.Success<ResourceType>>(resolve(cluster, "po"))
    }

    /** A login or an unlock cures a failure within the moment, so only a lost connection is taken over. */
    @Test
    fun aOneShotReaderAfterAnUnlockAsksAgainAtOnce() = runTest {
        val client = FakeKubeClient().apply {
            serveDiscovery()
            failNext(Verb.GET_RAW, KubeException.Unauthenticated(UnauthenticatedReason.CREDENTIALS_UNAVAILABLE))
        }
        val resolve = ResolveKind(sessionsOf(session(client)))
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), resolve(cluster, "po"))
        assertIs<Outcome.Success<ResourceType>>(resolve(cluster, "po"))
    }

    /** The described list collects discovery twice, one inside the other: a failure must not make them chase each other. */
    @Test
    fun aListWhoseDiscoveryFailsSettlesAndItsRetryRecovers() = runTest {
        val client = FakeKubeClient().apply {
            serveDiscovery()
            repeat(3) { failNext(Verb.GET_RAW, KubeFixtures.unreachable()) }
        }
        val session = session(client)
        val list = ObserveResourceList(sessionsOf(session), TestTime())
        val query = ListQuery(GroupKind("", "Pod"), NamespaceScope.Named("team-a"))
        fun screen() = session.discovery.catalog().map { it is DiscoveryState.Ready }.distinctUntilChanged()
            .flatMapLatest { list(cluster, query) }
        val first = seen(screen())
        assertEquals(false, assertIs<ListState.Unreachable>(first.last(), "$first").reconnecting)
        advanceTimeBy(10.minutes)
        assertTrue(client.calls.size <= 2, "${client.calls}")

        repeat(2) { seen(screen()) }
        assertIs<ListState.Ready>(seen(screen()).last())
        assertIs<ListState.Ready>(first.last(), "$first")
    }

    /** The document cache is safe to lose (LOW of the 1.0 review): a store that cannot be read or written costs nothing. */
    @Test
    fun aBrokenDocumentCacheDoesNotFailDiscovery() = runTest {
        val client = FakeKubeClient().apply { serveDiscovery() }
        val broken = object : ApiDocumentCache {
            override suspend fun get(cluster: ClusterId, path: String): ApiDocument = error("disk I/O error")

            override suspend fun put(cluster: ClusterId, path: String, etag: String?, body: ByteArray) = error("disk is full")
        }
        val state = session(client, broken).discovery.catalog().first { it !is DiscoveryState.Loading }
        assertEquals(4, assertIs<DiscoveryState.Ready>(state).catalog.types.size)
    }

    private fun <T> TestScope.seen(flow: Flow<T>): MutableList<T> {
        val states = mutableListOf<T>()
        backgroundScope.launch { flow.toList(states) }
        runCurrent()
        return states
    }

    private fun sessionsOf(session: ClusterSession): ClusterSessions = object : ClusterSessions {
        override val live: StateFlow<List<ClusterSession>> = MutableStateFlow(listOf(session))
        override val current: StateFlow<ClusterSession?> = MutableStateFlow(session)
        override val revisions: StateFlow<SessionRevisions> = MutableStateFlow(SessionRevisions())

        override suspend fun open(id: ClusterId): Outcome<ClusterSession> = Outcome.Success(session)

        override suspend fun <T> glance(id: ClusterId, block: suspend (ClusterSession) -> T): Outcome<T> =
            Outcome.Success(block(session))

        override suspend fun dispose(id: ClusterId) = Unit

        override suspend fun renew(ids: Collection<ClusterId>, resolved: Boolean) = Unit

        override suspend fun disposeAll() = Unit

        override suspend fun resume() = Unit
    }

    @Test
    fun rulesDecideWhichKindsSitBehindTheCounterRow() = runTest {
        val fake = FakeKubeClient().apply { serveDiscovery() }
        val client = ReviewingClient(fake) { KubeObject(json(RULES)) }
        val session = session(client)
        val sessions = sessionsOf(session)
        val kinds = ObserveKinds(sessions)(cluster, NamespaceScope.Named("team-a")).first { it is KindsState.Ready } as KindsState.Ready
        assertEquals(listOf("pods", "events"), kinds.listable.map { it.plural })
        assertEquals(listOf("secrets", "deployments"), kinds.restricted.map { it.plural })
        assertTrue(kinds.rulesKnown)
        // One rules review for the namespace, through the session's cache, which first asks once who the session is.
        val kindsAsked = client.reviews.map { (it.raw["kind"] as kotlinx.serialization.json.JsonPrimitive).content }
        assertEquals(listOf("SelfSubjectReview", "SelfSubjectRulesReview"), kindsAsked)
        // Through kube-kmp's review call, the read client's only POST, to the three self-subject review resources (M4-5 A3).
        assertEquals(listOf(ReviewResource.SELF_SUBJECT_REVIEWS, ReviewResource.SELF_SUBJECT_RULES_REVIEWS), client.asked)

        // A failed review means unknown: nothing is hidden, and the server stays the authority.
        client.failNext = KubeFixtures.apiError(403, "Forbidden")
        val unknown = ObserveKinds(sessions)(cluster, NamespaceScope.Named("team-b")).first { it is KindsState.Ready } as KindsState.Ready
        assertEquals(emptyList(), unknown.restricted)
        assertTrue(!unknown.rulesKnown)
    }

    @Test
    fun aRulesReviewKeepsWhatMyAccessLists() = runTest {
        val client = ReviewingClient(FakeKubeClient()) {
            KubeObject(
                json(
                    """
                    {"kind":"SelfSubjectRulesReview","status":{"incomplete":true,
                      "evaluationError":"webhook authorizer does not support user rule resolution",
                      "resourceRules":[{"verbs":["get"],"apiGroups":[""],"resources":["configmaps"],"resourceNames":["app-config"]}],
                      "nonResourceRules":[{"verbs":["get"],"nonResourceURLs":["/healthz","/version"]}]}}
                    """,
                ),
            )
        }
        val rules = session(client).access.rules("shop")
        assertEquals(
            AccessRules(
                rules = listOf(ResourceRule(setOf("get"), setOf(""), setOf("configmaps"), setOf("app-config"))),
                incomplete = true,
                nonResourceRules = listOf(NonResourceRule(setOf("get"), setOf("/healthz", "/version"))),
                evaluationError = "webhook authorizer does not support user rule resolution",
            ),
            rules,
        )
        val listed = AccessListing.of(rules).map { "${it.resource}|${it.nonResourceUrl.orEmpty()}" }
        assertEquals(listOf("|/healthz", "|/version", "configmaps|"), listed)
    }

    @Test
    fun accessReviewsAskTheServerAndThrowTypedFailures() = runTest {
        var allowed = true
        val client = ReviewingClient(FakeKubeClient()) {
            KubeObject(json("""{"kind":"SelfSubjectAccessReview","status":{"allowed":$allowed}}"""))
        }
        val access = session(client).access
        assertTrue(access.canI("team-a", AccessQuery("delete", "apps", "deployments", name = "web")))
        val attributes = client.reviews.single().raw["spec"]!!.jsonObject["resourceAttributes"]!!.jsonObject
        assertEquals(listOf(ReviewResource.SELF_SUBJECT_ACCESS_REVIEWS), client.asked)
        assertEquals("web", (attributes["name"] as kotlinx.serialization.json.JsonPrimitive).content)
        allowed = false
        assertTrue(!access.canI(null, AccessQuery("list", "", "nodes")))
        client.failNext = KubeFixtures.unreachable()
        val failure = assertFailsWith<KubeFailureException> { access.canI(null, AccessQuery("list", "", "nodes")) }
        assertEquals(KubeFailure.Unreachable(), failure.failure)
    }

    /**
     * 0.5 step A4a: a descriptor's call is asked as it is sent. A `status` patch reaches the server's review with its
     * subresource and the object's name; a create with the created kind's plural, its namespace, and no name.
     */
    @Test
    fun aDescriptorsCallIsReviewedWithItsSubresourceAndTargetPlural() = runTest {
        val client = ReviewingClient(FakeKubeClient()) {
            KubeObject(json("""{"kind":"SelfSubjectAccessReview","status":{"allowed":true}}"""))
        }
        val access = session(client).access
        val certificates =
            ResourceType(Fixtures.gvk("cert-manager.io", "v1", "Certificate"), "certificates", namespaced = true, verbs = emptySet())
        val backups = ResourceType(Fixtures.gvk("postgresql.cnpg.io", "v1", "Backup"), "backups", namespaced = true, verbs = emptySet())
        val renew = ActionRequest(
            ActionVerb.PATCH,
            certificates.groupKind,
            "team-a",
            listOf("web-tls"),
            subresource = "status",
            patchType = PatchType.MERGE,
            body = "{}",
        )
        val backupNow = ActionRequest(ActionVerb.CREATE, backups.groupKind, "team-a", listOf("db-20261222093000"), body = "{}")
        val calls = listOf(CallPreview.of(renew) to certificates, CallPreview.of(backupNow) to backups)
        for ((call, type) in calls) {
            val permission = ActionPermissions.of(call, type)
            assertTrue(access.canI(permission.namespace, permission.query))
        }
        fun attributes(index: Int) = client.reviews[index].raw["spec"]!!.jsonObject["resourceAttributes"]!!.jsonObject
            .mapValues { (it.value as kotlinx.serialization.json.JsonPrimitive).content }
        assertEquals(
            mapOf(
                "namespace" to "team-a",
                "verb" to "patch",
                "group" to "cert-manager.io",
                "resource" to "certificates",
                "subresource" to "status",
                "name" to "web-tls",
            ),
            attributes(0),
        )
        assertEquals(
            mapOf("namespace" to "team-a", "verb" to "create", "group" to "postgresql.cnpg.io", "resource" to "backups"),
            attributes(1),
        )
    }

    @Test
    fun theIdentityComesFromASelfSubjectReviewAndNeverThrows() = runTest {
        val client = ReviewingClient(FakeKubeClient()) {
            KubeObject(json("""{"status":{"userInfo":{"username":"alice","groups":["ops","system:authenticated"]}}}"""))
        }
        val access = session(client).access
        assertEquals(AccessIdentity("user:alice;groups:ops,system:authenticated"), access.identity())
        assertEquals(AccessSubject("alice", listOf("ops", "system:authenticated")), access.subject())
        assertEquals(1, client.reviews.size, "one SelfSubjectReview answers both")
        val failing = ReviewingClient(FakeKubeClient()) { throw KubeFixtures.apiError(404, "NotFound") }
        assertEquals(AccessIdentity("session:lab"), session(failing).access.identity())
        assertEquals(null, session(failing).access.subject())
    }

    /** One timeout must not leave My Access without a subject until the next lock: only a definite answer is kept. */
    @Test
    fun aSelfSubjectReviewThatFailedIsAskedAgainAndADefiniteNoIsKept() = runTest {
        var reachable = false
        val client = ReviewingClient(FakeKubeClient()) {
            if (!reachable) throw KubeFixtures.unreachable()
            KubeObject(json("""{"status":{"userInfo":{"username":"alice","groups":["ops"]}}}"""))
        }
        val access = session(client).access
        assertEquals(null, access.subject())
        assertEquals(AccessIdentity("session:lab"), access.identity())
        reachable = true
        assertEquals(AccessSubject("alice", listOf("ops")), access.subject())
        assertEquals(AccessIdentity("user:alice;groups:ops"), access.identity())

        for (status in listOf(403 to "Forbidden", 404 to "NotFound")) {
            val refusing = ReviewingClient(FakeKubeClient()) { throw KubeFixtures.apiError(status.first, status.second) }
            val refused = session(refusing).access
            assertEquals(null, refused.subject())
            assertEquals(null, refused.subject())
            assertEquals(1, refusing.reviews.size, "${status.first} is the server's answer and is not asked again")
        }
    }

    @Test
    fun eventsOfOneObjectAreFilteredAndNewestFirst() = runTest {
        val client = FakeKubeClient()
        val events = GroupVersionResource("", "v1", "events")
        client.put(
            events,
            event("a", "web-1", "Scheduled", "Normal", last = "2026-12-05T09:00:00Z"),
            event("b", "web-1", "BackOff", "Warning", last = "2026-12-05T09:30:00Z", count = 7),
            event("c", "web-2", "Pulled", "Normal", last = "2026-12-05T09:45:00Z"),
        )
        val pod = ObjectRef(GroupKind("", "Pod"), "team-a", "web-1")
        session(client).events.watch(NamespaceScope.Named("team-a"), pod).test {
            assertEquals(EventsState.Syncing, awaitItem())
            val ready = assertIs<EventsState.Ready>(awaitItem()).events
            assertEquals(listOf("BackOff", "Scheduled"), ready.map { it.reason })
            assertEquals(EventType.WARNING, ready[0].type)
            assertEquals(7, ready[0].count)
            assertEquals(Instant.parse("2026-12-05T09:30:00Z"), ready[0].lastSeen)
            assertEquals("kubelet", ready[0].source)
            cancelAndIgnoreRemainingEvents()
        }
        val watchOptions = client.calls.first { it.verb == Verb.LIST }.path
        assertTrue("involvedObject.name%3Dweb-1" in watchOptions || "involvedObject.name=web-1" in watchOptions, watchOptions)
    }

    @Test
    fun forbiddenEventsNameTheListPermission() = runTest {
        val client = FakeKubeClient().apply { failNext(Verb.LIST, KubeFixtures.apiError(403, "Forbidden")) }
        session(client).events.watch(NamespaceScope.Named("team-a"), null).test {
            awaitItem()
            assertEquals(EventsState.Forbidden(KubeFailure.Forbidden(AccessQuery("list", "", "events"), "team-a")), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun everyLibraryFailureHasOneDomainFailure() = runTest {
        val subject = RequestSubject("list", "apps", "deployments", "team-a")
        val identity = IdentityId("ops")
        val pin = CaFingerprint("01".repeat(32))
        val oidc = AuthContext(identity = identity, pin = pin)
        val forbidden = KubeFailure.Forbidden(AccessQuery("list", "apps", "deployments"), "team-a")
        assertEquals(forbidden, KubeFailures.of(KubeFixtures.apiError(403), subject))
        assertEquals(KubeFailure.Unauthorized, KubeFailures.of(KubeFixtures.apiError(401)))
        assertEquals(KubeFailure.Server(500, "boom"), KubeFailures.of(KubeFixtures.apiError(500, message = "boom")))
        assertEquals(KubeFailure.Timeout, KubeFailures.of(KubeFixtures.apiError(504, "Timeout")))
        assertEquals(KubeFailure.Timeout, KubeFailures.of(KubeException.Transport(TransportFailure.Timeout(TimeoutPhase.CONNECT))))
        assertEquals(KubeFailure.Unreachable(), KubeFailures.of(KubeFixtures.unreachable()))
        assertEquals(KubeFailure.TlsUntrusted(), KubeFailures.of(KubeException.Transport(TransportFailure.Tls())))
        assertEquals(KubeFailures.OVER_LIMIT, KubeFailures.of(KubeException.Decode("too many values", overLimit = true)))
        assertEquals(
            KubeFailure.CaChanged(pin, CaFingerprint("03".repeat(32))),
            KubeFailures.of(KubeFixtures.caChanged(listOf(KubeFixtures.sha(2), KubeFixtures.sha(3))), auth = oidc),
        )
        val loginRequired = KubeException.Unauthenticated(UnauthenticatedReason.LOGIN_REQUIRED)
        assertEquals(KubeFailure.LoginRequired(identity), KubeFailures.of(loginRequired, auth = oidc))
        val consent = KubeFailure.ConsentRequired(
            identity,
            io.github.johnnycube.pock8s.domain.model.ServerOrigin(
                io.github.johnnycube.pock8s.domain.model.ServerScheme.HTTPS,
                "lab.example.com",
                6443,
            ),
            1,
        )
        assertEquals(consent, KubeFailures.of(loginRequired, auth = oidc.copy(credentialFailure = { consent })))
        val unavailable = KubeException.Unauthenticated(UnauthenticatedReason.CREDENTIALS_UNAVAILABLE)
        assertEquals(KubeFailure.VaultLocked, KubeFailures.of(unavailable))
        assertEquals(KubeFailure.SessionClosed, KubeFailures.of(KubeFailureException(KubeFailure.SessionClosed)))
        // kube-kmp's typed faults: a closed client is the session's end, a fence refusal a fault of the library.
        assertEquals(KubeFailure.SessionClosed, KubeFailures.of(KubeClientClosedException(maybeSent = false)))
        assertEquals(KubeFailure.SessionClosed, KubeFailures.of(KubeClientClosedException(maybeSent = true)))
        assertEquals(KubeFailures.FENCE_REFUSED, KubeFailures.of(KubeFenceRefusedException()))
        assertNull(KubeFailures.presentedCa(emptyList()))

        // kube-kmp 0.5.0 sends a write once: the API server's own 401, after which the source renewed the credentials, is
        // a renewed sign-in to confirm again; without a renewal it stays a rejected credential. A 429 keeps its wait.
        val credential = KubeFixtures.apiError(401, "Unauthorized", "Unauthorized")
        val renewed = KubeException.Unauthenticated(UnauthenticatedReason.REJECTED, "Unauthorized", credential, credentialsRenewed = true)
        assertEquals(KubeFailure.SignInRenewed, KubeFailures.of(renewed))
        val kept = KubeException.Unauthenticated(UnauthenticatedReason.REJECTED, "Unauthorized", credential, credentialsRenewed = false)
        assertEquals(KubeFailure.Unauthorized, KubeFailures.of(kept))
        val throttled = KubeFixtures.apiError(429, "TooManyRequests", "Too many requests, please try again later.")
        assertEquals(KubeFailure.TooManyRequests(null), KubeFailures.of(throttled))
        assertEquals(KubeFailure.TooManyRequests(7), KubeFailures.of(KubeException.Api(throttled.status, 7)))
        // A wait is named only from 1 s to an hour (B1 review): a longer one, or none that could be read, is "later".
        assertEquals(KubeFailure.TooManyRequests(3600), KubeFailures.of(KubeException.Api(throttled.status, 3600)))
        for (wait in listOf(3601L, 86_400L * 365, 0L, -5L)) {
            assertEquals(KubeFailure.TooManyRequests(null), KubeFailures.of(KubeException.Api(throttled.status, wait)), "$wait")
        }
    }

    /** Review finding: every IllegalStateException used to read as a closed session, so a bug of the app hid behind it. */
    @Test
    fun onlyAClosedClientIsAClosedSession() = runTest {
        val bug = IllegalStateException("the app is broken")
        assertIs<KubeFailure.Unexpected>(KubeFailures.of(bug))
        assertEquals(KubeFailure.SessionClosed, KubeFailures.of(KubeClientClosedException(maybeSent = false)))
        // An engine that closed under the call of a disposed session says it untyped.
        assertEquals(KubeFailure.SessionClosed, KubeFailures.of(bug, auth = AuthContext(sessionClosed = { true })))
    }

    /** M16: a server that answers an error with a megabyte of text. */
    @Test
    fun aServersMessageIsCut() = runTest {
        val failure = assertIs<KubeFailure.Server>(KubeFailures.of(KubeFixtures.apiError(500, message = "x".repeat(1_000_000))))
        assertEquals(MAX_SERVER_TEXT, failure.message?.length)
        assertTrue(failure.message!!.endsWith("\u2026"))
    }

    /** H2: a handshake fails the same way when the client's own key does not sign; that is no doubt about the server. */
    @Test
    fun aFailedHandshakeAsksTheClientKeyFirst() = runTest {
        val tls = KubeException.Transport(TransportFailure.Tls())
        var asked = 0
        val auth = AuthContext(clientKeyFailure = {
            asked++
            KubeFailure.ClientKeyNeedsAuthentication
        })
        assertEquals(KubeFailure.ClientKeyNeedsAuthentication, KubeFailures.of(tls, auth = auth))
        assertEquals(KubeFailure.TlsUntrusted(), KubeFailures.of(tls, auth = AuthContext(clientKeyFailure = { null })))
        assertEquals(KubeFailure.Unreachable(), KubeFailures.of(KubeFixtures.unreachable(), auth = auth))
        // A named reason is about the server's certificate: the key has no part in it, and is not asked.
        for (reason in TlsProblem.entries - TlsProblem.UNKNOWN) {
            val refused = KubeException.Transport(TransportFailure.Tls(reason))
            assertEquals(KubeFailure.TlsUntrusted(), KubeFailures.of(refused, auth = auth), "$reason")
        }
        assertEquals(1, asked)
    }

    /** What is wrong with the credentials is read from kube-kmp's code, and the source's own record says it more closely. */
    @Test
    fun missingCredentialsAreToldByTheirProblem() = runTest {
        fun unavailable(problem: CredentialProblem, cause: Throwable? = null) =
            KubeException.Unauthenticated(UnauthenticatedReason.CREDENTIALS_UNAVAILABLE, cause = cause, problem = problem)
        val expected = mapOf(
            CredentialProblem.STORE_LOCKED to KubeFailure.VaultLocked,
            CredentialProblem.PROVIDER_UNREACHABLE to KubeFailures.LOGIN_NOT_RENEWED,
            CredentialProblem.CA_NOT_VERIFIED to KubeFailure.PolicyViolation(listOf(ClusterViolation.LOGIN_NEEDS_VERIFIED_TLS)),
            CredentialProblem.UNSPECIFIED to KubeFailure.VaultLocked,
        )
        for ((problem, failure) in expected) assertEquals(failure, KubeFailures.of(unavailable(problem)), "$problem")
        assertTrue(KubeFailures.of(unavailable(CredentialProblem.PROVIDER_UNREACHABLE)).isConnectivity)
        assertIs<KubeFailure.Unexpected>(KubeFailures.of(unavailable(CredentialProblem.NOT_HTTPS)))

        val key = KubeFailureException(KubeFailure.KeystoreUnavailable)
        assertEquals(KubeFailure.KeystoreUnavailable, KubeFailures.of(unavailable(CredentialProblem.UNSPECIFIED, key)))
        val recorded = AuthContext(credentialFailure = { KubeFailure.CredentialMissing })
        assertEquals(KubeFailure.CredentialMissing, KubeFailures.of(unavailable(CredentialProblem.PROVIDER_UNREACHABLE), auth = recorded))
        // A token with a line break is no locked vault, whatever an earlier failure left in the record.
        val malformed = assertIs<KubeFailure.Unexpected>(KubeFailures.of(unavailable(CredentialProblem.MALFORMED_TOKEN), auth = recorded))
        assertTrue("line break" in malformed.toString())
    }

    private fun event(uid: String, pod: String, reason: String, type: String, last: String, count: Int = 1): KubeObject = KubeObject(
        json(
            """
            {"apiVersion":"v1","kind":"Event","metadata":{"name":"$pod.$uid","namespace":"team-a","uid":"$uid","resourceVersion":"1"},
             "involvedObject":{"kind":"Pod","name":"$pod","namespace":"team-a","apiVersion":"v1"},
             "reason":"$reason","message":"m","type":"$type","count":$count,
             "firstTimestamp":"2026-12-05T08:00:00Z","lastTimestamp":"$last","source":{"component":"kubelet"}}
            """.trimIndent(),
        ),
    )
}
