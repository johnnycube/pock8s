package io.github.johnnycube.pock8s.feature.shell.home

import io.github.johnnycube.pock8s.domain.model.AttentionItem
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSummary
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LastKnownSummary
import io.github.johnnycube.pock8s.domain.model.NodeCount
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SummaryGap
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.feature.shell.ClusterRow
import io.github.johnnycube.pock8s.feature.shell.ShellBadges
import io.github.johnnycube.pock8s.feature.shell.ShellHarness
import io.github.johnnycube.pock8s.feature.shell.ShellState
import io.github.johnnycube.pock8s.feature.shell.home.HomeHarness.Companion.LAB
import io.github.johnnycube.pock8s.feature.shell.home.HomeHarness.Companion.PROD
import io.github.johnnycube.pock8s.feature.shell.home.HomeHarness.Companion.STAGING
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Home in the states the screenshots show: all healthy, mixed with an unreachable cluster and its last known data,
 * every cluster away, logins and certificates, a partial summary under RBAC, loading, and long hostile names.
 * Production is pinned; the time is [now].
 */
internal object HomeSamples {
    val now: Instant = Fixtures.Now

    private fun item(
        cluster: ClusterId,
        kind: GroupKind,
        namespace: String?,
        name: String,
        state: HealthState,
        reason: String,
        ago: kotlin.time.Duration,
    ) =
        AttentionItem(cluster, ObjectRef(kind, namespace, name), HealthVerdict(state, reason), now - ago)

    private fun summary(
        version: String,
        nodes: NodeCount?,
        attention: List<AttentionItem> = emptyList(),
        latency: Int = 31,
        checked: kotlin.time.Duration = 4.seconds,
        gaps: List<SummaryGap> = emptyList(),
    ) = ClusterSummary(
        checkedAt = now - checked,
        serverVersion = version,
        latency = latency.milliseconds,
        nodes = nodes,
        attention = attention.sortedWith(io.github.johnnycube.pock8s.domain.usecase.home.AttentionRules.order),
        failed = attention.count { it.verdict.state == HealthState.FAILED },
        warnings = attention.count { it.verdict.state == HealthState.WARNING },
        gaps = gaps,
    )

    private fun state(statuses: Map<ClusterId, ClusterStatus>): HomeState {
        val feed = statuses.values.flatMap { status ->
            val summary = status.summary ?: return@flatMap emptyList()
            summary.attention.map { FeedRow(it, stale = status.failure != null, checkedAt = summary.checkedAt) }
        }.sortedWith(compareBy(io.github.johnnycube.pock8s.domain.usecase.home.AttentionRules.order) { it.item })
        return HomeState(statuses, feed, pinned = setOf(PROD), now = now)
    }

    val healthy: HomeState = state(
        mapOf(
            PROD to ClusterStatus(summary = summary("v1.34.2", NodeCount(12, 12))),
            STAGING to ClusterStatus(summary = summary("v1.34.1", NodeCount(4, 4), latency = 48)),
            LAB to ClusterStatus(summary = summary("v1.35.0+k3s1", NodeCount(3, 3), latency = 8)),
        ),
    )

    /** The demo cluster among the others: a word says what it is. */
    val withDemo: HomeState = state(
        healthy.clusters + (ClusterId.DEMO to ClusterStatus(summary = summary("v1.35.0", NodeCount(3, 3), latency = 2))),
    )

    private val prodProblems = listOf(
        item(PROD, GroupKind.POD, "payments", "api-7d9f8-9mzt1", HealthState.FAILED, "CrashLoopBackOff", 3.hours),
        item(PROD, GroupKind.DEPLOYMENT, "payments", "api", HealthState.PROGRESSING, "1/2 ready", 3.hours),
        item(PROD, GroupKind.POD, "shop", "web-5c9d7-ktp2x", HealthState.FAILED, "ImagePullBackOff", 12.minutes),
        item(PROD, GroupKind.POD, "monitoring", "prometheus-0", HealthState.WARNING, "Unschedulable", 40.minutes),
    )
    private val stagingProblems = listOf(
        item(STAGING, GroupKind.STATEFUL_SET, "db", "postgres", HealthState.WARNING, "MinimumReplicasUnavailable", 2.hours),
        item(STAGING, GroupKind.POD, "db", "postgres-1", HealthState.FAILED, "Evicted", 2.hours),
    )

    /** Staging went away after an answer 14 minutes ago: its rows stay, muted, as of then. */
    val mixed: HomeState = state(
        mapOf(
            PROD to ClusterStatus(summary = summary("v1.34.2", NodeCount(12, 12), prodProblems)),
            STAGING to ClusterStatus(
                summary = summary("v1.34.1", NodeCount(4, 4), stagingProblems, latency = 52, checked = 14.minutes),
                failure = KubeFailure.Unreachable(),
            ),
            LAB to ClusterStatus(
                summary = summary(
                    "v1.35.0+k3s1",
                    NodeCount(2, 3),
                    listOf(item(LAB, GroupKind.NODE, null, "pi-4", HealthState.FAILED, "NotReady", 12.minutes)),
                    latency = 8,
                ),
            ),
        ),
    )

    /** Production needs a login and staging presents another certificate: both say so and wait for the user's tap. */
    val needsLogin: HomeState = state(
        mapOf(
            PROD to ClusterStatus(
                failure = KubeFailure.LoginRequired(IdentityId("corp")),
                lastKnown = LastKnownSummary(now - 2.days, "v1.34.2", NodeCount(12, 12), failed = 1, warnings = 3),
            ),
            STAGING to ClusterStatus(failure = KubeFailure.CaChanged(CaFingerprint("ab".repeat(32)), CaFingerprint("cd".repeat(32)))),
            LAB to ClusterStatus(summary = summary("v1.35.0+k3s1", NodeCount(3, 3), latency = 8)),
        ),
    )

    /**
     * Lab was added and never pinned: Home did not contact it and offers the review of its server, where the user pins
     * it on "First connection".
     */
    val notTrustedYet: HomeState = state(
        mapOf(
            PROD to ClusterStatus(summary = summary("v1.34.2", NodeCount(12, 12), latency = 41)),
            STAGING to ClusterStatus(summary = summary("v1.34.1", NodeCount(4, 4), latency = 52)),
            LAB to ClusterStatus(failure = KubeFailure.TlsUntrusted(notPinnedYet = true)),
        ),
    )

    private fun forbidden(group: String, resource: String, namespace: String? = null) =
        KubeFailure.Forbidden(AccessQuery("list", group, resource), namespace)

    /** Production is read by a viewer of `payments`: what it could not read is named, nothing is left out silently. */
    val partial: HomeState = state(
        mapOf(
            PROD to ClusterStatus(
                summary = summary(
                    "v1.34.2",
                    nodes = null,
                    attention = prodProblems.filter { it.ref.namespace == "payments" },
                    gaps = listOf(
                        SummaryGap.Forbidden(GroupKind.NODE, forbidden("", "nodes")),
                        SummaryGap.NamespaceOnly(GroupKind.POD, "payments", forbidden("", "pods")),
                        SummaryGap.NamespaceOnly(GroupKind.DEPLOYMENT, "payments", forbidden("apps", "deployments")),
                    ),
                ),
            ),
            STAGING to ClusterStatus(
                summary = summary(
                    "v1.34.1",
                    NodeCount(40, 40),
                    latency = 61,
                    gaps = listOf(SummaryGap.Truncated(GroupKind.POD, 500, 20_431, notRunning = 12)),
                ),
            ),
            // An account that may list none of the kinds: no access, never "Healthy".
            LAB to ClusterStatus(
                summary = summary(
                    "v1.35.0+k3s1",
                    nodes = null,
                    latency = 8,
                    gaps = listOf(
                        SummaryGap.Forbidden(GroupKind.NODE, forbidden("", "nodes")),
                        SummaryGap.Forbidden(GroupKind.POD, forbidden("", "pods", "default")),
                        SummaryGap.Forbidden(GroupKind.DEPLOYMENT, forbidden("apps", "deployments", "default")),
                        SummaryGap.Forbidden(GroupKind.STATEFUL_SET, forbidden("apps", "statefulsets", "default")),
                        SummaryGap.Forbidden(GroupKind.DAEMON_SET, forbidden("apps", "daemonsets", "default")),
                    ),
                ),
            ),
        ),
    )

    /**
     * On a train: no cluster answers. Production answered earlier in this run, so its rows stay as of then; staging
     * and the lab show what the database kept, the lab only that it was partial with nothing found.
     */
    val allUnreachable: HomeState = state(
        mapOf(
            PROD to ClusterStatus(
                summary = summary("v1.34.2", NodeCount(12, 12), prodProblems, checked = 25.minutes),
                failure = KubeFailure.Unreachable(),
            ),
            STAGING to ClusterStatus(
                failure = KubeFailure.Timeout,
                lastKnown = LastKnownSummary(now - 1.days, "v1.34.1", NodeCount(4, 4), failed = 0, warnings = 2),
            ),
            LAB to ClusterStatus(
                failure = KubeFailure.Unreachable(),
                lastKnown = LastKnownSummary(now - 3.hours, "v1.35.0+k3s1", NodeCount(3, 3), failed = 0, warnings = 0, partial = true),
            ),
        ),
    )

    /** A refresh is running: production has never answered, staging shows what the database kept, the lab waits for a tap. */
    val loading: HomeState = state(
        mapOf(
            PROD to ClusterStatus(checking = true),
            STAGING to ClusterStatus(
                checking = true,
                lastKnown = LastKnownSummary(now - 1.days, "v1.34.1", NodeCount(4, 4), failed = 0, warnings = 2),
            ),
        ),
    )

    private const val LONG = "a-very-long-namespace-name-that-somebody-thought-was-a-good-idea-in-2019"
    private const val HOSTILE = "evil‮gnp.exe\u0007\u001B[31m-crash-looping-pod-with-a-name-that-goes-on-and-on-0"
    private const val HOSTILE_REASON = "Reason\u0000With‮Controls and a message that does not end"

    val hostileRows: List<ClusterRow> = listOf(ShellHarness.PROD, ShellHarness.STAGING, ShellHarness.LAB).map { config ->
        val name = if (config.id == PROD) "prod-‮ue-1-and-a-name-that-is-far-longer-than-any-row-has-room-for" else config.name
        ClusterRow(ShellBadges.cluster(config).copy(name = name), config.endpoint.origin.toString(), active = config.id == PROD)
    }

    val hostile: HomeState = state(
        mapOf(
            PROD to ClusterStatus(
                summary = summary(
                    "v1.34.2-eks-‮7f9249a\u0000and-more-text-a-server-made-up",
                    NodeCount(12, 12),
                    listOf(
                        item(PROD, GroupKind.POD, LONG, HOSTILE, HealthState.FAILED, HOSTILE_REASON, 5.minutes),
                        item(
                            PROD,
                            GroupKind.DEPLOYMENT,
                            LONG,
                            "deployment-${"x".repeat(200)}",
                            HealthState.WARNING,
                            "ProgressDeadlineExceeded",
                            1.hours,
                        ),
                    ),
                ),
            ),
            LAB to ClusterStatus(summary = summary("v1.35.0+k3s1", NodeCount(3, 3), latency = 8)),
        ),
    )

    fun shell(rows: List<ClusterRow>? = null): ShellState =
        io.github.johnnycube.pock8s.feature.shell.ShellSamples.home.let { if (rows == null) it else it.copy(clusters = rows) }
}
