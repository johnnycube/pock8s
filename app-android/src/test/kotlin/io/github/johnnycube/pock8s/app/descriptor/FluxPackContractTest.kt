package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.descriptors.ResourceDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.StandardActions
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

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
class FluxPackContractTest {
    private val rig = PackRig("flux")
    private val record = System.getenv("POCK8S_RECORD_CONTRACT") == "1"

    private fun fixtureFiles(): List<File> =
        rig.fixtures.listFiles { file -> file.extension == "json" }.orEmpty().sortedBy { it.name }

    private fun kindOf(content: FieldNode.Fields): Pair<GroupKind, String> {
        val apiVersion = (content["apiVersion"] as FieldNode.Text).value
        val kind = (content["kind"] as FieldNode.Text).value
        return GroupKind(apiVersion.substringBeforeLast('/', ""), kind) to apiVersion.substringAfterLast('/')
    }

    @Test
    fun everyFixtureReadsAsItsGolden() {
        val files = fixtureFiles()
        assertTrue(files.size >= 16, "fixtures missing in ${rig.fixtures.absolutePath}")
        val goldens = files.map { "${it.nameWithoutExtension}.txt" }.toSet()
        val stale = rig.goldens.listFiles().orEmpty().map { it.name }.filter { it !in goldens }
        assertEquals(emptyList(), stale, "goldens without a fixture")
        val wrong = mutableListOf<String>()
        for (file in files) {
            val content = rig.content(file.readText())
            val (kind, version) = kindOf(content)
            val actual = "# ${file.name}, written by FluxPackContractTest\n" + rig.render(kind, version, content)
            val golden = File(rig.goldens, "${file.nameWithoutExtension}.txt")
            if (record) {
                golden.parentFile.mkdirs()
                golden.writeText(actual)
            } else if (!golden.isFile || golden.readText() != actual) {
                wrong += "${file.name}:\n$actual"
            }
        }
        if (wrong.isNotEmpty()) fail("goldens differ (POCK8S_RECORD_CONTRACT=1 writes them):\n${wrong.joinToString("\n")}")
    }

    /**
     * No path of the pack is dead on real objects: each column and section field has a value in at least one fixture of
     * its kind, each health state of a rule is reached, each relation finds a target and each action is offered. A path
     * the operator's version lacks fails here, not on a phone.
     */
    @Test
    fun everyPathOfThePackHoldsOnSomeRealObject() {
        val byKind = fixtureFiles().map { rig.content(it.readText()) }.groupBy { kindOf(it) }
        for (descriptor in rig.descriptors) {
            val readings = byKind.filterKeys { it.first == descriptor.match }.flatMap { (key, contents) ->
                contents.map { rig.runtime.readObject(key.first, key.second, it) }
            }
            assertTrue(readings.isNotEmpty(), "no fixture of ${descriptor.match}")
            descriptor.columns.forEachIndexed { index, column ->
                assertTrue(
                    readings.any {
                        it.cells[index].isNotEmpty()
                    },
                    "${descriptor.name}: column ${column.name} is empty on every fixture",
                )
            }
            descriptor.sections.forEachIndexed { s, section ->
                section.entries.forEachIndexed { e, field ->
                    assertTrue(
                        readings.any { it.sections[s].entries[e].value.isNotEmpty() },
                        "${descriptor.name}: ${section.name} / ${field.label} is empty on every fixture",
                    )
                }
            }
            val states = readings.mapNotNull { it.health }.toSet()
            descriptor.health.forEach { rule -> assertTrue(rule.state in states, "${descriptor.name}: no fixture is ${rule.state}") }
            descriptor.relations.forEachIndexed { index, relation ->
                assertTrue(
                    readings.any { reading -> reading.relations[index].refs.any { it is RelationRef.Target } },
                    "${descriptor.name}: relation ${relation.name} finds no target on any fixture",
                )
            }
            descriptor.actions.forEach { action ->
                assertTrue(readings.any { action.id in it.actionIds }, "${descriptor.name}: ${action.id} is offered on no fixture")
            }
        }
    }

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
                val plan = assertIs<DescriptorPlan.Planned>(rig.runtime.plan(kind, version, id, content, PackRig.NOW), "${file.name} $id")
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

    private class Reading(val descriptor: ResourceDescriptor, val reading: ComfortReading) {
        val health get() = reading.health
        val relations get() = reading.relations

        fun cell(name: String): String = reading.cells[descriptor.columns.indexOfFirst { it.name == name }.also { check(it >= 0) { name } }]

        fun field(label: String): String = descriptor.sections.flatMapIndexed { s, section ->
            section.entries.mapIndexed { e, field -> field.label to reading.sections[s].entries[e].value }
        }.single { it.first == label }.second
    }

    private fun reading(fixture: String): Reading {
        val content = rig.content(File(rig.fixtures, fixture).readText())
        val (kind, version) = kindOf(content)
        return Reading(rig.descriptor(kind), rig.runtime.readObject(kind, version, content))
    }

    private companion object {
        val HELM_RELEASE = GroupKind("helm.toolkit.fluxcd.io", "HelmRelease")
    }
}
