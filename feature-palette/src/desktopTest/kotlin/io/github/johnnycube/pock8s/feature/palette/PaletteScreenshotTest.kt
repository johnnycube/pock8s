package io.github.johnnycube.pock8s.feature.palette

import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.usecase.browse.PaletteContext
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolvePaletteCommand
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import kotlin.test.Test

/** The palette in the matrix, with rows built by the real resolver and ranking over the fixture catalog. */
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

    private fun state(line: String, catalog: KindCatalog = Fixtures.catalog, objects: List<ResourceRow> = emptyList()): PaletteState {
        val clusters = listOf(Fixtures.cluster(), Fixtures.cluster(id = "prod", name = "prod-eu-1", code = "PRD"))
        val resolution = ResolvePaletteCommand()(line, PaletteContext(browse = null, catalog = catalog, clusters = clusters))
        return PaletteState(line, PaletteRows.build(line, resolution, catalog, clusters, history, objects), kindsKnown = true)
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

}
