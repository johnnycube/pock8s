package io.github.johnnycube.pock8s.navigation

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.LabelSelectorParse
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.LogOptions
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlin.time.Duration.Companion.seconds

// The domain stays free of serialization (CONTRIBUTING.md: no JSON, coroutines and Metro only), so its types are not
// @Serializable. Routes are saved across process death, so this module owns their wire form: each domain type maps to a
// private surrogate here. Changing a surrogate changes saved state, so the serial names are fixed and short.

object ClusterIdSerializer : KSerializer<ClusterId> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("pock8s.ClusterId", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ClusterId) = encoder.encodeString(value.value)

    override fun deserialize(decoder: Decoder): ClusterId = ClusterId(decoder.decodeString())
}

/** By name, not ordinal, so adding a tab never reopens a saved detail on the wrong one. */
object DetailTabSerializer : KSerializer<DetailTab> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("pock8s.DetailTab", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: DetailTab) = encoder.encodeString(value.name)

    /** A tab removed in a later version falls back to the overview instead of failing the whole restore. */
    override fun deserialize(decoder: Decoder): DetailTab {
        val name = decoder.decodeString()
        return DetailTab.entries.firstOrNull { it.name == name } ?: DetailTab.OVERVIEW
    }
}

@Serializable
@SerialName("GroupKind")
private class GroupKindSurrogate(val group: String, val kind: String)

/** Goes through the [GroupKind] constructor on the way back, so a saved `core` group normalises like any other input. */
object GroupKindSerializer : KSerializer<GroupKind> {
    override val descriptor: SerialDescriptor = GroupKindSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: GroupKind) =
        encoder.encodeSerializableValue(GroupKindSurrogate.serializer(), GroupKindSurrogate(value.group, value.kind))

    override fun deserialize(decoder: Decoder): GroupKind =
        decoder.decodeSerializableValue(GroupKindSurrogate.serializer()).let { GroupKind(it.group, it.kind) }
}

@Serializable
@SerialName("NamespaceScope")
private sealed interface NamespaceScopeSurrogate {
    @Serializable
    @SerialName("all")
    data object All : NamespaceScopeSurrogate

    @Serializable
    @SerialName("named")
    data class Named(val name: String) : NamespaceScopeSurrogate

    @Serializable
    @SerialName("cluster")
    data object ClusterWide : NamespaceScopeSurrogate
}

object NamespaceScopeSerializer : KSerializer<NamespaceScope> {
    override val descriptor: SerialDescriptor = NamespaceScopeSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: NamespaceScope) {
        val surrogate = when (value) {
            NamespaceScope.All -> NamespaceScopeSurrogate.All
            NamespaceScope.ClusterWide -> NamespaceScopeSurrogate.ClusterWide
            is NamespaceScope.Named -> NamespaceScopeSurrogate.Named(value.name)
        }
        encoder.encodeSerializableValue(NamespaceScopeSurrogate.serializer(), surrogate)
    }

    override fun deserialize(decoder: Decoder): NamespaceScope =
        when (val surrogate = decoder.decodeSerializableValue(NamespaceScopeSurrogate.serializer())) {
            NamespaceScopeSurrogate.All -> NamespaceScope.All
            NamespaceScopeSurrogate.ClusterWide -> NamespaceScope.ClusterWide
            is NamespaceScopeSurrogate.Named -> NamespaceScope.Named(surrogate.name)
        }
}

/**
 * As the text the server gets, the form a tapped label was saved in by 0.1.3. Parsed again on restore: a saved
 * selector that does not parse fails the restore rather than reach the server.
 */
object LabelSelectorSerializer : KSerializer<LabelSelector> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("pock8s.LabelSelector", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: LabelSelector) = encoder.encodeString(value.text)

    override fun deserialize(decoder: Decoder): LabelSelector = when (val parsed = LabelSelector.parse(decoder.decodeString())) {
        is LabelSelectorParse.Valid -> parsed.selector
        is LabelSelectorParse.Invalid -> throw SerializationException("Saved label selector refused: ${parsed.problem}")
    }
}

@Serializable
@SerialName("ListFilter")
private sealed interface ListFilterSurrogate {
    @Serializable
    @SerialName("text")
    data class Text(val pattern: String, val inverse: Boolean = false) : ListFilterSurrogate

    @Serializable
    @SerialName("label")
    data class Label(val selector: String) : ListFilterSurrogate
}

object ListFilterSerializer : KSerializer<ListFilter> {
    override val descriptor: SerialDescriptor = ListFilterSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: ListFilter) {
        val surrogate = when (value) {
            is ListFilter.Text -> ListFilterSurrogate.Text(value.pattern, value.inverse)
            is ListFilter.Label -> ListFilterSurrogate.Label(value.selector)
        }
        encoder.encodeSerializableValue(ListFilterSurrogate.serializer(), surrogate)
    }

    override fun deserialize(decoder: Decoder): ListFilter =
        when (val surrogate = decoder.decodeSerializableValue(ListFilterSurrogate.serializer())) {
            is ListFilterSurrogate.Text -> ListFilter.Text(surrogate.pattern, surrogate.inverse)
            is ListFilterSurrogate.Label -> ListFilter.Label(surrogate.selector)
        }
}

@Serializable
@SerialName("ObjectRef")
private class ObjectRefSurrogate(
    @Serializable(with = GroupKindSerializer::class) val kind: GroupKind,
    val namespace: String? = null,
    val name: String,
)

object ObjectRefSerializer : KSerializer<ObjectRef> {
    override val descriptor: SerialDescriptor = ObjectRefSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: ObjectRef) =
        encoder.encodeSerializableValue(ObjectRefSurrogate.serializer(), ObjectRefSurrogate(value.kind, value.namespace, value.name))

    override fun deserialize(decoder: Decoder): ObjectRef =
        decoder.decodeSerializableValue(ObjectRefSurrogate.serializer()).let { ObjectRef(it.kind, it.namespace, it.name) }
}

@Serializable
@SerialName("LogTarget")
private sealed interface LogTargetSurrogate {
    @Serializable
    @SerialName("container")
    data class Container(@Serializable(with = ObjectRefSerializer::class) val pod: ObjectRef, val container: String) : LogTargetSurrogate

    @Serializable
    @SerialName("pod")
    data class Pod(
        @Serializable(with = ObjectRefSerializer::class) val pod: ObjectRef,
        val includeInit: Boolean = false,
    ) : LogTargetSurrogate

    @Serializable
    @SerialName("workload")
    data class Workload(
        @Serializable(with = ObjectRefSerializer::class) val workload: ObjectRef,
        val includeInit: Boolean = false,
    ) : LogTargetSurrogate
}

object LogTargetSerializer : KSerializer<LogTarget> {
    override val descriptor: SerialDescriptor = LogTargetSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: LogTarget) {
        val surrogate = when (value) {
            is LogTarget.Container -> LogTargetSurrogate.Container(value.pod, value.container)
            is LogTarget.Pod -> LogTargetSurrogate.Pod(value.pod, value.includeInit)
            is LogTarget.Workload -> LogTargetSurrogate.Workload(value.workload, value.includeInit)
        }
        encoder.encodeSerializableValue(LogTargetSurrogate.serializer(), surrogate)
    }

    override fun deserialize(decoder: Decoder): LogTarget =
        when (val surrogate = decoder.decodeSerializableValue(LogTargetSurrogate.serializer())) {
            is LogTargetSurrogate.Container -> LogTarget.Container(surrogate.pod, surrogate.container)
            is LogTargetSurrogate.Pod -> LogTarget.Pod(surrogate.pod, surrogate.includeInit)
            is LogTargetSurrogate.Workload -> LogTarget.Workload(surrogate.workload, surrogate.includeInit)
        }
}

/** The options as the user chose them. `since` is stored in whole seconds, as the API takes it. */
@Serializable
@SerialName("LogOptions")
private class LogOptionsSurrogate(
    val previous: Boolean = false,
    val timestamps: Boolean = false,
    val tailLines: Int? = LogOptions.DEFAULT_TAIL_LINES,
    val sinceSeconds: Long? = null,
)

object LogOptionsSerializer : KSerializer<LogOptions> {
    override val descriptor: SerialDescriptor = LogOptionsSurrogate.serializer().descriptor

    override fun serialize(encoder: Encoder, value: LogOptions) = encoder.encodeSerializableValue(
        LogOptionsSurrogate.serializer(),
        LogOptionsSurrogate(value.previous, value.timestamps, value.tailLines, value.since?.inWholeSeconds),
    )

    override fun deserialize(decoder: Decoder): LogOptions = decoder.decodeSerializableValue(LogOptionsSurrogate.serializer()).let {
        LogOptions(it.previous, it.timestamps, it.tailLines, it.sinceSeconds?.seconds)
    }
}
