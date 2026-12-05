package io.github.johnnycube.pock8s.domain

import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.Friction
import io.github.johnnycube.pock8s.domain.guard.GuardDecision
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GuardTest {
    private var now = 10_000L
    private val window = WriteWindow(clock = { now })
    private val guard = ActionGuard(window)
    private val prod = ClusterProfile(ClusterId("prod"), "prod-eu", "PRD", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
    private val lab = ClusterProfile(ClusterId("lab"), "homelab", "LAB", Environment.LAB, WritePolicy.OPEN)

    private fun request(
        verb: ActionVerb,
        group: String = "apps",
        kind: String = "Deployment",
        namespaced: Boolean = true,
        owned: Boolean = false,
        count: Int = 1,
    ) = ActionRequest(verb, group, kind, namespaced, owned, count)

    @Test
    fun classifiesByReversibilityAndBlastRadius() {
        assertEquals(RiskTier.T0_READ, RiskClassifier.classify(request(ActionVerb.LOGS)))
        assertEquals(RiskTier.T1_REVERSIBLE, RiskClassifier.classify(request(ActionVerb.SCALE)))
        assertEquals(RiskTier.T1_REVERSIBLE, RiskClassifier.classify(request(ActionVerb.EXEC, "", "Pod")))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, RiskClassifier.classify(request(ActionVerb.DELETE, "", "Pod", owned = true)))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, RiskClassifier.classify(request(ActionVerb.APPLY, "", "ConfigMap")))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.classify(request(ActionVerb.DELETE)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.classify(request(ActionVerb.DELETE, "", "Namespace", namespaced = false)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.classify(request(ActionVerb.DELETE, "", "PersistentVolumeClaim")))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.classify(request(ActionVerb.DELETE, "", "Pod", count = 3)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.classify(request(ActionVerb.APPLY, "rbac.authorization.k8s.io", "ClusterRole", namespaced = false)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.classify(request(ActionVerb.DRAIN, "", "Node", namespaced = false)))
    }

    @Test
    fun readsNeverNeedAWindow() {
        assertEquals(GuardDecision.Proceed(Friction.None), guard.decide(request(ActionVerb.LOGS), prod))
    }

    @Test
    fun productionIsReadOnlyUntilTheWindowOpens() {
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(request(ActionVerb.SCALE), prod))
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(request(ActionVerb.EXEC, "", "Pod"), prod))
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(request(ActionVerb.PORT_FORWARD, "", "Pod"), prod))

        window.open(prod.id)
        assertEquals(GuardDecision.Proceed(Friction.ConfirmSheet(holdToConfirm = true)), guard.decide(request(ActionVerb.SCALE), prod))
    }

    @Test
    fun windowExpiresAndClosesOnBackground() {
        window.open(prod.id)
        assertEquals(600, window.remainingSeconds(prod.id))
        now += 599
        assertTrue(window.isOpen(prod.id))
        now += 1
        assertFalse(window.isOpen(prod.id))

        window.open(prod.id)
        window.closeAll()
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(request(ActionVerb.RESTART), prod))
    }

    @Test
    fun frictionOutsideProduction() {
        assertEquals(GuardDecision.Proceed(Friction.UndoSnackbar), guard.decide(request(ActionVerb.SCALE), lab))
        assertEquals(
            GuardDecision.Proceed(Friction.ConfirmSheet(holdToConfirm = false), cancelDelaySeconds = 5),
            guard.decide(request(ActionVerb.DELETE, "", "Pod", owned = true), lab),
        )
        assertEquals(GuardDecision.Proceed(Friction.DiffConfirm), guard.decide(request(ActionVerb.APPLY, "", "ConfigMap"), lab))
        assertEquals(
            GuardDecision.Proceed(
                Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_NAME, showOwnedObjectCounts = false),
                cancelDelaySeconds = 5,
            ),
            guard.decide(request(ActionVerb.DELETE), lab),
        )
    }

    @Test
    fun frictionInsideTheProductionWindow() {
        window.open(prod.id)
        assertEquals(
            GuardDecision.Proceed(Friction.ConfirmSheet(holdToConfirm = true), cancelDelaySeconds = 5),
            guard.decide(request(ActionVerb.DELETE, "", "Pod", owned = true), prod),
        )
        assertEquals(
            GuardDecision.Proceed(
                Friction.TypedConfirmation(Friction.TypedConfirmation.Expected.OBJECT_COUNT, showOwnedObjectCounts = true),
                cancelDelaySeconds = 5,
            ),
            guard.decide(request(ActionVerb.DELETE, "", "Pod", count = 4), prod),
        )
    }

    @Test
    fun aWindowOnOneClusterDoesNotOpenAnother() {
        val otherProd = ClusterProfile(ClusterId("prod-us"), "prod-us", "PUS", Environment.PRODUCTION, WritePolicy.WRITE_WINDOW)
        window.open(prod.id)
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(request(ActionVerb.SCALE), otherProd))
    }
}
