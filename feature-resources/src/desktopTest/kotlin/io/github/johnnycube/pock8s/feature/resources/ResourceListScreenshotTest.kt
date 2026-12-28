package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.SelectorPart
import io.github.johnnycube.pock8s.domain.model.SelectorProblem
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix.SIDEWAYS_WIDTH
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import kotlin.test.Test

/** Every list state at compact, medium and expanded width in light and dark (CONTRIBUTING.md, "Tests"). */
@OptIn(ExperimentalTestApi::class)
class ResourceListScreenshotTest {
    private companion object {
        /** What the status bar and the dock leave of a phone held sideways. */
        const val LOW_HEIGHT = 320
    }

    @Test
    fun podsWithoutPane() = ScreenshotMatrix.capture("list-pods") { ListFixtures.Screen(ListFixtures.ready(), withPane = false) }

    @Test
    fun podsWithUsage() = ScreenshotMatrix.capture("list-pods-usage") {
        ListFixtures.Screen(ListFixtures.podsWithUsage(), withPane = false)
    }

    /** Sorted by CPU, the largest first: the header's chevron, or the menu's button on a phone, says so. */
    @Test
    fun podsSortedByCpu() = ScreenshotMatrix.capture(
        "list-pods-usage-sorted",
        sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED),
    ) {
        ListFixtures.Screen(ListFixtures.podsByCpu(), withPane = false)
    }

    @Test
    fun podsWithStaleUsage() = ScreenshotMatrix.capture("list-pods-usage-stale", sizes = listOf(ScreenshotSize.COMPACT)) {
        ListFixtures.Screen(ListFixtures.podsWithUsage(stale = true), withPane = false)
    }

    @Test
    fun podsUsageUnavailable() = ScreenshotMatrix.capture(
        "list-pods-usage-unavailable",
        sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED),
    ) {
        ListFixtures.Screen(ListFixtures.podsUsageUnavailable(), withPane = false)
    }

    @Test
    fun podsWithDetailPane() = ScreenshotMatrix.capture("list-pods-detail") { ListFixtures.Screen(ListFixtures.ready()) }

    /** The pane beside the list while no object is open: it says what opens there. A list of few columns fits beside it. */
    @Test
    fun configMapsWithNoObjectOpen() = ScreenshotMatrix.capture(
        "list-detail-placeholder",
        sizes = listOf(ScreenshotSize.MEDIUM, ScreenshotSize.EXPANDED),
    ) {
        val state = ListFixtures.ready(ListFixtures.configMaps, drills = false)
        ResourceListScreen(state, onIntent = {}, selection = null, detailPane = ListFixtures.stubDetail)
    }

    /**
     * Pods with their usage and the columns of `-o wide` while no object is open: a phone's rows beside the pane where the
     * table does not fit, then the table in place of the empty pane, then every column.
     */
    @Test
    fun widePodsWithNoObjectOpen() = mapOf("640" to 640, "760" to 760, "1200" to 1200, "1512" to 1512).forEach { (file, width) ->
        ScreenshotMatrix.captureWindow("list-pods-wide", file, width, height = 560) {
            ResourceListScreen(ListFixtures.widePodsWithUsage(), onIntent = {}, detailPane = ListFixtures.stubDetail)
        }
    }

    /** Pods with their usage beside an open object: a table where the detail keeps enough, else a phone's rows. */
    @Test
    fun podsWithUsageBesideAnOpenObject() =
        ScreenshotMatrix.capture("list-pods-usage-detail") { ListFixtures.Screen(ListFixtures.widePodsWithUsage()) }

    @Test
    fun podsWithUsageBesideAnOpenObjectInLargeText() =
        ScreenshotMatrix.captureWindow("list-pods-usage-detail", "large-font", 1192, height = 560, fontScale = 2f) {
            ListFixtures.Screen(ListFixtures.widePodsWithUsage())
        }

    /** The same pods on a tablet of 1280 dp without its rail, with an object open: the table has what it needs, the detail the rest. */
    @Test
    fun widePodsBesideAnOpenObject() = ScreenshotMatrix.captureWindow("list-pods-wide", "1192-open", 1192, height = 560) {
        ListFixtures.Screen(ListFixtures.widePodsWithUsage())
    }

    /** On a phone held sideways, in large text: the header leaves with the first scroll, and the rows have the height. */
    @Test
    fun podsSidewaysInLargeText() = mapOf("sideways-1-3" to 1.3f, "sideways-2-0" to 2f).forEach { (file, fontScale) ->
        val content = @Composable { ListFixtures.Screen(ListFixtures.podsWithUsage(), withPane = false) }
        ScreenshotMatrix.captureWindow("list-low-window", file, SIDEWAYS_WIDTH, LOW_HEIGHT, fontScale = fontScale, content = content)
        val scroll: DesktopComposeUiTest.() -> Unit = { onRoot().performTouchInput { swipeUp() } }
        ScreenshotMatrix.captureWindow(
            "list-low-window",
            "$file-scrolled",
            SIDEWAYS_WIDTH,
            LOW_HEIGHT,
            fontScale = fontScale,
            interact = scroll,
            content = content,
        )
    }

    @Test
    fun deploymentsSortedByReadyWithSheet() = ScreenshotMatrix.capture("list-sheet") {
        ListFixtures.Screen(ListFixtures.withSheet(), withPane = false)
    }

    @Test
    fun syncing() = ScreenshotMatrix.capture("list-syncing") {
        ListFixtures.Screen(
            ResourceListState(clusterId = ListFixtures.lab, kindLabel = "pods", scope = ListFixtures.ready().scope),
            withPane = false,
        )
    }

    /** Pods in shop, then the namespace switched to kube-system: shop's rows stay, dimmed, until kube-system's arrive. */
    @Test
    fun scopeChange() = ScreenshotMatrix.capture("list-scope-change") {
        ListFixtures.Screen(
            ResourceListState(
                clusterId = ListFixtures.lab,
                kindLabel = "pods",
                scope = NamespaceScope.Named("kube-system"),
                cluster = "LAB",
                now = ListFixtures.now,
            ),
            withPane = false,
            previous = ListFixtures.ready(),
        )
    }

    /** `get pods/log` is denied: Logs stays in the sheet, disabled, with the permission to ask for. */
    @Test
    fun sheetWithDeniedLogs() = ScreenshotMatrix.capture("list-sheet-logs-denied", sizes = listOf(ScreenshotSize.COMPACT)) {
        val denied = LogsActionModel(MissingPermission(AccessQuery("get", "", "pods", "log", anyName = true), "shop", Fixtures.ada))
        ListFixtures.Screen(ListFixtures.withSheet(logs = denied), withPane = false)
    }

    /**
     * The three test roles: the sheet of a deployment for cluster-admin, a namespace viewer and the narrow role, which
     * scales but may not restart, edit, delete or read the log.
     */
    @Test
    fun sheetOfTheThreeRoles() = mapOf(
        "cluster-admin" to AccessRoles.clusterAdmin,
        "namespace-viewer" to AccessRoles.namespaceViewer,
        "narrow-role" to AccessRoles.narrow,
    ).forEach { (name, role) ->
        ScreenshotMatrix.capture("list-sheet-$name") { ListFixtures.Screen(ListFixtures.withSheetOf(role), withPane = false) }
    }

    /** The demo cluster applies no manifests: "Apply YAML here" keeps its place, disabled, with the reason. */
    @Test
    fun sheetOfTheDemoCluster() = ScreenshotMatrix.capture("list-sheet-demo") {
        ListFixtures.Screen(ListFixtures.demoNamespaceSheet(), withPane = false)
    }

    @Test
    fun sheetOfTheDemoClusterLargeFont() = ScreenshotMatrix.captureLargeFont("list-sheet-demo", height = 1300) {
        ListFixtures.Screen(ListFixtures.demoNamespaceSheet(), withPane = false)
    }

    /** "Apply YAML" of the list was tapped there: its sign is muted, and the bar says why nothing opened. */
    @Test
    fun applyOnTheDemoCluster() = ScreenshotMatrix.capture("list-demo-no-apply") {
        ListFixtures.Screen(ListFixtures.demoNamespaces().copy(message = ListMessage.NoApplyInDemo), withPane = false)
    }

    @Test
    fun sheetWhileTheAccessReviewRuns() = ScreenshotMatrix.capture("list-sheet-checking", sizes = listOf(ScreenshotSize.COMPACT)) {
        val state = ListFixtures.withSheet()
        ListFixtures.Screen(state.copy(sheet = state.sheet!!.copy(checking = true)), withPane = false)
    }

    @Test
    fun empty() = ScreenshotMatrix.capture("list-empty") { ListFixtures.Screen(ListFixtures.ready(Fixtures2.emptyPods), withPane = false) }

    @Test
    fun filteredEmpty() = ScreenshotMatrix.capture("list-filtered-empty") {
        ListFixtures.Screen(ListFixtures.ready(prefs = ListPrefs(text = ListFilter.Text("nothing-matches"))), withPane = false)
    }

    @Test
    fun filteredWithCounterRow() = ScreenshotMatrix.capture("list-filtered", sizes = listOf(ScreenshotSize.COMPACT)) {
        ListFixtures.Screen(
            ListFixtures.ready(
                prefs = ListPrefs(
                    text = ListFilter.Text("api"),
                    sort = SortOrder(SortKey.Column("Restarts"), descending = true),
                ),
            ),
            withPane = false,
        )
    }

    private val severalRequirements =
        LabelSelector.of("app.kubernetes.io/name=checkout,app.kubernetes.io/part-of=shop,env in (prod,staging),!canary")

    private fun labelFiltered(): ResourceListState =
        ListFixtures.ready().let { it.copy(filter = it.filter.copy(labelFilter = severalRequirements)) }

    /** A typed selector of several requirements is read whole, on its own line, and removed by a tap on it. */
    @Test
    fun labelFilterOfSeveralRequirements() = ScreenshotMatrix.capture("list-label-filter") {
        ListFixtures.Screen(labelFiltered(), withPane = false)
    }

    /** The system font at twice its size: the selector wraps after its commas and the chip grows, nothing is cut off. */
    @Test
    fun labelFilterInLargeText() = ScreenshotMatrix.capture("list-label-filter-large-text", sizes = listOf(ScreenshotSize.COMPACT)) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
            ListFixtures.Screen(labelFiltered(), withPane = false)
        }
    }

    /** A refused selector stays in the field, which turns to its error colours, with the reason under it. */
    @Test
    fun refusedSelector() = ScreenshotMatrix.capture("list-selector-refused") {
        val ready = ListFixtures.ready()
        val problem = SelectorProblem.Expected(SelectorPart.VALUE_OR_CLOSE, null)
        val filter = ready.filter.copy(draft = "-l env in (prod, staging", selectorProblem = problem)
        ListFixtures.Screen(ready.copy(filter = filter), withPane = false)
    }

    @Test
    fun forbidden() = ScreenshotMatrix.capture("list-forbidden") { ListFixtures.Screen(ListFixtures.forbidden(), withPane = false) }

    /**
     * The "no copy button" state (spec, "RBAC-aware UI", commands to copy). The object's name is not a plain word, so the
     * sheet offers "Copy name" but no kubectl command, and the denied actions name their permission without a button.
     */
    @Test
    fun sheetWithoutACommandToCopy() = ScreenshotMatrix.capture("list-sheet-no-command", sizes = listOf(ScreenshotSize.COMPACT)) {
        val deployments = ListFixtures.deployments()
        val hostile = deployments.rows.first().let { it.copy(ref = it.ref.copy(name = "api;id")) }
        val state = deployments.copy(rows = listOf(hostile) + deployments.rows.drop(1))
        ListFixtures.Screen(ListFixtures.withSheetOf(AccessRoles.narrow, state), withPane = false)
    }

    private val longSubject =
        AccessSubject("ada.lovelace@platform-engineering.example.com", listOf("oidc:platform-oncall", "system:authenticated"))

    /**
     * A permission as long as clusters make it: a CRD with a long API group in a long namespace, denied to an OIDC user
     * named by e-mail. The permission and the command are shown whole, on as many lines as they take.
     */
    @Test
    fun forbiddenWithLongNames() = ScreenshotMatrix.capture("list-forbidden-long-names") {
        val query = AccessQuery("list", "postgresql.cnpg.platform-engineering.example.com", "scheduledbackups")
        val namespace = "payments-processing-production-eu-central-1"
        val state = ListFixtures.forbidden().copy(
            kindLabel = "scheduledbackups",
            scope = NamespaceScope.Named(namespace),
            phase = ListPhase.Forbidden(KubeFailure.Forbidden(query, namespace, longSubject)),
        )
        ListFixtures.Screen(state, withPane = false)
    }

    /** The same names in the sheet: every denied action names its permission in full. */
    @Test
    fun sheetWithLongNames() = ScreenshotMatrix.capture("list-sheet-long-names", sizes = listOf(ScreenshotSize.COMPACT)) {
        val namespace = "payments-processing-production-eu-central-1"
        val deployments = ListFixtures.deployments()
        val row = deployments.rows.first().let { it.copy(ref = it.ref.copy(namespace = namespace, name = "payments-gateway-canary")) }
        val state = deployments.copy(rows = listOf(row) + deployments.rows.drop(1))
        ListFixtures.Screen(ListFixtures.withSheetOf(AccessRoles.narrow.copy(subject = longSubject), state), withPane = false)
    }

    /** The same for a 403: the server did not say who the credential is, so there is nobody to ask for and no command. */
    @Test
    fun forbiddenWithoutACommandToCopy() = ScreenshotMatrix.capture("list-forbidden-no-command", sizes = listOf(ScreenshotSize.COMPACT)) {
        val state = ListFixtures.forbidden()
        val failure = (state.phase as ListPhase.Forbidden).failure
        ListFixtures.Screen(state.copy(phase = ListPhase.Forbidden(failure.copy(subject = null))), withPane = false)
    }

    @Test
    fun unreachableWithStaleRows() = ScreenshotMatrix.capture("list-unreachable") {
        ListFixtures.Screen(
            ListFixtures.unreachable(),
            withPane = false,
        )
    }

    /** The watch gave up, so nothing happens without the user: a Retry beside the bar, under it in large text. */
    @Test
    fun unreachableAndGivenUp() = ScreenshotMatrix.capture("list-unreachable-given-up") {
        ListFixtures.Screen(ListFixtures.unreachable(reconnecting = false), withPane = false)
    }

    @Test
    fun unreachableAndGivenUpLargeFont() = ScreenshotMatrix.captureLargeFont("list-unreachable-given-up", height = 1400) {
        ListFixtures.Screen(ListFixtures.unreachable(reconnecting = false), withPane = false)
    }

    /** At 200 % on a narrow phone every row says its name, its status and its columns. */
    @Test
    fun podsLargeFont() = ScreenshotMatrix.captureLargeFont("list-pods", height = 1800) {
        ListFixtures.Screen(ListFixtures.ready(), withPane = false)
    }

    /** The usage has a line of its own under the columns, so nothing before it cuts it. */
    @Test
    fun podsWithUsageLargeFont() = ScreenshotMatrix.captureLargeFont("list-pods-usage", height = 1900) {
        ListFixtures.Screen(ListFixtures.podsWithUsage(), withPane = false)
    }

    /** The end of a long name tells two pods apart, so it is drawn. */
    @Test
    fun longNamesLargeFont() = ScreenshotMatrix.captureLargeFont("list-long-names", height = 1400) {
        ListFixtures.Screen(ListFixtures.ready(ListFixtures.longNames), withPane = false)
    }

    @Test
    fun syncingLargeFont() = ScreenshotMatrix.captureLargeFont("list-syncing", height = 1400) {
        ListFixtures.Screen(
            ResourceListState(clusterId = ListFixtures.lab, kindLabel = "pods", scope = ListFixtures.ready().scope),
            withPane = false,
        )
    }

    /** Every action in full, with what it needs under it. */
    @Test
    fun sheetLargeFont() = ScreenshotMatrix.captureLargeFont("list-sheet", height = 2200) {
        ListFixtures.Screen(ListFixtures.withSheet(), withPane = false)
    }

    /** Which of two pods of one name is which. */
    @Test
    fun podsOfAllNamespaces() = ScreenshotMatrix.capture("list-all-namespaces") {
        ListFixtures.Screen(ListFixtures.ready(ListFixtures.podsOfAllNamespaces, allNamespaces = true), withPane = false)
    }

    @Test
    fun podsOfAllNamespacesLargeFont() = ScreenshotMatrix.captureLargeFont("list-all-namespaces", height = 1400) {
        ListFixtures.Screen(ListFixtures.ready(ListFixtures.podsOfAllNamespaces, allNamespaces = true), withPane = false)
    }

    /** ConfigMaps have no health, so the list claims none. */
    @Test
    fun kindWithoutHealth() = ScreenshotMatrix.capture("list-no-health") {
        ListFixtures.Screen(ListFixtures.ready(ListFixtures.configMaps, drills = false), withPane = false)
    }

    /** A kind the server lists but does not watch (PodMetrics): rows, and a quiet note with a Refresh. */
    @Test
    fun polled() = ScreenshotMatrix.capture("list-polled", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        ListFixtures.Screen(UnwatchableListTest.polled(), withPane = false)
    }

    /** A verb the server does not offer: a failure in its own words, not "The cluster cannot be reached". */
    @Test
    fun notAllowed() = ScreenshotMatrix.capture("list-not-allowed", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        ListFixtures.Screen(UnwatchableListTest.notAllowed(), withPane = false)
    }

    @Test
    fun failed() = ScreenshotMatrix.capture("list-failed", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        ListFixtures.Screen(
            ResourceListState(
                clusterId = ListFixtures.lab,
                kindLabel = "widgets",
                scope = ListFixtures.ready().scope,
                phase = ListPhase.Failed(KubeFailure.Server(500, "etcdserver: request timed out")),
            ),
            withPane = false,
        )
    }

    /** A failure only a login resolves offers the login, not a retry that would fail the same way. */
    @Test
    fun loginRequired() = ScreenshotMatrix.capture("list-login-required") {
        ListFixtures.Screen(
            ResourceListState(
                clusterId = ListFixtures.lab,
                kindLabel = "widgets",
                scope = ListFixtures.ready().scope,
                phase = ListPhase.Failed(KubeFailure.LoginRequired(IdentityId("ada"))),
            ),
            withPane = false,
        )
    }

    /**
     * Android 17 without local network access, opening a homelab cluster: the explanation and "Grant access" first,
     * the same after a denial, and "Open settings" once Android no longer shows its dialog.
     */
    @Test
    fun localNetwork() = localNetwork("list-local-network", LocalNetworkPermission.NOT_ASKED)

    @Test
    fun localNetworkDenied() = localNetwork("list-local-network-denied", LocalNetworkPermission.DENIED)

    @Test
    fun localNetworkBlocked() = localNetwork("list-local-network-blocked", LocalNetworkPermission.DENIED_PERMANENTLY)

    private fun localNetwork(name: String, permission: LocalNetworkPermission) = ScreenshotMatrix.capture(name) {
        val lab = ServerOrigin(ServerScheme.HTTPS, "192.168.10.100", 6443)
        ListFixtures.Screen(
            ResourceListState(
                clusterId = ListFixtures.lab,
                kindLabel = "pods",
                scope = ListFixtures.ready().scope,
                phase = ListPhase.Failed(KubeFailure.LocalNetworkDenied(lab, permission)),
            ),
            withPane = false,
        )
    }

    /** Regression: a phone held sideways got the tablet's table, twelve columns wide, beside a detail pane. */
    @Test
    fun podsOnAPhoneHeldSideways() = ScreenshotMatrix.captureSideways("list-pods") { ListFixtures.Screen(ListFixtures.ready()) }

    @Test
    fun aPhoneHeldSidewaysHasTwoLineRowsAndNoPane() = ScreenshotMatrix.renderSideways(
        ScreenshotTheme.DARK,
        content = { ListFixtures.Screen(ListFixtures.ready()) },
    ) {
        onNodeWithTag(DETAIL_PANE_TAG).assertDoesNotExist()
        onNodeWithText("Restarts").assertDoesNotExist()
    }
}

private object Fixtures2 {
    val emptyPods = io.github.johnnycube.pock8s.domain.testing.Fixtures.podTable()
}
