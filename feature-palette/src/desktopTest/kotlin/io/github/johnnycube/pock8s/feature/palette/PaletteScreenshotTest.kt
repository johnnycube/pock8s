package io.github.johnnycube.pock8s.feature.palette

import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.BrowseContext
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NamespaceSource
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.WritePolicy
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.FakeSha256
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteContext
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteSuggestions
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolvePaletteCommand
import io.github.johnnycube.pock8s.domain.usecase.browse.SuggestionRequest
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test

/**
 * The palette in the matrix, with rows built by the real resolver and the domain's suggestions over the fixture catalog,
 * three clusters and a namespace listing.
 */
class PaletteScreenshotTest {
    private val history = PickerHistory(
        favourites = listOf("deploy kube-system", "po -l app=api"),
        recents = listOf("wd -A", "ns payments", "svc"),
    )
    private val pods = listOf(
        Fixtures.podRow("api-7d9f8-x2k4q", namespace = "payments"),
        Fixtures.podRow("api-7d9f8-9mzt1", namespace = "payments", state = HealthState.FAILED, reason = "CrashLoopBackOff"),
        Fixtures.podRow("api-gateway-6b5d-pq2rs", namespace = "payments", state = HealthState.PROGRESSING, reason = "ContainerCreating"),
    )
    private val lab = Fixtures.cluster(writePolicy = WritePolicy.OPEN, defaultNamespace = "apps")
    private val clusters = listOf(
        lab,
        Fixtures.cluster(id = "prod", name = "prod-eu-1", code = "PRD", environment = Environment.PRODUCTION),
        Fixtures.cluster(id = "stage", name = "staging", code = "STG", environment = Environment.STAGING, writePolicy = WritePolicy.OPEN),
    )
    private val browse = BrowseContext(lab, NamespaceScope.Named("shop"), GroupKind.DEPLOYMENT)

    /** The listing as `ObserveNamespaces` gives it: `shop` is current, `kube-system` and `payments` were used lately. */
    private fun namespaces(source: NamespaceSource, names: List<String>, failure: KubeFailure? = null) = NamespaceChoices(
        names = names,
        source = source,
        current = NamespaceScope.Named("shop"),
        previous = NamespaceScope.Named("payments"),
        favourites = emptyList(),
        recents = listOf("kube-system", "payments"),
        manualEntry = source != NamespaceSource.LISTED,
        failure = failure,
    )

    private val listed = namespaces(
        NamespaceSource.LISTED,
        listOf("apps", "cert-manager", "default", "flux-system", "kube-node-lease", "kube-public", "kube-system", "payments", "shop"),
    )

    /** What `ObserveNamespaces` falls back to: the kubeconfig namespace, the current, previous and recent ones. */
    private val remembered = listOf("apps", "shop", "payments", "kube-system")

    private fun state(
        line: String,
        catalog: KindCatalog = Fixtures.catalog,
        objects: List<ResourceRow> = emptyList(),
        namespaces: NamespaceChoices? = null,
        notice: PaletteNotice? = null,
    ): PaletteState {
        val context = PaletteContext(browse, catalog, clusters)
        val suggestions = PaletteSuggestions.of(SuggestionRequest(line, line.length, context), namespaces)
        val command = suggestions.topHit ?: line
        val resolution = ResolvePaletteCommand(ActionGuard(WriteWindow(), FakeSha256))(command, context)
        return PaletteState(
            input = line,
            caret = line.length,
            rows = PaletteRows.build(line, command, resolution, suggestions, catalog, clusters, history, objects),
            kindsKnown = true,
            accept = suggestions.accept,
            ghost = suggestions.ghost,
            notice = notice,
        )
    }

    private fun palette(name: String, state: PaletteState) =
        ScreenshotMatrix.capture("palette-$name") { PaletteScreen(state, onIntent = {}) }

    @Test fun `empty with pins and recents`() = palette("empty", state(""))

    @Test fun `kinds completing a word`() = palette("kinds", state("de"))

    @Test fun `a resolved line`() = palette("resolved", state("deploy kube-system /api"))

    @Test fun `ambiguous kind`() = palette(
        "ambiguous",
        state("wd", KindCatalog(Fixtures.catalog.types + Fixtures.widgets.copy(gvk = Fixtures.gvk("other.io", "v1", "Widget")))),
    )

    @Test fun `write verb not available`() = palette("not-available", state("restart"))

    @Test fun `object search`() = palette("objects", state("api", objects = pods))

    @Test fun `namespaces matching the word with the best match as top hit and ghost`() =
        palette("namespaces", state("deploy kub", namespaces = listed))

    @Test fun `clusters for a context with their environment`() = palette("contexts", state("po kube-system @"))

    @Test fun `the parts that may follow a complete namespace`() = palette("next", state("deploy kube-system "))

    @Test fun `namespaces not listable fall back to remembered ones and say so`() = palette(
        "namespaces-forbidden",
        state(
            "deploy ",
            namespaces = namespaces(
                NamespaceSource.FALLBACK,
                remembered,
                KubeFailure.Forbidden(AccessQuery("list", "", "namespaces"), null),
            ),
            notice = PaletteNotice.FORBIDDEN,
        ),
    )

    @Test fun `namespaces still loading offer remembered ones and a quiet notice`() = palette(
        "namespaces-loading",
        state("deploy ", namespaces = namespaces(NamespaceSource.FALLBACK, remembered), notice = PaletteNotice.LOADING),
    )
}
