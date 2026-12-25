package io.github.johnnycube.pock8s.domain.usecase.write

import io.github.johnnycube.pock8s.domain.action.ActionInput
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Confirmation
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.PatchType
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.model.ActionOutcome
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.UnknownReason
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.model.WriteResult
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.FakeActionLogStore
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.SequentialIds
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The standard actions through the real guard and gate, from `PrepareAction` to the action log: each prepared request is
 * planned with the friction of its tier, and the port's answer comes back honestly, UNKNOWN as UNKNOWN.
 */
class StandardActionGateTest {
    private val lab = Fixtures.cluster("lab", "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)
    private val node = ObjectRef(GroupKind.NODE, null, "node-1")
    private val pod = ObjectRef(GroupKind.POD, "shop", "api-1")

    private inner class Rig(scope: TestScope) {
        val time = scope.testScheduler.timeSource
        val clock = TestTime()
        val clusters = FakeClusterRepository(listOf(lab))
        val authority = TestWriteAuthority(time, sha256 = FakeSha256, clusters = clusters)
        val guard = authority.guard
        val sessions = FakeClusterSessions(time)
        val log = FakeActionLogStore()
        val prepare = PrepareAction(sessions, clock, SequentialIds())
        val plan = PlanWrite(clusters, guard, FakeClusterSettingsStore())
        val gate = authority.writeGate(clusters, sessions, log, clock, SequentialIds())
        val port get() = sessions.session(lab.id).writes

        fun live(ref: ObjectRef) {
            sessions.session(lab.id).resources.obj(ref).value = ObjectState.Ready(ObjectDetail(ref, "uid-${ref.name}", "1"))
        }

        suspend fun request(ref: ObjectRef, action: StandardAction, input: ActionInput = ActionInput.None): ActionRequest =
            assertIs<ActionPreparation.Ready>(prepare(lab.id, ref, action, input)).request
    }

    @Test
    fun aCordonRunsAtOnceOutsideProductionAndTheUnknownStaysUnknown() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.live(node)
        val cordon = rig.request(node, StandardAction.CORDON)
        val planned = assertIs<WritePlan.Ready>(rig.plan(lab.id, cordon))
        assertEquals(RiskTier.T1_REVERSIBLE, planned.tier)
        assertEquals(Friction.UndoSnackbar, planned.friction)

        rig.port.result = { WriteResult.Unknown(UnknownReason.CONNECTION_LOST) }
        assertEquals(
            WriteProgress.Finished(WriteResult.Unknown(UnknownReason.CONNECTION_LOST)),
            rig.gate(lab.id, cordon, Confirmation.Implicit()).last(),
        )
        assertEquals(listOf(cordon), rig.port.sent)
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.UNKNOWN), rig.log.entries.map { it.outcome })
        assertTrue(rig.log.entries.all { it.verb == ActionVerb.CORDON && it.target == GroupKind.NODE })
        assertEquals("CONNECTION_LOST", rig.log.entries.last().detail)
    }

    @Test
    fun aRefusedRequestIsAFailureAndSaysSo() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.live(pod)
        val labels = rig.request(pod, StandardAction.EDIT_LABELS, ActionInput.MetadataLines("tier=web"))
        val denied = KubeFailure.Forbidden(AccessQuery("patch", "", "pods", name = "api-1"), "shop")
        rig.port.result = { WriteResult.Failed(denied) }
        assertEquals(WriteProgress.Finished(WriteResult.Failed(denied)), rig.gate(lab.id, labels, Confirmation.Sheet(held = false)).last())
        assertEquals(listOf(ActionOutcome.STARTED, ActionOutcome.FAILED), rig.log.entries.map { it.outcome })
        assertEquals(ActionVerb.LABEL, rig.log.entries.last().verb)
    }

    @Test
    fun anUnknownDeleteIsLoggedAsUnknownAndNotSentAgain() = runTest(timeout = 30.seconds) {
        val rig = Rig(this)
        rig.live(pod)
        val delete = rig.request(pod, StandardAction.DELETE, ActionInput.DeleteWith(Propagation.FOREGROUND))
        // An unowned pod without a controller is wide: the name is typed.
        val planned = assertIs<WritePlan.Ready>(rig.plan(lab.id, delete))
        assertIs<Friction.TypedConfirmation>(planned.friction)
        rig.port.result = { WriteResult.Unknown(UnknownReason.READ_TIMEOUT) }
        val outcome = rig.gate(lab.id, delete, Confirmation.Typed("api-1")).last()
        assertEquals(WriteProgress.Finished(WriteResult.Unknown(UnknownReason.READ_TIMEOUT)), outcome)
        assertEquals(1, rig.port.sent.size, "sent once; the gate never repeats it")
        assertEquals(ActionOutcome.UNKNOWN, rig.log.entries.last().outcome)
    }

    @Test
    fun aConfirmationWeakerThanTheTierSendsNothing() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        rig.live(pod)
        val delete = rig.request(pod, StandardAction.DELETE, ActionInput.DeleteWith(Propagation.BACKGROUND))
        assertIs<WriteProgress.Rejected>(rig.gate(lab.id, delete, Confirmation.Sheet(held = true)).last())
        assertTrue(rig.port.sent.isEmpty())
    }

    @Test
    fun aReconcileNeverReachesThePort() = runTest(timeout = 10.seconds) {
        val rig = Rig(this)
        val reconcile = ActionRequest(
            ActionVerb.RECONCILE,
            GroupKind("kustomize.toolkit.fluxcd.io", "Kustomization"),
            "flux-system",
            listOf("apps"),
            patchType = PatchType.MERGE,
            body = """{"metadata":{"annotations":{"reconcile.fluxcd.io/requestedAt":"now"}}}""",
        )
        assertIs<WritePlan.Refused>(rig.plan(lab.id, reconcile))
        for (confirmation in listOf(Confirmation.Implicit(), Confirmation.Sheet(held = true), Confirmation.Typed("apps"))) {
            assertIs<WriteProgress.Rejected>(rig.gate(lab.id, reconcile, confirmation).last())
        }
        assertTrue(rig.port.tickets.isEmpty() && rig.log.entries.isEmpty())
    }
}
