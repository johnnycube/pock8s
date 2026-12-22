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
    ) = if (verb == ActionVerb.DELETE && names.size == 1) {
        readDelete(target, namespace, names.single(), controller = if (owned) GroupKind.REPLICA_SET else null, finalizers = finalizers)
            .revised(minimumTier = minimumTier)
    } else {
        ActionRequest(
            verb = verb,
            target = target,
            namespace = namespace,
            names = names,
            subresource = subresource,
            replicas = replicas,
            minimumTier = minimumTier,
        )
    }

    private fun tier(request: ActionRequest, production: Boolean = false) = RiskClassifier.classify(request, production)

    @Test
    fun readsAndReversibleActions() {
        assertEquals(RiskTier.T0_READ, tier(request(ActionVerb.LOGS)))
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.SCALE, replicas = 3)))
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.EXEC, GroupKind.POD)))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.RESTART, names = listOf("a", "b"))))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.APPLY, GroupKind.CONFIG_MAP)))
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
    }

    /** A forward lets every app on the device reach the pod's port: the tier of a shell (M5-4). */
    @Test
    fun portForwardIsTheHighestTierOnProduction() {
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.PORT_FORWARD, GroupKind.POD), production = true))
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.PORT_FORWARD, GroupKind.POD)))
        val relaxed = RiskClassifier.classify(request(ActionVerb.PORT_FORWARD, GroupKind.POD), production = true, execCountsAsWrite = false)
        assertEquals(RiskTier.T0_READ, relaxed)
    }

    @Test
    fun scaleToZeroOnProductionAsksForTheName() {
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.SCALE, replicas = 0)))
        // A production service at zero is down: typed, as a wide delete (M4-2 review L3).
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.SCALE, replicas = 0), production = true))
        assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.SCALE, replicas = 2), production = true))
        // A scale that does not say to what could be to zero.
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.SCALE, replicas = null), production = true))
    }

    /** M4-2 review M5: a CNPG Cluster's scale is its database instances; only the reviewed workload kinds scale at T1. */
    @Test
    fun aScaleOfAKindOutsideTheReviewedWorkloadsIsAtLeastT2() {
        val cnpg = GroupKind("postgresql.cnpg.io", "Cluster")
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.SCALE, cnpg, replicas = 3, subresource = "scale")))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.SCALE, cnpg, replicas = 0), production = true))
        for (kind in listOf(GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.REPLICA_SET)) {
            assertEquals(RiskTier.T1_REVERSIBLE, tier(request(ActionVerb.SCALE, kind, replicas = 3)), "$kind")
        }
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

    /** M4-2 review M2: only the facts the domain read lower a delete; a request that does not carry them is wide. */
    @Test
    fun aDeleteWithoutTheFactsTheDomainReadIsWide() {
        val pod = ActionRequest(ActionVerb.DELETE, GroupKind.POD, "shop", listOf("api-1"))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(pod))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(readDelete(GroupKind.POD, "shop", "api-1", controller = GroupKind.REPLICA_SET)))
        val job = ActionRequest(ActionVerb.DELETE, GroupKind.JOB, "shop", listOf("migrate"))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(job))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(readDelete(GroupKind.JOB, "shop", "migrate")))
        // Read for another object: the facts do not travel with a copy.
        val moved = readDelete(GroupKind.POD, "shop", "api-1", controller = GroupKind.REPLICA_SET).revised(names = listOf("bare"))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(moved))
    }

    /**
     * M4-2 review M1: a controller is no promise of a replacement. A KubeVirt launcher, a Job's, a Spark driver's or a
     * database operator's pod may not come back as it was; a Node's mirror pod is left out as well.
     */
    @Test
    fun onlyAPodOfAReplicaSetStatefulSetOrDaemonSetIsASmallDelete() {
        for (controller in listOf(GroupKind.REPLICA_SET, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET)) {
            assertEquals(
                RiskTier.T2_DESTRUCTIVE_SMALL,
                tier(readDelete(GroupKind.POD, "shop", "p", controller = controller)),
                "$controller",
            )
        }
        val others = listOf(
            GroupKind("kubevirt.io", "VirtualMachineInstance"),
            GroupKind.JOB,
            GroupKind.NODE,
            GroupKind("argoproj.io", "Workflow"),
            GroupKind("tekton.dev", "TaskRun"),
            GroupKind("sparkoperator.k8s.io", "SparkApplication"),
            GroupKind("postgresql.cnpg.io", "Cluster"),
            GroupKind("", "ReplicationController"),
        )
        for (controller in others) {
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(readDelete(GroupKind.POD, "vms", "p", controller = controller)), "$controller")
        }
    }

    @Test
    fun aPatchIsNeverLessThanT2AndWideOnAKindNobodyLookedAt() {
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.PATCH)))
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

    /**
     * 0.5 design, section 5 (A4 plant "a status patch tiered T2"): a patch of `status` fights the controller, so it is
     * wide on every kind, also on one whose patch is otherwise small, and on production or not.
     */
    @Test
    fun aStatusPatchIsWideOnEveryKind() {
        val kinds = listOf(deployment, GroupKind.CONFIG_MAP, GroupKind.POD, GroupKind.NODE, GroupKind("cert-manager.io", "Certificate"))
        for (kind in kinds) {
            for (production in listOf(false, true)) {
                val status = request(
                    ActionVerb.PATCH,
                    kind,
                    namespace = if (kind ==
                        GroupKind.NODE
                    ) {
                        null
                    } else {
                        "shop"
                    },
                    subresource = "status",
                )
                assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(status, production), "$kind")
            }
        }
        // A floor cannot lower it, and the object itself stays T2 for a common kind.
        val lowered = request(ActionVerb.PATCH, deployment, subresource = "status", minimumTier = RiskTier.T1_REVERSIBLE)
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(lowered))
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.PATCH, deployment)))
        assertEquals(RiskClassifier.STATUS_SUBRESOURCE, "status")
    }

    /**
     * 0.5 design, section 5 (A4 plant "a RoleBinding create at T2"): a create is small only for one namespaced object of
     * an ordinary kind; one of a kind that holds credentials or grants rights is wide, like a cluster-scoped one.
     */
    @Test
    fun aCreateOfAPrivilegedOrClusterScopedKindIsWide() {
        val rbac = "rbac.authorization.k8s.io"
        val privileged = listOf(
            GroupKind.SECRET,
            GroupKind("", "ServiceAccount"),
            GroupKind(rbac, "Role"),
            GroupKind(rbac, "RoleBinding"),
            GroupKind(rbac, "ClusterRole"),
            GroupKind(rbac, "ClusterRoleBinding"),
        )
        for (kind in privileged) {
            assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.CREATE, kind)), "$kind")
        }
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.CREATE, GroupKind("example.com", "Widget"), namespace = null)))
        assertEquals(
            RiskTier.T3_DESTRUCTIVE_WIDE,
            tier(request(ActionVerb.CREATE, GroupKind("example.com", "Widget"), names = listOf("a", "b"))),
        )
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.CREATE, GroupKind("postgresql.cnpg.io", "Backup"))))
        // A create of a kind that runs pods runs them as any ServiceAccount its template names (0.5 A4a review).
        val workloads = listOf(
            GroupKind.POD,
            GroupKind.DEPLOYMENT,
            GroupKind.STATEFUL_SET,
            GroupKind.DAEMON_SET,
            GroupKind.REPLICA_SET,
            GroupKind.JOB,
            GroupKind.CRON_JOB,
        )
        for (kind in workloads) assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.CREATE, kind)), "$kind")
        val control = listOf(
            GroupKind("admissionregistration.k8s.io", "MutatingWebhookConfiguration"),
            GroupKind("admissionregistration.k8s.io", "ValidatingAdmissionPolicyBinding"),
            GroupKind("apiregistration.k8s.io", "APIService"),
            GroupKind("apiextensions.k8s.io", "CustomResourceDefinition"),
            GroupKind("certificates.k8s.io", "CertificateSigningRequest"),
            GroupKind("flowcontrol.apiserver.k8s.io", "FlowSchema"),
            GroupKind("flowcontrol.apiserver.k8s.io", "PriorityLevelConfiguration"),
            GroupKind("scheduling.k8s.io", "PriorityClass"),
            GroupKind("node.k8s.io", "RuntimeClass"),
        )
        for (kind in control) assertTrue(RiskClassifier.controlsTheCluster(kind), "$kind")
        assertTrue(!RiskClassifier.controlsTheCluster(GroupKind("postgresql.cnpg.io", "Backup")))
        assertEquals(
            setOf(
                GroupKind("", "ServiceAccount"),
                GroupKind(rbac, "Role"),
                GroupKind(rbac, "RoleBinding"),
                GroupKind(rbac, "ClusterRole"),
                GroupKind(rbac, "ClusterRoleBinding"),
            ),
            RiskClassifier.grantKinds,
        )
    }

    @Test
    fun aFloorRaisesButNeverLowers() {
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.PATCH, minimumTier = RiskTier.T3_DESTRUCTIVE_WIDE)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.DELETE, minimumTier = RiskTier.T1_REVERSIBLE)))
    }

    @Test
    fun theBodyNeverShowsUpInLogs() {
        val apply = request(ActionVerb.APPLY).revised(body = """{"data":{"password":"hunter2"}}""")
        assertTrue("hunter2" !in apply.toString())
    }

    /** An edit or an apply is tiered like a patch of its kind, and credentials and rights are T3. */
    @Test
    fun anEditIsTieredLikeAPatchOfItsKind() {
        for (verb in listOf(ActionVerb.UPDATE, ActionVerb.APPLY)) {
            assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(verb, GroupKind.CONFIG_MAP)), "$verb ConfigMap")
            assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(verb, deployment)), "$verb Deployment")
            val wide = listOf(
                request(verb, GroupKind("example.com", "Widget")),
                request(verb, GroupKind.NODE, null),
                request(verb, GroupKind.NAMESPACE, null),
                request(verb, GroupKind.SECRET),
                request(verb, GroupKind("", "ServiceAccount")),
                request(verb, GroupKind("rbac.authorization.k8s.io", "Role")),
                request(verb, GroupKind("rbac.authorization.k8s.io", "RoleBinding")),
                request(verb, GroupKind.PERSISTENT_VOLUME_CLAIM),
                request(verb, GroupKind.CONFIG_MAP, names = listOf("a", "b")),
                request(verb, GroupKind.CONFIG_MAP).revised(minimumTier = RiskTier.T3_DESTRUCTIVE_WIDE),
            )
            wide.forEach { assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(it), "$verb $it") }
        }
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, tier(request(ActionVerb.APPLY, GroupKind.CONFIG_MAP).revised(force = true)))
        // A create from a template keeps its tier: one namespaced object of any kind is T2.
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, tier(request(ActionVerb.CREATE, GroupKind("example.com", "Widget"))))
    }

    /**
     * The kinds that hold credentials or grant rights stay T3 for an edit even if one of them became a common kind for
     * patches one day: the check does not rest on their absence from that list (review L5).
     */
    @Test
    fun privilegeKindsAreT3WhateverTheCommonKinds() {
        assertEquals(
            setOf(
                GroupKind.SECRET,
                GroupKind("", "ServiceAccount"),
                GroupKind("rbac.authorization.k8s.io", "Role"),
                GroupKind("rbac.authorization.k8s.io", "RoleBinding"),
            ),
            RiskClassifier.privilegeKinds,
        )
        for (kind in RiskClassifier.privilegeKinds) {
            assertEquals(
                RiskTier.T3_DESTRUCTIVE_WIDE,
                RiskClassifier.editKindTier(kind, known = setOf(kind, GroupKind.CONFIG_MAP)),
                "$kind",
            )
        }
        assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, RiskClassifier.editKindTier(GroupKind.CONFIG_MAP, known = setOf(GroupKind.CONFIG_MAP)))
        assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.editKindTier(GroupKind.CONFIG_MAP, known = emptySet()))
    }

    @Test
    fun theForceFlagShowsInLogs() {
        assertTrue("force=true" in request(ActionVerb.APPLY).revised(force = true).toString())
    }
}
