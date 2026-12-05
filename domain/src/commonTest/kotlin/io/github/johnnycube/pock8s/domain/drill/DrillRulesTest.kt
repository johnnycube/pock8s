package io.github.johnnycube.pock8s.domain.drill

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
