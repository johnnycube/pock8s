package io.github.johnnycube.pock8s.domain.edit

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldOwner
import io.github.johnnycube.pock8s.domain.model.FieldOwnership
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListKeys
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectPath.Step

/** One value that differs between two versions of an object; null stands for absent. */
data class ObjectChange(val path: ObjectPath, val before: FieldNode?, val after: FieldNode?)

/**
 * What an edit or the server does to an object besides the user's intent, and is no change worth showing: fields the
 * server keeps for itself (`managedFields`, `resourceVersion`, `generation`), and `status` where the kind has a status
 * subresource, which a write of the object ignores.
 */
data class Noise(val statusSubresource: Boolean) {
    fun covers(path: ObjectPath): Boolean = NOISE.any { it.contains(path) } || (statusSubresource && STATUS.contains(path))

    private companion object {
        val NOISE = listOf(
            ObjectPath.of("metadata", "managedFields"),
            ObjectPath.of("metadata", "resourceVersion"),
            ObjectPath.of("metadata", "generation"),
        )
        val STATUS = ObjectPath.of("status")
    }
}

/** Who made a change the dry run shows (spec, "Editing"; M4-1 design 3.7). */
enum class ChangeOrigin {
    /** The user's edit, as the server will store it. */
    YOURS,

    /** The server's: defaulting, a mutating webhook. The user did not touch it. */
    SERVER,

    /** The user changed it, and the server stores something else: it set another value, or ignored the edit. */
    YOURS_CHANGED_BY_SERVER,
}

/**
 * One line of the diff of an edit: the value at [path] before and after, who made the change, and who owns the field
 * now ([owners], from the base's `managedFields`), so "managed by argocd-controller (Apply)" says who may set it back.
 */
data class DiffEntry(
    val path: ObjectPath,
    val before: FieldNode?,
    val after: FieldNode?,
    val origin: ChangeOrigin,
    val owners: List<FieldOwner>,
)

/**
 * The diff the user confirms an edit on: the base, the object as the dry run says the server will store it, and the
 * edited object, which labels each change ([ChangeOrigin]). Pure and off the main thread; no JSON, no YAML.
 *
 * Objects are compared by key whatever their order; lists by the key fields [ListKeys] names for them, else as a whole,
 * so a list without keys that changed is one change. A keyed list whose items changed order is one change too, because
 * the order can matter (an environment variable that refers to another). Masked values compare by their fingerprints.
 */
data class ObjectDiff(
    val entries: List<DiffEntry>,
    /** The server will raise the workload's `generation`: its controller starts a new rollout. */
    val startsRollout: Boolean,
) {
    val isEmpty: Boolean get() = entries.isEmpty()

    companion object {
        /** The diff of an edit: [base] as opened, [edited] as the user wrote it, [result] as the dry run answered. */
        fun of(
            base: FieldNode.Fields,
            edited: FieldNode.Fields,
            result: FieldNode.Fields,
            kind: GroupKind,
            keys: ListKeys = ListKeys.NONE,
            ownership: FieldOwnership = FieldOwnership.NONE,
            statusSubresource: Boolean = false,
        ): ObjectDiff {
            val noise = Noise(statusSubresource)
            val byServer = changes(base, result, keys, noise)
            val byUser = changes(base, edited, keys, noise)
            val entries = byServer.map { change ->
                val mine = Trees.at(edited, change.path)
                val origin = when {
                    Trees.same(mine, change.after) -> ChangeOrigin.YOURS
                    Trees.same(mine, change.before) -> ChangeOrigin.SERVER
                    else -> ChangeOrigin.YOURS_CHANGED_BY_SERVER
                }
                DiffEntry(change.path, change.before, change.after, origin, ownership.ownersOf(change.path))
            } + byUser.filter { mine -> byServer.none { it.path.overlaps(mine.path) } }.map { ignored ->
                // The user changed it and the result did not: the server will ignore or undo the edit.
                DiffEntry(ignored.path, ignored.before, Trees.at(result, ignored.path), ChangeOrigin.YOURS_CHANGED_BY_SERVER, ownership.ownersOf(ignored.path))
            }
            return ObjectDiff(entries, kind in ROLLOUT_KINDS && generation(result) > generation(base))
        }

        /**
         * Every value that differs from [base] in [other], at the highest path where it differs: a value only one side
         * has is one change, not one per field inside it. Leaves out [noise].
         */
        fun changes(base: FieldNode, other: FieldNode, keys: ListKeys, noise: Noise): List<ObjectChange> =
            mutableListOf<ObjectChange>().also { compare(base, other, ObjectPath.ROOT, keys, noise, it) }

        private fun compare(base: FieldNode, other: FieldNode, path: ObjectPath, keys: ListKeys, noise: Noise, into: MutableList<ObjectChange>) {
            if (Trees.same(base, other)) return
            when {
                base is FieldNode.Fields && other is FieldNode.Fields -> {
                    val names = (base.entries.map { it.name } + other.entries.map { it.name }).distinct()
                    for (name in names) {
                        val at = path + Step.Key(name)
                        if (noise.covers(at)) continue
                        pair(base[name], other[name], at, keys, noise, into)
                    }
                }
                base is FieldNode.Items && other is FieldNode.Items -> {
                    val steps = keyed(base, other, path.field, keys)
                    if (steps == null) {
                        into += ObjectChange(path, base, other)
                        return
                    }
                    for (step in steps) pair(Trees.child(base, step), Trees.child(other, step), path + step, keys, noise, into)
                }
                else -> into += ObjectChange(path, base, other)
            }
        }

        private fun pair(before: FieldNode?, after: FieldNode?, path: ObjectPath, keys: ListKeys, noise: Noise, into: MutableList<ObjectChange>) {
            when {
                before == null && after == null -> Unit
                before == null || after == null -> into += ObjectChange(path, before, after)
                else -> compare(before, after, path, keys, noise, into)
            }
        }

        /**
         * The item steps of both lists, [base]'s first, when both can be read by their keys and the items they share keep
         * their order; null when the list is to be compared as a whole.
         */
        private fun keyed(base: FieldNode.Items, other: FieldNode.Items, list: FieldPath, keys: ListKeys): List<Step>? {
            val names = keys.at(list) ?: return null
            val before = Trees.keyedSteps(base, names) ?: return null
            val after = Trees.keyedSteps(other, names) ?: return null
            if (before.filter { it in after } != after.filter { it in before }) return null
            return (before + after).distinct()
        }

        private fun generation(content: FieldNode.Fields): Long =
            (content.at("metadata", "generation") as? FieldNode.Numeric)?.literal?.toLongOrNull() ?: 0

        private val ROLLOUT_KINDS = setOf(GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET)
    }
}
