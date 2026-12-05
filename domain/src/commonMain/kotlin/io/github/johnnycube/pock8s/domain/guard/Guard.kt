package io.github.johnnycube.pock8s.domain.guard

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.port.Clock

/** Friction scales with reversibility and blast radius, never uniformly. */
enum class RiskTier {
    /** List, describe, logs, events. */
    T0_READ,

    /** Reversible and limited to one object: scale, restart, cordon, suspend, reconcile. */
    T1_REVERSIBLE,

    /** Destructive but small or self-healing: delete an owned pod, apply an edit to one namespaced object. */
    T2_DESTRUCTIVE_SMALL,

    /** Destructive and wide or unrecoverable: delete a namespace, a PVC or a workload controller, any bulk delete. */
    T3_DESTRUCTIVE_WIDE,
}

enum class ActionVerb(val isRead: Boolean = false) {
    LIST(isRead = true),
    GET(isRead = true),
    LOGS(isRead = true),
    EVENTS(isRead = true),
    SCALE,
    RESTART,
    CORDON,
    UNCORDON,
    SUSPEND,
    RESUME,
    RECONCILE,
    EXEC,
    PORT_FORWARD,
    APPLY,
    DELETE,
    DRAIN,
}

data class ActionRequest(
    val verb: ActionVerb,
    /** API group of the target kind. Empty for the core group. */
    val group: String,
    val kind: String,
    val namespaced: Boolean,
    /** True when a controller owns the object and will recreate it. */
    val ownedByController: Boolean = false,
    /** Number of objects the action touches. More than one means a bulk action. */
    val objectCount: Int = 1,
)

object RiskClassifier {
    private val wideDeleteKinds = setOf(
        "" to "Namespace",
        "" to "PersistentVolumeClaim",
        "" to "PersistentVolume",
        "" to "Node",
        "apiextensions.k8s.io" to "CustomResourceDefinition",
        "apps" to "Deployment",
        "apps" to "StatefulSet",
        "apps" to "DaemonSet",
        "apps" to "ReplicaSet",
        "batch" to "CronJob",
    )

    fun classify(request: ActionRequest): RiskTier = when (request.verb) {
        ActionVerb.LIST, ActionVerb.GET, ActionVerb.LOGS, ActionVerb.EVENTS -> RiskTier.T0_READ

        ActionVerb.SCALE, ActionVerb.RESTART, ActionVerb.CORDON, ActionVerb.UNCORDON,
        ActionVerb.SUSPEND, ActionVerb.RESUME, ActionVerb.RECONCILE,
        ActionVerb.EXEC, ActionVerb.PORT_FORWARD,
        -> if (request.objectCount > 1) RiskTier.T2_DESTRUCTIVE_SMALL else RiskTier.T1_REVERSIBLE

        ActionVerb.APPLY ->
            if (!request.namespaced || request.objectCount > 1) RiskTier.T3_DESTRUCTIVE_WIDE else RiskTier.T2_DESTRUCTIVE_SMALL

        ActionVerb.DRAIN -> RiskTier.T3_DESTRUCTIVE_WIDE

        ActionVerb.DELETE -> when {
            request.objectCount > 1 -> RiskTier.T3_DESTRUCTIVE_WIDE
            !request.namespaced -> RiskTier.T3_DESTRUCTIVE_WIDE
            (request.group to request.kind) in wideDeleteKinds -> RiskTier.T3_DESTRUCTIVE_WIDE
            else -> RiskTier.T2_DESTRUCTIVE_SMALL
        }
    }
}

/** What the UI must do before it sends the request. */
sealed interface Friction {
    data object None : Friction

    /** Run at once and offer undo where an inverse action exists. */
    data object UndoSnackbar : Friction

    /** A sheet that names cluster, namespace, object and consequence, with outcome labels. */
    data class ConfirmSheet(val holdToConfirm: Boolean) : Friction

    /** The diff against the live object is the confirmation. */
    data object DiffConfirm : Friction

    /** The user types the object name, or the object count for a bulk action. */
    data class TypedConfirmation(val expected: Expected, val showOwnedObjectCounts: Boolean) : Friction {
        enum class Expected { OBJECT_NAME, OBJECT_COUNT }
    }
}

sealed interface GuardDecision {
    /** [cancelDelaySeconds] is how long a cancellable snackbar waits before the request goes out. */
    data class Proceed(val friction: Friction, val cancelDelaySeconds: Int = 0) : GuardDecision

    /** The cluster is read-only right now. Biometrics open a write window, then decide again. */
    data object RequiresWriteWindow : GuardDecision
}

/** Timed write windows per cluster. Opening one requires biometrics, which the caller enforces. */
class WriteWindow(private val clock: Clock, private val durationSeconds: Long = DEFAULT_DURATION_SECONDS) {
    private val openUntil = HashMap<ClusterId, Long>()

    fun open(cluster: ClusterId) {
        openUntil[cluster] = clock.nowEpochSeconds() + durationSeconds
    }

    fun close(cluster: ClusterId) {
        openUntil.remove(cluster)
    }

    /** Called when the app goes to the background or locks. */
    fun closeAll() {
        openUntil.clear()
    }

    /** Seconds left, or 0 when the window is closed. Drives the countdown in the cluster chip. */
    fun remainingSeconds(cluster: ClusterId): Long {
        val until = openUntil[cluster] ?: return 0
        val remaining = until - clock.nowEpochSeconds()
        if (remaining <= 0) {
            openUntil.remove(cluster)
            return 0
        }
        return remaining
    }

    fun isOpen(cluster: ClusterId): Boolean = remainingSeconds(cluster) > 0

    companion object {
        const val DEFAULT_DURATION_SECONDS: Long = 600
    }
}

/** Decides whether an action may run on a cluster and with how much friction. */
class ActionGuard(private val writeWindow: WriteWindow) {
    fun decide(request: ActionRequest, cluster: ClusterProfile): GuardDecision {
        val tier = RiskClassifier.classify(request)
        if (tier == RiskTier.T0_READ) return GuardDecision.Proceed(Friction.None)
        if (cluster.writePolicy == WritePolicy.WRITE_WINDOW && !writeWindow.isOpen(cluster.id)) {
            return GuardDecision.RequiresWriteWindow
        }

        val production = cluster.isProduction
        val friction = when (tier) {
            RiskTier.T0_READ -> Friction.None
            RiskTier.T1_REVERSIBLE -> if (production) Friction.ConfirmSheet(holdToConfirm = true) else Friction.UndoSnackbar
            RiskTier.T2_DESTRUCTIVE_SMALL -> when {
                request.verb == ActionVerb.APPLY -> Friction.DiffConfirm
                else -> Friction.ConfirmSheet(holdToConfirm = production)
            }
            RiskTier.T3_DESTRUCTIVE_WIDE -> Friction.TypedConfirmation(
                expected = if (request.objectCount > 1) Friction.TypedConfirmation.Expected.OBJECT_COUNT
                else Friction.TypedConfirmation.Expected.OBJECT_NAME,
                showOwnedObjectCounts = production,
            )
        }
        val delay = if (request.verb == ActionVerb.DELETE) DELETE_CANCEL_DELAY_SECONDS else 0
        return GuardDecision.Proceed(friction, delay)
    }

    companion object {
        const val DELETE_CANCEL_DELAY_SECONDS: Int = 5
    }
}
