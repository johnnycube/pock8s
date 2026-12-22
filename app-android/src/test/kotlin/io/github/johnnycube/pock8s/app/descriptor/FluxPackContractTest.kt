package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.StandardActions
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The Flux pack's contract on real Flux objects (M6-3, step A5): every fixture of `descriptors/packs/fixtures/flux`, read
 * by the embedded pack in the real engine, gives exactly its golden in `descriptors/packs/contract/flux`: each column,
 * the health, each section field and relation, the actions offered and the exact call of each.
 *
 * The fixtures were recorded on 22 December 2026 from Flux v2.8.8 (source-controller v1.8.5, kustomize-controller v1.8.5,
 * helm-controller v1.5.5, notification-controller v1.8.4; Kustomization and GitRepository served at v1, HelmRelease at
 * v2) on k3s v1.35.5. `helmrelease-upgrade-failed.json` is a failed upgrade without remediation, recorded on the pack rig
 * (`tools/pack-rig.sh`): a release of a chart's 0.1.0, then its 0.2.0 whose ConfigMap the server refuses.
 * [LivePacksTest] checks the same paths against a live install with kubectl as the oracle.
 *
 * After an intended change of the pack, write the goldens again with `POCK8S_RECORD_CONTRACT=1` and read their diff.
 */
class FluxPackContractTest : PackContractTest("flux", minimumFixtures = 16) {
    /**
     * The reviewed rows of Flux's actions (step A5b) and the pack say the same, both ways: every action
     * the pack renders on every real object, bound to its uid as the domain binds it, is exactly the row of its id, so T2;
     * every row is rendered by the pack on some object of each of its kinds; and the pack renders no Flux action outside
     * a row. Changing a body in `flux.yaml` without a review of the row fails here (and in the goldens' `tier=`), and so
     * does a row that no longer matches what Flux is sent.
     */
    @Test
    fun everyFluxActionIsExactlyItsReviewedRow() {
        val rows = StandardActions.PACK_PATCHES.filter { it.pack == "flux" }
        val rendered = mutableSetOf<Pair<GroupKind, String>>()
        for (file in fixtureFiles()) {
            val content = rig.content(file.readText())
            val (kind, version) = kindOf(content)
            for (id in rig.runtime.readObject(kind, version, content).actionIds) {
                val planned = rig.runtime.plan(kind, version, id, content, rig.clock.now())
                val plan = assertIs<DescriptorPlan.Planned>(planned, "${file.name} $id")
                val bound = rig.bound(plan.request, content)
                assertEquals(id, StandardActions.packPatch(bound)?.action, "${file.name}: $id is not its reviewed row: ${bound.body}")
                assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, RiskClassifier.classify(bound, production = true), "${file.name} $id")
                assertEquals(RiskTier.T2_DESTRUCTIVE_SMALL, RiskClassifier.classify(bound, production = false), "${file.name} $id")
                // Unbound, as the engine hands it over, it is no row: only the domain's binding makes it one.
                assertEquals(RiskTier.T3_DESTRUCTIVE_WIDE, RiskClassifier.classify(plan.request, production = false), "${file.name} $id")
                rendered += kind to id
            }
        }
        val reviewed = rows.flatMap { row -> row.kinds.map { it to row.action } }.toSet()
        assertEquals(reviewed, rendered, "the rows and the pack's actions differ")
        assertEquals(rig.descriptors.map { it.match }.toSet(), StandardActions.FLUX_KINDS, "the Flux kinds of the rows")
    }

    /**
     * Pack bug found by the rig: a HelmRelease that names its chart by `spec.chartRef` (Flux 2.3 and later, an
     * OCIRepository or HelmChart) had no chart, no version and no source, since the pack read `spec.chart.spec` only. Its
     * row now shows the last release's version, its detail the chart reference and the last release's chart.
     */
    @Test
    fun aHelmReleaseWithAChartRefShowsItsChartAndSource() {
        val reading = reading("helmrelease-chartref.json")
        assertEquals("0.1.0+a72ec2ce0f1b", reading.cell("Last release"))
        assertEquals("pock8s-a5-demo", reading.field("Last release chart"))
        assertEquals("chart", reading.field("Chart reference"))
        assertEquals(HealthState.HEALTHY, reading.health)
        val sources = reading.relations.flatMap { it.refs }.filterIsInstance<RelationRef.Target>()
        assertEquals(
            listOf(RelationRef.Target(GroupKind("source.toolkit.fluxcd.io", "OCIRepository"), "pock8s-a5-flux", "chart")),
            sources,
        )
    }

    /**
     * A5 review, F2: a release whose first install failed has no `status.history`, and its row is the one the user must
     * identify. The list shows the chart and version asked for, from the spec, not only what Flux last released.
     */
    @Test
    fun aHelmReleaseThatNeverInstalledShowsTheChartAskedForInItsRow() {
        val reading = reading("helmrelease-failed.json")
        assertEquals(HealthState.FAILED, reading.health)
        assertEquals("pock8s-a5-demo", reading.cell("Chart"))
        assertEquals("9.9.9", reading.cell("Version"))
        assertEquals("", reading.cell("Last release"))
        assertEquals("", reading.field("Last release status"))
    }

    /**
     * A5 review, F3: after a failed upgrade the newest entry of `status.history` is the failed release, not the one that
     * runs. The pack names it the last release and shows its status, so 0.2.0 is never read as installed.
     */
    @Test
    fun aFailedUpgradeShowsItsLastReleaseAsFailed() {
        val reading = reading("helmrelease-upgrade-failed.json")
        assertEquals(HealthState.FAILED, reading.health)
        assertEquals("0.2.0", reading.cell("Version"))
        assertEquals("0.2.0", reading.cell("Last release"))
        assertEquals("0.2.0", reading.field("Last release version"))
        assertEquals("failed", reading.field("Last release status"))
        val labels = rig.descriptor(HELM_RELEASE).sections.flatMap { section -> section.entries.map { it.label } }
        assertTrue(labels.none { it.contains("Installed") }, "nothing claims to be installed: $labels")
    }

    private companion object {
        val HELM_RELEASE = GroupKind("helm.toolkit.fluxcd.io", "HelmRelease")
    }
}
