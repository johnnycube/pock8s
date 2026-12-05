package io.github.johnnycube.pock8s.domain

import io.github.johnnycube.pock8s.domain.drill.DrillRules
import io.github.johnnycube.pock8s.domain.drill.DrillTarget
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
import io.github.johnnycube.pock8s.domain.status.ConditionHealth
import io.github.johnnycube.pock8s.domain.status.ConditionView
import io.github.johnnycube.pock8s.domain.status.HealthState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClusterProfileTest {
    @Test
    fun suggestsEnvironmentFromWholeNameParts() {
        assertEquals(Environment.PRODUCTION, Environment.suggestFor("prod-eu"))
        assertEquals(Environment.PRODUCTION, Environment.suggestFor("k8s_PRD_1"))
        assertEquals(Environment.PRODUCTION, Environment.suggestFor("live"))
        assertEquals(Environment.PRODUCTION, Environment.suggestFor("admin@prod2"))
        assertEquals(Environment.STAGING, Environment.suggestFor("staging-west"))
        assertEquals(Environment.DEVELOPMENT, Environment.suggestFor("dev"))
        assertEquals(Environment.LAB, Environment.suggestFor("homelab"))
        // Substrings must not trigger: "delivery" contains "live", "product" starts with "prod".
        assertEquals(Environment.LAB, Environment.suggestFor("delivery-cluster"))
        assertEquals(Environment.LAB, Environment.suggestFor("product-team"))
    }

    @Test
    fun productionStartsReadOnlyAndOthersOpen() {
        assertEquals(WritePolicy.WRITE_WINDOW, ClusterProfile(ClusterId("a"), "prod-eu", "PRD", Environment.PRODUCTION).writePolicy)
        assertEquals(WritePolicy.OPEN, ClusterProfile(ClusterId("b"), "homelab", "LAB", Environment.LAB).writePolicy)
    }

    @Test
    fun codeIsValidatedAndDerived() {
        assertFailsWith<IllegalArgumentException> { ClusterProfile(ClusterId("a"), "x", "TOOLONG", Environment.LAB) }
        assertEquals("HOM", ClusterProfile.defaultCode("homelab"))
        assertEquals("K8", ClusterProfile.defaultCode("k8"))
        assertEquals("AX", ClusterProfile.defaultCode("a"))
    }
}

class ConditionHealthTest {
    private fun ready(status: String, reason: String? = null) = ConditionView("Ready", status, reason)

    @Test
    fun readyTrueIsHealthy() {
        assertEquals(HealthState.HEALTHY, ConditionHealth.evaluate(listOf(ready("True"))).state)
        assertEquals(HealthState.HEALTHY, ConditionHealth.evaluate(listOf(ConditionView("Available", "True"))).state)
    }

    @Test
    fun readyFalseIsFailedWithItsReason() {
        val verdict = ConditionHealth.evaluate(listOf(ready("False", "InstallFailed")))
        assertEquals(HealthState.FAILED, verdict.state)
        assertEquals("InstallFailed", verdict.reason)
    }

    @Test
    fun reconcilingTurnsNotReadyIntoProgressing() {
        val conditions = listOf(ready("False", "Progressing"), ConditionView("Reconciling", "True"))
        assertEquals(HealthState.PROGRESSING, ConditionHealth.evaluate(conditions).state)
    }

    @Test
    fun stalledWinsOverEverythingButSuspended() {
        val conditions = listOf(ready("True"), ConditionView("Stalled", "True", "RetriesExceeded"))
        assertEquals(HealthState.FAILED, ConditionHealth.evaluate(conditions).state)
        assertEquals(HealthState.SUSPENDED, ConditionHealth.evaluate(conditions, suspended = true).state)
    }

    @Test
    fun staleObservedGenerationIsProgressing() {
        val verdict = ConditionHealth.evaluate(listOf(ready("True")), generation = 5, observedGeneration = 4)
        assertEquals(HealthState.PROGRESSING, verdict.state)
    }

    @Test
    fun unknownStatusAndMissingConditions() {
        assertEquals(HealthState.PROGRESSING, ConditionHealth.evaluate(listOf(ready("Unknown"))).state)
        assertEquals(HealthState.UNKNOWN, ConditionHealth.evaluate(emptyList()).state)
        assertEquals(HealthState.UNKNOWN, ConditionHealth.evaluate(listOf(ConditionView("Synced", "True"))).state)
    }

    @Test
    fun rollUpShowsTheStateThatNeedsMostAttention() {
        assertEquals(HealthState.FAILED, HealthState.worstOf(listOf(HealthState.HEALTHY, HealthState.FAILED, HealthState.WARNING)))
        assertEquals(HealthState.HEALTHY, HealthState.worstOf(listOf(HealthState.HEALTHY)))
        assertEquals(HealthState.UNKNOWN, HealthState.worstOf(emptyList()))
    }
}

class GuardTest {
    private var now = 10_000L
    private val window = WriteWindow(clock = { now })
    private val guard = ActionGuard(window)
    private val prod = ClusterProfile(ClusterId("prod"), "prod-eu", "PRD", Environment.PRODUCTION)
    private val lab = ClusterProfile(ClusterId("lab"), "homelab", "LAB", Environment.LAB)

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
        val otherProd = ClusterProfile(ClusterId("prod-us"), "prod-us", "PUS", Environment.PRODUCTION)
        window.open(prod.id)
        assertEquals(GuardDecision.RequiresWriteWindow, guard.decide(request(ActionVerb.SCALE), otherProd))
    }
}

class DrillRulesTest {
    @Test
    fun builtInKindsDrillLikeK9s() {
        assertEquals(DrillTarget.PodsBySelector, DrillRules.resolve("apps", "Deployment"))
        assertEquals(DrillTarget.OwnedJobs, DrillRules.resolve("batch", "CronJob"))
        assertEquals(DrillTarget.Containers, DrillRules.resolve("", "Pod"))
        assertEquals(DrillTarget.PodsOnNode, DrillRules.resolve("", "Node"))
        assertEquals(DrillTarget.SetNamespace, DrillRules.resolve("", "Namespace"))
    }

    @Test
    fun leafKindsOpenTheDetailAndShowNoInfoZone() {
        val target = DrillRules.resolve("", "ConfigMap")
        assertEquals(DrillTarget.None, target)
        assertFalse(DrillRules.hasInfoZone(target))
        assertTrue(DrillRules.hasInfoZone(DrillRules.resolve("apps", "Deployment")))
    }

    @Test
    fun descriptorWinsThenScaleSubresourceThenLeaf() {
        assertEquals(
            DrillTarget.ManagedObjects,
            DrillRules.resolve("helm.toolkit.fluxcd.io", "HelmRelease", descriptorTarget = DrillTarget.ManagedObjects),
        )
        assertEquals(DrillTarget.PodsBySelector, DrillRules.resolve("example.com", "Widget", hasScaleSelector = true))
        assertEquals(DrillTarget.None, DrillRules.resolve("example.com", "Widget"))
    }
}
