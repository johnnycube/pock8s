package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.app.descriptor.LiveFluxCluster.Companion.eventually
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeReauthPrompt
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveObject
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.PrepareAction
import io.github.johnnycube.pock8s.domain.usecase.write.ReadRolloutHistory
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.ui.action.ActionEvent
import io.github.johnnycube.pock8s.ui.action.ActionFlow
import io.github.johnnycube.pock8s.ui.action.ActionFlowState
import io.github.johnnycube.pock8s.ui.action.ActionNotice
import io.github.johnnycube.pock8s.ui.action.ActionStep
import io.github.johnnycube.pock8s.ui.action.ConfirmedWrites
import io.github.johnnycube.pock8s.ui.action.DryRun
import io.github.johnnycube.pock8s.ui.action.LeftWriteEvent
import io.github.johnnycube.pock8s.ui.action.LeftWrites
import io.github.johnnycube.pock8s.ui.action.NotSentReason
import io.github.johnnycube.pock8s.ui.action.StandardActionUseCases
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Scale, restart and delete as a screen runs them, against a real API server: `ActionFlow` over the app's use cases,
 * the gate and the gateway's write channel. A confirmed delete outlives its screen and ends in the shell, which cancels
 * one that counts down, the lock stops one, and each goes out once.
 *
 * Against the throwaway k3d cluster whose context `POCK8S_IT_ACTIONS_CONTEXT` names, in `POCK8S_IT_KUBECONFIG`; skipped
 * without them, and refused by [LiveClusterGuard] as every live test of the app ([LiveFluxCluster]; no Flux is needed here).
 * The deployments have no replicas of an image that is never pulled, in namespaces that start with `pock8s-it-writes`.
 */
class LiveConfirmedWritesTest {
    private val cluster = LiveFluxCluster(context = System.getenv("POCK8S_IT_ACTIONS_CONTEXT").orEmpty())
    private val namespace = "pock8s-it-writes"
    private val web = ObjectRef(GroupKind.DEPLOYMENT, namespace, "web")

    /** The app's parts of a write over the real [session]; the log and the authority are the test's. */
    private class App(val authority: TestWriteAuthority, session: ClusterSession, val id: ClusterId, scope: CoroutineScope) {
        val log = FakeActionLogStore()
        val writes = ConfirmedWrites(scope)
        private val fakes = FakeClusterSessions()
        private val sessions = object : ClusterSessions by fakes {
            override val live: StateFlow<List<ClusterSession>> = MutableStateFlow(listOf(session))

            override suspend fun open(id: ClusterId): Outcome<ClusterSession> = Outcome.Success(session)
        }
        private val clusters = authority.clusters
        val steps = StandardActionUseCases(
            ObserveObject(sessions, Clock.System),
            ReadRolloutHistory(sessions),
            PrepareAction(sessions, Clock.System, SequentialIds()),
            PlanWrite(clusters, authority.guard, FakeClusterSettingsStore()),
            authority.previewWrite(clusters, sessions, log, Clock.System, SequentialIds()),
            authority.writeGate(clusters, sessions, log, Clock.System, SequentialIds()),
            RequestWriteWindow(clusters, FakeReauthPrompt(FakeReauthProofVerifier()), authority.openWriteWindow),
            ObserveClusters(clusters),
            writes,
        )

        /** What the shell is given of screens that are gone. */
        suspend fun left(): List<LeftWrites> = writes.left.first()

        /** The outcomes of the writes, without the dry runs, oldest first. */
        fun outcomes(): List<ActionOutcome> = log.entries.filter { !it.dryRun }.map { it.outcome }
    }

    /** A screen with a flow of its own, which Back takes away. */
    private class Screen(app: App, scope: CoroutineScope) {
        private val job = Job(scope.coroutineContext[Job])
        val flow = ActionFlow(app.id, app.steps, CoroutineScope(scope.coroutineContext + job))

        fun goes() = job.cancel()
    }

    private fun live(block: suspend CoroutineScope.(App) -> Unit) = runBlocking<Unit> {
        cluster.assumeCluster()
        withTimeout(5.minutes) {
            cluster.withSession { authority, session, id ->
                val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
                try {
                    kubectl("create", "namespace", namespace)
                    kubectl("apply", "-f", "-", input = DEPLOYMENT)
                    scope.block(App(authority, session, id, scope))
                } finally {
                    scope.coroutineContext[Job]?.cancel()
                    kubectl("delete", "namespace", namespace, "--ignore-not-found", "--wait=true")
                }
            }
        }
    }

    @Test
    fun scaleAndRestartEndAsNoticesAndChangeTheObject() = live { app ->
        val flow = Screen(app, this).flow
        flow.start(web, StandardAction.SCALE)
        assertEquals(0, flow.step<ActionStep.ScaleInput>().before)
        flow.onEvent(ActionEvent.CountChanged("1"))
        flow.onEvent(ActionEvent.Next)
        assertEquals(StandardAction.SCALE, flow.confirmed<ActionNotice.Done>().action)
        assertEquals("1", field("{.spec.replicas}"))

        flow.start(web, StandardAction.RESTART)
        assertEquals(StandardAction.RESTART, flow.confirmed<ActionNotice.Done> { it.action == StandardAction.RESTART }.action)
        assertTrue(field("{.spec.template.metadata.annotations.kubectl\\.kubernetes\\.io/restartedAt}").isNotBlank())
        assertEquals(List(2) { listOf(ActionOutcome.STARTED, ActionOutcome.SUCCEEDED) }.flatten(), app.outcomes(), "each once")
    }

    @Test
    fun aConfirmedDeleteGoesOnWithoutItsScreenAndEndsInTheShell() = live { app ->
        val screen = Screen(app, this)
        screen.countDown()
        screen.goes()
        delay(1.seconds)
        assertIs<ActionStep.Counting>(app.left().single().standard().step)
        assertTrue(exists(), "nothing goes out before its five seconds")
        assertTrue(app.outcomes().isEmpty())

        val done = eventually("the outcome in the shell") { app.left().singleOrNull()?.standard()?.notice }
        assertEquals(web, assertIs<ActionNotice.Done>(done).ref)
        eventually("the deployment is gone") { Unit.takeIf { !exists() } }
        assertEquals(ActionOutcome.STARTED, app.outcomes().first())
        assertEquals(2, app.outcomes().size, "sent once: ${app.outcomes()}")
        app.writes.onEvent(LeftWriteEvent.Standard(app.left().single().id, ActionEvent.DismissNotice))
        assertTrue(app.left().isEmpty(), "said once")
    }

    @Test
    fun theShellCancelsADeleteThatStillCountsDown() = live { app ->
        val screen = Screen(app, this)
        screen.countDown()
        screen.goes()
        delay(1.seconds)
        app.writes.onEvent(LeftWriteEvent.Standard(app.left().single().id, ActionEvent.Cancel))
        delay(6.seconds)
        assertTrue(exists())
        assertTrue(app.left().isEmpty())
        assertEquals(listOf(ActionOutcome.CANCELLED), app.outcomes())
    }

    @Test
    fun theLockStopsADeleteWhoseScreenIsGone() = live { app ->
        val screen = Screen(app, this)
        screen.countDown()
        screen.goes()
        delay(1.seconds)
        // As `AppLock` does it: the windows close first, which voids every confirmation, as on a trip to the background.
        app.authority.window.closeAll()
        app.authority.lockApp()
        val notice = eventually("the refusal in the shell") { app.left().singleOrNull()?.standard()?.notice }
        assertEquals(NotSentReason.LAPSED, assertIs<ActionNotice.NotSent>(notice).reason)
        assertTrue(exists())
        assertTrue(ActionOutcome.STARTED !in app.outcomes(), "${app.outcomes()}")
    }

    @Test
    fun aNamespaceIsDeletedWithoutAChoiceAfterItsNameWasTyped() = live { app ->
        val doomed = "$namespace-doomed"
        kubectl("create", "namespace", doomed)
        try {
            val flow = Screen(app, this).flow
            flow.start(ObjectRef(GroupKind.NAMESPACE, null, doomed), StandardAction.DELETE)
            val confirm = flow.step<ActionStep.Confirm> { it.dryRun != DryRun.Running }
            assertEquals(DryRun.Accepted, confirm.dryRun)
            assertIs<Friction.TypedConfirmation>(confirm.friction)
            flow.onEvent(ActionEvent.Confirmed(Confirmation.Typed(doomed)))
            withTimeout(30.seconds) { flow.state.first { it.notice is ActionNotice.Done } }
            eventually("the namespace is gone", attempts = 120) {
                Unit.takeIf { kubectl("get", "namespace", doomed, "--ignore-not-found", "-o", "name").isEmpty() }
            }
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, app.log.entries.last().tier)
        } finally {
            kubectl("delete", "namespace", doomed, "--ignore-not-found", "--wait=true")
        }
    }

    /** Asks to delete `web` and confirms; the countdown runs when this returns. */
    private suspend fun Screen.countDown() {
        flow.start(web, StandardAction.DELETE)
        flow.step<ActionStep.DeleteInput>()
        flow.onEvent(ActionEvent.Next)
        flow.confirmStep(flow.step<ActionStep.Confirm> { it.dryRun != DryRun.Running })
        flow.step<ActionStep.Counting>()
    }

    private suspend inline fun <reified S : ActionStep> ActionFlow.step(crossinline accept: (S) -> Boolean = { true }): S =
        withTimeout(20.seconds) { state.first { (it.step as? S)?.let(accept) == true }.step as S }

    /** The notice the action ends with, confirming the sheet when the guard asks for one. */
    private suspend inline fun <reified N : ActionNotice> ActionFlow.confirmed(crossinline accept: (N) -> Boolean = { true }): N =
        withTimeout(30.seconds) {
            val asked = state.first { state -> state.step is ActionStep.Confirm || (state.notice as? N)?.let(accept) == true }
            (asked.step as? ActionStep.Confirm)?.let { confirmStep(it) }
            state.first { (it.notice as? N)?.let(accept) == true }.notice as N
        }

    private fun ActionFlow.confirmStep(confirm: ActionStep.Confirm) {
        val confirmation = when (val friction = confirm.friction) {
            is Friction.TypedConfirmation -> Confirmation.Typed(friction.text)
            is Friction.ConfirmSheet -> Confirmation.Sheet(held = friction.holdToConfirm)
            else -> error("no sheet for $friction")
        }
        onEvent(ActionEvent.Confirmed(confirmation))
    }

    private fun LeftWrites.standard(): ActionFlowState = assertIs<LeftWrites.Standard>(this).state

    private fun exists() = kubectl("get", "deployment", "web", "-n", namespace, "--ignore-not-found", "-o", "name").isNotEmpty()

    private fun field(path: String) = kubectl("get", "deployment", "web", "-n", namespace, "-o", "jsonpath=$path")

    private fun kubectl(vararg args: String, input: String? = null): String = cluster.kubectl(*args, input = input)

    private companion object {
        val DEPLOYMENT = """
            {"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"pock8s-it-writes"},
             "spec":{"replicas":0,"selector":{"matchLabels":{"app":"web"}},
              "template":{"metadata":{"labels":{"app":"web"}},
               "spec":{"containers":[{"name":"web","image":"pock8s-it.invalid/none:1","imagePullPolicy":"Never"}]}}}}
        """.trimIndent()
    }
}
