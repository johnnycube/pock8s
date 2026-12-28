package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.OpenWriteWindow
import io.github.johnnycube.pock8s.domain.guard.ReauthPurpose
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PortForwardRequests
import io.github.johnnycube.pock8s.domain.model.PortForwardTarget
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.port.ActionLogStore
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.session.DefaultClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessionFactory
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeCredentialVault
import io.github.johnnycube.pock8s.domain.testing.FakeIdentityConsentStore
import io.github.johnnycube.pock8s.domain.testing.FakeLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.testing.FakeReauthProofVerifier
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import io.github.johnnycube.pock8s.domain.usecase.cluster.CheckLocalNetwork
import io.github.johnnycube.pock8s.domain.usecase.portforward.PortForwardStart
import io.github.johnnycube.pock8s.domain.usecase.portforward.StartPortForward
import io.github.johnnycube.pock8s.domain.usecase.write.ActionPreparation
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.PrepareAction
import io.github.johnnycube.pock8s.domain.usecase.write.WritePlan
import io.github.johnnycube.pock8s.domain.usecase.write.WriteProgress
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** The wall clock of a test, moved by its scheduler, as the durations are. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class SchedulerClock(private val scope: TestScope, private val start: Instant = Instant.parse("2026-12-05T10:00:00Z")) : Clock {
    /** Runs once at the next reading of the clock: what happens while a port is at work. */
    var atNextReading: (() -> Unit)? = null

    override fun now(): Instant {
        atNextReading?.also { atNextReading = null }?.invoke()
        return start + scope.testScheduler.currentTime.milliseconds
    }
}

/**
 * The demo behind the app's real session gate, over the test's time. With [stored] and [written], the clusters and the action log are
 * the app's own database instead of [clusters] and [log].
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class DemoKit(scope: TestScope, stored: ClusterRepository? = null, written: ActionLogStore? = null) {
    val clock = SchedulerClock(scope)
    val time = scope.testScheduler.timeSource
    val row = DemoClusterRow().addedAt(clock.now())
    val clusters = FakeClusterRepository(listOf(row))
    private val repository = stored ?: clusters
    val vault = FakeCredentialVault()
    val network = FakeLocalNetworkAccess()
    val gateway = FakeClusterSessionFactory()
    val verifier = FakeReauthProofVerifier()
    val authority = TestWriteAuthority(time, verifier, clusters = repository)
    val listeners = MemoryListeners()
    val factory = DemoSessionFactory(gateway, authority.guard, authority.secretReveals, clock, time, listeners)
    val sessions = DefaultClusterSessions(factory, repository, FakeIdentityConsentStore(), vault, time, CheckLocalNetwork(network))

    /** What the app does a write with, on the demo's sessions. */
    val log = FakeActionLogStore()
    private val actions = DemoActionLog(written ?: log)
    private val ids = SequentialIds()
    private val prepare = PrepareAction(sessions, clock, ids)
    private val planned = PlanWrite(repository, authority.guard, FakeClusterSettingsStore())
    private val tried = authority.previewWrite(repository, sessions, actions, clock, ids)
    val gate = authority.writeGate(repository, sessions, actions, clock, ids)

    /** The app's registry of forwards, and the one step that starts one. */
    val forwards = PortForwards(time, scope.backgroundScope.coroutineContext)
    private val startForward = StartPortForward(gate, forwards)

    suspend fun session(): ClusterSession = sessions.open(ClusterId.DEMO).value()

    suspend fun openWindow() {
        val proof = verifier.issue(ReauthPurpose.OpenWriteWindow(ClusterId.DEMO))
        assertIs<OpenWriteWindow.Result.Opened>(authority.openWriteWindow(ClusterId.DEMO, proof))
    }

    suspend fun prepared(ref: ObjectRef, action: StandardAction, input: ActionInput = ActionInput.None): ActionPreparation =
        prepare(ClusterId.DEMO, ref, action, input)

    suspend fun request(ref: ObjectRef, action: StandardAction, input: ActionInput = ActionInput.None): ActionRequest =
        assertIs<ActionPreparation.Ready>(prepared(ref, action, input), "$action of $ref").request

    suspend fun dryRun(request: ActionRequest): WriteProgress = tried(ClusterId.DEMO, request)

    /** The confirmation its plan asks for, and all that the gate says. */
    suspend fun send(request: ActionRequest): List<WriteProgress> = gate(ClusterId.DEMO, request, confirmation(request)).toList()

    private suspend fun confirmation(request: ActionRequest): Confirmation =
        when (val friction = assertIs<WritePlan.Ready>(planned(ClusterId.DEMO, request)).friction) {
            is Friction.ConfirmSheet -> Confirmation.Sheet(held = true)
            is Friction.TypedConfirmation -> Confirmation.Typed(friction.text)
            else -> Confirmation.Implicit()
        }

    /** A port-forward as the app starts one: planned, confirmed with what the plan asks for, and sent through the gate. */
    suspend fun forward(target: PortForwardTarget): PortForwardStart =
        startForward(ClusterId.DEMO, target, confirmation(PortForwardRequests.request(target))).last()

    /** One action as the app carries it out: read, planned, tried without effect, confirmed and sent. */
    suspend fun act(ref: ObjectRef, action: StandardAction, input: ActionInput = ActionInput.None) {
        val request = request(ref, action, input)
        val before = session().everything()
        assertEquals(ACCEPTED, dryRun(request), "the dry run of $action")
        assertEquals(before, session().everything(), "the dry run of $action changes nothing")
        assertEquals(ACCEPTED, send(request).last(), "$action")
    }
}

internal val ACCEPTED = WriteProgress.Finished(WriteResult.Accepted())

/** Every object's version, and who is there at all; the events a server counts up as time goes by are left out. */
internal suspend fun ClusterSession.everything(): Map<ObjectRef, String?> =
    KINDS.flatMap { table(it.groupKind).rows }.filterNot { it.ref.name.startsWith(CRASHING_POD.name + ".") }
        .associate { it.ref to it.resourceVersion }

internal fun <T> Outcome<T>.value(): T = assertIs<Outcome.Success<T>>(this).value

internal val KINDS: List<ResourceType> = DemoCatalog.kinds.types

internal fun typeOf(kind: GroupKind): ResourceType = checkNotNull(DemoCatalog.kinds.find(kind))

internal val SHOP = NamespaceScope.Named("shop")
internal val API = ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")
internal val HEALTHY_API_POD = ObjectRef(GroupKind.POD, "shop", "api-7f6d5c9b84-x2k4q")
internal val CRASHING_POD = ObjectRef(GroupKind.POD, "shop", "api-7f6d5c9b84-9mz7t")

/** The first thing a list says, which has to be the whole table. */
internal suspend fun ClusterSession.table(
    kind: GroupKind,
    scope: NamespaceScope = NamespaceScope.All,
    selectors: Selectors = Selectors.None,
): ResourceTable = assertIs<ListState.Ready>(resources.watchTable(typeOf(kind), scope, selectors).first()).table
