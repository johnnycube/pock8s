package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.GroupKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class GroupKindTest {
    @Test
    fun coreGroupIsNormalised() {
        assertEquals(GroupKind("", "Secret"), GroupKind("core", "Secret"))
        assertEquals(GroupKind("", "Secret").hashCode(), GroupKind(" Core ", "Secret").hashCode())
        assertTrue(GroupKind("core", "Pod").isCore)
        assertEquals("", GroupKind("core", "Pod").group)
        assertNotEquals(GroupKind("", "Secret"), GroupKind("", "secret"))
    }

    @Test
    fun readsTheGroupFromAnApiVersion() {
        assertEquals(GroupKind.POD, GroupKind.fromApiVersion("v1", "Pod"))
        assertEquals(GroupKind("apps", "Deployment"), GroupKind.fromApiVersion("apps/v1", "Deployment"))
        assertEquals("Deployment.apps", GroupKind("apps", "Deployment").toString())
        assertEquals("Pod", GroupKind.POD.toString())
    }
}

class RiskClassifierTest {
    private val deployment = GroupKind("apps", "Deployment")

    private fun request(
        verb: ActionVerb,
        target: GroupKind = deployment,
        namespace: String? = "shop",
        names: List<String> = listOf("api"),
        owned: Boolean = false,
        finalizers: Boolean = false,
        replicas: Int? = null,
        subresource: String? = null,
        minimumTier: RiskTier = RiskTier.T0_READ,
    ) = ActionRequest(
        verb = verb,
        target = target,
        namespace = namespace,
        names = names,
        subresource = subresource,
        ownedByController = owned,
        hasFinalizers = finalizers,
        replicas = replicas,
        minimumTier = minimumTier,
    )

    private fun tier(request: ActionRequest, production: Boolean = false) = RiskClassifier.classify(request, production)

    @Test
    fun readsAndReversibleActions() {
        assertEquals(RiskTier.T0_READ, tier(request(ActionVerb.LOGS)))
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.SCALE, replicas = 3)))
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.EXEC, GroupKind.POD)))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.RESTART, names = listOf("a", "b"))))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.APPLY, GroupKind("", "ConfigMap"))))
        val clusterRole = GroupKind("rbac.authorization.k8s.io", "ClusterRole")
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.APPLY, clusterRole, null)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DRAIN, GroupKind("", "Node"), null)))
    }

    /** A shell can change anything in the container: the highest tier on production, a reversible write elsewhere (M5-3). */
    @Test
    fun execIsTheHighestTierOnProduction() {
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.EXEC, GroupKind.POD), production = true))
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.EXEC, GroupKind.POD)))
        val relaxed = RiskClassifier.classify(request(ActionVerb.EXEC, GroupKind.POD), production = true, execCountsAsWrite = false)
        assertEquals(RiskTier.T0_READ, relaxed)
        // Port-forward keeps its tier; it is built with M5-4.
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.PORT_FORWARD, GroupKind.POD), production = true))
    }

    @Test
    fun scaleToZeroOnProductionIsDestructive() {
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.SCALE, replicas = 0)))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.SCALE, replicas = 0), production = true))
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.SCALE, replicas = 2), production = true))
        // A scale that does not say to what could be to zero.
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.SCALE, replicas = null), production = true))
    }

    @Test
    fun onlyTheAllowListedDeletesAreSmall() {
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.DELETE, GroupKind.POD, owned = true)))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.DELETE, GroupKind("core", "Pod"), owned = true)))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.DELETE, GroupKind("batch", "Job"))))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.DELETE, GroupKind("", "Event"))))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.DELETE, GroupKind("events.k8s.io", "Event"))))

        // A bare pod is gone for good: nothing recreates it.
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind.POD, owned = false)))
        // Kinds the old deny-list missed are wide now, because the list is an allow-list.
        for (kind in listOf(GroupKind("", "Secret"), GroupKind("", "ConfigMap"), GroupKind("", "Service"), deployment)) {
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, kind)), "$kind")
        }
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind("example.com", "Widget"))))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind("", "Namespace"), null)))
    }

    @Test
    fun finalizersAndBulkMakeEveryDeleteWide() {
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind.POD, owned = true, finalizers = true)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind("batch", "Job"), finalizers = true)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind.POD, owned = true, names = listOf("a", "b"))))
        // A delete without a named object is a collection delete.
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, GroupKind.POD, owned = true, names = emptyList())))
    }

    @Test
    fun anUnknownOwnerOrUnknownFinalizersCountAsTheRiskierAnswer() {
        val pod = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "shop", listOf("api-1"))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(pod))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(pod.copy(ownedByController = true)), "finalizers unknown")
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(pod.copy(hasFinalizers = false)), "owner unknown")
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(pod.copy(ownedByController = true, hasFinalizers = false)))
        val job = ActionRequest(ActionVerb.DELETE, GroupKind.JOB, "shop", listOf("migrate"))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(job))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(job.copy(hasFinalizers = false)))
    }

    @Test
    fun aPatchIsNeverLessThanT2AndWideOnAKindNobodyLookedAt() {
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.PATCH)))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.PATCH, subresource = "status")))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.PATCH, names = listOf("a", "b"))))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.PATCH, GroupKind.NODE, namespace = null)))
        val role = GroupKind("rbac.authorization.k8s.io", "Role")
        val unlooked = listOf(GroupKind("example.com", "Widget"), GroupKind.SECRET, GroupKind.NAMESPACE, role)
        for (kind in unlooked) {
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.PATCH, kind)), "$kind")
        }
    }

    @Test
    fun descriptorVerbs() {
        val widget = GroupKind("example.com", "Widget")
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.PATCH, widget)))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.CREATE, widget, names = emptyList())))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.CREATE, widget, namespace = null)))
    }

    @Test
    fun aFloorRaisesButNeverLowers() {
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.PATCH, minimumTier = RiskTier.T3_DESTRUCTIVE_WIDE)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, minimumTier = RiskTier.T1_REVERSIBLE)))
    }

    @Test
    fun theBodyNeverShowsUpInLogs() {
        val apply = request(ActionVerb.APPLY).copy(body = """{"data":{"password":"hunter2"}}""")
        assertTrue("hunter2" !in apply.toString())
    }
}
