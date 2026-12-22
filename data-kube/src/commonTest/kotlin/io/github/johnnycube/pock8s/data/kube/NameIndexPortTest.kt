package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.KubeTable
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.core.TableColumn
import io.github.johnnycube.kubekmp.core.TableRow
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamePage
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SearchPolicy
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the search across clusters reads from a cluster (backlog M7-2): names only, one bounded page per kind. */
class NameIndexPortTest {
    private val pods = GroupVersionResource("", "v1", "pods")
    private val secrets = GroupVersionResource("", "v1", "secrets")
    private val namespaces = GroupVersionResource("", "v1", "namespaces")

    private fun TestScope.session(client: FakeKubeClient) = KubeClusterSession(
        ClusterId("lab"),
        ClientHolder { client },
        ApiDocumentCache.None,
        TestTime(),
        AuthContext.None,
        CoroutineScope(backgroundScope.coroutineContext),
        KubeWriteChannels.forTests(TestWriteAuthority().guard),
        masking = KubeFixtures.editMasking(),
    )

    private fun obj(json: String) = KubeObject(Json.parseToJsonElement(json).jsonObject)

    @Test
    fun aPageOfNamesIsOneMetadataTableRequestThatNeverFollowsTheContinueToken() = runTest {
        val client = FakeKubeClient().apply { put(pods, *(1..5).map { KubeFixtures.pod("web-$it") }.toTypedArray()) }

        val page = (session(client).names.names(GroupKind.POD, null, 3) as Outcome.Success).value

        assertEquals((1..3).map { ObjectRef(GroupKind.POD, "team-a", "web-$it") }, page.refs)
        assertTrue(page.more)
        val call = client.calls.single()
        assertEquals(Verb.LIST_TABLE, call.verb)
        assertEquals("/api/v1/pods?limit=3&includeObject=Metadata", call.path, "all namespaces, bounded, metadata only")
    }

    @Test
    fun aSecretGivesItsNameAndNothingElse() = runTest {
        val client = FakeKubeClient().apply {
            put(
                secrets,
                obj(
                    """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db-password","namespace":"shop",
                    "annotations":{"kubectl.kubernetes.io/last-applied-configuration":"{\"data\":{\"pw\":\"aHVudGVyMg==\"}}"}},
                    "data":{"pw":"aHVudGVyMg=="}}""",
                ),
            )
        }

        val page = session(client).names.names(GroupKind.SECRET, "shop", 200)

        assertEquals(Outcome.Success(NamePage(listOf(ObjectRef(GroupKind.SECRET, "shop", "db-password")))), page)
        assertFalse("aHVudGVyMg" in page.toString(), "a NamePage holds references only")
        assertEquals("/api/v1/namespaces/shop/secrets", client.calls.single().path.substringBefore('?'))
    }

    /** Where the namespace is known before the request, the page carries no object at all: names from the name column. */
    @Test
    fun aListInOneNamespaceCarriesNoObjectAndNamesComeFromTheNameColumn() = runTest {
        val client = FakeKubeClient()
        client.setTable(
            ResourceRef(secrets, namespaced = true).inNamespace("shop"),
            KubeTable(
                columns = listOf(TableColumn("Type", "string"), TableColumn("Name", "string", format = "name")),
                rows = listOf("db-password", "tls").map { TableRow(listOf(JsonPrimitive("Opaque"), JsonPrimitive(it)), obj = null) },
            ),
        )

        val page = (session(client).names.names(GroupKind.SECRET, "shop", 200) as Outcome.Success).value

        assertEquals(listOf("db-password", "tls").map { ObjectRef(GroupKind.SECRET, "shop", it) }, page.refs)
        assertEquals("/api/v1/namespaces/shop/secrets?limit=200&includeObject=None", client.calls.single().path)
    }

    @Test
    fun aClusterScopedKindIgnoresTheNamespace() = runTest {
        val client = FakeKubeClient().apply {
            put(namespaces, obj("""{"apiVersion":"v1","kind":"Namespace","metadata":{"name":"shop"}}"""))
        }

        val page = (session(client).names.names(GroupKind.NAMESPACE, "team-a", 200) as Outcome.Success).value

        assertEquals(listOf(ObjectRef(GroupKind.NAMESPACE, null, "shop")), page.refs)
        assertEquals("/api/v1/namespaces?limit=200&includeObject=None", client.calls.single().path)
    }

    @Test
    fun aRefusalNamesThePermissionAndAMissingKindIsNothingToFind() = runTest {
        val refusing = FakeKubeClient().apply { failNext(Verb.LIST_TABLE, KubeFixtures.apiError(403, "Forbidden")) }
        assertEquals(
            Outcome.Failure(KubeFailure.Forbidden(AccessQuery("list", "networking.k8s.io", "ingresses"), null)),
            session(refusing).names.names(SearchPolicy.INGRESS, null, 200),
        )
        val missing = FakeKubeClient().apply { failNext(Verb.LIST_TABLE, KubeFixtures.apiError(404, "NotFound")) }
        assertEquals(
            Outcome.Failure(KubeFailure.UnknownKind(SearchPolicy.INGRESS.toString())),
            session(missing).names.names(SearchPolicy.INGRESS, null, 200),
        )
        val away = FakeKubeClient().apply { failNext(Verb.LIST_TABLE, KubeFixtures.unreachable()) }
        assertEquals(Outcome.Failure(KubeFailure.Unreachable()), session(away).names.names(GroupKind.POD, null, 200))
    }

    @Test
    fun aKindOutsideTheFixedSetIsNotRequested() = runTest {
        val client = FakeKubeClient()
        assertEquals(
            Outcome.Failure(KubeFailure.UnknownKind("Event")),
            session(client).names.names(GroupKind.EVENT, null, 200),
        )
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun theNamesOfARunningListAreThereWithoutARequest() = runTest {
        val client = FakeKubeClient().apply { put(pods, KubeFixtures.pod("web-1"), KubeFixtures.pod("web-2")) }
        val session = session(client)
        session.resources.watchTable(KubeFixtures.PODS, NamespaceScope.All).first { it is ListState.Ready }
        val before = client.calls.size

        val cached = session.names.cached(setOf(GroupKind.POD))

        assertEquals(listOf("web-1", "web-2").map { ObjectRef(GroupKind.POD, "team-a", it) }, cached)
        assertEquals(before, client.calls.size)
        assertEquals(emptyList(), session.names.cached(setOf(GroupKind.SECRET)))
    }
}
