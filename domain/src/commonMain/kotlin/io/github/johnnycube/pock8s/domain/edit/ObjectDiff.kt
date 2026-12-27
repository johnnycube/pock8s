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
 * subresource, which a write of the object ignores. For a [newObject] also the uid and the creation time, which the dry
 * run of a create makes up and the real create makes up again.
 */
data class Noise(val statusSubresource: Boolean, val newObject: Boolean = false) {
    fun covers(path: ObjectPath): Boolean =
        NOISE.any { it.contains(path) } || (statusSubresource && STATUS.contains(path)) || (newObject && MADE_UP.any { it.contains(path) })

    private companion object {
        val NOISE = listOf(
            ObjectPath.of("metadata", "managedFields"),
            ObjectPath.of("metadata", "resourceVersion"),
            ObjectPath.of("metadata", "generation"),
        )
        val STATUS = ObjectPath.of("status")
        val MADE_UP = listOf(ObjectPath.of("metadata", "uid"), ObjectPath.of("metadata", "creationTimestamp"))
    }
}

/** Who made a change the dry run shows (spec, "Editing"). */
enum class ChangeOrigin {
    /** The user's edit, as the server will store it. */
    YOURS,

    /** The server's: defaulting, a mutating webhook. The user did not touch it. */
    SERVER,

    /** The user changed it, and the server stores something else: it set another value, or ignored the edit. */
    YOURS_CHANGED_BY_SERVER,

    /**
     * A server-side apply removes it: the object holds it, `pock8s` applied it before (its owners say so), the
     * manifest does not set it, and the stored object no longer has it. That is what server-side apply does to such a
     * field.
     */
    NO_LONGER_APPLIED,

    /**
     * The stored object no longer has it, the manifest does not set it, and nothing says `pock8s` applied it: the server
     * removed it (a mutating webhook, a defaulting change), not the manifest.
     */
    REMOVED_BY_SERVER,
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
    /**
     * The workload's controller will start a new rollout: its pod template changes. A change beside the template (the
     * replicas, the strategy) raises the `generation` too, and starts none.
     */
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
                DiffEntry(
                    ignored.path,
                    ignored.before,
                    Trees.at(result, ignored.path),
                    ChangeOrigin.YOURS_CHANGED_BY_SERVER,
                    ownership.ownersOf(ignored.path),
                )
            }
            return ObjectDiff(entries, startsRollout(kind, base, result))
        }

        /**
         * The diff of a server-side apply: [live] the object as it is, or null for a new one; [configuration] the
         * manifest as rendered, which names only the fields it applies; [result] as the dry run answered. A value the
         * configuration does not name belongs to the server or another manager: it is [ChangeOrigin.SERVER] when the
         * server changed it, and [ChangeOrigin.NO_LONGER_APPLIED] when it went, and every other field the configuration
         * does not name stays as it is and is not listed. A value added where there was none, a new object's above all,
         * is listed leaf by leaf, so each says who set it.
         */
        fun ofApply(
            live: FieldNode.Fields?,
            configuration: FieldNode.Fields,
            result: FieldNode.Fields,
            kind: GroupKind,
            keys: ListKeys = ListKeys.NONE,
            ownership: FieldOwnership = FieldOwnership.NONE,
            statusSubresource: Boolean = false,
        ): ObjectDiff {
            val base = live ?: FieldNode.Fields.Empty
            val noise = Noise(statusSubresource, newObject = live == null)
            val byServer = changes(base, result, keys, noise).flatMap { leaves(it, keys, noise) }
            val entries = byServer.map { change ->
                val mine = Trees.at(configuration, change.path)
                val origin = when {
                    mine == null && change.after != null -> ChangeOrigin.SERVER
                    mine == null -> if (appliedByPock8s(
                            ownership,
                            change.path,
                        )
                    ) {
                        ChangeOrigin.NO_LONGER_APPLIED
                    } else {
                        ChangeOrigin.REMOVED_BY_SERVER
                    }
                    Trees.same(mine, change.after) -> ChangeOrigin.YOURS
                    else -> ChangeOrigin.YOURS_CHANGED_BY_SERVER
                }
                DiffEntry(change.path, change.before, change.after, origin, ownership.ownersOf(change.path))
            }
            // A value the manifest sets and the result does not hold: the server will ignore or undo it.
            val ignored = leaves(ObjectChange(ObjectPath.ROOT, null, configuration), keys, noise)
                .filter { mine ->
                    !mine.path.isRoot && !Trees.same(mine.after, Trees.at(result, mine.path)) &&
                        byServer.none { it.path.overlaps(mine.path) }
                }
                .map { mine ->
                    DiffEntry(
                        mine.path,
                        Trees.at(base, mine.path),
                        Trees.at(result, mine.path),
                        ChangeOrigin.YOURS_CHANGED_BY_SERVER,
                        ownership.ownersOf(mine.path),
                    )
                }
            return ObjectDiff(entries + ignored, live != null && startsRollout(kind, live, result))
        }

        /** Whether `pock8s` applied the value at [path] before: one of its owners is the app's apply. */
        private fun appliedByPock8s(ownership: FieldOwnership, path: ObjectPath): Boolean =
            ownership.ownersOf(path).any { it.manager == APP_MANAGER && it.operation == "Apply" && it.subresource == null }

        /**
         * [change] as one change per value where it adds a whole object or list: the fields of an object, the items of a
         * list by its keys or else by position. An empty object or list stays one value; [noise] is left out.
         */
        private fun leaves(change: ObjectChange, keys: ListKeys, noise: Noise): List<ObjectChange> {
            val added = change.after
            if (change.before != null || added == null) return listOf(change)
            val steps: List<Step> = when (added) {
                is FieldNode.Fields -> added.entries.map { Step.Key(it.name) }
                is FieldNode.Items -> keys.at(change.path.field)?.let { Trees.keyedSteps(added, it) }
                    ?: added.values.indices.map { Step.Index(it) }
                else -> return listOf(change)
            }
            if (steps.isEmpty()) return listOf(change)
            return steps.flatMap { step ->
                val path = change.path + step
                val value = Trees.child(added, step)
                if (value == null || noise.covers(path)) emptyList() else leaves(ObjectChange(path, null, value), keys, noise)
            }
        }

        /**
         * Every value that differs from [base] in [other], at the highest path where it differs: a value only one side
         * has is one change, not one per field inside it. Leaves out [noise].
         */
        fun changes(base: FieldNode, other: FieldNode, keys: ListKeys, noise: Noise): List<ObjectChange> =
            mutableListOf<ObjectChange>().also { compare(base, other, ObjectPath.ROOT, keys, noise, it) }

        private fun compare(
            base: FieldNode,
            other: FieldNode,
            path: ObjectPath,
            keys: ListKeys,
            noise: Noise,
            into: MutableList<ObjectChange>,
        ) {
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

        private fun pair(
            before: FieldNode?,
            after: FieldNode?,
            path: ObjectPath,
            keys: ListKeys,
            noise: Noise,
            into: MutableList<ObjectChange>,
        ) {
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

        /**
         * Whether the controller of [kind] replaces the pods of [base] once it is stored as [result]: the pod template
         * differs, and nothing in [result] holds the rollout back (a paused Deployment, the `OnDelete` strategy of a
         * StatefulSet or DaemonSet). A CronJob's template is for the Jobs still to come and a Job's cannot change, so
         * neither has a rollout.
         */
        private fun startsRollout(kind: GroupKind, base: FieldNode.Fields, result: FieldNode.Fields): Boolean {
            if (kind !in ROLLOUT_KINDS || Trees.same(base.at("spec", "template"), result.at("spec", "template"))) return false
            return if (kind == GroupKind.DEPLOYMENT) {
                (result.at("spec", "paused") as? FieldNode.Bool)?.value != true
            } else {
                (result.at("spec", "updateStrategy", "type") as? FieldNode.Text)?.value != ON_DELETE
            }
        }

        private val ROLLOUT_KINDS = setOf(GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET)
        private const val ON_DELETE = "OnDelete"

        /** The field manager of the app's writes. */
        private const val APP_MANAGER = "pock8s"
    }
}
