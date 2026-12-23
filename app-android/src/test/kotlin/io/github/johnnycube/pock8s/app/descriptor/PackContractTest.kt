package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.descriptors.ResourceDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.guard.StandardActions
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Instant

/**
 * A built-in pack's contract on real objects of its operator (M6-3): every fixture of `descriptors/packs/fixtures/<pack>`,
 * read by the embedded pack in the real engine at [now], gives exactly its golden in `descriptors/packs/contract/<pack>`:
 * each column, the health, each section field and relation, the actions offered and the exact call of each; and no path of
 * the pack is dead on every fixture. Each pack's test names its operator's version and adds the cases of its own.
 *
 * After an intended change of a pack, write the goldens again with `POCK8S_RECORD_CONTRACT=1` and read their diff.
 */
abstract class PackContractTest(pack: String, private val minimumFixtures: Int, now: Instant = PackRig.NOW) {
    internal val rig = PackRig(pack, now)
    private val record = System.getenv("POCK8S_RECORD_CONTRACT") == "1"
    private val writer = this::class.simpleName

    internal fun fixtureFiles(): List<File> =
        rig.fixtures.listFiles { file -> file.extension == "json" }.orEmpty().sortedBy { it.name }

    internal fun kindOf(content: FieldNode.Fields): Pair<GroupKind, String> {
        val apiVersion = (content["apiVersion"] as FieldNode.Text).value
        val kind = (content["kind"] as FieldNode.Text).value
        return GroupKind(apiVersion.substringBeforeLast('/', ""), kind) to apiVersion.substringAfterLast('/')
    }

    @Test
    fun everyFixtureReadsAsItsGolden() {
        val files = fixtureFiles()
        assertTrue(files.size >= minimumFixtures, "fixtures missing in ${rig.fixtures.absolutePath}")
        val goldens = files.map { "${it.nameWithoutExtension}.txt" }.toSet()
        val stale = rig.goldens.listFiles().orEmpty().map { it.name }.filter { it !in goldens }
        assertEquals(emptyList(), stale, "goldens without a fixture")
        val wrong = mutableListOf<String>()
        for (file in files) {
            val content = rig.content(file.readText())
            val (kind, version) = kindOf(content)
            val actual = "# ${file.name}, written by $writer\n" + rig.render(kind, version, content)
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
     * A reviewed pack patch lowers the tier of this pack's calls only when it is a row of this pack: the binding to the
     * uid the domain read changes no other call's tier, so another pack's action whose body happens to look like a row of
     * Flux stays at the tier of its call. The goldens' `tier=` record each call's tier as the guard gets it.
     */
    @Test
    fun onlyThisPacksReviewedRowsLowerTheTierOfItsCalls() {
        for (file in fixtureFiles()) {
            val content = rig.content(file.readText())
            val (kind, version) = kindOf(content)
            for (id in rig.runtime.readObject(kind, version, content).actionIds) {
                val plan = rig.runtime.plan(kind, version, id, content, rig.clock.now()) as? DescriptorPlan.Planned ?: continue
                val bound = rig.bound(plan.request, content)
                val row = StandardActions.packPatch(bound)
                if (row != null) {
                    assertEquals(rig.pack, row.pack, "${file.name} $id: the row of another pack")
                } else {
                    for (production in listOf(true, false)) {
                        assertEquals(
                            RiskClassifier.classify(plan.request, production),
                            RiskClassifier.classify(bound, production),
                            "${file.name} $id: bound without a row, production=$production",
                        )
                    }
                }
            }
        }
    }

    internal class Reading(val descriptor: ResourceDescriptor, val reading: ComfortReading) {
        val health get() = reading.health
        val relations get() = reading.relations

        fun cell(name: String): String = reading.cells[descriptor.columns.indexOfFirst { it.name == name }.also { check(it >= 0) { name } }]

        fun field(label: String): String = descriptor.sections.flatMapIndexed { s, section ->
            section.entries.mapIndexed { e, field -> field.label to reading.sections[s].entries[e].value }
        }.single { it.first == label }.second

        /** The field [label] of the section [section], where two sections have a field of that label. */
        fun field(section: String, label: String): String {
            val s = descriptor.sections.indexOfFirst { it.name == section }.also { check(it >= 0) { section } }
            val e = descriptor.sections[s].entries.indexOfFirst { it.label == label }.also { check(it >= 0) { label } }
            return reading.sections[s].entries[e].value
        }
    }

    /** What the engine reads of one fixture, at the test's clock. */
    internal fun reading(fixture: String): Reading {
        val content = rig.content(File(rig.fixtures, fixture).readText())
        val (kind, version) = kindOf(content)
        return Reading(rig.descriptor(kind), rig.runtime.readObject(kind, version, content))
    }
}
