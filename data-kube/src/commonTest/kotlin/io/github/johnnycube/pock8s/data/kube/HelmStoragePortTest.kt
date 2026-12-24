package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.KubeClientImplementation
import io.github.johnnycube.kubekmp.client.ListOptions
import io.github.johnnycube.kubekmp.client.TableOptions
import io.github.johnnycube.kubekmp.core.CollectionRef
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.KubeTable
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HelmLimits
import io.github.johnnycube.pock8s.domain.model.HelmRefusal
import io.github.johnnycube.pock8s.domain.model.HelmRevisionEntry
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.HelmStoredRead
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Helm's storage Secrets as the gateway reads them (M7-5): the revisions by one metadata list with
 * Helm's selectors, a release by one GET whose type, labels and name must agree, its value handed over without the API's
 * base64 and only up to the cap.
 */
class HelmStoragePortTest {
    private val secrets = GroupVersionResource("", "v1", "secrets")

    /**
     * The fake answers a table list with a table it made of the stored objects, as kube-kmp does for a server that sent a
     * plain list ([KubeTable.serverRendered] false). A real server renders the table: [tables] says which one this is.
     */
    @OptIn(KubeClientImplementation::class)
    private class Tables(private val fake: FakeKubeClient, private val tables: Boolean) : KubeClient by fake {
        override suspend fun listTable(target: CollectionRef, options: ListOptions, table: TableOptions): KubeTable =
            fake.listTable(target, options, table).let {
                KubeTable(it.columns, it.rows, it.resourceVersion, it.continueToken, it.remainingItemCount, serverRendered = tables)
            }
    }

    private fun TestScope.session(client: FakeKubeClient, tables: Boolean = true) = KubeClusterSession(
        ClusterId("lab"),
        ClientHolder { Tables(client, tables) },
        ApiDocumentCache.None,
        TestTime(),
        AuthContext.None,
        CoroutineScope(backgroundScope.coroutineContext),
        KubeWriteChannels.forTests(TestWriteAuthority().guard),
        masking = KubeFixtures.editMasking(),
    )

    private fun storage(
        release: String,
        revision: Int,
        namespace: String = "team-a",
        status: String = "deployed",
        name: String = HelmLimits.secretName(release, revision),
        labelName: String = release,
        labelVersion: String = revision.toString(),
        type: String = HelmLimits.SECRET_TYPE,
        value: String = Base64.Default.encode(HELM_TEXT.encodeToByteArray()),
    ) = KubeObject(
        Json.parseToJsonElement(
            """{"apiVersion":"v1","kind":"Secret","type":"$type","metadata":{"name":"$name","namespace":"$namespace",
            "uid":"uid-$name","labels":{"owner":"helm","name":"$labelName","version":"$labelVersion","status":"$status",
            "modifiedAt":"1797917364"}},"data":{"release":"$value"}}""",
        ).jsonObject,
    )

    @Test
    fun theRevisionsAreOneMetadataListWithHelmsSelectorsAndLabelsOnly() = runTest {
        val client = FakeKubeClient().apply {
            put(secrets, storage("web", 1, status = "superseded"), storage("web", 2), storage("api", 1, namespace = "team-b"))
            // Labelled by Helm but its name says another revision: counted, not believed.
            put(secrets, storage("web", 3, labelVersion = "4"))
            put(secrets, storage("db", 1, name = "db-password"))
        }

        val page = (session(client).helm.revisions(null) as Outcome.Success).value

        assertEquals(
            listOf(
                HelmRevisionEntry("team-a", "web", 1, HelmStatus.SUPERSEDED, "superseded", 1_797_917_364),
                HelmRevisionEntry("team-a", "web", 2, HelmStatus.DEPLOYED, "deployed", 1_797_917_364),
                HelmRevisionEntry("team-b", "api", 1, HelmStatus.DEPLOYED, "deployed", 1_797_917_364),
            ).sortedBy { it.toString() },
            page.entries.sortedBy { it.toString() },
        )
        assertEquals(2, page.unreadable)
        assertFalse(HELM_TEXT in page.toString())
        val call = client.calls.single()
        assertEquals(Verb.LIST_TABLE, call.verb)
        assertEquals(
            "/api/v1/secrets?labelSelector=owner%3Dhelm&fieldSelector=type%3Dhelm.sh%2Frelease.v1&limit=500&includeObject=Metadata",
            call.path,
            "metadata only, Helm's label and type, bounded",
        )
    }

    /** Review A10, item 2: a plain list carries whole Secrets with their data; the list fails rather than read its rows. */
    @Test
    fun aPlainListInsteadOfATableFailsTheList() = runTest {
        val client = FakeKubeClient().apply { put(secrets, storage("web", 1), storage("web", 2)) }

        val failed = assertIs<Outcome.Failure>(session(client, tables = false).helm.revisions(null))

        assertIs<KubeFailure.Unexpected>(failed.failure)
        assertFalse(HELM_TEXT in failed.toString())
        assertEquals(Verb.LIST_TABLE, client.calls.single().verb)
    }

    @Test
    fun theLastSecretOfACutPageIsNamedForTheUseCase() = runTest {
        val client = FakeKubeClient().apply { put(secrets, storage("web", 1), storage("web", 10), storage("web", 2)) }

        val page = (session(client).helm.revisions("team-a", "web", limit = 2) as Outcome.Success).value

        assertTrue(page.more)
        assertEquals("team-a", page.last?.namespace)
        assertEquals(page.entries.last().secret.name, page.last?.name)
    }

    @Test
    fun aHostileNamespaceSendsNothing() = runTest {
        val quiet = FakeKubeClient()
        val hostile = "team-a/secrets/x"
        assertEquals(Outcome.Failure(KubeFailure.InvalidName(hostile)), session(quiet).helm.revisions(hostile))
        assertEquals(HelmStoredRead.Failed(KubeFailure.InvalidName(hostile)), session(quiet).helm.read(hostile, "web", 1))
        assertTrue(quiet.calls.isEmpty())
    }

    /** A listed Secret in a namespace that is no DNS-1123 label (the server's answer, not ours) makes no revision. */
    @Test
    fun aRowInAHostileNamespaceIsCountedAsUnreadable() = runTest {
        val client = FakeKubeClient().apply { put(secrets, storage("web", 1), storage("web", 2, namespace = "Team_A'")) }

        val page = (session(client).helm.revisions(null) as Outcome.Success).value

        assertEquals(listOf("team-a"), page.entries.map { it.namespace })
        assertEquals(1, page.unreadable)
    }

    @Test
    fun aHistoryAsksForOneReleaseInOneNamespace() = runTest {
        val client = FakeKubeClient().apply { put(secrets, storage("web", 1), storage("web", 2), storage("api", 1)) }

        val page = (session(client).helm.revisions("team-a", "web", limit = 50) as Outcome.Success).value

        assertEquals(listOf(1, 2), page.entries.map { it.revision }.sorted())
        assertEquals(
            "/api/v1/namespaces/team-a/secrets?labelSelector=owner%3Dhelm%2Cname%3Dweb&fieldSelector=type%3Dhelm.sh%2Frelease.v1&limit=50" +
                "&includeObject=Metadata",
            client.calls.single().path,
        )
        assertEquals(
            Outcome.Failure(KubeFailure.InvalidName("web,owner!=helm")),
            session(client).helm.revisions("team-a", "web,owner!=helm"),
        )
        assertEquals(1, client.calls.size, "a release name that is no name sends nothing")
    }

    @Test
    fun aReleaseIsOneGetAndItsValueLeavesWithoutTheApisBase64() = runTest {
        val client = FakeKubeClient().apply { put(secrets, storage("web", 2)) }

        val stored = assertIs<HelmStoredRead.Stored>(session(client).helm.read("team-a", "web", 2)).release

        assertEquals(HelmRevisionEntry("team-a", "web", 2, HelmStatus.DEPLOYED, "deployed", 1_797_917_364), stored.entry)
        assertEquals("uid-sh.helm.release.v1.web.v2", stored.uid)
        assertContentEquals(HELM_TEXT.encodeToByteArray(), stored.payload.bytes())
        assertFalse(HELM_TEXT in stored.toString())
        val call = client.calls.single()
        assertEquals(Verb.GET, call.verb)
        assertEquals("/api/v1/namespaces/team-a/secrets/sh.helm.release.v1.web.v2", call.path)
    }

    @Test
    fun aSecretThatIsNoStorageOfThisReleaseIsRefusedBeforeItsValue() = runTest {
        val cases = mapOf(
            "type" to storage("web", 1, type = "Opaque"),
            "label name" to storage("web", 1, labelName = "other"),
            "label version" to storage("web", 1, labelVersion = "2"),
        )
        for ((case, secret) in cases) {
            val client = FakeKubeClient().apply { put(secrets, secret) }
            assertEquals(HelmStoredRead.Refused(HelmRefusal.NOT_STORAGE), session(client).helm.read("team-a", "web", 1), case)
        }
        val noValue = FakeKubeClient().apply { put(secrets, storage("web", 1, value = "")) }
        assertIs<HelmStoredRead.Stored>(session(noValue).helm.read("team-a", "web", 1), "an empty value is the decoder's to refuse")
        val notBase64 = FakeKubeClient().apply { put(secrets, storage("web", 1, value = "%%%")) }
        assertEquals(HelmStoredRead.Refused(HelmRefusal.NOT_BASE64), session(notBase64).helm.read("team-a", "web", 1))
    }

    @Test
    fun aValueAboveTheCapIsRefused() = runTest {
        val atCap = Base64.Default.encode(ByteArray(HelmLimits.MAX_STORED_BYTES) { 'A'.code.toByte() })
        val above = Base64.Default.encode(ByteArray(HelmLimits.MAX_STORED_BYTES + 1) { 'A'.code.toByte() })
        val fits = FakeKubeClient().apply { put(secrets, storage("web", 1, value = atCap)) }
        assertEquals(
            HelmLimits.MAX_STORED_BYTES,
            assertIs<HelmStoredRead.Stored>(session(fits).helm.read("team-a", "web", 1)).release.payload.size,
        )
        val large = FakeKubeClient().apply { put(secrets, storage("web", 1, value = above)) }
        assertEquals(HelmStoredRead.Refused(HelmRefusal.TOO_LARGE), session(large).helm.read("team-a", "web", 1))
        fits.failNext(Verb.GET, KubeException.Decode("too many values", overLimit = true))
        assertEquals(HelmStoredRead.Refused(HelmRefusal.TOO_LARGE), session(fits).helm.read("team-a", "web", 1))
    }

    @Test
    fun failuresNameThePermissionAndBadNamesSendNothing() = runTest {
        val refusing = FakeKubeClient().apply { failNext(Verb.GET, KubeFixtures.apiError(403, "Forbidden")) }
        val failed = assertIs<HelmStoredRead.Failed>(session(refusing).helm.read("team-a", "web", 1))
        val forbidden = assertIs<KubeFailure.Forbidden>(failed.failure)
        assertEquals("get", forbidden.query.verb)
        assertEquals("secrets", forbidden.query.resource)
        val missing = FakeKubeClient()
        assertIs<KubeFailure.NotFound>(assertIs<HelmStoredRead.Failed>(session(missing).helm.read("team-a", "web", 1)).failure)
        val quiet = FakeKubeClient()
        assertIs<HelmStoredRead.Failed>(session(quiet).helm.read("team-a", "../web", 1))
        assertIs<HelmStoredRead.Failed>(session(quiet).helm.read("team-a", "web", 0))
        assertIs<HelmStoredRead.Failed>(session(quiet).helm.read("", "web", 1))
        assertTrue(quiet.calls.isEmpty())
    }

    private companion object {
        /** What Helm stores, as far as the gateway cares: bytes it does not read. */
        const val HELM_TEXT = "H4sIAAAAAAAC-helm-text"
    }
}
