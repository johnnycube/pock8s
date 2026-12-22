package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.domain.descriptor.BrokenDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.RelationReading
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.descriptor.SectionField
import io.github.johnnycube.pock8s.domain.descriptor.SectionReading
import io.github.johnnycube.pock8s.domain.drill.DrillTarget
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.Fixtures

/**
 * A widget with a descriptor at work on its detail (M6-2, step A3): sections, and relations in every state a target can
 * be in, as the real use case makes them from a scripted reading and scripted lookups.
 */
object DescriptorDetails {
    val widgetKind: GroupKind = Fixtures.widgets.groupKind
    private val configMap = GroupKind("", "ConfigMap")
    val settings: ObjectRef = ObjectRef(configMap, "shop", "settings")
    val gone: ObjectRef = ObjectRef(configMap, "shop", "gone")
    val token: ObjectRef = ObjectRef(GroupKind.SECRET, "vault", "token")
    val inventory: List<ObjectRef> = (1..9).map { ObjectRef(GroupKind.DEPLOYMENT, "team-$it", "web") }

    val entry: ComfortEntry = ComfortEntry(
        widgetKind,
        "widget-pack",
        DescriptorOrigin.BUILT_IN,
        "Example pack",
        sections = listOf("Storage", "Status"),
        relations = listOf("Source", "Parts", "Inventory"),
        drill = DrillTarget.ManagedObjects,
    )

    /** What the descriptor reads from the widget; the class value carries a right-to-left override, as hostile data may. */
    val reading: ComfortReading = ComfortReading(
        sections = listOf(
            SectionReading(
                "Storage",
                listOf(SectionField("Class", "fast\u202Eslow"), SectionField("Size", "3"), SectionField("Since", "2026-12-01T10:00:00Z")),
            ),
            // Spelled as the app's own section: it stays in the descriptor's frame and says it is the descriptor's.
            SectionReading("Status", listOf(SectionField("Phase", "Bound"))),
        ),
        relations = listOf(
            RelationReading("Source", listOf(RelationRef.Target(configMap, "shop", "settings"))),
            RelationReading(
                "Parts",
                listOf(
                    RelationRef.Target(configMap, "shop", "gone"),
                    RelationRef.Target(GroupKind.SECRET, "vault", "token"),
                    RelationRef.NotAllowed("RoleBinding.rbac.authorization.k8s.io"),
                    RelationRef.Unreadable,
                ),
            ),
            RelationReading("Inventory", inventory.map { RelationRef.Target(it.kind, it.namespace, it.name) }, total = 212),
        ),
    )

    val forbidden: KubeFailure.Forbidden = KubeFailure.Forbidden(AccessQuery("list", "", "secrets"), "vault", Fixtures.ada)

    /** A built-in descriptor at work, its relations looked up: found, missing, forbidden, unreachable, cut and refused. */
    fun DetailHarness.applied() {
        descriptors.publish(ComfortCatalog(listOf(entry), revision = 1))
        descriptors.objectReadings[widgetKind] = reading
        session.resources.lookupAnswers[settings] = LookupAnswer.Found
        session.resources.lookupAnswers[token] = LookupAnswer.Forbidden(forbidden)
        inventory.forEachIndexed { index, ref ->
            session.resources.lookupAnswers[ref] = if (index == 1) LookupAnswer.Failed(KubeFailure.Unreachable()) else LookupAnswer.Found
        }
        obj(DetailHarness.widget).value = ObjectState.Ready(Fixtures.widgetDetail())
    }

    val problem: DescriptorProblem =
        DescriptorProblem(DescriptorProblem.Code.UNKNOWN_FIELD, "spec.colums", 12, listOf("match, columns, health"))

    /** The user's descriptor for the kind is broken: the banner over the generic detail. */
    fun DetailHarness.broken() {
        val broken = BrokenDescriptor(DescriptorOrigin.USER, "widgets.yaml", 0, "my-widgets", widgetKind, problem)
        descriptors.publish(ComfortCatalog(listOf(entry), broken = listOf(broken), revision = 1))
        descriptors.objectReadings[widgetKind] = reading
        obj(DetailHarness.widget).value = ObjectState.Ready(Fixtures.widgetDetail())
    }

    /**
     * An imported descriptor at work in place of the built-in one, its section titles dressed as the app's: "LabeIs" with
     * a capital I, "Condit1ons" with a one. Only letters the bundled fonts draw, so the golden is the same on every OS.
     */
    val yours: ComfortEntry = entry.copy(
        name = "my-widgets",
        origin = DescriptorOrigin.USER,
        source = "sha256:3fa2c1d04b7e8a91" + "c0".repeat(24),
        replacesBuiltIn = "widget-pack",
        sections = listOf("LabeIs", "Condit1ons", "Storage"),
        relations = listOf("Source"),
    )

    /** Titles from other scripts: "Status" with a Cyrillic a, and "Meta" in Greek letters, which no fold vouches for. */
    val foreignTitles: List<String> = listOf("St\u0430tus", "\u039c\u03b5\u03c4\u03b1")

    fun DetailHarness.yours(sections: List<String> = yours.sections) {
        descriptors.publish(ComfortCatalog(listOf(yours.copy(sections = sections)), revision = 1))
        descriptors.objectReadings[widgetKind] = ComfortReading(
            sections = sections.map { SectionReading(it, listOf(SectionField("Phase", "Bound"))) },
            relations = listOf(RelationReading("Source", listOf(RelationRef.Target(configMap, "shop", "settings")))),
        )
        session.resources.lookupAnswers[settings] = LookupAnswer.Found
        obj(DetailHarness.widget).value = ObjectState.Ready(Fixtures.widgetDetail())
    }
}
