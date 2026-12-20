package io.github.johnnycube.pock8s.domain.usecase.edit

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.edit.MergeOverlap
import io.github.johnnycube.pock8s.domain.edit.MergeSide
import io.github.johnnycube.pock8s.domain.edit.Noise
import io.github.johnnycube.pock8s.domain.edit.ObjectDiff
import io.github.johnnycube.pock8s.domain.edit.ThreeWayMerge
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldOwner
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListKeys
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PreparedEdit
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/** One change of the conflict view: the value at [path] in the base and now, and who owns it now. */
data class ConflictChange(
    val path: ObjectPath,
    val before: FieldNode?,
    val after: FieldNode?,
    val owners: List<FieldOwner> = emptyList(),
    /** For the user's own changes: whether it applies on theirs as it is, outside every overlap. */
    val clean: Boolean = true,
)

/**
 * A stale conflict as the conflict view shows it (M4-1 design 3.10): what others changed since the edit was opened
 * ([theirChanges], with their owners from the fresh `managedFields`), the user's own changes ([myChanges]) and the values
 * both changed differently ([overlaps]). Only [ReadEditConflict] makes one, from the object as it is now ([theirs]);
 * [RebaseEdit] merges on it.
 */
class EditConflict private constructor(
    val mine: PreparedEdit,
    val theirs: EditBase,
    val theirChanges: List<ConflictChange>,
    val myChanges: List<ConflictChange>,
    val overlaps: List<MergeOverlap>,
    internal val keys: ListKeys,
) {
    /** Others changed only status or what the server keeps for itself: the rebase needs no choice. */
    val statusOnly: Boolean get() = theirChanges.isEmpty()

    /** "Overwrite their changes": the user's value on every overlap. T3 once merged. */
    fun keepingMine(): Map<ObjectPath, MergeSide> = overlaps.associate { it.path to MergeSide.MINE }

    override fun toString(): String =
        "EditConflict(${theirs.ref.label}: ${theirChanges.size} theirs, ${myChanges.size} mine, ${overlaps.size} overlaps)"

    internal companion object {
        fun of(
            mine: PreparedEdit,
            theirs: EditBase,
            theirChanges: List<ConflictChange>,
            myChanges: List<ConflictChange>,
            overlaps: List<MergeOverlap>,
            keys: ListKeys,
        ): EditConflict = EditConflict(mine, theirs, theirChanges, myChanges, overlaps, keys)
    }
}

/**
 * Reads the object as it is now after a stale conflict and lays the two sets of changes side by side (M4-1 design 3.10).
 * Reads only; nothing is merged or sent here.
 */
@Inject
class ReadEditConflict private constructor(private val sessions: ClusterSessions) {
    private val factory = EditFactory.create()

    suspend operator fun invoke(cluster: ClusterId, mine: PreparedEdit): Outcome<EditConflict> {
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return opened
        }
        val base = mine.base
        val theirs = when (val read = session.edits.open(base.ref, factory)) {
            is Outcome.Success -> read.value
            is Outcome.Failure -> return read
        }
        // Another object under the same name, or a cut one: there is nothing to rebase on.
        if (theirs.ref != base.ref || theirs.uid != base.uid || theirs.truncated) return Outcome.Failure(KubeFailure.Changed(base.ref))
        val keys = ListKeys(base.listKeys.byList + theirs.listKeys.byList)
        val noise = Noise(base.statusSubresource || theirs.statusSubresource)
        val overlaps = ThreeWayMerge.overlaps(base.content, theirs.content, mine.content, keys, noise.statusSubresource)
        val byThem = ObjectDiff.changes(base.content, theirs.content, keys, noise)
            .map { ConflictChange(it.path, it.before, it.after, theirs.ownership.ownersOf(it.path)) }
        val byMe = ObjectDiff.changes(base.content, mine.content, keys, noise)
            .map { change ->
                ConflictChange(change.path, change.before, change.after, clean = overlaps.none { it.path.overlaps(change.path) })
            }
        return Outcome.Success(EditConflict.of(mine, theirs, byThem, byMe, overlaps, keys))
    }

    companion object {
        /**
         * For `domain-testing`'s `TestWriteAuthority` only. The constructor is private, so no feature can run this use
         * case on sessions of its own and capture the domain's [io.github.johnnycube.pock8s.domain.model.EditFactory]
         * (M4-1 re-review, N1); the app's graph builds the one instance on its sessions.
         */
        @SecondWriteAuthority
        fun forTests(sessions: ClusterSessions): ReadEditConflict = ReadEditConflict(sessions)
    }
}
