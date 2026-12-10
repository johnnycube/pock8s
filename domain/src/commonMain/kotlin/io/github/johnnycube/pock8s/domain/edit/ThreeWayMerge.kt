package io.github.johnnycube.pock8s.domain.edit

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.ListKeys
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectPath.Step

/** Whose value an overlap of a merge keeps. */
enum class MergeSide { THEIRS, MINE }

/**
 * A value both sides changed since the base, in different ways: the same path, or one inside the other (a keyed item
 * counts as its own path, a list without keys as one). [base], [theirs] and [mine] are the values at [path]; null is
 * absent.
 */
data class MergeOverlap(val path: ObjectPath, val base: FieldNode?, val theirs: FieldNode?, val mine: FieldNode?)

/** What [ThreeWayMerge.merge] gives: the merged object, and whether it kept the user's value over theirs anywhere. */
data class MergeResult(val content: FieldNode.Fields, val keptMine: Boolean)

/**
 * The three-way merge of the conflict view (M4-1 design 3.10): the user's changes since the base (Δmine) applied on the
 * object as it is now (theirs). Changes on different values merge by themselves; each overlap keeps the side the user
 * chose, theirs unless the user said otherwise. The merge sends nothing: its result goes back to the editor and needs a
 * new dry run and a new confirmation, like any edit.
 *
 * The noise of [Noise] is left out of both sides' changes, so the merged object carries theirs: their
 * `resourceVersion`, which the next save is based on, their generation and, where the kind has a status subresource,
 * their status.
 */
object ThreeWayMerge {
    /** The values both sides changed differently, outermost first; each overlap is resolved as a whole. */
    fun overlaps(
        base: FieldNode.Fields,
        theirs: FieldNode.Fields,
        mine: FieldNode.Fields,
        keys: ListKeys = ListKeys.NONE,
        statusSubresource: Boolean = false,
    ): List<MergeOverlap> = plan(base, theirs, mine, keys, Noise(statusSubresource)).roots.map { root ->
        MergeOverlap(root, Trees.at(base, root), Trees.at(theirs, root), Trees.at(mine, root))
    }

    /** [theirs] with the user's changes since [base]; [choose] decides each overlap of [overlaps]. */
    fun merge(
        base: FieldNode.Fields,
        theirs: FieldNode.Fields,
        mine: FieldNode.Fields,
        keys: ListKeys = ListKeys.NONE,
        statusSubresource: Boolean = false,
        choose: (ObjectPath) -> MergeSide = { MergeSide.THEIRS },
    ): MergeResult {
        val plan = plan(base, theirs, mine, keys, Noise(statusSubresource))
        var merged: FieldNode = theirs
        for (change in plan.mine) {
            merged = Trees.set(merged, change.path, change.after, before(mine, change.path, keys)) ?: error("planned without a container")
        }
        var keptMine = false
        for (root in plan.roots) {
            if (choose(root) != MergeSide.MINE) continue
            keptMine = true
            merged = Trees.set(merged, root, Trees.at(mine, root), before(mine, root, keys)) ?: error("planned without a container")
        }
        return MergeResult(merged as FieldNode.Fields, keptMine)
    }

    /** The user's changes that apply as they are, and the overlaps that need a choice. */
    private class Plan(val mine: List<ObjectChange>, val roots: List<ObjectPath>)

    private fun plan(base: FieldNode.Fields, theirs: FieldNode.Fields, mine: FieldNode.Fields, keys: ListKeys, noise: Noise): Plan {
        val byThem = ObjectDiff.changes(base, theirs, keys, noise)
        val byMe = ObjectDiff.changes(base, mine, keys, noise)
        val conflicts = mutableListOf<ObjectPath>()
        val settled = mutableSetOf<ObjectPath>()
        for (my in byMe) {
            for (their in byThem.filter { it.path.overlaps(my.path) }) {
                val outer = if (my.path.contains(their.path)) my.path else their.path
                // Both made the same change: theirs already holds mine.
                if (Trees.same(Trees.at(mine, outer), Trees.at(theirs, outer))) settled += my.path else conflicts += outer
            }
        }
        // A change whose container theirs does not hold (theirs changed what holds it) cannot apply alone: the outermost
        // value theirs can take is an overlap too. The diffs above find these already; this keeps the merge total.
        val clean = byMe.filter { change -> change.path !in settled && conflicts.none { it.contains(change.path) } }
        clean.filter { change -> !holds(theirs, change.path) }.forEach { change ->
            conflicts += generateSequence(change.path) { it.parent }.first { holds(theirs, it) }
        }
        val roots = conflicts.distinct().filter { path -> conflicts.none { it != path && it.contains(path) } }
        return Plan(clean.filter { change -> roots.none { it.contains(change.path) } }, roots)
    }

    /** Whether [root] has the container a value at [path] goes into, of the kind the path's last step needs. */
    private fun holds(root: FieldNode, path: ObjectPath): Boolean {
        val container = path.parent?.let { Trees.at(root, it) } ?: return true
        return when (path.steps.last()) {
            is Step.Key -> container is FieldNode.Fields
            is Step.Index, is Step.Item -> container is FieldNode.Items
        }
    }

    /** The steps before [path]'s value in [mine]'s container, nearest first: where a new value goes in theirs. */
    private fun before(mine: FieldNode, path: ObjectPath, keys: ListKeys): List<Step> {
        val parent = path.parent ?: return emptyList()
        val container = Trees.at(mine, parent) ?: return emptyList()
        val siblings = Trees.steps(container, keys.at(parent.field)) ?: return emptyList()
        val at = siblings.indexOf(path.steps.last())
        return if (at <= 0) emptyList() else siblings.subList(0, at).asReversed()
    }
}
