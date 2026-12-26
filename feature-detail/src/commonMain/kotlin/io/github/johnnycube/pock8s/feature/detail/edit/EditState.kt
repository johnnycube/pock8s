package io.github.johnnycube.pock8s.feature.detail.edit

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.edit.DiffLine
import io.github.johnnycube.pock8s.domain.edit.EditNotice
import io.github.johnnycube.pock8s.domain.edit.MergeSide
import io.github.johnnycube.pock8s.domain.edit.SideBySide
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.EditProblem
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.InvalidCause
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.usecase.edit.EditConflict
import io.github.johnnycube.pock8s.domain.usecase.edit.EditPreview
import io.github.johnnycube.pock8s.ui.guard.WriteTarget

data class EditArgs(val cluster: ClusterId, val ref: ObjectRef)

/** How the dry run's diff is drawn; the one choice of the screen kept in saved state. */
enum class DiffView { LIST, UNIFIED, SIDE_BY_SIDE }

/**
 * What the edit screen shows. Every text in it that came from the cluster (paths, values, warnings, causes, managers)
 * is drawn as untrusted text. No Secret value is in it: masked values are their length and fingerprint, and the draft
 * itself is in the editor, which the ViewModel holds in memory only.
 */
@Immutable
data class EditState(
    val ref: ObjectRef,
    val step: EditStep = EditStep.Opening,
    /** Who else writes the object: a controller, a GitOps tool, `kubectl apply`. Said above the editor, no friction. */
    val notices: List<EditNotice> = emptyList(),
    /** The cluster and object as the confirmation names them; null until the cluster's profile is read. */
    val target: WriteTarget? = null,
    /** Whether the draft differs from the object as opened. */
    val dirty: Boolean = false,
    val diffView: DiffView = DiffView.LIST,
    val message: EditMessage? = null,
    /** Leaving would drop a changed draft: the screen asks first. */
    val confirmingDiscard: Boolean = false,
    /** How often the object was opened, checked or saved: what follows one is a new step, also where it ended before the screen drew it. */
    val attempt: Int = 0,
    /**
     * How often the window's prompt failed. It begins no step, so the reader stays where it is, but the same [message]
     * again is heard again.
     */
    val prompts: Int = 0,
)

/** A one-line notice above the editor or the diff, about the last step. */
enum class EditMessage {
    UNCHANGED,
    NOT_FINISHED,
    SERVER_CHANGED,

    /** The object changed and the edit keeps masked values: no conflict view, the draft is kept. */
    STALE_AT_PREPARE,
    LAPSED,

    /** [LAPSED] after the check had let an earlier attempt go: "Nothing more was sent" (WriteResult.LapsedAfterAttempt). */
    LAPSED_AFTER_ATTEMPT,

    /** Not sent, each with its reason ("pock8s refused to send it" said too little). */
    NOT_SENT_EXPIRED,
    NOT_SENT_LOCKED,
    NOT_SENT_MISMATCH,
    NOT_SENT_RISK_CHANGED,
    NOT_SENT_STALE,
    NOT_SENT_UNSUPPORTED,
    DRY_RUN_AGAIN,
    WINDOW_CLOSED,
    WINDOW_NOT_OPENED,
    REBASED,
    REBASED_MINE,
    REBASE_FAILED,
}

@Immutable
sealed interface EditStep {
    data object Opening : EditStep

    /** The object could not be opened; [truncated] when it was cut and so cannot be edited at all. */
    data class OpenFailed(val failure: KubeFailure?, val truncated: Boolean = false) : EditStep

    /** The process died while editing: the draft was never stored, so it is gone. */
    data object DraftGone : EditStep

    /**
     * The editor. [problems] are those of the last check, with their lines; [causes] the server's per field (422, or
     * those of a webhook's refusal, under it); [owners] the field managers of a conflict pock8s does not force (none
     * listed: [ownersUnlisted]); [refusal] another refusal, of the dry run or, [atSave], of the save itself: a webhook's
     * or a policy's whole, and a 422 that named no field, so a refusal never leaves the user without a word; [rejected]
     * the guard's reason. [fromField] when a change of the text ended a check (typing, undo or redo): the focus stays where it is.
     */
    data class Editing(
        val problems: List<EditProblem> = emptyList(),
        val causes: List<LocatedCause> = emptyList(),
        val owners: List<FieldManagerConflict> = emptyList(),
        val ownersUnlisted: Boolean = false,
        val refusal: KubeFailure? = null,
        val rejected: String? = null,
        val atSave: Boolean = false,
        val fromField: Boolean = false,
    ) : EditStep

    /** Checking the text and asking for the dry run. */
    data object Checking : EditStep

    /** The dry run needs the cluster's write window; the draft is untouched. */
    data object NeedsWindow : EditStep

    /**
     * The diff of the latest dry run, and the confirmation of exactly it. [hints] are the schema's advice that did not
     * stop the dry run. [windowClosed] when the window closed before the confirmation: open it, and the same receipt
     * confirms while it holds.
     */
    data class Review(
        val preview: EditPreview.Ready,
        val diff: DiffModel,
        val hints: List<EditProblem> = emptyList(),
        val windowClosed: Boolean = false,
    ) : EditStep

    data object Saving : EditStep

    /** Saved. [differences]: values the server stored otherwise than the dry run showed (a webhook since). */
    data class Saved(val differences: Int, val pending: Boolean) : EditStep

    /** The object changed since it was opened (409): theirs, mine and the overlaps, with the user's choice per overlap. */
    data class Conflict(
        val conflict: EditConflict,
        val choices: Map<ObjectPath, MergeSide>,
        val rebasing: Boolean = false,
        /** A masked value changed on both sides: no rebase; start again from the current version. */
        val maskedChanged: List<ObjectPath> = emptyList(),
    ) : EditStep

    /** The save went out and no answer came back: check the object; never sent again by itself. */
    data object Unknown : EditStep
}

/** A cause of a 422, with the line of its field in the draft where it can be found. */
@Immutable
data class LocatedCause(val cause: InvalidCause, val line: Int?)

/** The dry run's diff in its three forms: the change list is the preview's, the lines are computed off the main thread. */
@Immutable
data class DiffModel(val lines: List<DiffLine>, val sideBySide: List<SideBySide>, val truncated: Int)
