package io.github.johnnycube.pock8s.data.kube.writes

import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecCloseReason
import io.github.johnnycube.pock8s.domain.model.ExecEnd
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeDiscoveryPort
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.exec.ExecProgress
import io.github.johnnycube.pock8s.domain.usecase.exec.OpenExecSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

/**
 * The exec adapter behind the domain's gate, at the moments around the upgrade that need the writer's hooks
 * ([HookedClient]), which data-kube's tests cannot build: they do not see kube-kmp's writes artifact (moved from
 * data-kube's `ExecPortTest` in step A3).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ExecChannelTest {
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    private val target = ExecTarget(ObjectRef(GroupKind.POD, "team-a", "web-1"), "app")

    private class Rig(scope: TestScope, lab: io.github.johnnycube.pock8s.domain.model.ClusterConfig) {
        val client = HookedClient().apply { fake.server = lab.endpoint.server.url }
        val time = scope.testScheduler.timeSource
        val authority = TestWriteAuthority(time, sha256 = FakeSha256, clusters = FakeClusterRepository(listOf(lab)))
        val window = authority.window
        val connection = FakeConnection(client)
        val port = KubeWriteChannels.forTests(authority.guard)
            .forCluster(lab.id, connection, FakeDiscoveryPort(DiscoveryState.Ready(KubeWriteChannelsTest.CATALOG)), testFingerprints())
            .exec
        val sessions = FakeClusterSessions(time).apply { session(lab.id).exec.delegate = port }
        val log = FakeActionLogStore()
        val open = OpenExecSession(authority.writeGate(authority.clusters, sessions, log, TestTime(), SequentialIds()))
        val shellScope = CoroutineScope(scope.backgroundScope.coroutineContext + Job(scope.backgroundScope.coroutineContext[Job]))
    }

    /** The screen left while the upgrade was out: the shell may have started, so the log says unknown, and nothing waits. */
    @Test
    fun aScopeThatEndsWhileTheUpgradeIsOutIsUnknown() = runTest(timeout = 20.seconds) {
        val sent = CompletableDeferred<Unit>()
        val rig = Rig(this, lab)
        rig.client.afterUpgrade = {
            sent.complete(Unit)
            awaitCancellation()
        }
        val result = async {
            withTimeout(5.seconds) { rig.open(lab.id, target, TerminalSize(80, 24), Confirmation.Implicit(), rig.shellScope).last() }
        }
        withTimeout(5.seconds) { sent.await() }
        val before = testScheduler.currentTime
        rig.shellScope.cancel()
        assertEquals(ExecProgress.Failed(ExecFailure.Kube(KubeFailure.SessionClosed)), result.await())
        assertEquals(true, testScheduler.currentTime - before < 1_000, "waited ${testScheduler.currentTime - before} ms")
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.UNKNOWN), rig.log.entries.map { it.outcome })
    }

    /**
     * The session closes while the upgrade is out, and kube-kmp's client fails the call with `KubeClientClosedException`,
     * `maybeSent` true (A3 review M2): the shell may have opened, so the log says unknown, not refused.
     */
    @Test
    fun aSessionThatClosesWhileTheUpgradeIsOutIsUnknown() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        rig.client.afterUpgrade = { closedDuringTheCall(rig.connection) }
        val result = withTimeout(5.seconds) { rig.open(lab.id, target, TerminalSize(80, 24), Confirmation.Implicit(), rig.shellScope).last() }
        assertEquals(ExecProgress.Failed(ExecFailure.Kube(KubeFailure.SessionClosed)), result)
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.UNKNOWN), rig.log.entries.map { it.outcome })
    }

    /**
     * An `IllegalStateException` after the upgrade went out that is neither of kube-kmp's typed faults says nothing about
     * whether the shell opened: the opening is interrupted and the log says unknown (`SENDER_ERROR`), as the write channel
     * takes such an exception, never a failure with nothing sent.
     */
    @Test
    fun anotherIllegalStateAfterTheUpgradeIsUnknown() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        rig.client.afterUpgrade = { throw IllegalStateException("something else") }
        val result = withTimeout(5.seconds) { rig.open(lab.id, target, TerminalSize(80, 24), Confirmation.Implicit(), rig.shellScope).last() }
        assertIs<ExecProgress.Failed>(result)
        assertEquals(
            listOf(ActionOutcome.STARTED to null, ActionOutcome.UNKNOWN to UnknownReason.SENDER_ERROR.name),
            rig.log.entries.map { it.outcome to it.detail },
        )
    }

    /**
     * The app locks after the upgrade was allowed and before the server answered: the shell that the server opens is
     * closed at once, as one open before the lock would be, and says why.
     */
    @Test
    fun aLockBetweenTheUpgradeAndTheAnswerClosesTheShellAtOnce() = runTest(timeout = 20.seconds) {
        val sent = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        val rig = Rig(this, lab)
        rig.client.afterUpgrade = {
            sent.complete(Unit)
            answer.await()
        }
        val result = async {
            withTimeout(5.seconds) { rig.open(lab.id, target, TerminalSize(80, 24), Confirmation.Implicit(), rig.shellScope).last() }
        }
        withTimeout(5.seconds) { sent.await() }
        rig.window.closeAll()
        answer.complete(Unit)
        val shell = assertIs<ExecProgress.Running>(result.await()).connection
        val before = testScheduler.currentTime
        assertEquals(ExecEnd.Closed(ExecCloseReason.LOCKED), withTimeout(5.seconds) { shell.awaitEnd() })
        assertEquals(true, testScheduler.currentTime - before < 1_000, "closed after ${testScheduler.currentTime - before} ms")
        runCurrent()
        assertFalse(rig.client.fake.openedExecs.single().isOpen)
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.SUCCEEDED), rig.log.entries.map { it.outcome })
    }

    /** The app locks while the upgrade waits to leave: kube-kmp asks the check right before it, and no shell opens. */
    @Test
    fun aLockBeforeTheUpgradeLeavesOpensNoShell() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        rig.client.alter = { write ->
            rig.window.closeAll()
            write
        }
        val result = withTimeout(5.seconds) { rig.open(lab.id, target, TerminalSize(80, 24), Confirmation.Implicit(), rig.shellScope).last() }
        assertEquals(ExecProgress.Failed(ExecFailure.Lapsed), result)
        assertEquals(true, rig.client.fake.openedExecs.isEmpty())
        assertEquals(listOf(ActionOutcome.STARTED to null, ActionOutcome.REFUSED to "LAPSED"), rig.log.entries.map { it.outcome to it.detail })
    }
}
