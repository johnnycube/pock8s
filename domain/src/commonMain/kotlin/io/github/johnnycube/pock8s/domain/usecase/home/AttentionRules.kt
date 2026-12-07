package io.github.johnnycube.pock8s.domain.usecase.home

import io.github.johnnycube.pock8s.domain.model.AttentionItem
import io.github.johnnycube.pock8s.domain.model.ClusterSummary
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObservedHealth
import io.github.johnnycube.pock8s.domain.model.SummaryGap
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.status.KindFacts

/** Decides whether an object belongs in "Needs attention", given the verdict `HealthRules` reached for it. */
fun interface AttentionRule {
    fun needsAttention(observed: ObservedHealth, verdict: HealthVerdict): Boolean
}

/**
 * The built-in rules of "Needs attention" (spec, "Home across clusters"): failing pods, workloads below desired
 * replicas, nodes not ready. Each rule reads the verdict the list and the detail of that kind show, so Home never
 * disagrees with the screen a row opens:
 *
 * - A pod needs attention when its verdict is failed or warning, the rows the list's Failing and Warnings chips
 *   keep. A completed pod of a Job is healthy and a pod that is still starting is progressing; neither is listed.
 * - A Deployment, StatefulSet or DaemonSet needs attention when it is failed or warning, or has fewer ready replicas
 *   than desired. Paused, scaled to zero and being deleted are not "below desired".
 * - A node needs attention when it is not ready, has stopped reporting, or is under pressure. A cordoned node that
 *   is ready is not listed.
 *
 * The map is the seam for the rules descriptors will bring (0.5); until then nothing else is evaluated, and the
 * kinds here are the only lists Home reads.
 */
object AttentionRules {
    private val troubled = setOf(HealthState.FAILED, HealthState.WARNING)

    private val workload = AttentionRule { observed, verdict ->
        val replicas = observed.input.facts as? KindFacts.Replicas
        val below = replicas != null && replicas.ready < replicas.desired && !observed.input.suspended && !observed.input.deleting
        verdict.state in troubled || below
    }

    private val builtIn: Map<GroupKind, AttentionRule> = mapOf(
        GroupKind.NODE to AttentionRule { _, verdict -> verdict.state in troubled || verdict.state == HealthState.UNKNOWN },
        GroupKind.POD to AttentionRule { _, verdict -> verdict.state in troubled },
        GroupKind.DEPLOYMENT to workload,
        GroupKind.STATEFUL_SET to workload,
        GroupKind.DAEMON_SET to workload,
    )

    /** The kinds Home reads, nodes first. */
    val kinds: List<GroupKind> = builtIn.keys.toList()

    fun needsAttention(observed: ObservedHealth, verdict: HealthVerdict): Boolean =
        builtIn[observed.ref.kind]?.needsAttention(observed, verdict) ?: false

    /** `Ready=True`, whatever else is said about the node: cordoned and under pressure are still ready. */
    fun isReadyNode(node: ObservedHealth): Boolean = node.input.conditions.any { it.type == "Ready" && it.status == "True" }

    /**
     * Severity first, then recency: what broke last is on top of its group. Objects without a time come after those
     * with one, and names settle the rest so the feed does not reshuffle between two refreshes.
     */
    val order: Comparator<AttentionItem> = compareByDescending<AttentionItem> { it.verdict.state.severity }
        .thenByDescending { it.since?.toEpochMilliseconds() ?: Long.MIN_VALUE }
        .thenBy { it.cluster.value }
        .thenBy { it.ref.kind.toString() }
        .thenBy { it.ref.namespace.orEmpty() }
        .thenBy { it.ref.name }
}

/** True when not one of the lists Home reads could be read: no failure found then means nothing, not a healthy cluster. */
val ClusterSummary.readNothing: Boolean
    get() = AttentionRules.kinds.all { kind -> gaps.any { it.kind == kind && (it is SummaryGap.Forbidden || it is SummaryGap.Failed) } }

/** True when the cluster refused every list Home reads: the account may not, which is not the same as a list that failed. */
val ClusterSummary.refusedEverything: Boolean
    get() = AttentionRules.kinds.all { kind -> gaps.any { it.kind == kind && it is SummaryGap.Forbidden } }
