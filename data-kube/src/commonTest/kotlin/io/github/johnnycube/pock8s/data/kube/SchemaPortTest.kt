package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.KubeClientImplementation
import io.github.johnnycube.kubekmp.client.RawGet
import io.github.johnnycube.kubekmp.client.RawResponse
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FieldDescription
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldStep
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SchemaUnavailable
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val DISCOVERY_CORE = """{"kind":"APIGroupDiscoveryList","apiVersion":"apidiscovery.k8s.io/v2","items":[
  {"metadata":{},"versions":[{"version":"v1","resources":[
    {"resource":"pods","responseKind":{"kind":"Pod"},"scope":"Namespaced","singularResource":"pod","verbs":["get","list","watch"]}
  ]}]}]}"""

/** `apps/v1`, a CRD served in `v2` and `v1` with `v2` preferred, and an aggregated API. */
private const val DISCOVERY_GROUPS = """{"kind":"APIGroupDiscoveryList","apiVersion":"apidiscovery.k8s.io/v2","items":[
  {"metadata":{"name":"apps"},"versions":[{"version":"v1","resources":[
    {"resource":"deployments","responseKind":{"kind":"Deployment"},"scope":"Namespaced","singularResource":"deployment",
     "verbs":["get","list","watch"]}]}]},
  {"metadata":{"name":"example.com"},"versions":[
    {"version":"v2","resources":[
      {"resource":"widgets","responseKind":{"kind":"Widget"},"scope":"Namespaced","singularResource":"widget","verbs":["get","list"]}]},
    {"version":"v1","resources":[
      {"resource":"widgets","responseKind":{"kind":"Widget"},"scope":"Namespaced","singularResource":"widget","verbs":["get","list"]}]}
  ]},
  {"metadata":{"name":"metrics.example.com"},"versions":[{"version":"v1beta1","resources":[
    {"resource":"gauges","responseKind":{"kind":"Gauge"},"scope":"Namespaced","singularResource":"gauge","verbs":["get","list"]}]}]}
]}"""

private fun index(vararg entries: Pair<String, String>): String =
    entries.joinToString(",", """{"paths":{""", "}}") { (key, url) -> """"$key":{"serverRelativeURL":"$url"}""" }

private fun apps(replicas: String = "Number of pods."): String = """
{"paths":{"/apis/apps/v1/deployments":{"get":{"description":"list Deployments","parameters":[{"name":"limit"}]}}},
 "components":{"schemas":{
  "io.k8s.api.apps.v1.Deployment":{"type":"object","description":"A Deployment.","required":["spec"],
    "x-kubernetes-group-version-kind":[{"group":"apps","version":"v1","kind":"Deployment"}],
    "properties":{"spec":{"allOf":[{"${'$'}ref":"#/components/schemas/io.k8s.api.apps.v1.DeploymentSpec"}],
      "description":"Desired state."}}},
  "io.k8s.api.apps.v1.DeploymentSpec":{"type":"object","description":"The spec type.","properties":{
    "replicas":{"type":"integer","format":"int32","description":"$replicas"},
    "loop":{"${'$'}ref":"#/components/schemas/Loop"}}},
  "Loop":{"${'$'}ref":"#/components/schemas/Pool"},
  "Pool":{"description":"Round and round.","${'$'}ref":"#/components/schemas/Loop"}
}}}
"""

private fun widgets(version: String): String = """
{"components":{"schemas":{"com.example.$version.Widget":{"type":"object",
  "x-kubernetes-group-version-kind":[{"group":"example.com","version":"$version","kind":"Widget"}],
  "properties":{"spec":{"type":"object","properties":{"size":{"type":"integer","description":"Size as $version says it."}}}}}}}}
"""

private const val APPS_URL = "/openapi/v3/apis/apps/v1"

private fun raw(text: String) = RawResponse(200, "application/json", text.trimIndent().encodeToByteArray())

/** Counts and scripts raw GETs by path; `FakeKubeClient` fails the next GET whatever its path. */
@OptIn(KubeClientImplementation::class)
private class RawClient(private val fake: FakeKubeClient = FakeKubeClient()) : KubeClient by fake {
    val failures = mutableMapOf<String, Throwable>()
    val gets = mutableListOf<String>()

    /** GETs under `/openapi`, which is what a description costs. */
    val schemaGets: List<String> get() = gets.filter { it.startsWith("/openapi") }

    init {
        serve("/api", DISCOVERY_CORE)
        serve("/apis", DISCOVERY_GROUPS)
    }

    fun serve(path: String, body: String) = fake.setRaw(path, raw(body))

    override suspend fun getRaw(request: RawGet): RawResponse {
        gets += request.path
        failures[request.path]?.let { throw it }
        return fake.getRaw(request)
    }
}

private class MemoryCache : ApiDocumentCache {
    val entries = mutableMapOf<String, ApiDocument>()

    override suspend fun get(cluster: ClusterId, path: String): ApiDocument? = entries[path]

    override suspend fun put(cluster: ClusterId, path: String, etag: String?, body: ByteArray) {
        entries[path] = ApiDocument(etag, body)
    }
}

/** Runs what it is given at once and counts it: proof that parsing was handed to the parsing context. */
private class CountingDispatcher : CoroutineDispatcher() {
    var dispatched = 0

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        dispatched++
        block.run()
    }
}

class SchemaPortTest {
    private val time = TestTime()
    private val parsing = CountingDispatcher()
    private val deployment = GroupKind("apps", "Deployment")
    private val deploymentV1 = GroupVersionKind(deployment, "v1")
    private val replicas = FieldPath("spec", "replicas")

    private fun TestScope.session(client: KubeClient, cache: ApiDocumentCache = ApiDocumentCache.None): KubeClusterSession {
        val scope = CoroutineScope(backgroundScope.coroutineContext)
        return KubeClusterSession(
            ClusterId("lab"),
            ClientHolder { client },
            cache,
            time,
            AuthContext.None,
            scope,
            KubeWriteChannels.forTests(TestWriteAuthority().guard),
            time,
            parsing,
            masking = KubeFixtures.editMasking(),
        )
    }

    private fun served(hash: String = "ABC", replicas: String = "Number of pods."): RawClient = RawClient().apply {
        serve("/openapi/v3", index("apis/apps/v1" to "$APPS_URL?hash=$hash"))
        serve(APPS_URL, apps(replicas))
    }

    private suspend fun KubeClusterSession.describe(kind: GroupKind, path: FieldPath): FieldDescription =
        assertIs<FieldLookup.Described>(assertIs<Outcome.Success<FieldLookup>>(schema.field(kind, path)).value).description

    private suspend fun KubeClusterSession.unavailable(kind: GroupKind, path: FieldPath = replicas): SchemaUnavailable =
        assertIs<FieldLookup.Unavailable>(assertIs<Outcome.Success<FieldLookup>>(schema.field(kind, path)).value).reason

    @Test
    fun aFieldIsDescribedFromTheDocumentOfItsGroupVersion() = runTest {
        val client = served()
        val session = session(client)

        val described = session.describe(deployment, replicas)

        assertEquals(deploymentV1, described.gvk)
        assertEquals("Number of pods.", described.description)
        assertEquals("integer", described.type)
        assertEquals("int32", described.format)
        assertEquals(listOf("/openapi/v3", APPS_URL), client.schemaGets)
        assertEquals("Desired state.", session.describe(deployment, FieldPath("spec")).description, "the field's own text wins")
    }

    @Test
    fun theNextFieldOfTheSameDocumentAsksTheServerNothingAndParsesNothing() = runTest {
        val client = served()
        val session = session(client)
        session.describe(deployment, replicas)
        val parsedOnce = parsing.dispatched
        assertTrue(parsedOnce > 0, "the document is parsed in the parsing context")

        session.describe(deployment, FieldPath("spec"))
        session.describe(deployment, replicas)

        assertEquals(2, client.schemaGets.size)
        assertEquals(parsedOnce, parsing.dispatched)
    }

    @Test
    fun aDocumentIsStoredUnderItsHashAndNotDownloadedAgain() = runTest {
        val cache = MemoryCache()
        session(served(), cache).describe(deployment, replicas)
        assertEquals("ABC", cache.entries[APPS_URL]?.etag)
        // What is kept is what a description is read from. `paths`, most of a real document, is not.
        val kept = cache.entries.getValue(APPS_URL).body.decodeToString()
        assertTrue("Number of pods." in kept)
        assertFalse("list Deployments" in kept, "the operations of the API are not stored")

        // A new session, as after a restart: the list is read, the document comes from the store.
        val again = served()
        assertEquals("Number of pods.", session(again, cache).describe(deployment, replicas).description)
        assertEquals(listOf("/openapi/v3"), again.schemaGets)
    }

    /** The store is safe to lose: one that cannot be read or written does not cost the description the server gave. */
    @Test
    fun aBrokenDocumentCacheDoesNotFailTheDescription() = runTest {
        val broken = object : ApiDocumentCache {
            override suspend fun get(cluster: ClusterId, path: String): ApiDocument = error("disk I/O error")

            override suspend fun put(cluster: ClusterId, path: String, etag: String?, body: ByteArray) = error("disk is full")
        }
        assertEquals("Number of pods.", session(served(), broken).describe(deployment, replicas).description)
    }

    @Test
    fun aChangedSchemaIsSeenOnceTheListIsReadAgain() = runTest {
        val cache = MemoryCache()
        val client = served()
        val session = session(client, cache)
        session.describe(deployment, replicas)

        client.serve("/openapi/v3", index("apis/apps/v1" to "$APPS_URL?hash=DEF"))
        client.serve(APPS_URL, apps("How many pods."))
        assertEquals("Number of pods.", session.describe(deployment, replicas).description, "the list is believed for a while")

        time.advanceBy(KubeSchemaPort.INDEX_MAX_AGE + 1.seconds)

        assertEquals("How many pods.", session.describe(deployment, replicas).description)
        assertEquals("DEF", cache.entries[APPS_URL]?.etag)
        assertEquals(listOf("/openapi/v3", APPS_URL, "/openapi/v3", APPS_URL), client.schemaGets)

        // The list is read again later and names the same hash: nothing else is.
        time.advanceBy(KubeSchemaPort.INDEX_MAX_AGE + 1.seconds)
        session.describe(deployment, replicas)
        assertEquals("/openapi/v3", client.schemaGets.drop(4).single())
    }

    /** A server that lists a document without a hash is trusted as long as its list, not asked again for every field. */
    @Test
    fun aDocumentWithoutAHashIsKeptAsLongAsTheList() = runTest {
        val client = RawClient().apply {
            serve("/openapi/v3", index("apis/apps/v1" to APPS_URL))
            serve(APPS_URL, apps())
        }
        val session = session(client)
        session.describe(deployment, replicas)
        session.describe(deployment, FieldPath("spec"))
        assertEquals(listOf("/openapi/v3", APPS_URL), client.schemaGets)

        time.advanceBy(KubeSchemaPort.INDEX_MAX_AGE + 1.seconds)
        session.describe(deployment, replicas)
        assertEquals(listOf("/openapi/v3", APPS_URL, "/openapi/v3", APPS_URL), client.schemaGets)
    }

    /** A document beyond what the app reads is not parsed or stored, and the answer says why and how large it was. */
    @Test
    fun aDocumentLargerThanTheAppReadsIsNotParsed() = runTest {
        val huge = "x".repeat(KubeSchemaPort.MAX_DOCUMENT_BYTES)
        val client = served().apply { serve(APPS_URL, apps(huge)) }
        val cache = MemoryCache()
        val reason = assertIs<SchemaUnavailable.TooLarge>(session(client, cache).unavailable(deployment))

        assertEquals(APPS_URL, reason.url)
        assertTrue(reason.bytes > reason.limit, "${reason.bytes} of ${reason.limit}")
        assertEquals(KubeSchemaPort.MAX_DOCUMENT_BYTES.toLong(), reason.limit)
        assertEquals(0, parsing.dispatched, "nothing is parsed")
        assertFalse(APPS_URL in cache.entries, "nothing is stored")
    }

    @Test
    fun aServerWithoutOpenApiV3HasNoSchemas() = runTest {
        val client = RawClient()
        val session = session(client)

        assertEquals(SchemaUnavailable.NoOpenApiV3, session.unavailable(deployment))
        // Not asked again for every field.
        session.unavailable(deployment)
        assertEquals(listOf("/openapi/v3"), client.schemaGets)
    }

    @Test
    fun aForbiddenListOrDocumentNamesTheUrlTheUserMayNotRead() = runTest {
        val denied = RawClient().apply { failures["/openapi/v3"] = KubeFixtures.apiError(403, "Forbidden") }
        assertEquals(SchemaUnavailable.Forbidden("/openapi/v3"), session(denied).unavailable(deployment))

        val document = served().apply { failures[APPS_URL] = KubeFixtures.apiError(403, "Forbidden") }
        assertEquals(SchemaUnavailable.Forbidden(APPS_URL), session(document).unavailable(deployment))
    }

    /** An aggregated API server that publishes no OpenAPI v3 is simply missing from the list. */
    @Test
    fun aGroupVersionTheServerDoesNotListIsNotPublished() = runTest {
        val gauge = GroupKind("metrics.example.com", "Gauge")
        val session = session(served())

        assertEquals(SchemaUnavailable.NotPublished(GroupVersionKind(gauge, "v1beta1")), session.unavailable(gauge))
        assertEquals(
            SchemaUnavailable.NotPublished(GroupVersionKind(GroupKind.POD, "v1")),
            session.unavailable(GroupKind.POD),
        )
    }

    @Test
    fun aListedDocumentThatIsGoneOrHoldsNoSuchKindIsNotPublished() = runTest {
        val gone = RawClient().apply { serve("/openapi/v3", index("apis/apps/v1" to "$APPS_URL?hash=ABC")) }
        assertEquals(SchemaUnavailable.NotPublished(deploymentV1), session(gone).unavailable(deployment))

        val other = RawClient().apply {
            serve("/openapi/v3", index("apis/apps/v1" to "$APPS_URL?hash=ABC"))
            serve(APPS_URL, widgets("v1"))
        }
        assertEquals(SchemaUnavailable.NotPublished(deploymentV1), session(other).unavailable(deployment))
    }

    @Test
    fun aKindServedInTwoVersionsIsDescribedInTheOneTheSessionShows() = runTest {
        val widget = GroupKind("example.com", "Widget")
        val client = RawClient().apply {
            serve(
                "/openapi/v3",
                index(
                    "apis/example.com/v1" to "/openapi/v3/apis/example.com/v1?hash=ONE",
                    "apis/example.com/v2" to "/openapi/v3/apis/example.com/v2?hash=TWO",
                ),
            )
            serve("/openapi/v3/apis/example.com/v1", widgets("v1"))
            serve("/openapi/v3/apis/example.com/v2", widgets("v2"))
        }

        val size = session(client).describe(widget, FieldPath("spec", "size"))

        assertEquals("Size as v2 says it.", size.description)
        assertEquals("v2", size.gvk.version)
        assertEquals(listOf("/openapi/v3", "/openapi/v3/apis/example.com/v2"), client.schemaGets)
    }

    @Test
    fun aFieldTheSchemaDoesNotNameIsAnAnswerNotAFailure() = runTest {
        val lookup = assertIs<Outcome.Success<FieldLookup>>(session(served()).schema.field(deployment, FieldPath("spec", "nope")))
        assertEquals(FieldLookup.NotInSchema(deploymentV1, FieldPath("spec"), nearestKeepsUnknownFields = false), lookup.value)
    }

    @Test
    fun referencesThatLeadBackToThemselvesEnd() = runTest {
        val loop = session(served()).describe(deployment, FieldPath("spec", "loop"))
        assertEquals("Loop", loop.type)
        assertEquals("Round and round.", loop.description)
        val below = session(served()).schema.field(deployment, FieldPath("spec", "loop") + FieldStep.Item)
        assertIs<FieldLookup.NotInSchema>(assertIs<Outcome.Success<FieldLookup>>(below).value)
    }

    @Test
    fun withoutAConnectionTheRequestFailsUnlessTheDocumentWasStored() = runTest {
        val offline = RawClient().apply { failures["/openapi/v3"] = KubeFixtures.unreachable() }
        assertEquals(Outcome.Failure(KubeFailure.Unreachable()), session(offline).schema.field(deployment, replicas))

        val cache = MemoryCache()
        session(served(), cache).describe(deployment, replicas)
        assertEquals("Number of pods.", session(offline, cache).describe(deployment, replicas).description)
    }

    @Test
    fun aConnectionLostAfterTheFirstFieldKeepsTheSchemaInMemory() = runTest {
        val client = served()
        val session = session(client)
        session.describe(deployment, replicas)
        client.failures["/openapi/v3"] = KubeFixtures.unreachable()
        time.advanceBy(KubeSchemaPort.INDEX_MAX_AGE + 1.seconds)

        assertEquals("Number of pods.", session.describe(deployment, replicas).description)
    }

    /** The list is the server's word; a URL in it that is not the document's own is not followed. */
    @Test
    fun aListThatPointsSomewhereElseIsNotFollowed() = runTest {
        val cache = MemoryCache()
        val client = RawClient().apply {
            serve("/openapi/v3", index("apis/apps/v1" to "/api/v1/secrets?hash=ABC"))
            serve("/api/v1/secrets", apps())
        }

        assertEquals(SchemaUnavailable.NotPublished(deploymentV1), session(client, cache).unavailable(deployment))
        assertEquals(listOf("/openapi/v3"), client.schemaGets)
        assertTrue(client.gets.none { it == "/api/v1/secrets" })
        assertTrue(cache.entries.keys.none { "secrets" in it })
    }

    @Test
    fun anUnknownKindAndAnUnreadableDocumentAreFailures() = runTest {
        val unknown = GroupKind("nope.example.com", "Nope")
        assertEquals(Outcome.Failure(KubeFailure.UnknownKind("Nope.nope.example.com")), session(served()).schema.field(unknown, replicas))

        val cache = MemoryCache()
        val broken = served().apply { serve(APPS_URL, """{"components":{"schemas":{"a":}}}""") }
        assertIs<Outcome.Failure>(session(broken, cache).schema.field(deployment, replicas))
        assertNull(cache.entries[APPS_URL], "a document that cannot be read is not stored")
    }

    @Test
    fun onlyTheLastDocumentsStayParsed() = runTest {
        val widget = GroupKind("example.com", "Widget")
        val client = served().apply {
            serve(
                "/openapi/v3",
                index("apis/apps/v1" to "$APPS_URL?hash=ABC", "apis/example.com/v2" to "/openapi/v3/apis/example.com/v2?hash=TWO"),
            )
            serve("/openapi/v3/apis/example.com/v2", widgets("v2"))
        }
        val session = session(client)
        repeat(3) {
            session.describe(deployment, replicas)
            session.describe(widget, FieldPath("spec", "size"))
        }
        assertEquals(3, client.schemaGets.size, "both documents fit: ${client.schemaGets}")
    }
}
