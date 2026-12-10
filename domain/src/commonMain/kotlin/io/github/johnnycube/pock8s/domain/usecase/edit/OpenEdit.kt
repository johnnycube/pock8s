package io.github.johnnycube.pock8s.domain.usecase.edit

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditBase
import io.github.johnnycube.pock8s.domain.model.EditFactory
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.ClusterSessions

/** What opening an object for editing gave. */
sealed interface EditOpening {
    class Opened(val base: EditBase) : EditOpening {
        override fun toString(): String = "Opened($base)"
    }

    /** The object was cut when it was read; saving it would write the cut (S13). It cannot be edited. */
    data object Truncated : EditOpening

    data class Failed(val failure: KubeFailure) : EditOpening
}

/**
 * Opens an object for the YAML editor (M4-1): the base every later step compares with. Reads only; the draft that
 * follows lives in the screen's memory.
 */
@Inject
class OpenEdit private constructor(private val sessions: ClusterSessions, private val floors: EditFloors) {
    private val factory = EditFactory.create()

    suspend operator fun invoke(cluster: ClusterId, ref: ObjectRef): EditOpening {
        val session = when (val opened = sessions.open(cluster)) {
            is Outcome.Success -> opened.value
            is Outcome.Failure -> return EditOpening.Failed(opened.failure)
        }
        val base = when (val read = session.edits.open(ref, factory)) {
            is Outcome.Success -> read.value
            is Outcome.Failure -> {
                (read.failure as? KubeFailure.Forbidden)?.let { session.accessCache.invalidate(it.namespace) }
                return EditOpening.Failed(read.failure)
            }
        }
        return when {
            base.truncated -> EditOpening.Truncated
            // The port read another object than asked: nothing it says about it may be edited.
            base.ref != ref -> EditOpening.Failed(KubeFailure.Changed(ref))
            // A floor the user set at this version stays: opening again does not drop it.
            else -> EditOpening.Opened(floors.of(base).let { floor -> if (floor > base.minimumTier) base.raisedTo(floor) else base })
        }
    }

    companion object {
        /**
         * For `domain-testing`'s `TestWriteAuthority` only. The constructor is private, so no feature can run this use
         * case on sessions of its own and capture the domain's [io.github.johnnycube.pock8s.domain.model.EditFactory]
         * (M4-1 re-review, N1); the app's graph builds the one instance on its sessions.
         */
        @SecondWriteAuthority
        fun forTests(sessions: ClusterSessions, floors: EditFloors): OpenEdit = OpenEdit(sessions, floors)
    }
}
