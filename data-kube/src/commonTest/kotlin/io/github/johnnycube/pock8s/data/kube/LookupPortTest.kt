package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.RawResponse
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeStatus
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.NotLookedUp
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.RelationLimits
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The gateway's side of a detail's relations (0.5 design, section 4): Table reads without objects, never a GET of an
 * object, within the caps whatever the caller asks, each answer what the cluster said or why it was not asked.
 */
class LookupPortTest {
    private class Rig(scope: TestScope) {
        val client = FakeKubeClient()
        val time = TestTime()
        val discovery = FakeDiscoveryPort(DiscoveryState.Ready(KindCatalog(KubeFixtures.CATALOG.types + Fixtures.nodes)))
        val resources = KubeResourcePort(ClientHolder { client }, discovery, time, AuthContext.None, scope.backgroundScope)

        val reads get() = client.calls.filter { it.verb == Verb.GET_RAW }.map { it.path }
    }

    private fun pod(name: String, namespace: String = "team-a") = ObjectRef(GroupKind.POD, namespace, name)

    private fun pods(namespace: String = "team-a") = "/api/v1/namespaces/$namespace/pods"

    /** A Table as the API server renders one with `includeObject=None`: cells, no object. */
    private fun table(vararg names: String, continueToken: String? = null, contentType: String = LookupReads.TABLE) = RawResponse(
        200,
        contentType,
        (
            """{"kind":"Table","apiVersion":"meta.k8s.io/v1","metadata":{${continueToken?.let { "\"continue\":\"$it\"" }.orEmpty()}},""" +
                """"columnDefinitions":[{"name":"Name","type":"string","format":"name"},{"name":"Age","type":"string"}],""" +
                """"rows":[${names.joinToString(",") { """{"cells":["$it","5d"]}""" }}]}"""
            ).encodeToByteArray(),
    )

    @Test
    fun foundAndMissingByNameFromOneTableWithoutObjects() = runTest {
        val rig = Rig(this)
        rig.client.setRaw(pods(), table("web-1", "web-2"))
        val answers = rig.resources.lookup(listOf(pod("web-1"), pod("gone"), pod("web-2")))
        assertEquals(
            mapOf(pod("web-1") to LookupAnswer.Found, pod("gone") to LookupAnswer.NotFound, pod("web-2") to LookupAnswer.Found),
            answers,
        )
        val read = rig.client.calls.single()
        assertEquals(Verb.GET_RAW, read.verb)
        assertTrue("includeObject=None" in read.path && "limit=${RelationLimits.PAGE}" in read.path, read.path)
    }

    @Test
    fun oneNameIsAskedByItsFieldSelector() = runTest {
        val rig = Rig(this)
        rig.client.setRaw(pods(), table("web-1"))
        assertEquals(mapOf(pod("web-1") to LookupAnswer.Found), rig.resources.lookup(listOf(pod("web-1"))))
        val path = rig.reads.single()
        assertTrue("fieldSelector=metadata.name%3Dweb-1" in path || "fieldSelector=metadata.name=web-1" in path, path)
    }

    /**
     * Review of A3, item 1: a Secret is never read, and nothing of one is decoded: no GET, no list of objects or of their
     * metadata (whose `last-applied-configuration` annotation holds the values), only rows of cells. An answer that does
     * not begin as a Table, as a plain list of Secrets with that annotation would, is refused unparsed.
     */
    @Test
    fun nothingOfASecretButItsNameIsRead() = runTest {
        val rig = Rig(this)
        val secrets = "/api/v1/namespaces/team-a/secrets"
        rig.client.setRaw(secrets, table("db"))
        val secret = ObjectRef(GroupKind.SECRET, "team-a", "db")
        assertEquals(mapOf(secret to LookupAnswer.Found), rig.resources.lookup(listOf(secret)))
        assertEquals(listOf(Verb.GET_RAW), rig.client.calls.map { it.verb })
        assertTrue(rig.reads.all { "includeObject=None" in it }, "${rig.reads}")

        val plain = """{"kind":"SecretList","apiVersion":"v1","items":[{"metadata":{"name":"db2","annotations":""" +
            """{"kubectl.kubernetes.io/last-applied-configuration":"{\"data\":{\"password\":\"RkFLRQ==\"}}"}},""" +
            """"data":{"password":"RkFLRQ=="}}]}"""
        rig.client.setRaw(secrets, RawResponse(200, "application/json", plain.encodeToByteArray()))
        val other = ObjectRef(GroupKind.SECRET, "team-a", "db2")
        val answer = assertIs<LookupAnswer.Failed>(rig.resources.lookup(listOf(other)).getValue(other))
        assertIs<KubeFailure.Unexpected>(answer.failure)
    }

    /** Review of A3, item 2: an answer over the size a lookup takes is not parsed, and its targets say so. */
    @Test
    fun anAnswerTooLargeIsNotParsed() = runTest {
        val rig = Rig(this)
        val big = "x".repeat(RelationLimits.MAX_READ_BYTES + 1).encodeToByteArray()
        rig.client.setRaw(pods(), RawResponse(200, LookupReads.TABLE, big))
        val answers = rig.resources.lookup(listOf(pod("a"), pod("b")))
        assertEquals(listOf(pod("a"), pod("b")).associateWith { LookupAnswer.NotLooked(NotLookedUp.SIZE) }, answers)
    }

    /** Under the size, but with more values than kube-kmp reads: it is said as a size too, not as an answer without a Table. */
    @Test
    fun anAnswerWithTooManyValuesIsTooLarge() = runTest {
        val rig = Rig(this)
        val many = """{"kind":"Table","rows":[""" + "1,".repeat(1_000_000) + "1]}"
        assertTrue(many.length < RelationLimits.MAX_READ_BYTES)
        rig.client.setRaw(pods(), RawResponse(200, LookupReads.TABLE, many.encodeToByteArray()))
        assertEquals(mapOf(pod("a") to LookupAnswer.NotLooked(NotLookedUp.SIZE)), rig.resources.lookup(listOf(pod("a"))))
    }

    /** The reviewer's plant "100 references leading to 100 GETs": 8 reads for 50 targets at most, the rest not looked up. */
    @Test
    fun theCapsHoldInFrontOfTheCluster() = runTest {
        val rig = Rig(this)
        val targets = (1..20).flatMap { namespace -> (1..5).map { pod("p$it", "ns-$namespace") } }
        (1..20).forEach { rig.client.setRaw(pods("ns-$it"), table()) }
        val answers = rig.resources.lookup(targets)
        assertEquals(RelationLimits.MAX_READS, rig.reads.size)
        assertEquals(RelationLimits.MAX_READS * 5, answers.values.count { it == LookupAnswer.NotFound })
        assertEquals(targets.size - RelationLimits.MAX_READS * 5, answers.values.count { it == LookupAnswer.NotLooked(NotLookedUp.READS) })
        val many = (1..80).map { pod("p$it") }
        val rig2 = Rig(this)
        rig2.client.setRaw(pods(), table())
        val one = rig2.resources.lookup(many)
        assertEquals(1, rig2.reads.size)
        assertEquals(RelationLimits.MAX_TARGETS, one.values.count { it == LookupAnswer.NotFound })
    }

    @Test
    fun aNameThatIsNoNameIsNeverSent() = runTest {
        val rig = Rig(this)
        val hostile = listOf(pod("a,metadata.namespace!=x"), pod("a=b"), pod("../x"), pod("ok", "Team,A"))
        val answers = rig.resources.lookup(hostile)
        assertEquals(hostile.associateWith { LookupAnswer.Unreadable }, answers)
        assertTrue(rig.client.calls.isEmpty())
    }

    /** Review of A3, item 5: the scope of the kind decides the read; a namespaced kind without a namespace is not read. */
    @Test
    fun aTargetIsReadInTheScopeOfItsKind() = runTest {
        val rig = Rig(this)
        rig.client.setRaw("/api/v1/nodes", table("n1"))
        val node = ObjectRef(GroupKind("", "Node"), "team-a", "n1")
        val otherNode = ObjectRef(GroupKind("", "Node"), "team-b", "n1")
        val unscoped = ObjectRef(GroupKind.POD, null, "p")
        val answers = rig.resources.lookup(listOf(node, otherNode, unscoped))
        assertEquals(mapOf(node to LookupAnswer.Found, otherNode to LookupAnswer.Found, unscoped to LookupAnswer.Unreadable), answers)
        assertEquals(listOf("/api/v1/nodes"), rig.reads.map { it.substringBefore('?') })
    }

    @Test
    fun aForbiddenListNamesTheMissingPermission() = runTest {
        val rig = Rig(this)
        rig.client.failNext(
            Verb.GET_RAW,
            KubeException.Api(
                KubeStatus(
                    code = 403,
                    status = "Failure",
                    reason = "Forbidden",
                    message = "secrets is forbidden: User \"ada\" cannot list resource \"secrets\" in API group \"\" " +
                        "in the namespace \"team-a\"",
                ),
            ),
        )
        val secret = ObjectRef(GroupKind.SECRET, "team-a", "db")
        val answer = assertIs<LookupAnswer.Forbidden>(rig.resources.lookup(listOf(secret)).getValue(secret))
        assertEquals("list", answer.failure.query.verb)
        assertEquals("secrets", answer.failure.query.resource)
        assertEquals("team-a", answer.failure.namespace)
    }

    @Test
    fun anUnreachableClusterAndAnUnservedKindEachSayWhat() = runTest {
        val rig = Rig(this)
        rig.client.failNext(Verb.GET_RAW, KubeFixtures.unreachable())
        val answer = rig.resources.lookup(listOf(pod("web-1"))).getValue(pod("web-1"))
        assertIs<KubeFailure.Unreachable>(assertIs<LookupAnswer.Failed>(answer).failure)
        val gadget = ObjectRef(GroupKind("example.com", "Gadget"), "team-a", "g")
        assertEquals(mapOf(gadget to LookupAnswer.NotFound), rig.resources.lookup(listOf(gadget)))
    }

    /** Review of A3, item 4: a name not on a page that ended early was not looked up, and says why. */
    @Test
    fun aPageThatEndsEarlySaysNothingOfTheNamesItDidNotHold() = runTest {
        val rig = Rig(this)
        rig.client.setRaw(pods(), table("p-0000", continueToken = "next"))
        val answers = rig.resources.lookup(listOf(pod("p-0000"), pod("p-9999")))
        assertEquals(LookupAnswer.Found, answers[pod("p-0000")])
        assertEquals(LookupAnswer.NotLooked(NotLookedUp.PAGE), answers[pod("p-9999")])
    }

    /** A target that was missing may be created any moment: its answer is not kept for long. */
    @Test
    fun aMissingTargetIsReadAgainSoon() = runTest {
        val rig = Rig(this)
        rig.client.setRaw(pods(), table("web-1"))
        repeat(2) { rig.resources.lookup(listOf(pod("new"))) }
        assertEquals(1, rig.reads.size, "not in a burst")
        rig.client.setRaw(pods(), table("web-1", "new"))
        rig.time.advanceBy(3.seconds)
        assertEquals(mapOf(pod("new") to LookupAnswer.Found), rig.resources.lookup(listOf(pod("new"))))
    }

    /** Review of A3, item 3: the session keeps an answer for a short while; a failure is not kept. */
    @Test
    fun anAnswerIsKeptForAShortWhile() = runTest {
        val rig = Rig(this)
        rig.client.setRaw(pods(), table("web-1"))
        repeat(3) { rig.resources.lookup(listOf(pod("web-1"), pod("gone"))) }
        assertEquals(1, rig.reads.size)
        rig.time.advanceBy(LookupReads.TTL + 1.seconds)
        rig.resources.lookup(listOf(pod("web-1"), pod("gone")))
        assertEquals(2, rig.reads.size)
        rig.client.failNext(Verb.GET_RAW, KubeFixtures.unreachable())
        rig.resources.lookup(listOf(pod("other")))
        rig.resources.lookup(listOf(pod("other")))
        assertEquals(4, rig.reads.size)
    }
}
