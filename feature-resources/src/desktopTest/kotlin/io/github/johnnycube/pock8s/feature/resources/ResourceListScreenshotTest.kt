package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.model.LocalNetworkPermission
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ServerOrigin
import io.github.johnnycube.pock8s.domain.model.ServerScheme
import io.github.johnnycube.pock8s.domain.model.SortKey
import io.github.johnnycube.pock8s.domain.model.SortOrder
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import kotlin.test.Test

/** Every list state at compact, medium and expanded width in light and dark (CONTRIBUTING.md, testing rules). */
class ResourceListScreenshotTest {
    @Test
    fun podsWithoutPane() = ScreenshotMatrix.capture("list-pods") { ListFixtures.Screen(ListFixtures.ready(), withPane = false) }

    @Test
    fun podsWithDetailPane() = ScreenshotMatrix.capture("list-pods-detail") { ListFixtures.Screen(ListFixtures.ready()) }

    @Test
    fun deploymentsSortedByReadyWithSheet() = ScreenshotMatrix.capture("list-sheet") {
        ListFixtures.Screen(ListFixtures.withSheet(), withPane = false)
    }

    @Test
    fun syncing() = ScreenshotMatrix.capture("list-syncing") {
        ListFixtures.Screen(ResourceListState(kindLabel = "pods", scope = ListFixtures.ready().scope), withPane = false)
    }

    /** Pods in shop, then the namespace switched to kube-system: shop's rows stay, dimmed, until kube-system's arrive. */
    @Test
    fun scopeChange() = ScreenshotMatrix.capture("list-scope-change") {
        ListFixtures.Screen(
            ResourceListState(kindLabel = "pods", scope = NamespaceScope.Named("kube-system"), cluster = "LAB", now = ListFixtures.now),
            withPane = false,
            previous = ListFixtures.ready(),
        )
    }

    /** RBAC denies `get pods/log`: Logs stays in the sheet, disabled, with the permission to ask for. */
    @Test
    fun sheetWithDeniedLogs() = ScreenshotMatrix.capture("list-sheet-logs-denied", sizes = listOf(ScreenshotSize.COMPACT)) {
        val denied = LogsActionModel("needs get on pods/log in namespace shop", "kubectl auth can-i get pods --subresource=log -n shop")
        ListFixtures.Screen(ListFixtures.withSheet(logs = denied), withPane = false)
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
            ListFixtures.ready(prefs = ListPrefs(
                text = ListFilter.Text("api"),
                sort = SortOrder(SortKey.Column("Restarts"), descending = true),
            )),
            withPane = false,
        )
    }

    @Test
    fun forbidden() = ScreenshotMatrix.capture("list-forbidden") { ListFixtures.Screen(ListFixtures.forbidden(), withPane = false) }

    @Test
    fun unreachableWithStaleRows() = ScreenshotMatrix.capture("list-unreachable") {
        ListFixtures.Screen(
            ListFixtures.unreachable(),
            withPane = false,
        )
    }

    @Test
    fun failed() = ScreenshotMatrix.capture("list-failed", sizes = listOf(ScreenshotSize.COMPACT, ScreenshotSize.EXPANDED)) {
        ListFixtures.Screen(
            ResourceListState(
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
                kindLabel = "pods",
                scope = ListFixtures.ready().scope,
                phase = ListPhase.Failed(KubeFailure.LocalNetworkDenied(lab, permission)),
            ),
            withPane = false,
        )
    }
}

private object Fixtures2 {
    val emptyPods = io.github.johnnycube.pock8s.domain.testing.Fixtures.podTable()
}
