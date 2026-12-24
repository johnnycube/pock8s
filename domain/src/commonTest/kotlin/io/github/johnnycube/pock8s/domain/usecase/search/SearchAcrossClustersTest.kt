package io.github.johnnycube.pock8s.domain.usecase.search

import io.github.johnnycube.pock8s.domain.model.AuthRef
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterHits
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterNames
import io.github.johnnycube.pock8s.domain.model.ClusterNavState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NameCut
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SearchPolicy
import io.github.johnnycube.pock8s.domain.model.SearchStatus
import io.github.johnnycube.pock8s.domain.model.ServerBinding
import io.github.johnnycube.pock8s.domain.model.SessionPolicy
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.session.DefaultClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSession
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessionFactory
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeNameIndexPort
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Backlog M7-2: an object found across three clusters, and what a dead, a signed-out and a forbidden cluster show. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchAcrossClustersTest {
    private val pin = CaFingerprint("aa".repeat(32))

    /** Pinned, as every cluster the user has opened once: an unpinned one is not searched at all. */
    private fun pinned(id: String) =
        Fixtures.cluster(
            id = id,
            name = id,
            code = id.uppercase().repeat(3),
            endpoint = Fixtures.endpoint("https://$id.example.com:6443").withPin(pin),
        )

    private val a = pinned("a")
    private val b = pinned("b")
    private val c = pinned("c")
    private val d = pinned("d")
    private val clusters = FakeClusterRepository(listOf(a, b, c))
    private val navigation = FakeNavigationStateStore()
    private val sessions = FakeClusterSessions()
    private val time = TestTime()
    private val policy = SearchPolicy(pageLimit = 3)
    private val search = SearchAcrossClusters(sessions, clusters, navigation, time, policy)

    private fun port(id: ClusterId): FakeNameIndexPort = sessions.session(id).names

    private fun pod(name: String, namespace: String = "shop") = ObjectRef(GroupKind.POD, namespace, name)

    private fun hits(names: List<ClusterNames>, query: String) = names.map { ClusterHits.of(it, query, policy.kinds, policy.maxHits) }

    @Test
    fun anObjectIsFoundAcrossThreeClusters() = runTest {
        port(a.id).objects += pod("api-1")
        port(b.id).objects += listOf(pod("api-2", "web"), ObjectRef(GroupKind.DEPLOYMENT, "web", "api"))
        port(c.id).objects += ObjectRef(SearchPolicy.INGRESS, "gateway", "api-ingress")

        val found = hits(search().last(), "api")

        assertEquals(listOf(a.id, b.id, c.id), found.map { it.cluster })
        assertEquals(listOf(SearchStatus.DONE, SearchStatus.DONE, SearchStatus.DONE), found.map { it.status })
        assertEquals(
            listOf(listOf("pod/api-1"), listOf("deployment/api", "pod/api-2"), listOf("ingress/api-ingress")),
            found.map { cluster -> cluster.hits.map { it.label } },
            "the exact name ranks first, then names that start with the text",
        )
        assertTrue(sessions.opened.isEmpty(), "the search opens no live session")
        assertEquals(listOf(a.id, b.id, c.id), sessions.glanced)
    }

    @Test
    fun eachClusterCostsOneVersionAndOneMetadataPagePerKind() = runTest {
        clusters.save(d)
        search().last()

        val requests = port(a.id).requests
        assertEquals(policy.kinds.size, requests.size, "one page per kind, no second page, no request per namespace")
        assertEquals(policy.kinds.toSet(), requests.map { it.kind }.toSet())
        assertTrue(requests.all { it.namespace == null && it.limit == 3 })
        assertEquals(1, sessions.session(a.id).summary.versionRequests)
    }

    @Test
    fun liveCachesAnswerFirstAndLiveClustersAreReadBeforeTheOthers() = runTest {
        sessions.open(c.id)
        port(c.id).cache += pod("api-cached")
        port(c.id).objects += pod("api-cached")
        port(a.id).objects += pod("api-a")

        val emissions = search().toList()

        val first = emissions.first()
        assertEquals(listOf(c.id, a.id, b.id), first.map { it.cluster }, "the live cluster leads")
        assertEquals(ClusterNames.Searching(c.id, listOf(pod("api-cached"))), first[0], "its cached names come without a request")
        assertEquals(ClusterNames.Waiting(a.id), first[1])
        assertEquals(listOf("pod/api-cached"), hits(first, "api")[0].hits.map { it.label })
        assertEquals(listOf(c.id, a.id, b.id), sessions.glanced)
        assertEquals(listOf(c.id), sessions.opened, "only the test's own open")
    }

    @Test
    fun aDeadClusterIsGivenUpAndTheNextOneWaitsItsTurn() = runTest {
        sessions.session(a.id).summary.silent = true
        port(b.id).objects += pod("api-b")

        val emissions = mutableListOf<List<ClusterNames>>()
        val job = launch { search().toList(emissions) }
        runCurrent()
        assertIs<ClusterNames.Searching>(emissions.last()[0])
        assertEquals(ClusterNames.Waiting(b.id), emissions.last()[1], "one cluster without a session at a time")

        advanceTimeBy(policy.reachTimeout + 1.seconds)
        job.join()
        val last = hits(emissions.last(), "api")
        assertEquals(SearchStatus.UNREACHABLE, last[0].status)
        assertEquals(KubeFailure.Timeout, last[0].failure)
        assertEquals(listOf("pod/api-b"), last[1].hits.map { it.label })
        assertTrue(currentTime < 10_000, "a dead cluster costs its reach timeout, not more")
    }

    @Test
    fun aClusterThatNeedsALoginShowsSignInAndNothingIsOpened() = runTest {
        sessions.failures[b.id] = KubeFailure.LoginRequired(IdentityId("ops"))
        sessions.session(c.id).summary.version = Outcome.Failure(KubeFailure.ConsentRequired(IdentityId("ops"), c.endpoint.origin, 0))

        val last = hits(search().last(), "x")

        assertEquals(listOf(SearchStatus.DONE, SearchStatus.SIGN_IN, SearchStatus.SIGN_IN), last.map { it.status })
        assertTrue(sessions.opened.isEmpty())
        assertTrue(port(b.id).requests.isEmpty(), "no list without a login")
    }

    @Test
    fun aForbiddenClusterSaysSoAndAPartlyForbiddenOneIsPartial() = runTest {
        port(b.id).decide = { _, _ -> false }
        port(c.id).decide = { _, query -> query.resource != "secrets" }

        val last = hits(search().last(), "x")

        assertEquals(listOf(SearchStatus.DONE, SearchStatus.FORBIDDEN, SearchStatus.PARTIAL), last.map { it.status })
    }

    @Test
    fun aKindRefusedClusterWideIsReadInTheNamespaceLastLookedAt() = runTest {
        navigation.saveClusterState(a.id, ClusterNavState(namespace = NamespaceScope.Named("team-a")))
        port(a.id).decide = { namespace, query -> namespace == "team-a" || query.resource == "namespaces" }
        port(a.id).objects += listOf(pod("api", "team-a"), pod("api", "team-b"))

        val ready = search().last()[0] as ClusterNames.Ready

        assertEquals(listOf(pod("api", "team-a")), ready.names)
        assertEquals("team-a", ready.namespace)
        assertEquals(setOf(GroupKind.NODE), ready.refused, "a cluster-scoped kind has no namespace to fall back to")
    }

    @Test
    fun aKindWithMoreThanAPageIsCutAndSaysHowMany() = runTest {
        port(a.id).objects += (1..5).map { pod("api-$it") }

        val ready = search().last()[0] as ClusterNames.Ready
        val row = ClusterHits.of(ready, "api", policy.kinds, policy.maxHits)

        assertEquals(listOf(NameCut(GroupKind.POD, read = 3, total = 5)), ready.cut)
        assertEquals(SearchStatus.CUT, row.status)
        assertEquals(3, row.hits.size)
    }

    @Test
    fun aKindTheServerDoesNotServeIsNoFailure() = runTest {
        port(a.id).unserved += SearchPolicy.INGRESS

        assertEquals(SearchStatus.DONE, hits(search().last(), "x")[0].status)
    }

    /** A kind the server lacks counts neither way: the rest refused is "No permission", the rest failing is the failure. */
    @Test
    fun anUnservedKindTurnsNeitherARefusalNorAFailureIntoPartial() = runTest {
        port(a.id).unserved += SearchPolicy.INGRESS
        port(a.id).decide = { _, _ -> false }
        port(b.id).unserved += SearchPolicy.INGRESS
        policy.kinds.filter { it != SearchPolicy.INGRESS }.forEach { port(b.id).failures[it] = KubeFailure.Unreachable() }

        val last = hits(search().last(), "x")

        assertEquals(SearchStatus.FORBIDDEN, last[0].status)
        assertEquals(SearchStatus.UNREACHABLE, last[1].status)
        assertEquals(KubeFailure.Unreachable(), last[1].failure)
    }

    /** A live session's lists hold names beyond the page; its answer keeps them. */
    @Test
    fun aLiveClusterAnswerKeepsTheNamesItsListsHold() = runTest {
        sessions.open(a.id)
        port(a.id).objects += (1..4).map { pod("api-$it") }
        port(a.id).cache += pod("api-9")

        val ready = search().last()[0] as ClusterNames.Ready

        assertEquals((1..3).map { pod("api-$it") } + pod("api-9"), ready.names)
    }

    /** One slow live cluster does not hold up the first cluster without a session. */
    @Test
    fun theClustersWithoutASessionStartWithoutWaitingForTheLiveOnes() = runTest {
        sessions.open(c.id)
        port(c.id).delays[GroupKind.POD] = 6.seconds
        port(a.id).objects += pod("api-a")

        val emissions = mutableListOf<List<ClusterNames>>()
        val job = launch { search().toList(emissions) }
        runCurrent()

        assertIs<ClusterNames.Searching>(emissions.last()[0], "the live one still reads")
        assertIs<ClusterNames.Ready>(emissions.last()[1], "the first other one is read meanwhile")
        assertIs<ClusterNames.Ready>(emissions.last()[2], "and the next one after it")
        job.join()
    }

    /** The line flips between a search and a kind as it is typed: names read a moment ago are not read again. */
    @Test
    fun namesAreKeptForAWhileAndNotAfterARenewal() = runTest {
        fun glances(id: ClusterId) = sessions.glanced.count { it == id }
        search().last()
        search().last()
        assertEquals(listOf(1, 1), listOf(glances(a.id), glances(b.id)), "kept")

        sessions.renew(listOf(a.id))
        search().last()
        assertEquals(listOf(2, 1), listOf(glances(a.id), glances(b.id)), "a renewed session is read again")

        time.advanceBy(policy.keepNames + 1.seconds)
        search().last()
        assertEquals(listOf(3, 2), listOf(glances(a.id), glances(b.id)), "kept names expire")
    }

    /** A refusal the live session already knows is not asked again: straight to the namespace. */
    @Test
    fun aDenialTheLiveSessionKnowsSavesTheRequest() = runTest {
        sessions.open(a.id)
        val list = AccessQuery("list", "", "pods")
        val session = sessions.session(a.id)
        session.access.answers[list] = false
        session.accessCache.answer(null, list)
        port(a.id).decide = { namespace, query -> namespace != null || query != list }

        search().last()

        assertEquals(listOf<String?>("default"), port(a.id).requests.filter { it.kind == GroupKind.POD }.map { it.namespace })
    }

    /** A cluster never pinned is "Not trusted yet": no glance, so no probe, no pin and no consent from a search. */
    @Test
    fun anUnpinnedClusterIsNeverGlancedAndThroughTheRealGateNothingIsPinned() = runTest {
        val unpinned = Fixtures.cluster(id = "new", name = "new", endpoint = Fixtures.endpoint("https://new.example.com:6443"))
        clusters.save(unpinned)
        assertEquals(SearchStatus.NOT_TRUSTED_YET, hits(search().last(), "x").last().status)
        assertTrue(unpinned.id !in sessions.glanced)

        val identity = IdentityId("ops")
        val oidc = unpinned.copy(auth = AuthRef.Oidc(identity))
        val rig = RealGate(oidc)
        rig.consent.allow(identity, ServerBinding(oidc.endpoint.origin))
        val consentBefore = rig.consent.allowed(identity)

        val last = SearchAcrossClusters(rig.gate, rig.repository, navigation, time, policy)().last()

        assertEquals(SearchStatus.NOT_TRUSTED_YET, hits(last, "x").single().status)
        assertEquals(oidc, rig.repository[oidc.id], "no pin saved")
        assertEquals(consentBefore, rig.consent.allowed(identity), "no consent change")
        assertTrue(rig.factory.created.isEmpty())
    }

    @Test
    fun aCancelledSearchClosesTheSessionItsGlanceOpened() = runTest {
        val rig = RealGate(a) { it.names.silent = true }

        val job = launch { SearchAcrossClusters(rig.gate, rig.repository, navigation, time, policy)().collect {} }
        runCurrent()
        val session = rig.factory.created.single()
        assertFalse(session.closed)
        job.cancel()
        job.join()

        assertTrue(session.closed)
        assertTrue(rig.gate.live.value.isEmpty())
    }

    @Test
    fun aLockWhileAGlanceReadsEndsTheClusterAsLocked() = runTest {
        val rig = RealGate(a) { it.names.delays[GroupKind.POD] = 2.seconds }

        val emissions = mutableListOf<List<ClusterNames>>()
        val job = launch { SearchAcrossClusters(rig.gate, rig.repository, navigation, time, policy)().toList(emissions) }
        advanceTimeBy(1.seconds)
        rig.gate.disposeAll()
        job.join()

        assertEquals(SearchStatus.LOCKED, hits(emissions.last(), "x").single().status)
        assertTrue(rig.factory.created.single().closed)
    }

    /** The real session gate over one cluster, with fakes behind it that count what it did. */
    private inner class RealGate(config: ClusterConfig, onCreate: (FakeClusterSession) -> Unit = {}) {
        val factory = FakeClusterSessionFactory(onCreate)
        val repository = FakeClusterRepository(listOf(config))
        val consent = FakeIdentityConsentStore()
        val gate = DefaultClusterSessions(
            factory,
            repository,
            consent,
            FakeCredentialVault(),
            time,
            CheckLocalNetwork(FakeLocalNetworkAccess()),
            SessionPolicy(3, 5.minutes),
        )
    }

    @Test
    fun aLockWhileReadingIsNoAnswer() = runTest {
        port(a.id).failures[GroupKind.POD] = KubeFailure.VaultLocked

        val last = hits(search().last(), "x")

        assertEquals(SearchStatus.LOCKED, last[0].status)
    }

    /** Only a cluster the search did not contact for want of a pin is "Not trusted yet"; a changed CA needs a review. */
    @Test
    fun aChangedOrUnverifiedCaIsReviewServerAndOnlyAMissingPinIsNotTrustedYet() {
        fun status(failure: KubeFailure) = ClusterHits.of(ClusterNames.Failed(a.id, failure), "x", policy.kinds, max = 8).status
        assertEquals(SearchStatus.NOT_TRUSTED_YET, status(KubeFailure.TlsUntrusted(notPinnedYet = true)))
        assertEquals(SearchStatus.REVIEW_SERVER, status(KubeFailure.TlsUntrusted()))
        assertEquals(SearchStatus.REVIEW_SERVER, status(KubeFailure.CaChanged(pin, CaFingerprint("bb".repeat(32)))))
    }

    @Test
    fun aClientKeyAndAMissingCredentialAreNotCalledUnreachable() {
        fun status(failure: KubeFailure) = ClusterHits.of(ClusterNames.Failed(a.id, failure), "x", policy.kinds, max = 8).status
        assertEquals(SearchStatus.CONFIRM_IDENTITY, status(KubeFailure.ClientKeyNeedsAuthentication))
        assertEquals(SearchStatus.ADD_CREDENTIAL, status(KubeFailure.CredentialMissing))
    }

    @Test
    fun hitsAreCappedAndTheRestCounted() {
        val names = ClusterNames.Ready(a.id, (1..12).map { pod("api-$it") })
        val row = ClusterHits.of(names, "API", policy.kinds, max = 8)
        assertEquals(8, row.hits.size)
        assertEquals(4, row.more)
        assertEquals(emptyList(), ClusterHits.of(names, "  ", policy.kinds, max = 8).hits)
    }

    /**
     * The proof that the search asks nothing: through the real session gate, an OIDC cluster without consent fails
     * before any session is created, so no credential is read, no token refreshed and no login opened.
     */
    @Test
    fun throughTheRealGateNoSessionIsCreatedForAClusterThatNeedsTheUser() = runTest {
        val factory = FakeClusterSessionFactory()
        val repository = FakeClusterRepository()
        val gate = DefaultClusterSessions(
            factory,
            repository,
            FakeIdentityConsentStore(),
            FakeCredentialVault(),
            time,
            CheckLocalNetwork(FakeLocalNetworkAccess()),
            SessionPolicy(3, 5.minutes),
        )
        val oidc = Fixtures.cluster(id = "oidc", endpoint = Fixtures.endpoint("https://oidc.example").withPin(pin))
            .copy(auth = AuthRef.Oidc(IdentityId("ops")))
        repository.save(oidc)
        val real = SearchAcrossClusters(gate, repository, navigation, time, policy)

        val last = real().last().map { ClusterHits.of(it, "x", policy.kinds, policy.maxHits) }

        assertEquals(SearchStatus.SIGN_IN, last.single().status)
        assertTrue(factory.created.isEmpty(), "no session, so no credential was used")
        assertTrue(gate.live.value.isEmpty())
    }
}
