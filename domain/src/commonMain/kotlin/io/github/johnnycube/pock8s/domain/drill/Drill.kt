package io.github.johnnycube.pock8s.domain.drill

/** Where a tap on the body of a list row leads, as Enter does in k9s. */
sealed interface DrillTarget {
    /** Pods selected by the workload's label selector, confirmed by owner references. */
    data object PodsBySelector : DrillTarget

    /** Pods that run on the node. */
    data object PodsOnNode : DrillTarget

    /** Pods that mount the claim. */
    data object PodsMountingClaim : DrillTarget

    /** Jobs owned by the CronJob. */
    data object OwnedJobs : DrillTarget

    /** Containers of the pod, including init and ephemeral containers. */
    data object Containers : DrillTarget

    /** Logs of the container. The last step of every drill. */
    data object Logs : DrillTarget

    /** Sets the namespace chip and shows the last used kind there. Not a stack push. */
    data object SetNamespace : DrillTarget

    /** Objects the GitOps object manages, as a mixed list. Declared by a descriptor. */
    data object ManagedObjects : DrillTarget

    /** A leaf. The whole row opens the detail view and shows no info zone. */
    data object None : DrillTarget
}

object DrillRules {
    private val builtIn: Map<Pair<String, String>, DrillTarget> = mapOf(
        ("apps" to "Deployment") to DrillTarget.PodsBySelector,
        ("apps" to "StatefulSet") to DrillTarget.PodsBySelector,
        ("apps" to "DaemonSet") to DrillTarget.PodsBySelector,
        ("apps" to "ReplicaSet") to DrillTarget.PodsBySelector,
        ("batch" to "Job") to DrillTarget.PodsBySelector,
        ("batch" to "CronJob") to DrillTarget.OwnedJobs,
        ("" to "Pod") to DrillTarget.Containers,
        ("" to "Node") to DrillTarget.PodsOnNode,
        ("" to "Namespace") to DrillTarget.SetNamespace,
        ("" to "Service") to DrillTarget.PodsBySelector,
        ("" to "ReplicationController") to DrillTarget.PodsBySelector,
        ("" to "PersistentVolumeClaim") to DrillTarget.PodsMountingClaim,
    )

    /**
     * Fallback order:
     * 1. the drill target a descriptor declares for the kind,
     * 2. the built-in table,
     * 3. pods by selector when the kind has a scale subresource with a label selector,
     * 4. leaf.
     */
    fun resolve(
        group: String,
        kind: String,
        descriptorTarget: DrillTarget? = null,
        hasScaleSelector: Boolean = false,
    ): DrillTarget = descriptorTarget
        ?: builtIn[group to kind]
        ?: if (hasScaleSelector) DrillTarget.PodsBySelector else DrillTarget.None

    /** A row shows the divider and the info zone only when its body drills somewhere. */
    fun hasInfoZone(target: DrillTarget): Boolean = target != DrillTarget.None
}
