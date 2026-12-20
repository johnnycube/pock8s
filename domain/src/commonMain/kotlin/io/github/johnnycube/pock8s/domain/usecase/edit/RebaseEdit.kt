package io.github.johnnycube.pock8s.domain.usecase.edit

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.edit.MergeSide
import io.github.johnnycube.pock8s.domain.edit.ThreeWayMerge
import io.github.johnnycube.pock8s.domain.edit.Trees
import io.github.johnnycube.pock8s.domain.guard.RiskTier
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/** What a rebase gave. */
sealed interface RebaseOutcome {
    /**
     * The editor reopens with [text] on [base], the object as it is now: its `resourceVersion` and its tokens. Nothing
     * was sent; a new dry run, diff and confirmation follow. [base] is T3 at least when the user kept a value of their own
     * over a change of someone else's ([keptMine]).
     */
    class Rebased(val base: EditBase, val text: String, val keptMine: Boolean) : RebaseOutcome {
        override fun toString(): String = "Rebased($base, keptMine=$keptMine)"
    }

    /**
     * The merge would keep a masked value that the object no longer holds as it was, at [paths]: its value could only
     * come from an older version, which is never written back (S6). Choose theirs there, or edit again.
     */
    data class MaskedValueChanged(val paths: List<ObjectPath>) : RebaseOutcome

    data class Failed(val failure: KubeFailure) : RebaseOutcome
}

/**
 * Rebases an edit after a stale conflict (M4-1 design 3.10): the user's changes applied on the object as it is now, each
 * overlap resolved as [choices] say, theirs by default. The merge goes back to the editor; it is never sent by itself.
 * Keeping the user's value on any overlap overwrites someone else's change, so the edit's floor rises to T3, and the
 * object's name is typed after the new dry run.
 */
@Inject
class RebaseEdit private constructor(private val sessions: ClusterSessions, private val floors: EditFloors) {
    suspend operator fun invoke(
        cluster: ClusterId,
        conflict: EditConflict,
        choices: Map<ObjectPath, MergeSide> = emptyMap(),
    ): RebaseOutcome {
        val base = conflict.mine.base
        val theirs = conflict.theirs
        val merged = ThreeWayMerge.merge(
            base.content,
            theirs.content,
            conflict.mine.content,
            conflict.keys,
            base.statusSubresource || theirs.statusSubresource,
        ) { path -> choices[path] ?: MergeSide.THEIRS }
        val foreign = Trees.masked(merged.content).filter { (path, value) ->
            val now = Trees.at(theirs.content, path) as? FieldNode.Masked
            value.fingerprint == null || now?.fingerprint != value.fingerprint
        }
        if (foreign.isNotEmpty()) return RebaseOutcome.MaskedValueChanged(foreign.map { it.first })
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return RebaseOutcome.Failed(opened.failure)
        }
        val text = when (val rendered = session.edits.render(theirs, merged.content)) {
            is Outcome.Success -> rendered.value
            is Outcome.Failure -> return RebaseOutcome.Failed(rendered.failure)
        }
        val floor = maxOf(floors.of(base), if (merged.keptMine) RiskTier.T3_DESTRUCTIVE_WIDE else RiskTier.T0_READ)
        // Kept for the object at their version, so a base opened again at it gets the floor too (review L1).
        floors.raise(theirs, floor)
        return RebaseOutcome.Rebased(theirs.raisedTo(floor), text, merged.keptMine)
    }

    companion object {
        /**
         * For `domain-testing`'s `TestWriteAuthority` only. The constructor is private, so no feature can run this use
         * case on sessions of its own and capture the domain's [io.github.johnnycube.pock8s.domain.model.EditFactory]
         * (M4-1 re-review, N1); the app's graph builds the one instance on its sessions.
         */
        @SecondWriteAuthority
        fun forTests(sessions: ClusterSessions, floors: EditFloors): RebaseEdit = RebaseEdit(sessions, floors)
    }
}
