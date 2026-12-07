package io.github.johnnycube.pock8s.data.kube

import app.cash.turbine.test
import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.RawResponse
import io.github.johnnycube.kubekmp.core.CollectionRef
import io.github.johnnycube.kubekmp.client.CreateOptions
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.TimeoutPhase
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.core.UnauthenticatedReason
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KindsState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SessionRevisions
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.rbac.AccessIdentity
import io.github.johnnycube.pock8s.domain.rbac.AccessListing
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.rbac.NonResourceRule
import io.github.johnnycube.pock8s.domain.rbac.ResourceRule
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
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

private const val OPENAPI_INDEX = """{"paths":{"apis/apps/v1":{"serverRelativeURL":"/openapi/v3/apis/apps/v1?hash=ABC123"}}}"""

private const val OPENAPI_APPS = """
{"components":{"schemas":{
  "io.k8s.api.apps.v1.Deployment":{"type":"object","description":"A Deployment.","required":["spec"],
    "x-kubernetes-group-version-kind":[{"group":"apps","version":"v1","kind":"Deployment"}],
    "properties":{"spec":{"allOf":[{"${'$'}ref":"#/components/schemas/io.k8s.api.apps.v1.DeploymentSpec"}],
      "description":"Desired state."}}},
  "io.k8s.api.apps.v1.DeploymentSpec":{"type":"object","properties":{
    "replicas":{"type":"integer","description":"Number of pods."},
    "template":{"${'$'}ref":"#/components/schemas/io.k8s.api.apps.v1.DeploymentSpec"}}}
}}}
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

/** Reviews have no name, which FakeKubeClient's create requires; this answers them like an API server. */
private class ReviewingClient(fake: FakeKubeClient, val answer: (CollectionRef) -> KubeObject) : KubeClient by fake {
    val reviews = mutableListOf<KubeObject>()

    /** Thrown by the next create, then cleared. */
    var failNext: Throwable? = null

    override suspend fun create(target: CollectionRef, obj: KubeObject, options: CreateOptions): KubeObject {
        failNext?.let {
            failNext = null
            throw it
        }
        reviews += obj
        return answer(target)
    }
}

class ClusterPortsTest {
    private val cluster = ClusterId("lab")

    private fun TestScope.session(client: KubeClient, cache: ApiDocumentCache = ApiDocumentCache.None): KubeClusterSession {
        val scope = CoroutineScope(backgroundScope.coroutineContext)
        return KubeClusterSession(cluster, ClientHolder { client }, cache, TestTime(), AuthContext.None, scope)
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

    @Test
    fun rulesDecideWhichKindsSitBehindTheCounterRow() = runTest {
        val fake = FakeKubeClient().apply { serveDiscovery() }
        val client = ReviewingClient(fake) { KubeObject(json(RULES)) }
        val session = session(client)
        val sessions = object : ClusterSessions {
            override val live: StateFlow<List<ClusterSession>> = MutableStateFlow(listOf(session))
            override val current: StateFlow<ClusterSession?> = MutableStateFlow(session)
            override val revisions: StateFlow<SessionRevisions> = MutableStateFlow(SessionRevisions())

            override suspend fun open(id: ClusterId): Outcome<ClusterSession> = Outcome.Success(session)

            override suspend fun dispose(id: ClusterId) = Unit

            override suspend fun renew(ids: Collection<ClusterId>) = Unit

            override suspend fun disposeAll() = Unit

            override suspend fun resume() = Unit
        }
        val kinds = ObserveKinds(sessions)(cluster, NamespaceScope.Named("team-a")).first { it is KindsState.Ready } as KindsState.Ready
        assertEquals(listOf("pods", "events"), kinds.listable.map { it.plural })
        assertEquals(listOf("secrets", "deployments"), kinds.restricted.map { it.plural })
        assertTrue(kinds.rulesKnown)
        // One rules review for the namespace, through the session's cache, which first asks once who the session is.
        val kindsAsked = client.reviews.map { (it.raw["kind"] as kotlinx.serialization.json.JsonPrimitive).content }
        assertEquals(listOf("SelfSubjectReview", "SelfSubjectRulesReview"), kindsAsked)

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
        assertEquals("web", (attributes["name"] as kotlinx.serialization.json.JsonPrimitive).content)
        allowed = false
        assertTrue(!access.canI(null, AccessQuery("list", "", "nodes")))
        client.failNext = KubeFixtures.unreachable()
        val failure = assertFailsWith<KubeFailureException> { access.canI(null, AccessQuery("list", "", "nodes")) }
        assertEquals(KubeFailure.Unreachable(), failure.failure)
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
    fun schemasComeFromOpenApiV3AndAreKeptByHash() = runTest {
        val cache = MemoryDocumentCache()
        val client = FakeKubeClient().apply {
            setRaw("/openapi/v3", raw(OPENAPI_INDEX))
            setRaw("/openapi/v3/apis/apps/v1", raw(OPENAPI_APPS))
        }
        val gvk = GroupVersionKind(GroupKind("apps", "Deployment"), "v1")
        val schema = assertNotNull(assertIs<Outcome.Success<*>>(session(client, cache).schema.schema(gvk)).value)
            as io.github.johnnycube.pock8s.domain.model.FieldSchema
        assertEquals("A Deployment.", schema.description)
        assertEquals(setOf("spec"), schema.required)
        val spec = schema.properties.getValue("spec")
        assertEquals("Desired state.", spec.description)
        assertEquals("integer", spec.properties.getValue("replicas").type)
        // The recursive reference stops instead of looping.
        assertTrue(spec.properties.getValue("template").properties.isEmpty())
        assertEquals("ABC123", cache.entries[cluster to "/openapi/v3/apis/apps/v1"]?.etag)

        val again = FakeKubeClient().apply { setRaw("/openapi/v3", raw(OPENAPI_INDEX)) }
        assertIs<Outcome.Success<*>>(session(again, cache).schema.schema(gvk))
        assertEquals(1, again.calls.count { it.verb == Verb.GET_RAW })
        assertEquals(Outcome.Success(null), session(again, cache).schema.schema(GroupVersionKind(GroupKind("", "Pod"), "v1")))
    }

    @Test
    fun everyLibraryFailureHasOneDomainFailure() {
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
        assertEquals(KubeFailure.TlsUntrusted(), KubeFailures.of(KubeException.Transport(TransportFailure.Tls)))
        assertEquals(
            KubeFailure.CaChanged(pin, CaFingerprint("03".repeat(32))),
            KubeFailures.of(KubeFixtures.caChanged(listOf(KubeFixtures.sha(2), KubeFixtures.sha(3))), auth = oidc),
        )
        val loginRequired = KubeException.Unauthenticated(UnauthenticatedReason.LOGIN_REQUIRED)
        assertEquals(KubeFailure.LoginRequired(identity), KubeFailures.of(loginRequired, auth = oidc))
        val consent = KubeFailure.ConsentRequired(identity, io.github.johnnycube.pock8s.domain.model.ServerOrigin(
            io.github.johnnycube.pock8s.domain.model.ServerScheme.HTTPS, "lab.example.com", 6443), 1)
        assertEquals(consent, KubeFailures.of(loginRequired, auth = oidc.copy(credentialFailure = { consent })))
        val unavailable = KubeException.Unauthenticated(UnauthenticatedReason.CREDENTIALS_UNAVAILABLE)
        assertEquals(KubeFailure.VaultLocked, KubeFailures.of(unavailable))
        assertEquals(KubeFailure.SessionClosed, KubeFailures.of(KubeFailureException(KubeFailure.SessionClosed)))
        assertNull(KubeFailures.presentedCa(emptyList()))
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
