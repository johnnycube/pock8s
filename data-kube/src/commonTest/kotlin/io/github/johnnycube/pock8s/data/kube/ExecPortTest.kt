package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.testing.FakeExecErrors
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.ExecCloseReason
import io.github.johnnycube.pock8s.domain.model.ExecEnd
import io.github.johnnycube.pock8s.domain.model.ExecFailure
import io.github.johnnycube.pock8s.domain.model.ExecOpening
import io.github.johnnycube.pock8s.domain.model.ExecRequests
import io.github.johnnycube.pock8s.domain.model.ExecTarget
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.TerminalSize
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.exec.ExecProgress
import io.github.johnnycube.pock8s.domain.usecase.exec.OpenExecSession
import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.core.ObjectRef as KubeObjectRef
import io.github.johnnycube.kubekmp.stream.ExecOptions
import io.github.johnnycube.kubekmp.stream.ExecSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import io.github.johnnycube.kubekmp.stream.TerminalSize as KubeTerminalSize

/**
 * The gateway's exec adapter behind the domain's gate, against the library's fake client, which runs the library's real
 * exec session over a scripted container: what a confirmed shell asks the server for, how its answers and failures come
 * out, and that nothing opens without a ticket.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ExecPortTest {
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    private val target = ExecTarget(ObjectRef(GroupKind.POD, "team-a", "web-1"), "app")
    private val kubePod = ResourceRef(GroupVersionResource("", "v1", "pods"), namespaced = true).obj("web-1", "team-a")

    private class Rig(scope: TestScope, lab: ClusterConfig, wrap: (KubeClient) -> KubeClient = { it }) {
        val client = FakeKubeClient()
        private val kube = wrap(client)

        /** Runs while the adapter opens the client, after it claimed the ticket. */
        var whileOpening: () -> Unit = {}
        val holder = ClientHolder {
            whileOpening()
            kube
        }
        val time = scope.testScheduler.timeSource
        val authority = TestWriteAuthority(time, sha256 = FakeSha256, clusters = FakeClusterRepository(listOf(lab)))
        val window = authority.window
        val guard = authority.guard
        val port = KubeExecPort(lab.id, holder, AuthContext.None, guard)
        val sessions = FakeClusterSessions(time).apply { session(lab.id).exec.delegate = port }
        val log = FakeActionLogStore()
        val open = OpenExecSession(authority.writeGate(authority.clusters, sessions, log, TestTime(), SequentialIds()))
        val shellScope = CoroutineScope(scope.backgroundScope.coroutineContext + Job(scope.backgroundScope.coroutineContext[Job]))
    }

    private suspend fun Rig.shell(cluster: ClusterConfig = lab): ExecProgress =
        withTimeout(5.seconds) { open(cluster.id, target, TerminalSize(80, 24), Confirmation.Implicit, shellScope).last() }

    @Test
    fun aShellAsksForATerminalWithTheConfirmedContainerAndCommand() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        val shell = assertIs<ExecProgress.Running>(rig.shell()).connection
        val process = withTimeout(5.seconds) { rig.client.awaitExec() }
        assertEquals("app", process.options.container)
        assertEquals(ExecRequests.SHELL, process.options.command)
        assertTrue(process.options.stdin && process.options.tty)
        assertFalse(process.options.stderr, "a terminal has no separate error output")
        assertEquals(KubeTerminalSize(80, 24), withTimeout(5.seconds) { process.awaitResize() })

        process.writeStdout("$ ")
        shell.write("echo hi\r".encodeToByteArray())
        assertEquals("echo hi\r", withTimeout(5.seconds) { process.readStdin() }?.decodeToString())
        shell.resize(TerminalSize(100, 30))
        assertEquals(KubeTerminalSize(100, 30), withTimeout(5.seconds) { process.awaitResize() })
        process.writeStdout("hi\r\n")
        process.exit(7)
        val output = withTimeout(5.seconds) { shell.output.toList() }.joinToString("") { it.decodeToString() }
        assertEquals("$ hi\r\n", output, "the output before the exit arrives whole")
        assertEquals(ExecEnd.Exited(7), withTimeout(5.seconds) { shell.awaitEnd() })
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.SUCCEEDED), rig.log.entries.map { it.outcome })
    }

    @Test
    fun closingTheShellClosesTheConnection() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        val shell = assertIs<ExecProgress.Running>(rig.shell()).connection
        val process = withTimeout(5.seconds) { rig.client.awaitExec() }
        shell.close()
        assertEquals(ExecEnd.Closed(ExecCloseReason.USER), withTimeout(5.seconds) { shell.awaitEnd() })
        runCurrent()
        assertFalse(process.isOpen)
    }

    @Test
    fun theScreenLeavingClosesTheConnection() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        assertIs<ExecProgress.Running>(rig.shell())
        val process = withTimeout(5.seconds) { rig.client.awaitExec() }
        rig.shellScope.cancel()
        runCurrent()
        assertFalse(process.isOpen)
    }

    @Test
    fun theClustersSessionClosingClosesTheShell() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        val shell = assertIs<ExecProgress.Running>(rig.shell()).connection
        val process = withTimeout(5.seconds) { rig.client.awaitExec() }
        rig.holder.close()
        assertEquals(ExecEnd.Closed(ExecCloseReason.SESSION_CLOSED), withTimeout(5.seconds) { shell.awaitEnd() })
        runCurrent()
        assertFalse(process.isOpen)
    }

    @Test
    fun theAppGoingToTheBackgroundClosesTheShell() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        val shell = assertIs<ExecProgress.Running>(rig.shell()).connection
        val process = withTimeout(5.seconds) { rig.client.awaitExec() }
        runCurrent()
        rig.window.closeAll()
        assertEquals(ExecEnd.Closed(ExecCloseReason.LOCKED), withTimeout(5.seconds) { shell.awaitEnd() })
        runCurrent()
        assertFalse(process.isOpen)
    }

    @Test
    fun refusalsBecomeTheirStates() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        val cases = listOf(
            FakeExecErrors.forbidden("web-1", "team-a") to
                ExecFailure.Kube(KubeFailure.Forbidden(AccessQuery("create", "", "pods", "exec", "web-1"), "team-a")),
            FakeExecErrors.podNotFound("web-1") to ExecFailure.Kube(KubeFailure.NotFound(target.pod)),
            FakeExecErrors.unknownContainer("web-1", "app") to ExecFailure.UnknownContainer,
            FakeExecErrors.containerNotRunning("app") to ExecFailure.ContainerNotRunning,
            FakeExecErrors.protocolNotSupported() to ExecFailure.ProtocolNotSupported,
        )
        for ((error, failure) in cases) {
            rig.client.failExec(kubePod, error)
            assertEquals(ExecProgress.Failed(failure), rig.shell(), failure.toString())
        }
        assertTrue(rig.client.openedExecs.isEmpty())
    }

    @Test
    fun anImageWithoutAShellFailsAfterTheUpgrade() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        val shell = assertIs<ExecProgress.Running>(rig.shell()).connection
        val process = withTimeout(5.seconds) { rig.client.awaitExec() }
        process.fail(FakeExecErrors.commandNotFound("/bin/sh"))
        assertEquals(ExecEnd.Failed(ExecFailure.NoShell), withTimeout(5.seconds) { shell.awaitEnd() })
    }

    @Test
    fun aBrokenConnectionIsLost() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        val shell = assertIs<ExecProgress.Running>(rig.shell()).connection
        val process = withTimeout(5.seconds) { rig.client.awaitExec() }
        process.disconnect()
        assertEquals(ExecEnd.Failed(ExecFailure.ConnectionLost), withTimeout(5.seconds) { shell.awaitEnd() })
        shell.write("ignored".encodeToByteArray())
    }

    /** The screen left before the adapter started the session: nothing goes out, the log says failed, nothing waits. */
    @Test
    fun aScopeThatEndedBeforeTheSessionStartedOpensNothingAndWaitsForNothing() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        val ended = CoroutineScope(Job()).apply { cancel() }
        val before = testScheduler.currentTime
        val result = withTimeout(5.seconds) { rig.open(lab.id, target, TerminalSize(80, 24), Confirmation.Implicit, ended).last() }
        assertEquals(ExecProgress.Failed(ExecFailure.Kube(KubeFailure.SessionClosed)), result)
        assertTrue(testScheduler.currentTime - before < 1_000, "waited ${testScheduler.currentTime - before} ms")
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.FAILED), rig.log.entries.map { it.outcome })
        assertTrue(rig.client.openedExecs.isEmpty())
    }

    /** The screen left while the upgrade was out: the shell may have started, so the log says unknown, and nothing waits. */
    @Test
    fun aScopeThatEndsWhileTheUpgradeIsOutIsUnknown() = runTest(timeout = 20.seconds) {
        val sent = CompletableDeferred<Unit>()
        val rig = Rig(this, lab) { client ->
            object : KubeClient by client {
                override suspend fun <R> exec(pod: KubeObjectRef, options: ExecOptions, block: suspend (ExecSession) -> R): R {
                    sent.complete(Unit)
                    awaitCancellation()
                }
            }
        }
        val result = async {
            withTimeout(5.seconds) { rig.open(lab.id, target, TerminalSize(80, 24), Confirmation.Implicit, rig.shellScope).last() }
        }
        withTimeout(5.seconds) { sent.await() }
        val before = testScheduler.currentTime
        rig.shellScope.cancel()
        assertEquals(ExecProgress.Failed(ExecFailure.Kube(KubeFailure.SessionClosed)), result.await())
        assertTrue(testScheduler.currentTime - before < 1_000, "waited ${testScheduler.currentTime - before} ms")
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.UNKNOWN), rig.log.entries.map { it.outcome })
    }

    /**
     * The app locks after the adapter claimed the ticket and before the server answered: the shell that the server opens
     * is closed at once, as one open before the lock would be, and says why.
     */
    @Test
    fun aLockBetweenTheClaimAndTheAnswerClosesTheShellAtOnce() = runTest(timeout = 20.seconds) {
        val sent = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        val rig = Rig(this, lab) { client ->
            object : KubeClient by client {
                override suspend fun <R> exec(pod: KubeObjectRef, options: ExecOptions, block: suspend (ExecSession) -> R): R {
                    sent.complete(Unit)
                    answer.await()
                    return client.exec(pod, options, block)
                }
            }
        }
        val result = async { rig.shell() }
        withTimeout(5.seconds) { sent.await() }
        rig.window.closeAll()
        answer.complete(Unit)
        val shell = assertIs<ExecProgress.Running>(result.await()).connection
        val before = testScheduler.currentTime
        assertEquals(ExecEnd.Closed(ExecCloseReason.LOCKED), withTimeout(5.seconds) { shell.awaitEnd() })
        assertTrue(testScheduler.currentTime - before < 1_000, "closed after ${testScheduler.currentTime - before} ms")
        runCurrent()
        assertFalse(rig.client.openedExecs.single().isOpen)
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.SUCCEEDED), rig.log.entries.map { it.outcome })
    }

    /** M4-2 review M4: a lock while the client opens, after the claim, sends no upgrade. */
    @Test
    fun aLockWhileTheClientOpensSendsNoUpgrade() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        rig.whileOpening = { rig.window.closeAll() }
        val result = rig.shell()
        assertEquals(ExecProgress.Failed(ExecFailure.Kube(KubeFailure.SessionClosed)), result)
        runCurrent()
        assertTrue(rig.client.openedExecs.isEmpty(), "no upgrade went out")
        assertEquals(ActionOutcome.REFUSED, rig.log.entries.last().outcome)
    }

    /** A shell's ticket minted by a second write authority opens nothing, as a write's does (WritePortTest). */
    @Test
    fun aTicketOfASecondAuthorityOpensNothing() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        val forger = TestWriteAuthority(rig.time, sha256 = FakeSha256)
        val opening = rig.port.open(forger.ticket(lab.id, ExecRequests.request(target)), TerminalSize(80, 24), rig.shellScope)
        assertEquals(ExecOpening.TicketRefused, opening)
        assertTrue(rig.client.openedExecs.isEmpty())
    }

    @Test
    fun aTicketForAnotherClusterOpensNothing() = runTest(timeout = 20.seconds) {
        val rig = Rig(this, lab)
        val other = Fixtures.cluster("other", "other", "OTH", Environment.LAB, WritePolicy.OPEN)
        // The lab's adapter gets the other cluster's ticket.
        rig.sessions.session(other.id).exec.delegate = rig.port
        rig.authority.clusters.save(other)
        val gate = rig.authority.writeGate(rig.authority.clusters, rig.sessions, rig.log, TestTime(), SequentialIds())
        val result = withTimeout(5.seconds) {
            OpenExecSession(gate)(other.id, target, TerminalSize(80, 24), Confirmation.Implicit, rig.shellScope).last()
        }
        assertEquals(ExecProgress.Failed(ExecFailure.Kube(KubeFailure.SessionClosed)), result)
        assertTrue(rig.client.openedExecs.isEmpty())
    }
}
