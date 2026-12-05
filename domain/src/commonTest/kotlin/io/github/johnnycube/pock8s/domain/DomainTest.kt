package io.github.johnnycube.pock8s.domain

import io.github.johnnycube.pock8s.domain.drill.DrillRules
import io.github.johnnycube.pock8s.domain.drill.DrillTarget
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
