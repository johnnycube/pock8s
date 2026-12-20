package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.BrokenDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.CellFormat
import io.github.johnnycube.pock8s.domain.descriptor.ComfortAction
import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortColumn
import io.github.johnnycube.pock8s.domain.descriptor.ComfortConflict
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorRuntime
import io.github.johnnycube.pock8s.domain.descriptor.InertActionView
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.descriptor.SourcedTree
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Instant

/**
 * The descriptor engine behind the domain's [DescriptorRuntime] (0.5 design, section 2): one for the app, built by the
 * app's graph. It turns the trees the gateway read into [ResourceDescriptor]s, applies the precedence of
 * [DescriptorCatalog] and hands out only domain data: no descriptor type, path or JSON leaves this module.
 */
class DescriptorsRuntime : DescriptorRuntime {
    private class Loaded(val catalog: DescriptorCatalog, val comfort: ComfortCatalog)

    private val state = MutableStateFlow(Loaded(DescriptorCatalog(emptyList(), emptyList()), ComfortCatalog.Empty))
    private val comfortState = MutableStateFlow(ComfortCatalog.Empty)
    override val catalog: StateFlow<ComfortCatalog> = comfortState.asStateFlow()

    override fun load(packs: List<SourcedTree>, user: List<SourcedTree>) {
        val broken = mutableListOf<BrokenDescriptor>()
        val sources = HashMap<ResourceDescriptor, String>()
        fun loadAll(trees: List<SourcedTree>, origin: DescriptorOrigin): List<ResourceDescriptor> = trees.mapNotNull { sourced ->
            when (sourced) {
                is SourcedTree.Unreadable -> {
                    broken += BrokenDescriptor(origin, sourced.source, null, null, null, sourced.problem)
                    null
                }
                is SourcedTree.Read -> when (val result = DescriptorLoader.load(sourced.tree, origin)) {
                    is DescriptorLoadResult.Loaded -> result.descriptor.also { sources[it] = sourced.source }
                    is DescriptorLoadResult.Failed -> {
                        broken += BrokenDescriptor(origin, sourced.source, sourced.document, result.name, result.match, result.problem)
                        null
                    }
                }
            }
        }
        val catalog = DescriptorCatalog(loadAll(packs, DescriptorOrigin.BUILT_IN), loadAll(user, DescriptorOrigin.USER))
        val comfort = ComfortCatalog(
            entries = catalog.entries.map { entry(it, sources.getValue(it.descriptor)) },
            broken = broken,
            conflicts = catalog.conflicts.map { ComfortConflict(it.match, it.name, it.origin, sources.getValue(it)) },
        )
        state.value = Loaded(catalog, comfort)
        comfortState.value = comfort
    }

    /**
     * The descriptor in force for [kind] at [servedVersion], by the same verdict the badge shows
     * ([ComfortCatalog.comfortFor]): none while it is broken, mismatched or missing (A1 review, M3).
     */
    private fun inUse(kind: GroupKind, servedVersion: String): ResourceDescriptor? {
        val loaded = state.value
        if (loaded.comfort.comfortFor(kind, servedVersion) !is KindComfort.Applied) return null
        return loaded.catalog.forKind(kind)?.descriptor
    }

    override fun keep(kind: GroupKind, servedVersion: String): Set<ObjectPath> {
        if (kind == GroupKind.SECRET) return emptySet()
        val descriptor = inUse(kind, servedVersion) ?: return emptySet()
        val prefixes = DescriptorEngine.keptPaths(descriptor)
        // A prefix inside another kept prefix adds nothing.
        return prefixes.filter { prefix -> prefixes.none { other -> other.size < prefix.size && prefix.subList(0, other.size) == other } }
            .map { keys -> ObjectPath(keys.map { ObjectPath.Step.Key(it) }) }
            .toSet()
    }

    override fun read(kind: GroupKind, servedVersion: String, content: FieldNode.Fields): ComfortReading {
        val descriptor = inUse(kind, servedVersion) ?: return ComfortReading.Nothing
        return try {
            val obj = ObjectDocument.of(content, kind) ?: return ComfortReading(overBudget = true)
            DescriptorEngine.read(descriptor, obj)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // The engine is pure and bounded; should it fail all the same, the row is shown as not read, never thrown.
            ComfortReading(overBudget = true)
        }
    }

    override fun plan(kind: GroupKind, servedVersion: String, actionId: String, content: FieldNode.Fields, now: Instant): DescriptorPlan {
        val loaded = state.value
        val descriptor = inUse(kind, servedVersion)
            ?: return DescriptorPlan.Refused(
                if (loaded.catalog.forKind(kind) ==
                    null
                ) {
                    PlanRefusal.NO_DESCRIPTOR
                } else {
                    PlanRefusal.NOT_IN_USE
                },
            )
        // Only a built-in descriptor has actions: an imported one's are inert and not in this list.
        val action = descriptor.actions.firstOrNull { it.id == actionId } ?: return DescriptorPlan.Refused(PlanRefusal.NO_SUCH_ACTION)
        val obj = ObjectDocument.of(content, kind) ?: return DescriptorPlan.Refused(PlanRefusal.OBJECT_UNREADABLE)
        return when (val result = DescriptorEngine.plan(descriptor, action, obj, now.toString())) {
            is PlanResult.Refused -> DescriptorPlan.Refused(result.refusal)
            is PlanResult.Planned -> DescriptorPlan.Planned(result.call.request)
        }
    }

    private fun entry(entry: CatalogEntry, source: String): ComfortEntry {
        val descriptor = entry.descriptor
        return ComfortEntry(
            kind = descriptor.match,
            name = descriptor.name,
            origin = descriptor.origin,
            source = source,
            versions = descriptor.versions,
            replacesBuiltIn = entry.overrides?.name,
            aliases = descriptor.aliases,
            columns = descriptor.columns.map { ComfortColumn(it.name, CellFormat.valueOf(it.format.name), it.replaces, it.primary) },
            sections = descriptor.sections.map { it.name },
            actions = descriptor.actions.map { ComfortAction(it.id, it.label) },
            inertActions = descriptor.inertActions.map { InertActionView(it.id, it.call) },
        )
    }
}
