package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.guard.Redemption
import io.github.johnnycube.pock8s.domain.guard.StandardChange
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.ExecCloseReason
import io.github.johnnycube.pock8s.domain.model.ExecConnection
import io.github.johnnycube.pock8s.domain.model.ExecEnd
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.ExecOpening
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.DeclaredRequests
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.StandardFixtures
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.exec.ExecProgress
import io.github.johnnycube.pock8s.domain.usecase.exec.OpenExecSession
import io.github.johnnycube.pock8s.domain.usecase.write.ActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.write.InverseAction
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Every action the demo offers, through the app's own steps: `PrepareAction`, `PlanWrite`, `PreviewWrite` and `WriteGate`, with a
 * real guard and a real write window. And what the ports of the demo do with a ticket they must not take.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DemoWritesTest {
    private val web = API.copy(name = "web")

    private suspend fun ClusterSession.detail(ref: ObjectRef): ObjectDetail =
        assertIs<ObjectState.Ready>(resources.observe(ref).first(), "$ref").detail

    private suspend fun ClusterSession.yaml(ref: ObjectRef): String = resources.yaml(ref, SecretMasking.policyFor(ref.kind)).value()

    private suspend fun ClusterSession.pods(app: String): ResourceTable = table(GroupKind.POD, SHOP, Selectors(labels = "app=$app"))

    private fun ResourceTable.column(name: String): List<String> = rows.map { cell(it, name).display }

    private suspend fun ClusterSession.cells(ref: ObjectRef, vararg names: String): List<String> {
        val table = table(ref.kind, SHOP)
        val row = table.rows.single { it.ref == ref }
        return names.map { table.cell(row, it).display }
    }

    private suspend fun ClusterSession.events(of: ObjectRef): List<String> =
        assertIs<EventsState.Ready>(events.watch(SHOP, of).first()).events.map { "${it.reason}: ${it.message}" }

    private fun ObjectDetail.number(vararg path: String) = (content.at(*path) as? FieldNode.Numeric)?.literal

    @Test
    fun aScaleMakesPodsThatStartAndThenRun() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        kit.openWindow()
        val before = session.detail(web)
        val old = session.pods("web").rows.map { it.ref.name }.toSet()
        val ready = assertIs<ActionPreparation.Ready>(kit.prepared(web, StandardAction.SCALE, ActionInput.Replicas(5)))
        assertEquals(InverseAction(StandardAction.SCALE, ActionInput.Replicas(3)), ready.inverse)
        kit.act(web, StandardAction.SCALE, ActionInput.Replicas(5))

        assertEquals(listOf("3/5"), session.cells(web, "Ready"))
        val pods = session.pods("web")
        assertEquals(mapOf("Running" to 3, "ContainerCreating" to 2), pods.column("Status").groupingBy { it }.eachCount())
        val made = pods.rows.filter { it.ref.name !in old }
        assertEquals(2, made.size)
        val set = web.copy(kind = GroupKind.REPLICA_SET, name = "web-6c9d8b7f54")
        for (pod in made) {
            assertTrue(pod.ref.name.startsWith("web-6c9d8b7f54-") && pod.ref.name.length == old.first().length, pod.ref.name)
            val scheduled = session.events(pod.ref).single()
            assertTrue(scheduled.startsWith("Scheduled: Successfully assigned shop/${pod.ref.name} to demo-node-"), scheduled)
            assertEquals(session.detail(set).uid, session.detail(pod.ref).owners.single().uid)
        }
        val after = session.detail(web)
        assertEquals("5", after.number("spec", "replicas"))
        assertEquals(checkNotNull(before.generation) + 1, after.generation)
        assertTrue(checkNotNull(after.resourceVersion).toLong() > checkNotNull(before.resourceVersion).toLong())
        assertEquals(HealthState.PROGRESSING, after.health.state)
        assertTrue("\n  replicas: 5\n" in session.yaml(web))
        assertEquals("ScalingReplicaSet: Scaled up replica set web-6c9d8b7f54 from 3 to 5", session.events(web).single())

        testScheduler.advanceTimeBy(4.seconds)
        assertEquals(listOf("5/5"), session.cells(web, "Ready"))
        assertEquals(setOf("Running"), session.pods("web").column("Status").toSet())
        assertEquals(5, session.pods("web").column("IP").toSet().size)
        assertEquals(HealthState.HEALTHY, session.detail(web).health.state)
        assertTrue(checkNotNull(session.detail(web).resourceVersion).toLong() > checkNotNull(after.resourceVersion).toLong())
        assertTrue("Started: Started container web" in session.events(made.first().ref))
        assertTrue(kit.log.entries.isEmpty(), "nothing of the demo is logged")
    }

    /** What is not ready goes first, so a smaller api has only its healthy pod. */
    @Test
    fun aScaleDownTakesTheCrashingPodFirstAndDownToNone() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        kit.openWindow()
        kit.act(API, StandardAction.SCALE, ActionInput.Replicas(1))
        assertEquals(listOf(HEALTHY_API_POD), session.pods("api").rows.map { it.ref })
        assertEquals(HealthState.HEALTHY, session.detail(API).health.state)
        assertIs<ObjectState.Deleted>(session.resources.observe(CRASHING_POD).first())
        val set = API.copy(kind = GroupKind.REPLICA_SET, name = "api-7f6d5c9b84")
        assertEquals(listOf("SuccessfulDelete: Deleted pod: ${CRASHING_POD.name}"), session.events(set))
        kit.act(API, StandardAction.SCALE, ActionInput.Replicas(0))
        assertEquals(listOf("0/0"), session.cells(API, "Ready"))
        assertTrue(session.pods("api").rows.isEmpty())
        val stopped = listOf("Killing: Stopping container api", "Killing: Stopping container proxy")
        assertEquals(stopped, session.events(HEALTHY_API_POD).sorted())
    }

    /** The same said twice is one event that counts, and the count that is there already is no change at all. */
    @Test
    fun whatIsThereAlreadyChangesNothing() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        kit.openWindow()
        val before = session.everything()
        kit.act(web, StandardAction.SCALE, ActionInput.Replicas(3))
        kit.act(web, StandardAction.EDIT_LABELS, ActionInput.MetadataLines("app=web"))
        assertEquals(before, session.everything())
        repeat(2) {
            kit.act(web, StandardAction.SCALE, ActionInput.Replicas(4))
            kit.act(web, StandardAction.SCALE, ActionInput.Replicas(3))
        }
        val events = assertIs<EventsState.Ready>(session.events.watch(SHOP, web).first()).events
        assertEquals(listOf(2, 2), events.map { it.count })
    }

    /** The largest count the app lets through is carried out like any other. */
    @Test
    fun aVeryLargeScaleWorks() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        kit.openWindow()
        assertEquals(ACCEPTED, kit.send(kit.request(web, StandardAction.SCALE, ActionInput.Replicas(10_000))).last())
        testScheduler.advanceTimeBy(5.seconds)
        val pods = session.pods("web").rows
        assertEquals(10_000, pods.size)
        assertEquals(10_000, pods.map { it.uid }.toSet().size)
        assertEquals(listOf("10000/10000"), session.cells(web, "Ready"))
        assertEquals(ACCEPTED, kit.send(kit.request(web, StandardAction.SCALE, ActionInput.Replicas(2))).last())
        assertEquals(listOf("2/2"), session.cells(web, "Ready"))
    }

    @Test
    fun aRestartReplacesThePodsWithoutAGapAndMakesARevision() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        kit.openWindow()
        val old = session.pods("web").rows.map { it.ref }
        kit.act(web, StandardAction.RESTART)
        val at = kit.clock.now().wholeSeconds().toString()
        assertEquals(listOf("3/3", "3"), session.cells(web, "Ready", "Up-to-date"), "the old pods answer until the new ones do")
        assertEquals(6, session.pods("web").rows.size)
        assertTrue("kubectl.kubernetes.io/restartedAt: \"$at\"" in session.yaml(web), session.yaml(web))
        assertEquals("3", session.detail(web).annotations[DemoContent.REVISION])

        testScheduler.advanceTimeBy(4.seconds)
        val pods = session.pods("web")
        assertEquals(3, pods.rows.size)
        assertTrue(pods.rows.none { it.ref in old })
        assertEquals(setOf("Running"), pods.column("Status").toSet())
        assertEquals(at, session.detail(pods.rows.first().ref).annotations[DemoContent.RESTARTED_AT])
        assertEquals(listOf("Killing: Stopping container web"), session.events(old.first()))
        assertEquals(
            listOf(3L to true, 2L to false, 1L to false),
            session.resources.rolloutHistory(web).value().map {
                it.revision to
                    it.current
            },
        )
        val before = web.copy(kind = GroupKind.REPLICA_SET, name = "web-6c9d8b7f54")
        assertEquals(listOf("0", "0", "0"), session.cells(before, "Desired", "Current", "Ready"))
    }

    /** Only a revision that is there and does not run can be gone back to; after a restart Undo goes to the one before. */
    @Test
    fun undoGoesBackToTheRevisionBeforeARestart() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        kit.openWindow()
        for (revision in listOf(0L, 2L, 3L)) {
            val refused = ActionPreparation.Refused(ActionPreparation.Reason.NO_SUCH_REVISION)
            assertEquals(refused, kit.prepared(web, StandardAction.UNDO_ROLLOUT, ActionInput.Revision(revision)))
        }
        kit.act(web, StandardAction.RESTART)
        testScheduler.advanceTimeBy(5.seconds)
        kit.act(web, StandardAction.UNDO_ROLLOUT, ActionInput.Revision(2))
        testScheduler.advanceTimeBy(5.seconds)
        assertTrue(session.pods("web").rows.all { it.ref.name.startsWith("web-6c9d8b7f54-") })
        assertEquals(listOf("3/3"), session.cells(web, "Ready"))
        assertFalse("restartedAt" in session.yaml(web), "the pod template is the earlier one")
        assertEquals(listOf(4L, 3L, 1L), session.resources.rolloutHistory(web).value().map { it.revision })
    }

    /** Back to the version before the update: its image, its reason, and both in the history under the new number. */
    @Test
    fun undoOfTheUpdateBringsTheOldImageBack() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        kit.openWindow()
        kit.act(web, StandardAction.EDIT_ANNOTATIONS, ActionInput.MetadataLines("example.com/note=text"))
        val now = web.copy(kind = GroupKind.REPLICA_SET, name = "web-6c9d8b7f54")
        assertEquals("text", session.detail(now).annotations["example.com/note"], "copied to the ReplicaSet of now")
        kit.act(web, StandardAction.UNDO_ROLLOUT, ActionInput.Revision(1))
        testScheduler.advanceTimeBy(5.seconds)
        assertEquals(listOf("3/3"), session.cells(web, "Ready"))
        val yaml = session.yaml(web)
        assertTrue("web:2.8.0" in yaml && "web:2.8.1" !in yaml && "change-cause: Install web 2.8.0" in yaml && "example.com" !in yaml, yaml)
        val history = session.resources.rolloutHistory(web).value()
        assertEquals(listOf(3L to "Install web 2.8.0", 2L to "Update web to 2.8.1"), history.map { it.revision to it.changeCause })
    }

    /** As many old revisions as the Deployment says it keeps. */
    @Test
    fun onlySoManyRevisionsAreKept() = runTest {
        val kit = DemoKit(this)
        kit.openWindow()
        repeat(13) {
            assertEquals(ACCEPTED, kit.send(kit.request(web, StandardAction.RESTART)).last())
            testScheduler.advanceTimeBy(5.seconds)
        }
        val history = kit.session().resources.rolloutHistory(web).value()
        assertEquals((15L downTo 5L).toList(), history.map { it.revision })
        assertEquals("10", kit.session().detail(web).number("spec", "revisionHistoryLimit"))
    }

    @Test
    fun pauseAndResumeShowAndAPausedRolloutIsNotRestarted() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        kit.openWindow()
        val restart = kit.request(web, StandardAction.RESTART)
        kit.act(web, StandardAction.PAUSE_ROLLOUT)
        assertEquals(HealthState.SUSPENDED, session.detail(web).health.state)
        assertTrue("\n  paused: true\n" in session.yaml(web))
        val done = ActionPreparation.Refused(ActionPreparation.Reason.ALREADY_DONE)
        assertEquals(done, kit.prepared(web, StandardAction.PAUSE_ROLLOUT))
        // Prepared before the pause, as when somebody else paused it meanwhile.
        assertEquals(WriteProgress.Finished(WriteResult.Failed(KubeFailure.Changed(web))), kit.send(restart).last())
        kit.act(web, StandardAction.SCALE, ActionInput.Replicas(4))
        kit.act(web, StandardAction.RESUME_ROLLOUT)
        assertFalse("paused" in session.yaml(web))
        assertEquals(done, kit.prepared(web, StandardAction.RESUME_ROLLOUT))
    }

    @Test
    fun labelsAndAnnotationsAreSetAndRemoved() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        kit.openWindow()
        val generation = session.detail(web).generation
        kit.act(web, StandardAction.EDIT_LABELS, ActionInput.MetadataLines("tier=front\nteam=shop"))
        kit.act(web, StandardAction.EDIT_ANNOTATIONS, ActionInput.MetadataLines("example.com/note=a longer text"))
        assertEquals(mapOf("app" to "web", "tier" to "front", "team" to "shop"), session.detail(web).labels)
        assertEquals("a longer text", session.detail(web).annotations["example.com/note"])
        assertEquals(listOf(web), session.table(GroupKind.DEPLOYMENT, SHOP, Selectors(labels = "tier=front")).rows.map { it.ref })
        assertTrue("example.com/note: a longer text" in session.yaml(web))
        kit.act(web, StandardAction.EDIT_LABELS, ActionInput.MetadataLines("tier-\nteam=web"))
        kit.act(web, StandardAction.EDIT_ANNOTATIONS, ActionInput.MetadataLines("example.com/note-"))
        assertEquals(mapOf("app" to "web", "team" to "web"), session.detail(web).labels)
        assertEquals(setOf(DemoContent.REVISION, DemoContent.CHANGE_CAUSE), session.detail(web).annotations.keys)
        assertEquals(generation, session.detail(web).generation, "labels are no part of the spec")
    }

    /** After the five seconds in which a delete can be taken back; the new pod is well, so the api is too. */
    @Test
    fun aDeletedPodIsReplacedByItsReplicaSet() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        kit.openWindow()
        val input = ActionInput.DeleteWith(Propagation.BACKGROUND)
        val ready = assertIs<ActionPreparation.Ready>(kit.prepared(CRASHING_POD, StandardAction.DELETE, input))
        assertTrue(ready.facts.replacedByController)
        val readSince = kit.clock.now()
        kit.act(CRASHING_POD, StandardAction.DELETE, input)
        assertEquals(5.seconds, kit.clock.now() - readSince)
        val pods = session.pods("api").rows.map { it.ref }
        assertEquals(2, pods.size)
        assertTrue(HEALTHY_API_POD in pods && CRASHING_POD !in pods)
        assertEquals(listOf("1/2"), session.cells(API, "Ready"))
        testScheduler.advanceTimeBy(4.seconds)
        assertEquals(listOf("2/2"), session.cells(API, "Ready"))
        val available = session.detail(API).conditions.single { it.type == "Available" }
        assertEquals("True", available.status)
        assertTrue("lastTransitionTime: \"${kit.clock.now().wholeSeconds()}\"" in session.yaml(API), session.yaml(API))
        assertEquals(ActionPreparation.Refused(ActionPreparation.Reason.GONE), kit.prepared(CRASHING_POD, StandardAction.DELETE, input))
        assertEquals(WriteProgress.Finished(WriteResult.Failed(KubeFailure.NotFound(CRASHING_POD))), kit.send(ready.request).last())
    }

    /** A pod that a rollout takes away anyway gets no successor, and what was still to happen to it does not. */
    @Test
    fun aPodDeletedInTheMiddleOfARolloutIsNotReplaced() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        kit.openWindow()
        val old = session.pods("web").rows.first().ref
        val delete = kit.request(old, StandardAction.DELETE, ActionInput.DeleteWith(Propagation.BACKGROUND))
        kit.act(web, StandardAction.RESTART)
        assertEquals(WriteResult.Accepted(), session.writes.send(kit.authority.ticket(ClusterId.DEMO, delete)))
        assertEquals(5, session.pods("web").rows.size)
        assertEquals(listOf("2/3"), session.cells(web, "Ready"))
        testScheduler.advanceTimeBy(5.seconds)
        assertEquals(3, session.pods("web").rows.size)
        assertEquals(listOf("Killing: Stopping container web"), session.events(old))
        assertEquals(listOf("3/3"), session.cells(web, "Ready"))
    }

    /** A watch that is open sees a change at once, and later what time makes of it. */
    @Test
    fun anOpenListFollows() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        kit.openWindow()
        val seen = mutableListOf<String>()
        val watching = backgroundScope.watchReady(session, seen)
        runCurrent()
        val scale = kit.authority.ticket(ClusterId.DEMO, kit.request(web, StandardAction.SCALE, ActionInput.Replicas(4)))
        session.writes.send(scale)
        testScheduler.advanceTimeBy(5.seconds)
        assertEquals(listOf("3/3", "3/4", "4/4"), seen.distinct())
        watching.cancel()
    }

    private fun CoroutineScope.watchReady(session: ClusterSession, seen: MutableList<String>): Job = launch {
        session.resources.observe(web).collect { state ->
            val detail = assertIs<ObjectState.Ready>(state).detail
            seen += "${detail.number("status", "readyReplicas")}/${detail.number("spec", "replicas")}"
        }
    }

    // The tickets.

    private suspend fun DemoKit.scaleTicket(cluster: ClusterId = ClusterId.DEMO, authority: TestWriteAuthority = this.authority) =
        authority.ticket(cluster, request(web, StandardAction.SCALE, ActionInput.Replicas(5)))

    /** Outside its window nothing is even tried: the demo's row is a production cluster like any other. */
    @Test
    fun withoutAWindowNothingIsWritten() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        val before = session.everything()
        val scale = kit.request(web, StandardAction.SCALE, ActionInput.Replicas(5))
        assertEquals(WriteProgress.RequiresWriteWindow, kit.dryRun(scale))
        assertEquals(listOf(WriteProgress.RequiresWriteWindow), kit.gate(ClusterId.DEMO, scale, Confirmation.Sheet(held = true)).toList())
        kit.openWindow()
        kit.authority.window.close(ClusterId.DEMO)
        assertEquals(WriteProgress.RequiresWriteWindow, kit.gate(ClusterId.DEMO, scale, Confirmation.Sheet(held = true)).last())
        kit.openWindow()
        testScheduler.advanceTimeBy(16.minutes)
        assertEquals(WriteProgress.RequiresWriteWindow, kit.gate(ClusterId.DEMO, scale, Confirmation.Sheet(held = true)).last())
        assertEquals(before.keys, session.everything().keys)
        assertEquals(listOf("3/3"), session.cells(web, "Ready"))
    }

    /** The window closes while a delete waits its five seconds. */
    @Test
    fun aWindowThatClosesBeforeTheSendStopsIt() = runTest {
        val kit = DemoKit(this)
        kit.openWindow()
        val delete = kit.request(CRASHING_POD, StandardAction.DELETE, ActionInput.DeleteWith(Propagation.BACKGROUND))
        val sending = backgroundScope.launch {
            assertIs<WriteProgress.Refused>(kit.gate(ClusterId.DEMO, delete, Confirmation.Sheet(held = true)).last())
        }
        testScheduler.advanceTimeBy(2.seconds)
        kit.authority.window.close(ClusterId.DEMO)
        testScheduler.advanceTimeBy(10.seconds)
        assertTrue(sending.isCompleted && !sending.isCancelled)
        assertTrue(CRASHING_POD in kit.session().pods("api").rows.map { it.ref })
    }

    @Test
    fun aTicketIsTakenOnceAndOnlyFromTheAppsGuardForThisCluster() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        val before = session.everything()
        val strangers = kit.scaleTicket(authority = TestWriteAuthority(kit.time, clusters = kit.clusters))
        assertEquals(WriteResult.TicketRefused, session.writes.send(strangers))

        kit.clusters.save(kit.row.copy(profile = Fixtures.cluster("other").profile))
        val elsewhere = kit.scaleTicket(ClusterId("other"))
        assertEquals(WriteResult.TicketRefused, session.writes.send(elsewhere))
        assertNull(elsewhere.takeSend(), "spent all the same")

        val late = kit.scaleTicket()
        testScheduler.advanceTimeBy(1.minutes)
        assertEquals(WriteResult.TicketRefused, session.writes.send(late))
        // As the lock and a trip to the background do.
        val locked = kit.scaleTicket()
        kit.authority.window.closeAll()
        assertEquals(WriteResult.TicketRefused, session.writes.send(locked))
        assertEquals(before, session.everything())

        val good = kit.scaleTicket()
        assertEquals(WriteResult.Accepted(), session.writes.send(good))
        val once = session.everything()
        assertNotEquals(before, once)
        assertEquals(WriteResult.TicketRefused, session.writes.send(good))
        assertEquals(once, session.everything())
        kit.sessions.disposeAll()
        val closed = kit.authority.ticket(ClusterId.DEMO, SCALE_TO_ONE)
        assertEquals(WriteResult.Failed(KubeFailure.SessionClosed), session.writes.send(closed))
    }

    /** The app locks after the port took the ticket and before the change: the ticket is asked again, and nothing happens. */
    @Test
    fun aTicketThatLapsesAfterItWasTakenChangesNothing() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        val before = session.everything()
        for (dryRun in listOf(false, true)) {
            val ticket = kit.authority.ticket(ClusterId.DEMO, SCALE_TO_ONE, dryRun = dryRun)
            kit.clock.atNextReading = { kit.authority.window.closeAll() }
            assertEquals(WriteResult.Lapsed, session.writes.send(ticket))
        }
        val shell = kit.authority.ticket(ClusterId.DEMO, ExecRequests.request(ExecTarget(HEALTHY_API_POD, "api")))
        kit.clock.atNextReading = { kit.authority.window.closeAll() }
        assertEquals(ExecOpening.Lapsed, session.exec.open(shell, SIZE, screen()))
        assertEquals(before, session.everything())
        kit.sessions.disposeAll()
        val closed = kit.authority.ticket(ClusterId.DEMO, ExecRequests.request(ExecTarget(HEALTHY_API_POD, "api")))
        val failed = ExecOpening.Failed(ExecFailure.Kube(KubeFailure.SessionClosed))
        assertEquals(failed, session.exec.open(closed, SIZE, screen()))
    }

    /** What the account may not do is refused as a server would, and what the port does not know is said to be so. */
    @Test
    fun whatTheAccountMayNotDoIsRefused() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        val before = session.everything()
        suspend fun sent(request: ActionRequest) = session.writes.send(kit.authority.ticket(ClusterId.DEMO, request))
        val node = ObjectRef(GroupKind.NODE, null, "demo-node-1")
        val replicaSet = API.copy(kind = GroupKind.REPLICA_SET, name = "api-7f6d5c9b84")
        val denied = listOf(
            kit.request(HEALTHY_API_POD, StandardAction.EDIT_LABELS, ActionInput.MetadataLines("a=b")) to "patch",
            kit.request(node, StandardAction.CORDON) to "patch",
            kit.request(API, StandardAction.DELETE, ActionInput.DeleteWith(Propagation.BACKGROUND)) to "delete",
            kit.request(replicaSet, StandardAction.SCALE, ActionInput.Replicas(1)) to "patch",
        )
        for ((request, verb) in denied) {
            val failure = assertIs<KubeFailure.Forbidden>(assertIs<WriteResult.Failed>(sent(request), "$request").failure)
            assertEquals(verb to "demo-user", failure.query.verb to failure.subject?.username)
        }
        val patch = ActionRequest(ActionVerb.PATCH, GroupKind.DEPLOYMENT, "shop", listOf("web"), null, PatchType.MERGE, "{}")
        assertEquals(WriteResult.Unsupported(ActionVerb.PATCH), sent(patch))
        val create = ActionRequest(ActionVerb.CREATE, GroupKind.POD, "shop", listOf("x"), body = "{}")
        assertEquals(WriteResult.Unsupported(ActionVerb.CREATE), sent(create))
        val two = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "shop", listOf(CRASHING_POD.name, HEALTHY_API_POD.name))
        assertEquals(WriteResult.Unsupported(ActionVerb.DELETE), sent(two))
        val secret = ActionRequest(ActionVerb.DELETE, GroupKind.SECRET, "shop", listOf("db"))
        assertEquals(WriteResult.Failed(KubeFailure.UnknownKind("Secret")), sent(secret))
        val nowhere = ActionRequest(ActionVerb.DELETE, GroupKind.POD, null, listOf("p"))
        assertEquals(WriteResult.Failed(KubeFailure.UnknownKind("Pod")), sent(nowhere))
        val gone = API.copy(name = "gone")
        assertEquals(WriteResult.Failed(KubeFailure.NotFound(gone)), sent(scale("gone")))
        assertEquals(before, session.everything())
    }

    /** A write is for the object that was read: its uid, and for an undo the revision and its ReplicaSet. */
    @Test
    fun whatIsNotTheObjectThatWasConfirmedIsLeftAlone() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        kit.openWindow()
        kit.act(web, StandardAction.RESTART)
        testScheduler.advanceTimeBy(5.seconds)
        val undo = kit.request(web, StandardAction.UNDO_ROLLOUT, ActionInput.Revision(1))
        val change = assertIs<StandardChange.UndoTo>(undo.change)
        val before = session.everything()
        suspend fun sent(of: StandardChange.UndoTo): KubeFailure {
            val forged = StandardFixtures.request(ActionVerb.UNDO_ROLLOUT, GroupKind.DEPLOYMENT, "shop", "web", of)
            return assertIs<WriteResult.Failed>(session.writes.send(kit.authority.ticket(ClusterId.DEMO, forged))).failure
        }
        val source = web.copy(kind = GroupKind.REPLICA_SET, name = change.replicaSet)
        assertEquals(KubeFailure.Changed(web), sent(change.copy(deploymentUid = "other")))
        assertEquals(KubeFailure.Changed(source), sent(change.copy(revision = 7)))
        assertEquals(KubeFailure.NotFound(source.copy(name = "none")), sent(change.copy(replicaSet = "none")))
        assertEquals(KubeFailure.Changed(source.copy(name = "api-7f6d5c9b84")), sent(change.copy(replicaSet = "api-7f6d5c9b84")))
        val crashing = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "shop", listOf(CRASHING_POD.name))
        val delete = DeclaredRequests.onObject(crashing, uid = "other")
        val deleted = session.writes.send(kit.authority.ticket(ClusterId.DEMO, delete))
        assertEquals(WriteResult.Failed(KubeFailure.Changed(CRASHING_POD)), deleted)
        assertEquals(before, session.everything())
    }

    // The shell.

    private suspend fun DemoKit.shell(scope: CoroutineScope, pod: ObjectRef = HEALTHY_API_POD, container: String = "api"): ExecProgress {
        val open = OpenExecSession(gate)
        return open(ClusterId.DEMO, ExecTarget(pod, container), SIZE, Confirmation.Typed(container), scope).last()
    }

    private fun TestScope.screen() = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))

    private suspend fun DemoKit.running(scope: CoroutineScope): ExecConnection = assertIs<ExecProgress.Running>(shell(scope)).connection

    @Test
    fun aShellOpensThroughTheAppsOwnUseCaseAndAnswers() = runTest {
        val kit = DemoKit(this)
        assertEquals(ExecProgress.RequiresWriteWindow, kit.shell(screen()))
        kit.openWindow()
        val shell = kit.running(screen())
        shell.write("hostname\r".encodeToByteArray())
        shell.resize(TerminalSize(100, 30))
        shell.write("stty size\rexit 3\recho late\r".encodeToByteArray())
        val text = shell.output.toList().joinToString("") { it.decodeToString() }
        assertTrue(text.startsWith("demo shell: nothing runs here"), text)
        assertTrue("\r\n${HEALTHY_API_POD.name}\r\n" in text && "\r\n30 100\r\n" in text && "late" !in text, text)
        assertEquals(ExecEnd.Exited(3), shell.awaitEnd())
        shell.write("echo late\r".encodeToByteArray())
        shell.resize(SIZE)
        shell.close()
        assertEquals(ExecEnd.Exited(3), shell.awaitEnd())
        assertTrue(kit.log.entries.isEmpty())
    }

    @Test
    fun aShellEndsWithTheScreenTheWindowTheLockAndThePod() = runTest {
        val kit = DemoKit(this)
        kit.openWindow()
        val closed = kit.running(screen())
        closed.close()
        assertEquals(ExecEnd.Closed(ExecCloseReason.USER), closed.awaitEnd())
        val screen = screen()
        val left = kit.running(screen)
        screen.cancel()
        assertEquals(ExecEnd.Closed(ExecCloseReason.USER), left.awaitEnd())

        val killed = kit.running(screen())
        kit.act(API, StandardAction.SCALE, ActionInput.Replicas(0))
        assertEquals(ExecEnd.Exited(137), killed.awaitEnd())
        kit.act(API, StandardAction.SCALE, ActionInput.Replicas(1))
        testScheduler.advanceTimeBy(5.seconds)

        val pod = kit.session().pods("api").rows.single().ref
        val windowed = assertIs<ExecProgress.Running>(kit.shell(screen(), pod)).connection
        kit.authority.window.close(ClusterId.DEMO)
        assertEquals(ExecEnd.Closed(ExecCloseReason.WINDOW_CLOSED), windowed.awaitEnd())
        kit.openWindow()
        val locked = assertIs<ExecProgress.Running>(kit.shell(screen(), pod)).connection
        kit.authority.window.closeAll()
        assertEquals(ExecEnd.Closed(ExecCloseReason.LOCKED), locked.awaitEnd())
        val target = ExecRequests.request(ExecTarget(pod, "api"))
        val open = kit.session().exec.open(kit.authority.ticket(ClusterId.DEMO, target), SIZE, screen())
        val cut = assertIs<ExecOpening.Opened>(open).connection
        kit.sessions.disposeAll()
        assertEquals(ExecEnd.Closed(ExecCloseReason.SESSION_CLOSED), cut.awaitEnd())
    }

    @Test
    fun aShellNeedsATicketAndAContainerThatRuns() = runTest {
        val kit = DemoKit(this)
        kit.openWindow()
        val session = kit.session()
        fun failed(failure: ExecFailure) = ExecOpening.Failed(failure)
        suspend fun opened(target: ExecTarget, scope: CoroutineScope = screen()) =
            session.exec.open(kit.authority.ticket(ClusterId.DEMO, ExecRequests.request(target)), SIZE, scope)
        val target = ExecTarget(HEALTHY_API_POD, "api")
        val gone = HEALTHY_API_POD.copy(name = "gone")
        assertEquals(failed(ExecFailure.Kube(KubeFailure.NotFound(gone))), opened(target.copy(pod = gone)))
        assertEquals(failed(ExecFailure.UnknownContainer), opened(target.copy(container = "none")))
        assertEquals(failed(ExecFailure.ContainerNotRunning), opened(ExecTarget(CRASHING_POD, "api")))
        assertIs<ExecOpening.Opened>(opened(ExecTarget(CRASHING_POD, "proxy")), "the container beside the crashing one runs")
        val left = screen().also { it.cancel() }
        assertEquals(failed(ExecFailure.Kube(KubeFailure.SessionClosed)), opened(target, left))

        val request = ExecRequests.request(target)
        val used = kit.authority.ticket(ClusterId.DEMO, request)
        assertIs<ExecOpening.Opened>(session.exec.open(used, SIZE, screen()))
        assertEquals(ExecOpening.TicketRefused, session.exec.open(used, SIZE, screen()))
        val strangers = TestWriteAuthority(kit.time, clusters = kit.clusters).ticket(ClusterId.DEMO, request)
        assertEquals(ExecOpening.TicketRefused, session.exec.open(strangers, SIZE, screen()))
        kit.clusters.save(kit.row.copy(profile = Fixtures.cluster("other").profile))
        assertEquals(ExecOpening.TicketRefused, session.exec.open(kit.authority.ticket(ClusterId("other"), request), SIZE, screen()))
        val late = kit.authority.ticket(ClusterId.DEMO, request)
        testScheduler.advanceTimeBy(1.minutes)
        assertEquals(ExecOpening.TicketRefused, session.exec.open(late, SIZE, screen()))
        val scale = kit.authority.ticket(ClusterId.DEMO, SCALE_TO_ONE)
        assertEquals(failed(ExecFailure.Unsupported), session.exec.open(scale, SIZE, screen()))
    }

    private companion object {
        val SIZE = TerminalSize(80, 24)
        val SCALE_TO_ONE = scale("web")

        fun scale(name: String) = ActionRequest(
            ActionVerb.SCALE,
            GroupKind.DEPLOYMENT,
            "shop",
            listOf(name),
            subresource = "scale",
            patchType = PatchType.MERGE,
            body = """{"spec":{"replicas":1}}""",
            replicas = 1,
        )
    }
}
