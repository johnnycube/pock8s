package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.CredentialProblem
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeTable
import io.github.johnnycube.kubekmp.core.TableWatchEvent
import io.github.johnnycube.kubekmp.core.UnauthenticatedReason
import io.github.johnnycube.kubekmp.core.WatchEvent
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.PODS
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.POD_COLUMNS
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.pod
import io.github.johnnycube.pock8s.data.kube.KubeFixtures.podRow
import io.github.johnnycube.pock8s.domain.model.ClusterViolation
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Review finding H4: a watch that ended is asked again by a new collection, and a login that cannot be renewed on a bad
 * connection does not end it: kube-kmp's informer tries again, and the screens show what it says.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WatchRecoveryTest {
    private val offline = KubeFailure.Unreachable("The login cannot be renewed right now")
    private val web = ObjectRef(GroupKind("", "Pod"), "team-a", "web-1")

    private class Rig(scope: TestScope) {
        val client = FakeKubeClient()

        /** What the session's credential source recorded last ([RecordingCredentialSource]). */
        var recorded: KubeFailure? = null
        private val auth = AuthContext(IdentityId("ops"), credentialFailure = { recorded })
        private val holder = ClientHolder { client }
        private val discovery = FakeDiscoveryPort(DiscoveryState.Ready(KubeFixtures.CATALOG))
        val resources = KubeResourcePort(holder, discovery, TestTime(), auth, scope.backgroundScope)
        val events = KubeEventPort(holder, TestTime(), auth, scope.backgroundScope)

        fun seed(vararg names: String) {
            client.setTable(
                KubeResourcePort.collection(PODS, NAMED),
                KubeTable(POD_COLUMNS, names.map { podRow(pod(it)) }, resourceVersion = "10"),
            )
            client.put(GroupVersionResource("", "v1", "pods"), *names.map { pod(it) }.toTypedArray())
        }

        fun count(verb: Verb): Int = client.calls.count { it.verb == verb }
    }

    /** The states of [flow] from now on, as a screen sees them. */
    private fun <T> TestScope.seen(flow: Flow<T>): MutableList<T> {
        val states = mutableListOf<T>()
        backgroundScope.launch { flow.toList(states) }
        runCurrent()
        return states
    }

    private fun Rig.pods() = resources.watchTable(PODS, NAMED, Selectors.None)

    @Test
    fun aListWhoseLoginCannotBeRenewedOnABadConnectionKeepsItsRowsAndRecoversByItself() = runTest {
        val rig = Rig(this)
        rig.seed("web-1")
        val states = seen(rig.pods())
        assertIs<ListState.Ready>(states.last())

        // The token ran out while the watch was open, and the provider cannot be reached for three more attempts.
        rig.recorded = offline
        repeat(3) { rig.client.failNext(Verb.WATCH_TABLE, unavailable()) }
        rig.client.awaitTableWatch().fail(unavailable())
        runCurrent()
        val lost = assertIs<ListState.Unreachable>(states.last(), "$states")
        assertEquals(listOf("web-1"), lost.stale?.rows?.map { it.ref.name })
        assertEquals(offline, lost.cause)
        assertTrue(lost.reconnecting)

        advanceTimeBy(6.seconds)
        runCurrent()
        assertTrue(rig.count(Verb.WATCH_TABLE) >= 3, "it tried again: ${rig.count(Verb.WATCH_TABLE)}")
        val during = states.drop(states.indexOf(lost))
        rig.recorded = null
        advanceTimeBy(1.minutes)
        runCurrent()
        assertEquals(1, assertIs<ListState.Ready>(states.last(), "$states").table.rows.size)
        assertTrue(states.none { it is ListState.Failed }, "$states")
        assertTrue(during.none { it is ListState.Syncing }, "the rows stay while it tries again: $during")
        assertTrue(during.filterIsInstance<ListState.Unreachable>().all { it.since == lost.since && it.stale != null }, "$during")

        // The watch is live again: what changes from here on arrives.
        rig.client.awaitTableWatch { it.isActive }
            .send(TableWatchEvent(POD_COLUMNS, WatchEvent.Added(podRow(pod("web-2", resourceVersion = "11")))))
        runCurrent()
        assertEquals(listOf("web-1", "web-2"), assertIs<ListState.Ready>(states.last()).table.rows.map { it.ref.name })
    }

    /**
     * A vault entry that no longer opens, or a list of allowed servers that cannot be read, is no lost connection: the cause
     * takes the rows' place, where the screen has its Retry. The informer goes on, so a store that failed once recovers.
     */
    @Test
    fun aLoginThatCannotBeReadIsToldInPlaceOfTheRows() = runTest {
        val unreadable = KubeFailure.Unexpected("The login could not be read")
        for (retry in listOf(false, true)) {
            val rig = Rig(this)
            rig.seed("web-1")
            val states = seen(rig.pods())
            assertIs<ListState.Ready>(states.last())
            rig.recorded = unreadable
            // Left to itself it fails twice more; the Retry comes when the store reads again.
            if (!retry) repeat(2) { rig.client.failNext(Verb.WATCH_TABLE, unavailable(CredentialProblem.UNSPECIFIED)) }
            rig.client.awaitTableWatch().fail(unavailable(CredentialProblem.UNSPECIFIED))
            runCurrent()
            assertEquals(ListState.Failed(unreadable), states.last())
            assertTrue(states.none { it is ListState.Unreachable }, "$states")

            rig.recorded = null
            if (retry) {
                assertIs<ListState.Ready>(seen(rig.pods()).last())
            } else {
                advanceTimeBy(1.minutes)
                runCurrent()
            }
            assertIs<ListState.Ready>(states.last(), "$states")
        }
    }

    /** A kind that is listed at an interval says the same as a watched one about a credential that cannot be had. */
    @Test
    fun aWatchedAndAPolledKindTellTheSameOfACredential() = runTest {
        val failures = mapOf(
            KubeFailure.Unexpected("The login could not be read") to false,
            KubeFailure.VaultLocked to false,
            KubeFailure.KeystoreUnavailable to true,
            KubeFailure.VaultFileUnavailable to true,
            offline to true,
        )
        for ((failure, passing) in failures) {
            for (type in listOf(PODS, PODS.copy(verbs = setOf("get", "list")))) {
                val rig = Rig(this)
                rig.recorded = failure
                rig.client.failNext(Verb.LIST_TABLE, unavailable(CredentialProblem.UNSPECIFIED))
                val last = seen(rig.resources.watchTable(type, NAMED, Selectors.None)).last()
                if (passing) {
                    assertEquals(failure, assertIs<ListState.Unreachable>(last, "$type").cause)
                } else {
                    assertEquals(ListState.Failed(failure), last, "$type")
                }
            }
        }
    }

    /** Without the provider for a long time the watch asks less and less often, half a minute apart at most. */
    @Test
    fun theLoginIsTriedAgainWithABackoff() = runTest {
        val rig = Rig(this)
        rig.recorded = offline
        repeat(200) { rig.client.failNext(Verb.LIST_TABLE, unavailable()) }
        seen(rig.pods())
        advanceTimeBy(10.minutes)
        runCurrent()
        assertTrue(rig.count(Verb.LIST_TABLE) in 15..32, "${rig.count(Verb.LIST_TABLE)} lists in ten minutes")
    }

    @Test
    fun anObjectAndTheEventsRecoverFromALoginThatCouldNotBeRenewed() = runTest {
        val rig = Rig(this)
        rig.seed("web-1")
        rig.recorded = offline
        rig.client.failNext(Verb.LIST, unavailable())
        val detail = seen(rig.resources.observe(web))
        assertEquals(offline, assertIs<ObjectState.Unreachable>(detail.last()).cause)
        rig.client.failNext(Verb.LIST, unavailable())
        val events = seen(rig.events.watch(NAMED, null))
        assertEquals(offline, assertIs<EventsState.Unreachable>(events.last()).cause)

        rig.recorded = null
        advanceTimeBy(5.seconds)
        runCurrent()
        assertIs<ObjectState.Ready>(detail.last(), "$detail")
        assertIs<EventsState.Ready>(events.last(), "$events")
    }

    /** What only the user can fix ends the watch: nothing asks again by itself, and a new collection does. */
    @Test
    fun aMissingLoginEndsTheWatchUntilTheScreenAsksAgain() = runTest {
        val login = KubeFailure.LoginRequired(IdentityId("ops"))
        val refused = KubeFailure.PolicyViolation(listOf(ClusterViolation.LOGIN_NEEDS_VERIFIED_TLS))
        val ends = mapOf(
            login to KubeException.Unauthenticated(UnauthenticatedReason.LOGIN_REQUIRED, problem = CredentialProblem.SESSION_EXPIRED),
            refused to unavailable(CredentialProblem.CA_NOT_VERIFIED),
        )
        for ((failure, error) in ends) {
            val rig = Rig(this)
            rig.seed("web-1")
            rig.recorded = failure
            rig.client.failNext(Verb.LIST, error)
            val events = seen(rig.events.watch(NAMED, null))
            assertEquals(EventsState.Failed(failure), events.last())
            advanceTimeBy(10.minutes)
            runCurrent()
            assertEquals(1, rig.count(Verb.LIST), "nothing asks again by itself")

            // Retry collects again while the first collector, another screen, is still there.
            rig.recorded = null
            val again = seen(rig.events.watch(NAMED, null))
            assertIs<EventsState.Ready>(again.last(), "$again")
            assertTrue(again.none { it is EventsState.Failed }, "the old failure is not replayed: $again")
            assertIs<EventsState.Ready>(events.last(), "the other screen recovers with it")
        }
    }

    /** A locked vault takes the rows' place, for the unlock is the point; the watch goes on after it, and Retry asks at once. */
    @Test
    fun aLockedVaultIsToldAndTheWatchGoesOnAfterTheUnlock() = runTest {
        for (retry in listOf(false, true)) {
            val rig = Rig(this)
            rig.seed("web-1")
            rig.recorded = KubeFailure.VaultLocked
            rig.client.failNext(Verb.LIST, unavailable(CredentialProblem.STORE_LOCKED))
            val events = seen(rig.events.watch(NAMED, null))
            assertEquals(EventsState.Failed(KubeFailure.VaultLocked), events.last())

            rig.recorded = null
            if (retry) {
                assertIs<EventsState.Ready>(seen(rig.events.watch(NAMED, null)).last())
            } else {
                advanceTimeBy(5.seconds)
                runCurrent()
            }
            assertIs<EventsState.Ready>(events.last(), "$events")
        }
    }

    /**
     * The informer waits up to half a minute between two attempts. A Retry on a screen without data must not wait for
     * that: it asks now. A list with rows keeps them and its watch.
     */
    @Test
    fun aRetryWithNothingToShowAsksAtOnceAndOneWithRowsKeepsThem() = runTest {
        val rig = Rig(this)
        rig.seed("web-1")
        repeat(5) { rig.client.failNext(Verb.LIST_TABLE, KubeFixtures.unreachable()) }
        repeat(10) { rig.client.failNext(Verb.LIST, KubeFixtures.unreachable()) }
        val list = seen(rig.pods())
        val detail = seen(rig.resources.observe(web))
        val events = seen(rig.events.watch(NAMED, null))
        advanceTimeBy(20.seconds)
        runCurrent()
        assertEquals(null, assertIs<ListState.Unreachable>(list.last()).stale)
        assertIs<ObjectState.Unreachable>(detail.last())
        assertIs<EventsState.Unreachable>(events.last())

        assertIs<ListState.Ready>(seen(rig.pods()).last())
        assertIs<ObjectState.Ready>(seen(rig.resources.observe(web)).last())
        assertIs<EventsState.Ready>(seen(rig.events.watch(NAMED, null)).last())

        rig.client.awaitTableWatch { it.isActive }.fail(KubeFixtures.unreachable())
        runCurrent()
        val before = rig.count(Verb.LIST_TABLE)
        val again = seen(rig.pods())
        assertEquals(1, assertIs<ListState.Unreachable>(again.single()).stale?.rows?.size)
        assertEquals(before, rig.count(Verb.LIST_TABLE))
    }

    /** Another request of the session got its token before this failure was read: the login works again, no lock. */
    @Test
    fun aLoginThatWorksAgainIsNotToldAsALockedVault() = runTest {
        for (problem in listOf(CredentialProblem.PROVIDER_UNREACHABLE, CredentialProblem.UNSPECIFIED)) {
            assertEquals(offline, KubeFailures.of(unavailable(problem), auth = AuthContext(IdentityId("ops"))))
        }
        val locked = AuthContext(IdentityId("ops"), credentialFailure = { KubeFailure.VaultLocked })
        assertEquals(KubeFailure.VaultLocked, KubeFailures.of(unavailable(CredentialProblem.UNSPECIFIED), auth = locked))
        assertEquals(KubeFailure.VaultLocked, KubeFailures.of(unavailable(CredentialProblem.UNSPECIFIED)))
    }

    private companion object {
        val NAMED = NamespaceScope.Named("team-a")

        fun unavailable(problem: CredentialProblem = CredentialProblem.PROVIDER_UNREACHABLE) =
            KubeException.Unauthenticated(UnauthenticatedReason.CREDENTIALS_UNAVAILABLE, problem = problem)
    }
}
