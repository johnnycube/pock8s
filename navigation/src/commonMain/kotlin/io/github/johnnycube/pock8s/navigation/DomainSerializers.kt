package io.github.johnnycube.pock8s.navigation

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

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
