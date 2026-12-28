package io.github.johnnycube.pock8s.feature.shell.home

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.model.NodeCount
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.testing.Observed
import io.github.johnnycube.pock8s.feature.shell.home.HomeHarness.Companion.LAB
import io.github.johnnycube.pock8s.feature.shell.home.HomeHarness.Companion.PROD
import io.github.johnnycube.pock8s.feature.shell.home.HomeHarness.Companion.STAGING
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Home's ViewModel: who is asked when, what an unreachable cluster costs the others, what is kept. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val harness = HomeHarness()

    private fun homeTest(savedState: SavedStateHandle = SavedStateHandle(), block: suspend TestScope.(HomeViewModel) -> Unit) =
        runTest(StandardTestDispatcher()) {
            val viewModel = harness.viewModel(backgroundScope, savedState)
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
            block(viewModel)
        }

    private fun HomeViewModel.of(id: ClusterId) = state.value.clusters[id] ?: ClusterStatus()

    private fun HomeViewModel.feed() = state.value.feed.map { "${it.item.cluster.value} ${it.item.ref.label}" }

    private fun everyone(viewModel: HomeViewModel) = viewModel.onIntent(HomeIntent.Refresh)

    @Test
    fun `opening Home asks the pinned clusters and those with a session and no other`() = homeTest { viewModel ->
        harness.sessions.open(LAB)
        runCurrent()

        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()

        assertEquals(setOf(PROD, LAB), harness.sessions.glanced.toSet())
        assertNotNull(viewModel.of(PROD).summary)
        assertNotNull(viewModel.of(LAB).summary)
        assertEquals(ClusterStatus(), viewModel.of(STAGING), "the rest waits until the user asks")
        assertEquals(setOf(PROD), viewModel.state.value.pinned)
    }

    @Test
    fun `an unreachable cluster does not block the others`() = homeTest { viewModel ->
        harness.port(PROD).silent = true
        harness.port(LAB).objects[GroupKind.POD] = listOf(Observed.pod("api-crash", waiting = "CrashLoopBackOff"))
        harness.store.save(PROD, LastKnownSummary(harness.time.now() - 14.minutes, "v1.34.2", NodeCount(12, 12), failed = 2, warnings = 5))

        everyone(viewModel)
        runCurrent()

        assertTrue(viewModel.of(PROD).checking, "production has not answered")
        assertFalse(viewModel.of(LAB).checking)
        assertFalse(viewModel.of(STAGING).checking)
        assertEquals(listOf("lab pod/api-crash"), viewModel.feed(), "the lab's problem is on screen while production is silent")
        assertTrue(viewModel.state.value.refreshing)

        advanceTimeBy(4.seconds)
        runCurrent()

        val production = viewModel.of(PROD)
        assertEquals(KubeFailure.Timeout, production.failure)
        assertFalse(production.checking)
        assertEquals(listOf(2, 5), production.known?.run { listOf(failed, warnings) }, "shown with what was known 14 minutes ago")
        assertFalse(viewModel.state.value.refreshing)
    }

    @Test
    fun `the feed merges the clusters by severity and then by recency`() = homeTest { viewModel ->
        val now = harness.time.now()
        harness.port(PROD).objects[GroupKind.POD] = listOf(
            Observed.pod("old-crash", waiting = "CrashLoopBackOff", since = now - 60.minutes),
            Observed.pod("pending", phase = "Pending", unschedulable = true, since = now),
        )
        harness.port(LAB).objects[GroupKind.NODE] = listOf(Observed.node("pi-4", ready = "False", since = now - 12.minutes))
        harness.port(STAGING).objects[GroupKind.DEPLOYMENT] =
            listOf(Observed.workload("api", desired = 3, ready = 1, since = now - 1.minutes))

        everyone(viewModel)
        runCurrent()

        assertEquals(listOf("lab node/pi-4", "prod pod/old-crash", "prod pod/pending", "staging deployment/api"), viewModel.feed())
        assertTrue(viewModel.state.value.feed.none { it.stale })
    }

    @Test
    fun `a cluster that stops answering keeps its last answer as last known`() = homeTest { viewModel ->
        harness.port(PROD).objects[GroupKind.POD] = listOf(Observed.pod("api-crash", waiting = "CrashLoopBackOff"))
        everyone(viewModel)
        runCurrent()
        val checkedAt = harness.time.now()

        harness.time.advanceBy(14.minutes)
        harness.port(PROD).version = Outcome.Failure(KubeFailure.Unreachable())
        everyone(viewModel)
        runCurrent()

        val production = viewModel.of(PROD)
        assertEquals(KubeFailure.Unreachable(), production.failure)
        assertEquals(checkedAt, production.known?.checkedAt)
        assertEquals(1, production.known?.failed)
        val row = viewModel.state.value.feed.single()
        assertTrue(row.stale, "the row stays, marked as what was known")
        assertEquals(checkedAt, row.checkedAt)

        harness.port(PROD).version = Outcome.Success("v1.34.2")
        harness.port(PROD).objects.clear()
        everyone(viewModel)
        runCurrent()
        assertNull(viewModel.of(PROD).failure)
        assertEquals(emptyList(), viewModel.feed())
    }

    @Test
    fun `opening again within a minute asks nobody and a refresh or a check asks at once`() = homeTest { viewModel ->
        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()
        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()
        assertEquals(listOf(PROD), harness.sessions.glanced, "coming back from a list does not ask again")

        viewModel.onIntent(HomeIntent.Check(STAGING))
        runCurrent()
        assertEquals(listOf(PROD, STAGING), harness.sessions.glanced)

        everyone(viewModel)
        runCurrent()
        assertEquals(5, harness.sessions.glanced.size, "a refresh asks every cluster, whenever it was asked last")

        harness.time.advanceBy(61.seconds)
        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()
        assertEquals(PROD, harness.sessions.glanced.last())
        assertEquals(6, harness.sessions.glanced.size)
    }

    @Test
    fun `a cluster is not asked twice at the same time`() = homeTest { viewModel ->
        harness.port(PROD).silent = true
        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()
        everyone(viewModel)
        viewModel.onIntent(HomeIntent.Check(PROD))
        runCurrent()
        assertEquals(1, harness.sessions.glanced.count { it == PROD })
    }

    @Test
    fun `nothing is asked while the app is locked and no cluster is shown as failed for it`() = homeTest { viewModel ->
        harness.sessions.disposeAll()

        viewModel.onIntent(HomeIntent.Opened)
        everyone(viewModel)
        runCurrent()

        assertTrue(listOf(PROD, STAGING, LAB).all { harness.port(it).versionRequests == 0 })
        assertEquals(ClusterStatus(), viewModel.of(PROD), "locked is not a state of the cluster")

        harness.sessions.resume()
        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()
        assertNotNull(viewModel.of(PROD).summary, "the lock does not count as asked a moment ago")
    }

    /** A lock or a renewal that closed the session half way: no answer, no failure, and opening Home asks again. */
    @Test
    fun `a check cut short by a closed session shows what was there and is asked again on open`() = homeTest { viewModel ->
        harness.port(PROD).failures[GroupKind.POD] = KubeFailure.SessionClosed

        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()

        assertEquals(ClusterStatus(), viewModel.of(PROD), "nothing shown as failed, nothing new known")
        assertTrue(harness.store.summaries.value.isEmpty())
        harness.port(PROD).failures.clear()
        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()
        assertEquals(2, harness.sessions.glanced.count { it == PROD }, "an interrupted check does not count as asked")
        assertNotNull(viewModel.of(PROD).summary)
    }

    /** The checks belong to Home on screen: leaving it, or the app going to the background, stops them. */
    @Test
    fun `leaving Home stops the checks it started and opening it again asks again`() = homeTest { viewModel ->
        harness.port(PROD).delays[GroupKind.POD] = 5.seconds
        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()
        assertTrue(viewModel.of(PROD).checking)

        viewModel.onIntent(HomeIntent.Left)
        runCurrent()
        advanceTimeBy(10.seconds)
        runCurrent()

        assertEquals(ClusterStatus(), viewModel.of(PROD), "no row stays busy and nothing half read is shown")
        assertTrue(harness.store.summaries.value.isEmpty(), "nothing half read is kept")
        harness.port(PROD).delays.clear()
        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()
        assertNotNull(viewModel.of(PROD).summary)
    }

    /**
     * A rotation stops the activity and recreates Home, but the ViewModel stays: what a refresh had not finished when
     * Home left is asked again when it opens, not only the pinned clusters and those with a session.
     */
    @Test
    fun `checks cut short by leaving are asked again when Home opens`() = homeTest { viewModel ->
        listOf(PROD, STAGING, LAB).forEach { harness.port(it).delays[GroupKind.POD] = 5.seconds }
        everyone(viewModel)
        runCurrent()

        viewModel.onIntent(HomeIntent.Left)
        runCurrent()
        listOf(PROD, STAGING, LAB).forEach { harness.port(it).delays.clear() }
        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()

        assertTrue(listOf(PROD, STAGING, LAB).all { viewModel.of(it).summary != null }, "staging and the lab too, which are not pinned")
        viewModel.onIntent(HomeIntent.Left)
        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()
        assertEquals(2, harness.sessions.glanced.count { it == LAB }, "an answered cluster is not cut short any more")
    }

    @Test
    fun `a cluster that may read nothing does not count as one that answered`() = homeTest { viewModel ->
        harness.port(LAB).decide = { _, _ -> false }

        everyone(viewModel)
        runCurrent()

        assertNotNull(viewModel.of(LAB).summary)
        assertEquals(2, viewModel.state.value.answered)
    }

    @Test
    fun `a cluster that needs a login says so and the refresh goes on for the others`() = homeTest { viewModel ->
        val login = KubeFailure.LoginRequired(IdentityId("corp"))
        harness.sessions.failures[PROD] = login

        everyone(viewModel)
        runCurrent()

        assertEquals(login, viewModel.of(PROD).failure)
        assertEquals(0, harness.port(PROD).versionRequests, "no request, and nothing here can open a browser")
        assertNotNull(viewModel.of(LAB).summary)
    }

    @Test
    fun `the open feed and the last known numbers survive a new ViewModel on the same saved state`() = runTest(StandardTestDispatcher()) {
        val saved = SavedStateHandle()
        harness.port(PROD).objects[GroupKind.POD] = (1..8).map { Observed.pod("crash-$it", waiting = "CrashLoopBackOff") }
        val first = harness.viewModel(backgroundScope, saved)
        backgroundScope.launch { first.state.collect {} }
        first.onIntent(HomeIntent.Refresh)
        first.onIntent(HomeIntent.ShowAll(true))
        runCurrent()
        assertTrue(first.state.value.feedExpanded)

        val second = harness.viewModel(backgroundScope, saved)
        backgroundScope.launch { second.state.collect {} }
        runCurrent()

        assertTrue(second.state.value.feedExpanded)
        val production = second.state.value.clusters.getValue(PROD)
        assertNull(production.summary, "object names lived in the first ViewModel's memory only")
        assertEquals(8, production.known?.failed)
        assertEquals(emptyList(), second.state.value.feed)
    }

    @Test
    fun `a removed cluster leaves Home with its rows`() = homeTest { viewModel ->
        harness.port(STAGING).objects[GroupKind.POD] = listOf(Observed.pod("api-crash", waiting = "CrashLoopBackOff"))
        everyone(viewModel)
        runCurrent()
        assertEquals(listOf("staging pod/api-crash"), viewModel.feed())

        harness.repository.remove(STAGING)
        runCurrent()

        assertEquals(emptyList(), viewModel.feed())
        assertFalse(STAGING in viewModel.state.value.clusters)
    }

    @Test
    fun `the clock of the ages moves without asking anybody`() = homeTest { viewModel ->
        everyone(viewModel)
        runCurrent()
        val asked = harness.sessions.glanced.size
        harness.now.value = harness.time.now() + 5.minutes
        runCurrent()
        assertEquals(harness.time.now() + 5.minutes, viewModel.state.value.now)
        assertEquals(asked, harness.sessions.glanced.size, "nothing refreshes in the background")
    }

    /** Home asks by itself each time it opens; only what the user asked for is said (spec, "Loading and waiting"). */
    @Test
    fun `only a refresh by the user counts as asked`() = homeTest { viewModel ->
        listOf(PROD, STAGING, LAB).forEach { harness.port(it).delays[GroupKind.POD] = 5.seconds }
        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()
        assertTrue(viewModel.state.value.refreshing)
        assertFalse(viewModel.state.value.asked)

        everyone(viewModel)
        runCurrent()
        assertTrue(viewModel.state.value.asked)

        // Leaving cuts it short, and opening again goes on with it by itself.
        viewModel.onIntent(HomeIntent.Left)
        viewModel.onIntent(HomeIntent.Opened)
        runCurrent()
        assertTrue(viewModel.state.value.refreshing)
        assertFalse(viewModel.state.value.asked)
    }

    /** Its row says it, by name and with its result; the bar would say it a second time. */
    @Test
    fun `the check of one row is said by the row and not by the bar`() = homeTest { viewModel ->
        everyone(viewModel)
        runCurrent()
        assertTrue(viewModel.state.value.asked)

        harness.port(LAB).delays[GroupKind.POD] = 5.seconds
        viewModel.onIntent(HomeIntent.Check(LAB))
        runCurrent()
        assertTrue(viewModel.state.value.refreshing)
        assertFalse(viewModel.state.value.asked)
    }

    @Test
    fun `the check of one row does not silence a refresh that runs`() = homeTest { viewModel ->
        harness.port(STAGING).delays[GroupKind.POD] = 5.seconds
        everyone(viewModel)
        runCurrent()
        viewModel.onIntent(HomeIntent.Check(LAB))
        runCurrent()
        assertTrue(viewModel.state.value.refreshing)
        assertTrue(viewModel.state.value.asked)
    }

    private fun emptyHome(block: suspend TestScope.(HomeHarness, HomeViewModel) -> Unit) = runTest(StandardTestDispatcher()) {
        val empty = HomeHarness(clusters = emptyList())
        val viewModel = empty.viewModel(backgroundScope)
        backgroundScope.launch { viewModel.state.collect {} }
        runCurrent()
        block(empty, viewModel)
    }

    @Test
    fun `the demo is added and opened on the tap and never before it`() = emptyHome { empty, viewModel ->
        viewModel.onIntent(HomeIntent.Opened)
        viewModel.onIntent(HomeIntent.Refresh)
        advanceTimeBy(1.minutes)
        assertTrue(empty.repository.clusters.value.isEmpty(), "Home that opens adds nothing")

        viewModel.onIntent(HomeIntent.TryDemo)
        runCurrent()
        assertEquals(setOf(ClusterId.DEMO), empty.repository.clusters.value.keys)
        assertEquals(ClusterId.DEMO, empty.navigation.selection.value.active)
        assertEquals(GroupKind.DEPLOYMENT, empty.navigation.state(ClusterId.DEMO).value.kind)
        assertFalse(viewModel.state.value.demoFailed)
    }

    @Test
    fun `a second tap while the demo is stored starts nothing`() = emptyHome { empty, viewModel ->
        var saves = 0
        val stored = CompletableDeferred<Unit>()
        empty.beforeSave = {
            saves++
            stored.await()
        }
        repeat(2) {
            viewModel.onIntent(HomeIntent.TryDemo)
            runCurrent()
        }
        stored.complete(Unit)
        runCurrent()
        assertEquals(1, saves)
        assertEquals(setOf(ClusterId.DEMO), empty.repository.clusters.value.keys)
    }

    @Test
    fun `a demo that could not be stored is said until the next try or until Home is left`() = emptyHome { empty, viewModel ->
        empty.beforeSave = { error("disk full") }
        viewModel.onIntent(HomeIntent.TryDemo)
        runCurrent()
        assertTrue(viewModel.state.value.demoFailed)
        assertNull(empty.navigation.selection.value.active)

        viewModel.onIntent(HomeIntent.Left)
        runCurrent()
        assertFalse(viewModel.state.value.demoFailed)

        viewModel.onIntent(HomeIntent.TryDemo)
        runCurrent()
        assertTrue(viewModel.state.value.demoFailed)
        empty.beforeSave = {}
        viewModel.onIntent(HomeIntent.TryDemo)
        runCurrent()
        assertFalse(viewModel.state.value.demoFailed)
        assertEquals(ClusterId.DEMO, empty.navigation.selection.value.active)
    }
}
