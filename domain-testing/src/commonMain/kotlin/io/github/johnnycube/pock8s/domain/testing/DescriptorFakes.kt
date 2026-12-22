package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPacks
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPlan
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorRuntime
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorSource
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTextReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTexts
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTree
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.descriptor.PlanRefusal
import io.github.johnnycube.pock8s.domain.descriptor.SourcedTree
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Instant

/**
 * Descriptor texts by script: a text in [readings] reads as scripted; any other text reads as one empty tree, or as
 * [unknown] when set. Every text read is recorded in [read].
 */
class FakeDescriptorTexts(
    val readings: MutableMap<String, DescriptorTextReading> = mutableMapOf(),
    var unknown: DescriptorTextReading? = null,
) : DescriptorTexts {
    val read: MutableList<String> = mutableListOf()

    override fun read(text: String): DescriptorTextReading {
        read += text
        return readings[text] ?: unknown ?: DescriptorTextReading.Read(listOf(DescriptorTree(FieldNode.Fields.Empty)))
    }

    companion object {
        fun refused(problem: DescriptorProblem): DescriptorTextReading = DescriptorTextReading.Refused(problem)
    }
}

/** Packs given as texts, labelled `pack-<index>`. */
class FakeDescriptorPacks(private val texts: List<String> = emptyList()) : DescriptorPacks {
    override fun sources(): List<DescriptorSource> =
        texts.mapIndexed { index, text -> DescriptorSource(DescriptorOrigin.BUILT_IN, "pack-$index", text) }
}

/**
 * A runtime by script: [load] records its arguments in [loads] and publishes [catalogAfterLoad] when set; [read], [readObject] and
 * [plan] answer from [readings] and [plans] by kind, and count their calls.
 */
class FakeDescriptorRuntime(initial: ComfortCatalog = ComfortCatalog.Empty) : DescriptorRuntime {
    private val state = MutableStateFlow(initial)
    override val catalog: StateFlow<ComfortCatalog> = state.asStateFlow()

    data class Load(val packs: List<SourcedTree>, val user: List<SourcedTree>)

    val loads: MutableList<Load> = mutableListOf()
    var catalogAfterLoad: ComfortCatalog? = null
    val kept: MutableMap<GroupKind, Set<ObjectPath>> = mutableMapOf()
    val readings: MutableMap<GroupKind, ComfortReading> = mutableMapOf()

    /** Reads each object's content when set, in place of [readings]: a test whose rows read differently. */
    var reader: ((GroupKind, FieldNode.Fields) -> ComfortReading)? = null
    val plans: MutableMap<Pair<GroupKind, String>, DescriptorPlan> = mutableMapOf()
    var readCount: Int = 0
        private set
    var planCount: Int = 0
        private set

    fun publish(catalog: ComfortCatalog) {
        state.value = catalog
    }

    override fun load(packs: List<SourcedTree>, user: List<SourcedTree>) {
        loads += Load(packs, user)
        loadThrows?.let { throw it }
        catalogAfterLoad?.let(::publish)
    }

    /** Thrown by the next [load], as an engine that fails on a text would. */
    var loadThrows: Exception? = null

    override fun loadFailed() {
        state.value = state.value.copy(revision = state.value.revision + 1, loadFailed = true)
    }

    /**
     * Like the real runtime, the fake reads and plans only while [ComfortCatalog.comfortFor] applies a descriptor to the
     * kind at the served version: a screen test that shows a broken or mismatched descriptor gets nothing from it.
     */
    private fun inUse(kind: GroupKind, servedVersion: String) = catalog.value.comfortFor(kind, servedVersion) is KindComfort.Applied

    override fun keep(kind: GroupKind, servedVersion: String): Set<ObjectPath> =
        if (inUse(kind, servedVersion)) kept[kind].orEmpty() else emptySet()

    override fun read(kind: GroupKind, servedVersion: String, content: FieldNode.Fields): ComfortReading {
        readCount++
        if (!inUse(kind, servedVersion)) return ComfortReading.Nothing
        return reader?.invoke(kind, content) ?: readings[kind] ?: ComfortReading.Nothing
    }

    /** What a detail reads per kind; [readObjectCount] counts the calls. */
    val objectReadings: MutableMap<GroupKind, ComfortReading> = mutableMapOf()

    /** Reads each detail's content when set, in place of [objectReadings]. */
    var objectReader: ((GroupKind, FieldNode.Fields) -> ComfortReading)? = null
    var readObjectCount: Int = 0
        private set

    override fun readObject(kind: GroupKind, servedVersion: String, content: FieldNode.Fields): ComfortReading {
        readObjectCount++
        if (!inUse(kind, servedVersion)) return ComfortReading.Nothing
        return objectReader?.invoke(kind, content) ?: objectReadings[kind] ?: ComfortReading.Nothing
    }

    /** The time each [plan] was asked to render with, in order. */
    val planTimes: MutableList<Instant> = mutableListOf()

    override fun plan(kind: GroupKind, servedVersion: String, actionId: String, content: FieldNode.Fields, now: Instant): DescriptorPlan {
        planCount++
        planTimes += now
        if (!inUse(kind, servedVersion)) return DescriptorPlan.Refused(PlanRefusal.NOT_IN_USE)
        return plans[kind to actionId] ?: DescriptorPlan.Refused(PlanRefusal.NO_SUCH_ACTION)
    }
}
