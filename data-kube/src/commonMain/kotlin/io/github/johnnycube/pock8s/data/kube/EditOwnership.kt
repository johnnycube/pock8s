package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ManagedFields
import io.github.johnnycube.kubekmp.core.ManagedFieldsEntry
import io.github.johnnycube.kubekmp.core.Owner
import io.github.johnnycube.kubekmp.core.PathStep
import io.github.johnnycube.pock8s.domain.model.Field
import io.github.johnnycube.pock8s.domain.model.FieldOwner
import io.github.johnnycube.pock8s.domain.model.FieldOwnership
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.ListKeys
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectPath.Step
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Who owns which value of an object, and how the items of its lists are matched, as the domain's diff and merge read
 * them (M4-1 design 3.3), from kube-kmp's reader of `metadata.managedFields`. Everything in it is cluster content: the
 * reader bounds it and never throws, and a set it cannot read owns nothing here.
 */
internal object EditOwnership {
    /**
     * The key fields of every list of [obj] that has keys: those the schema names ([schema],
     * `x-kubernetes-list-map-keys`, which holds for every object of the kind) first, then those the managers' sets name
     * for the lists that are there now (`k:{"name":"web"}`).
     */
    fun listKeys(obj: KubeObject, entries: List<ManagedFieldsEntry>, schema: Map<FieldPath, List<String>>): ListKeys {
        val keys = LinkedHashMap(schema.filterValues { it.isNotEmpty() })
        fun walk(node: JsonElement, path: ObjectPath, steps: List<PathStep>) {
            when (node) {
                is JsonObject -> node.forEach { (name, value) ->
                    if (path.isRoot && name == "metadata" && value is JsonObject) {
                        // managedFields is the server's record, not a list of the object.
                        value.forEach { (field, inner) ->
                            if (field == "managedFields") return@forEach
                            walk(inner, path + Step.Key(name) + Step.Key(field), steps + PathStep.Field(name) + PathStep.Field(field))
                        }
                    } else {
                        walk(value, path + Step.Key(name), steps + PathStep.Field(name))
                    }
                }
                is JsonArray -> {
                    val field = path.field
                    if (field !in keys) ManagedFields.listKeys(entries, steps, obj)?.let { keys[field] = it }
                    node.forEachIndexed { index, item -> walk(item, path + Step.Index(index), steps + PathStep.Index(index)) }
                }
                else -> Unit
            }
        }
        walk(obj.raw, ObjectPath.ROOT, emptyList())
        return ListKeys(keys)
    }

    /**
     * Each manager's values of [obj] by path: the values it owns as a whole (kube-kmp's `Owner.Coverage.FIELD`), as
     * `ManagedFields.owners` finds them, which maps a list index to the item the sets name by key, value or index. An
     * item of a keyed list is named by its keys in the order [keys] names them, as the diff writes it, so a change and
     * its owners meet on the same path; an item of any other list by its position. `ownersOf` reads the enclosing
     * values and the parts.
     */
    fun ownership(obj: KubeObject, entries: List<ManagedFieldsEntry>, keys: ListKeys): FieldOwnership {
        if (entries.isEmpty()) return FieldOwnership.NONE
        val byPath = LinkedHashMap<ObjectPath, List<FieldOwner>>()
        fun walk(node: JsonElement, path: ObjectPath, steps: List<PathStep>) {
            if (!path.isRoot) {
                val owners = ManagedFields.owners(entries, steps, obj)
                    .filter { it.coverage == Owner.Coverage.FIELD }
                    .mapNotNull { owner ->
                        val entry = owner.entry
                        entry.manager?.let { FieldOwner(it, entry.operation, entry.time?.let(Objects::instant), entry.subresource) }
                    }
                    .distinct()
                if (owners.isNotEmpty()) byPath[path] = owners
            }
            when (node) {
                is JsonObject -> node.forEach { (name, value) ->
                    // managedFields is the server's record, not a value of the object.
                    if (steps.size == 1 && steps[0] == PathStep.Field("metadata") && name == "managedFields") return@forEach
                    walk(value, path + Step.Key(name), steps + PathStep.Field(name))
                }
                is JsonArray -> {
                    val names = keys.at(path.field)
                    node.forEachIndexed { index, item ->
                        walk(item, path + itemStep(item, index, names), steps + PathStep.Index(index))
                    }
                }
                else -> Unit
            }
        }
        walk(obj.raw, ObjectPath.ROOT, emptyList())
        return FieldOwnership(byPath)
    }

    private fun itemStep(item: JsonElement, index: Int, names: List<String>?): Step {
        if (names == null || item !is JsonObject || names.any { it !in item }) return Step.Index(index)
        return Step.Item(names.map { Field(it, Objects.node(item.getValue(it))) })
    }
}
