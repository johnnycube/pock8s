package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.data.kube.KubeDescriptorTexts
import io.github.johnnycube.pock8s.descriptors.BuiltInPacks
import io.github.johnnycube.pock8s.descriptors.Condition
import io.github.johnnycube.pock8s.descriptors.DescriptorLoadResult
import io.github.johnnycube.pock8s.descriptors.DescriptorLoader
import io.github.johnnycube.pock8s.descriptors.DescriptorsRuntime
import io.github.johnnycube.pock8s.descriptors.ResourceDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTextReading
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.RiskClassifier
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.DeclaredRequests
import io.github.johnnycube.pock8s.domain.usecase.descriptor.LoadDescriptors
import java.io.File
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The pack test rig (M6-3, step A5): one built-in pack as the app embeds it, read by the gateway's YAML reader into the
 * real engine, and the pack's committed fixtures and goldens. Shared by the golden contracts ([PackContractTest]) and
 * the live tests ([LivePacksTest], [LiveCertManagerPackTest], [LiveCloudNativePgPackTest], [LiveArgoCdPackTest]).
 *
 * Fixtures are real objects of the operator, recorded with `kubectl get -o json` on a throwaway cluster, without
 * `metadata.managedFields` and kubectl's last-applied annotation: `descriptors/packs/fixtures/<pack>/<kind>-<state>.json`.
 * Goldens are what the engine reads and renders from each: `descriptors/packs/contract/<pack>/<fixture>.txt`. The Cilium
 * pack's fixtures are the one exception: written from Cilium's CRDs and code, not recorded, and checked against the CRDs by
 * [LiveCiliumFixturesTest] (`descriptors/packs/fixtures/cilium/README.md`).
 */
internal class PackRig(val pack: String, val clock: Clock = fixedAt(NOW)) {
    constructor(pack: String, now: Instant) : this(pack, fixedAt(now))

    /** The engine on [clock], the time every health rule compares with; [render] renders every call at it too. */
    val runtime = DescriptorsRuntime(clock).also { LoadDescriptors(KubeDescriptorTexts(), BuiltInPacks(), it)() }

    /** The pack's descriptors themselves, for their paths: the same text and reader as the runtime's. */
    val descriptors: List<ResourceDescriptor> = BuiltInPacks().sources().single { it.label == "$pack pack" }.let { source ->
        trees(source.text).map { tree ->
            when (val loaded = DescriptorLoader.load(tree, DescriptorOrigin.BUILT_IN)) {
                is DescriptorLoadResult.Loaded -> loaded.descriptor
                is DescriptorLoadResult.Failed -> error("the $pack pack does not load: ${loaded.problem}")
            }
        }
    }

    val fixtures: File = File(packsDir, "fixtures/$pack")
    val goldens: File = File(packsDir, "contract/$pack")

    fun descriptor(kind: GroupKind): ResourceDescriptor = descriptors.single { it.match == kind }

    /**
     * What the engine makes of one object ([content], served at [version]): the row as a list keeps it, the detail, and
     * the call of every action offered on it, at [clock]'s time. One line per value, quoted (an empty one too), in the descriptor's order, so a golden's diff
     * names the column, rule, relation or action that changed.
     */
    fun render(kind: GroupKind, version: String, content: FieldNode.Fields): String = buildString {
        val descriptor = descriptor(kind)
        val row = runtime.read(kind, version, content)
        val detail = runtime.readObject(kind, version, content)
        check(!detail.overBudget) { "over the visit budget" }
        appendLine("descriptor ${descriptor.name} (${kind.kind}.${kind.group}/$version)")
        // A list row keeps only what its cells and health read: they must come out as the detail's.
        check(row.cells == detail.cells && row.health == detail.health) { "the row reads otherwise than the detail: $row" }
        descriptor.columns.zip(detail.cells).forEach { (column, cell) -> appendLine("column ${column.name} = \"$cell\"") }
        appendLine("health ${healthWord(detail.health)}")
        detail.sections.forEach { section ->
            section.entries.forEach { appendLine("section ${section.name} / ${it.label} = \"${it.value}\"") }
        }
        detail.relations.forEach { relation ->
            appendLine("relation ${relation.name}: ${relation.total}")
            relation.refs.forEach { appendLine("  ${refWord(it)}") }
        }
        appendLine("actions [${detail.actionIds.joinToString(", ")}]")
        detail.actionIds.forEach { id ->
            when (val plan = runtime.plan(kind, version, id, content, clock.now())) {
                is DescriptorPlan.Refused -> appendLine("call $id refused ${plan.refusal}")
                is DescriptorPlan.Planned -> {
                    val request = plan.request
                    // Tiered as the guard gets it: bound to the uid read from the object, as `PrepareDescriptorAction` binds it.
                    val tier = RiskClassifier.classify(bound(request, content), production = true)
                    appendLine(
                        "call $id ${request.verb} ${request.patchType} ${request.target.kind}.${request.target.group} " +
                            "${request.namespace}/${request.names.joinToString(",")} subresource=${request.subresource} " +
                            "floor=${request.minimumTier} tier=$tier",
                    )
                    appendLine("body $id ${request.body}")
                }
            }
        }
    }

    /** [request] bound to the uid of [content], as the domain binds a declared call to the object it read. */
    fun bound(request: ActionRequest, content: FieldNode.Fields): ActionRequest {
        val uid = (content.at("metadata", "uid") as FieldNode.Text).value
        return DeclaredRequests.onObject(request, uid)
    }

    /** The object of a fixture's JSON text, as the gateway's reader gives it (YAML reads JSON as it is). */
    fun content(json: String): FieldNode.Fields = trees(json).single().content

    companion object {
        /** The clock every golden is read and rendered at, unless a pack's test names another. */
        val NOW: Instant = Instant.parse("2026-12-22T09:30:00Z")

        /** `descriptors/packs`, handed in by the build (`pock8s.packs`), else as seen from app-android. */
        val packsDir: File = File(System.getProperty("pock8s.packs") ?: "../descriptors/packs")

        fun trees(text: String) = when (val read = KubeDescriptorTexts().read(text)) {
            is DescriptorTextReading.Read -> read.trees
            is DescriptorTextReading.Refused -> error("not readable: ${read.problem}")
        }

        fun healthWord(health: HealthState?): String = health?.name ?: "generic"

        /** `Kind.group`, or `Kind` alone for the core group. */
        fun kindWord(kind: GroupKind): String = if (kind.group.isEmpty()) kind.kind else "${kind.kind}.${kind.group}"

        fun refWord(ref: RelationRef): String = when (ref) {
            is RelationRef.Target -> "${kindWord(ref.kind)} ${ref.namespace.orEmpty()}/${ref.name}"
            is RelationRef.NotAllowed -> "not allowed ${ref.kind}"
            RelationRef.Unreadable -> "unreadable"
        }

        /** A clock that stands still at [at]. */
        fun fixedAt(at: Instant): Clock = object : Clock {
            override fun now(): Instant = at
        }

        /**
         * The health a descriptor's rules give at [now], with every path's first value from [valueOf]: the rules applied
         * anew.
         */
        fun expectedHealth(descriptor: ResourceDescriptor, now: Instant, valueOf: (String) -> String?): HealthState? =
            descriptor.health.firstOrNull { holds(it.condition, now, valueOf) }?.state

        fun holds(condition: Condition, now: Instant, valueOf: (String) -> String?): Boolean = when (condition) {
            is Condition.Equals -> valueOf(condition.path.expression) == condition.value
            is Condition.NotEquals -> valueOf(condition.path.expression) != condition.value
            is Condition.Exists -> (valueOf(condition.path.expression) != null) == condition.expected
            is Condition.In -> valueOf(condition.path.expression) in condition.values
            is Condition.Within -> timeOf(valueOf(condition.path.expression))?.let { it <= now + condition.duration } ?: false
            is Condition.NotWithin -> timeOf(valueOf(condition.path.expression))?.let { it > now + condition.duration } ?: true
            is Condition.AllOf -> condition.conditions.all { holds(it, now, valueOf) }
            is Condition.AnyOf -> condition.conditions.any { holds(it, now, valueOf) }
        }

        private fun timeOf(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }

        /** Every path a condition reads. */
        fun conditionPaths(condition: Condition): List<String> = when (condition) {
            is Condition.AllOf -> condition.conditions.flatMap(::conditionPaths)
            is Condition.AnyOf -> condition.conditions.flatMap(::conditionPaths)
            is Condition.Equals -> listOf(condition.path.expression)
            is Condition.NotEquals -> listOf(condition.path.expression)
            is Condition.Exists -> listOf(condition.path.expression)
            is Condition.In -> listOf(condition.path.expression)
            is Condition.Within -> listOf(condition.path.expression)
            is Condition.NotWithin -> listOf(condition.path.expression)
        }

        /** The reading's cells by column, for messages. */
        fun ComfortReading.cellsOf(descriptor: ResourceDescriptor): Map<String, String> =
            descriptor.columns.map { it.name }.zip(cells).toMap()
    }
}
