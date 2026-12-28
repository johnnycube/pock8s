package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindsState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NamespaceSource
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.testing.AccessRole
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.actAs
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import io.github.johnnycube.pock8s.domain.usecase.write.ActionFacts
import io.github.johnnycube.pock8s.feature.shell.home.HomeHarness.Companion.LAB
import io.github.johnnycube.pock8s.feature.shell.home.HomeHarness.Companion.PROD
import io.github.johnnycube.pock8s.feature.shell.home.HomeHarness.Companion.STAGING
import io.github.johnnycube.pock8s.feature.shell.picker.PickerContents
import io.github.johnnycube.pock8s.navigation.DrillStack
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.ActionFlowState
import io.github.johnnycube.pock8s.ui.action.ActionNotice
import io.github.johnnycube.pock8s.ui.action.ActionStep
import io.github.johnnycube.pock8s.ui.action.LeftWrites
import io.github.johnnycube.pock8s.ui.action.SendingAction
import io.github.johnnycube.pock8s.ui.context.ContextBarState
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import io.github.johnnycube.pock8s.ui.context.Crumb
import io.github.johnnycube.pock8s.ui.context.RailState
import io.github.johnnycube.pock8s.ui.guard.WriteTarget
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Fixed shell states for screenshots: production cluster in `payments`, looking at deployments. */
internal object ShellSamples {
    val LONG_NAMESPACES = listOf("payments-processing-production-eu-central-1", "payments-processing-staging-eu-central-1")

    private val configs = listOf(ShellHarness.PROD, ShellHarness.STAGING, ShellHarness.LAB)
    private val prod = ShellBadges.cluster(ShellHarness.PROD)
    private val kinds = listOf(Fixtures.pods, Fixtures.deployments, Fixtures.services, Fixtures.widgets, Fixtures.nodes)
        .map(ShellBadges::kind)

    val bar = ContextBarState(
        cluster = prod,
        namespace = NamespaceScope.Named("payments"),
        kind = ShellBadges.kind(Fixtures.deployments),
        hasPrevious = setOf(ContextSlot.NAMESPACE),
    )

    private val clusters = configs.map { ClusterRow(ShellBadges.cluster(it), it.endpoint.origin.toString(), active = it.id == prod.id) }
    private val list = Route.ResourceList(prod.id, GroupKind.DEPLOYMENT, NamespaceScope.Named("payments"))
    private val detail = Route.Detail(prod.id, ObjectRef(GroupKind.DEPLOYMENT, "payments", "checkout-api"))

    val home = ShellState(
        ready = true,
        bar = bar,
        rail = RailState(clusters.map { it.badge }, kinds),
        clusters = clusters,
        stack = DrillStack(Route.Home),
    )

    val emptyHome = ShellState(ready = true)

    val listShown = home.copy(stack = DrillStack(list))

    val detailShown = home.copy(
        stack = DrillStack(list).push(detail),
        bar = bar.copy(crumbs = listOf(Crumb("deploy/checkout-api")), activityCount = 2),
    )

    private val demoBadge = ShellBadges.cluster(ShellHarness.DEMO)
    private val demoList = Route.ResourceList(ClusterId.DEMO, GroupKind.DEPLOYMENT, NamespaceScope.Named("shop"))
    private val withDemo = clusters.map { it.copy(active = false) } +
        ClusterRow(demoBadge, ShellHarness.DEMO.endpoint.origin.toString(), active = true)

    /** The demo cluster is active, among three real ones; Home is shown. */
    val demoHome = home.copy(
        bar = bar.copy(cluster = demoBadge, namespace = NamespaceScope.Named("shop")),
        rail = RailState(withDemo.map { it.badge }, kinds),
        clusters = withDemo,
    )

    /** Its Deployments, as it opens. */
    val demoShown = demoHome.copy(stack = DrillStack(demoList))

    val demoDetail = demoShown.copy(
        stack = DrillStack(demoList).push(Route.Detail(ClusterId.DEMO, ObjectRef(GroupKind.DEPLOYMENT, "shop", "checkout"))),
        bar = demoShown.bar.copy(crumbs = listOf(Crumb("deploy/checkout"))),
    )

    /** With a write window open: the longest content of its chip. */
    val demoWindow = demoBadge.copy(readOnly = false, writeWindowLeft = 4.minutes).let { open ->
        demoShown.copy(
            bar = demoShown.bar.copy(cluster = open),
            rail = demoShown.rail.copy(clusters = demoShown.rail.clusters.map { if (it.demo) open else it }),
        )
    }

    val demoPicker = demoShown.copy(
        picker = PickerContents.clusters(configs + ShellHarness.DEMO, active = ClusterId.DEMO, previous = prod.id),
    )

    /** A write window open on the lab cluster, with the TLS warning: the chrome's busiest state. */
    val writeWindow = listShown.copy(
        stack = DrillStack(Route.ResourceList(ShellHarness.LAB.id, Fixtures.widgets.groupKind, NamespaceScope.All)),
        bar = bar.copy(
            cluster = ShellBadges.cluster(ShellHarness.LAB).copy(insecure = true, writeWindowLeft = 4.minutes),
            namespace = NamespaceScope.All,
            kind = ShellBadges.kind(Fixtures.widgets),
        ),
        notice = ShellNotice.NO_PREVIOUS,
    )

    val namespacePicker = listShown.copy(
        picker = PickerContents.namespaces(
            NamespaceChoices(
                names = listOf("cert-manager", "default", "ingress-nginx", "kube-system", "monitoring", "payments", "shop"),
                source = NamespaceSource.LISTED,
                current = NamespaceScope.Named("payments"),
                previous = NamespaceScope.Named("shop"),
                favourites = listOf("payments", "monitoring"),
                recents = listOf("shop", "kube-system"),
                manualEntry = false,
            ),
        ).copy(accessNamespace = "payments"),
    )

    /** The namespace picker over a drill of three screens, whose breadcrumb takes three lines at twice the font. */
    val namespacePickerOverCrumbs =
        namespacePicker.copy(bar = bar.copy(crumbs = listOf("gateway", "replicasets", "gateway-7d9f8").map(::Crumb)))

    /** The namespace picker before the cluster answered the namespace list: what is known already can be chosen. */
    val namespacePickerLoading = listShown.copy(
        picker = PickerContents.namespaces(
            NamespaceChoices(
                names = listOf("payments", "shop", "monitoring"),
                source = NamespaceSource.LOADING,
                current = NamespaceScope.Named("payments"),
                previous = NamespaceScope.Named("shop"),
                favourites = listOf("payments", "monitoring"),
                recents = emptyList(),
                manualEntry = false,
            ),
        ),
    )

    val kindPicker = listShown.copy(
        picker = PickerContents.kinds(
            KindsState.Ready(
                catalog = Fixtures.catalog,
                listable = Fixtures.catalog.preferred - Fixtures.secrets,
                restricted = listOf(Fixtures.secrets),
                rulesKnown = true,
            ),
            PickerHistory(favourites = listOf("Widget.example.com"), recents = listOf("Pod")),
            current = GroupKind.DEPLOYMENT,
            previous = GroupKind.POD,
        ).copy(accessNamespace = "payments"),
    )

    /**
     * The kind picker as one of the three test roles sees it: the split comes from the real `ObserveKinds` over the
     * role's rules review.
     */
    fun kindPickerOf(role: AccessRole): ShellState {
        val sessions = FakeClusterSessions()
        val session = sessions.session(prod.id)
        session.discovery.ready(Fixtures.catalog)
        session.actAs(role, "payments")
        val kinds = runBlocking { ObserveKinds(sessions)(prod.id, NamespaceScope.Named("payments")).first { it is KindsState.Ready } }
        val picker = PickerContents.kinds(kinds, PickerHistory(), current = GroupKind.DEPLOYMENT, previous = null)
        return listShown.copy(picker = picker.copy(accessNamespace = "payments"))
    }

    val clusterPicker = listShown.copy(picker = PickerContents.clusters(configs, active = prod.id, previous = ShellHarness.LAB.id))

    val fallbackNamespaces = listShown.copy(
        picker = PickerContents.namespaces(
            NamespaceChoices(
                names = listOf("payments", "shop"),
                source = NamespaceSource.FALLBACK,
                current = NamespaceScope.Named("payments"),
                previous = null,
                favourites = emptyList(),
                recents = emptyList(),
                manualEntry = true,
            ),
        ).copy(accessNamespace = "payments"),
    )

    /** Two namespaces that differ only in the middle. */
    val longNamespaces = listShown.copy(
        picker = PickerContents.namespaces(
            NamespaceChoices(
                names = LONG_NAMESPACES,
                source = NamespaceSource.LISTED,
                current = NamespaceScope.Named("payments"),
                previous = null,
                favourites = emptyList(),
                recents = emptyList(),
                manualEntry = false,
            ),
        ).copy(accessNamespace = "payments"),
    )

    /** What covers a phone held sideways: the camera on the left, the status bar and the gesture bar. */
    val SIDEWAYS_EDGES = WindowInsets(left = 44.dp, top = 24.dp, right = 0.dp, bottom = 20.dp)

    /** Production's delete still counting down, the lab's run on its way, staging's scale that the cluster refused. */
    val leftWrites: List<LeftWrites> = run {
        val web = ObjectRef(GroupKind.DEPLOYMENT, "shop", "web")
        val target = WriteTarget("PRD", "production", Environment.PRODUCTION, "shop", "Deployment", listOf("web"))
        listOf(
            LeftWrites.Standard(
                1,
                ShellHarness.PROD.id,
                ActionFlowState(
                    ActionStep.Counting(web, StandardAction.DELETE, target, ActionFacts(StandardAction.DELETE), 3.2.seconds, 5.seconds),
                    cluster = ShellHarness.PROD.profile,
                ),
            ),
            LeftWrites.Standard(
                2,
                ShellHarness.LAB.id,
                ActionFlowState(
                    sending = listOf(SendingAction(ObjectRef(GroupKind.CRON_JOB, "shop", "nightly"), StandardAction.RUN_NOW, sent = true)),
                    cluster = ShellHarness.LAB.profile,
                ),
            ),
            LeftWrites.Standard(
                3,
                ShellHarness.STAGING.id,
                ActionFlowState(
                    notice = ActionNotice.Failed(web, StandardAction.SCALE, KubeFailure.Server(409, "the object was modified")),
                    cluster = ShellHarness.STAGING.profile,
                ),
            ),
        )
    }
}
