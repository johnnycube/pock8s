package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FieldManagerConflict
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestConflict
import io.github.johnnycube.pock8s.domain.usecase.manifest.ManifestPreview
import io.github.johnnycube.pock8s.feature.detail.edit.DiffModel
import io.github.johnnycube.pock8s.feature.detail.edit.DiffView
import io.github.johnnycube.pock8s.feature.detail.edit.EditMessage
import io.github.johnnycube.pock8s.feature.detail.edit.LocatedCause
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealModel
import io.github.johnnycube.pock8s.ui.input.TextRefusal

data class ApplyArgs(val cluster: ClusterId, val namespace: String?)

/**
 * What the apply screen shows. The manifest's text is not in it: the text is in the editor, which the ViewModel holds
 * in memory only. Names, namespaces and problem paths are text of the manifest and drawn as untrusted text; [toString]
 * carries counts only, so a state in a log or a test failure never quotes the manifest.
 */
@Immutable
data class ApplyState(
    val step: ApplyStep = ApplyStep.Start,
    /** The cluster as the target strip shows it; null until its profile is read. */
    val target: ApplyTarget? = null,
    /** The namespace for objects that name none; null when there is none (the list showed all namespaces). */
    val defaultNamespace: String? = null,
    /** The objects of the text, in its order; empty before a text entered and when the text as a whole has problems. */
    val objects: List<ManifestObject> = emptyList(),
    /** Problems of the text as a whole (too large, not YAML): no object to list, the text stays editable. */
    val textProblems: List<ManifestProblem> = emptyList(),
    /** Whether [objects] and the problems are the reading of the text as it stands, or still to come. */
    val reading: Reading = Reading.NONE,
    /** Why the last read failed, when [reading] is [Reading.FAILED]: the text stays, Try again reads it again. */
    val readFailure: KubeFailure? = null,
    /** The object on screen, by its place in [objects]. */
    val selected: Int? = null,
    /** The server's fields "Remove the server's fields" could not take out, at their places, for the user to remove. */
    val unplaced: List<ManifestProblem> = emptyList(),
    /** How many runs of lines the last removal took out; the editor marks their places until the next change. */
    val removedRuns: Int = 0,
    val notice: ApplyNotice? = null,
    /** How many values of Secrets the text's seal holds; none without a Secret. */
    val sealedCount: Int = 0,
    /** The lock dropped the sealed values: the screen says to paste or open the manifest again. */
    val sealDropped: Boolean = false,
    /**
     * "Clear the clipboard", offered once after a paste whose text held Secret values, or one refused that may hold some
     * ([clipboardRefused]), never unasked; gone when the clipboard changed or the app was in the background.
     */
    val offerClearClipboard: Boolean = false,
    /** The offer follows a paste that was not taken: the clipboard holds the text as it was pasted. */
    val clipboardRefused: Boolean = false,
    /** A picked file is being read: a slow provider shows, and Open file waits for it. */
    val readingFile: Boolean = false,
    /** The reveal of the selected Secret's sealed values; closed without one. Never saved. */
    val reveal: RevealModel = RevealModel(),
    /** The namespace picker is open. */
    val choosingNamespace: Boolean = false,
    /** The namespaces the picker offers, as the dock's picker gets them; null until the picker opened. */
    val namespaces: NamespaceChoices? = null,
    /** The object list as a sheet (compact) or the strip open (medium); a plain UI choice, kept in saved state. */
    val listOpen: Boolean = false,
    /** Leaving would drop the text: the screen asks first. */
    val confirmingLeave: Boolean = false,
    /** Replacing would drop the text: the screen asks first, and the confirmation reads [ReplaceSource]. */
    val confirmingReplace: ReplaceSource? = null,
    /** How a review shows its diff: the one saved choice of the review, as on the edit screen. */
    val diffView: DiffView = DiffView.LIST,
    /** How the last review or apply of one object ended, shown above the editor while that object is selected. */
    val outcome: ObjectOutcome? = null,
    /**
     * Why a confirmed apply was not sent, over the same review, which confirms again while its receipt holds: the edit
     * screen's words (a lapse, a closed window, a confirmation that ran out or no longer fits).
     */
    val message: EditMessage? = null,
    /** How many checks and applies began: what follows one is a new step, also where it ended before the screen drew it. */
    val attempt: Int = 0,
    /** How often the window's prompt failed over a review, as on the edit screen: the same [message] again is heard again. */
    val prompts: Int = 0,
    /**
     * A change of the text ended the last check (typing, undo or redo, or pock8s took a typed Secret value out of it): the focus
     * stays where it is. An empty document has the focus from the start, to type into.
     */
    val fromField: Boolean = false,
) {
    /** "Remove the server's fields" is offered: a server's field stands in the text, per the reading of it as it is. */
    val serverFieldsFound: Boolean
        get() = reading == Reading.CURRENT &&
            objects.any { it.problems.any { problem -> problem.kind == ManifestProblem.Kind.SERVER_FIELD } }

    /** The editor and the object list are on screen, or a review of one of the objects. */
    val inObjects: Boolean get() = step != ApplyStep.Start && step != ApplyStep.NotStored

    /** The object the screen is busy with: its review, its window, its conflict, its apply; null in the editor. */
    val reviewing: Int? get() = step.index

    /**
     * "Review" is offered for the selected object: the text is read as it stands, the object names its kind and name and
     * has no blocking problem, and the screen is in the editor.
     */
    val canReview: Boolean
        get() {
            if (step != ApplyStep.Objects || reading != Reading.CURRENT || textProblems.any { it.kind.blocking }) return false
            val current = selected?.let { objects.getOrNull(it) } ?: return false
            return current.kind != null && current.name != null && current.status !is ObjectStatus.Problems
        }

    override fun toString(): String =
        "ApplyState(step=$step, objects=${objects.size}, textProblems=${textProblems.size}, reading=$reading, selected=$selected, " +
            "unplaced=${unplaced.size}, notice=$notice, outcome=$outcome, message=$message)"
}

/** The cluster an apply goes to, as the target strip names it: its environment's colour and its code. */
@Immutable
data class ApplyTarget(val code: String, val name: String, val environment: Environment)

/**
 * Where the screen is: [Start], [NotStored] and [Objects]; then, for one object at a time ([index] in
 * [ApplyState.objects]), its check and dry run, the write window's question, its review, a field-manager conflict, its
 * apply and an unknown outcome. The object list and its statuses stay in [ApplyState], so the list stays in view during
 * a review. A step that holds a preview or a conflict names counts only in its `toString`.
 */
@Immutable
sealed interface ApplyStep {
    /** The object this step is about; null for the steps before any review. */
    val index: Int? get() = null

    /** Paste, Open file or Start empty. */
    data object Start : ApplyStep

    /** The process died with a manifest open: its text was never stored. The three buttons again. */
    data object NotStored : ApplyStep

    /** The text in the editor, its objects and their problems. */
    data object Objects : ApplyStep

    /** Checking the object and asking the server for its dry run. */
    data class Checking(override val index: Int) : ApplyStep

    /** The dry run needs the cluster's write window; the text is untouched. */
    data class NeedsWindow(override val index: Int) : ApplyStep

    /**
     * The diff of the object's latest dry run and the confirmation of exactly it ([ManifestPreview.Ready.receipt]).
     * [hints] are the schema's advice that did not stop the dry run. [windowClosed] when the window closed before the
     * confirmation: open it, and the same receipt confirms while it holds.
     */
    class Review(
        override val index: Int,
        val preview: ManifestPreview.Ready,
        val diff: DiffModel,
        val hints: List<ManifestProblem> = emptyList(),
        val windowClosed: Boolean = false,
    ) : ApplyStep {
        fun closed(closed: Boolean): Review = Review(index, preview, diff, hints, closed)

        // Counts and the tier only: the preview names the object, and a typed confirmation's friction holds its name.
        override fun toString(): String =
            "Review(#$index, ${preview.diff.entries.size} changes, ${preview.tier}${if (preview.forced) ", forced" else ""}, windowClosed=$windowClosed)"
    }

    /**
     * Other managers own fields the object sets: leave them to their owners, take them over (a forced dry run, T3, as
     * its own step) or go back to the editor. [leaving] while the fields are taken out of the text.
     */
    class Conflict(override val index: Int, val conflict: ManifestConflict, val leaving: Boolean = false) : ApplyStep {
        val owned: List<FieldManagerConflict> get() = conflict.owned

        override fun toString(): String = "Conflict(#$index, ${conflict.owned.size} fields, leaving=$leaving)"
    }

    /** The confirmed apply is on its way. */
    data class Applying(override val index: Int) : ApplyStep

    /** The apply went out and no answer came back: check the object; never sent again by itself. */
    data class Unknown(override val index: Int) : ApplyStep
}

/**
 * How the last review or apply of the object at [index] ended, when it did not end in a review: [kind] says which,
 * [failure], [causes] and [problems] carry a refusal's reasons, [rejected] the guard's, [atApply] whether the apply was
 * refused rather than its dry run, [namespaceDocument] the document of the text that makes a missing namespace, and
 * [unplacedFields] the fields "Leave those fields to their owners" could not find in the text. The reasons are the
 * cluster's text: drawn as untrusted text, and out of [toString].
 */
@Immutable
class ObjectOutcome(
    val index: Int,
    val kind: Kind,
    val failure: KubeFailure? = null,
    val causes: List<LocatedCause> = emptyList(),
    val problems: List<ManifestProblem> = emptyList(),
    val rejected: String? = null,
    val atApply: Boolean = false,
    val namespaceDocument: Int? = null,
    val unplacedFields: List<FieldManagerConflict> = emptyList(),
) {
    enum class Kind {
        /** Applied; [APPLIED_APPEARED] over an object someone created since the preview; [APPLIED_PENDING] marked for deletion. */
        APPLIED,
        APPLIED_APPEARED,
        APPLIED_PENDING,

        /** The dry run changes nothing the user can see: no apply is offered. */
        NO_CHANGE,

        /** The object changed since the preview (a stale 409): preview again. */
        STALE,

        /** The object did not exist at the preview and does now: preview again. */
        EXISTS_NOW,

        /** A 409 that names no field: no force; preview again. */
        UNLISTED,

        /** The dry run did not finish: nothing was changed, try again. */
        NOT_FINISHED,

        /** The receipt is void (the app locked or went to the background): review again. */
        DRY_RUN_AGAIN,

        /** The cluster answers from another server now: nothing was sent, review again. */
        SERVER_CHANGED,

        /** The server cannot apply this way: nothing was sent. */
        NOT_SENT_UNSUPPORTED,

        /** The write window did not open: nothing was sent. */
        WINDOW_NOT_OPENED,

        /** The server refused: [failure], with [causes] where it named fields. */
        REFUSED,

        /** The document cannot be applied as it stands: [problems]. */
        INVALID,

        /** pock8s does not send it: [rejected]. */
        REJECTED,

        /** The channel could not read the object to check it is still new: it needs `get` on the kind ([failure]). */
        NEEDS_GET,

        /** The gateway could not read the object to draw the diff: it needs `get` on the kind to show it. */
        NEEDS_GET_TO_SHOW,

        /** The namespace does not exist yet, and [namespaceDocument] of this manifest makes it: apply that one first. */
        NAMESPACE_MISSING,

        /** The conflict's fields were taken out of the text: review again; [unplacedFields] are to be removed by hand. */
        FIELDS_LEFT,

        /** The conflict's fields could not be taken out: the text is as it was. */
        LEAVE_FAILED,

        /** The apply went out and no answer came back: its words stay above the text after Back. */
        UNKNOWN,
    }

    /** Whether "Preview again" follows the words: the object or its receipt changed, and a new dry run is the way on. */
    val previewAgain: Boolean
        get() = kind in
            setOf(Kind.STALE, Kind.EXISTS_NOW, Kind.UNLISTED, Kind.NOT_FINISHED, Kind.DRY_RUN_AGAIN, Kind.SERVER_CHANGED, Kind.FIELDS_LEFT)

    override fun toString(): String =
        "ObjectOutcome(#$index, $kind, ${causes.size} causes, ${problems.size} problems, ${unplacedFields.size} unplaced" +
            "${if (atApply) ", at apply" else ""})"
}

/** Where a replacing text comes from (the Objects step's menu). */
enum class ReplaceSource { CLIPBOARD, FILE }

/** Whether the objects and problems on screen are the text's as it stands. */
enum class Reading {
    /** No text yet. */
    NONE,

    /** The text changed, or a read runs: every object says "not previewed" and no problem is shown as current. */
    PENDING,
    CURRENT,
    FAILED,
}

/**
 * One object of the manifest, as the list shows it: kind, name, namespace and status. [namespace] is the one the apply
 * uses: the manifest's, or the default's when it names none ([fromDefault]); [otherThanDefault] when the manifest names
 * another namespace than the default. Null for a cluster-scoped kind and for a document that names no object. [lines]
 * are the document's in the whole text, from 1.
 */
@Immutable
data class ManifestObject(
    val index: Int,
    val kind: String?,
    val name: String?,
    val namespace: String?,
    val fromDefault: Boolean,
    val otherThanDefault: Boolean,
    val lines: IntRange,
    val status: ObjectStatus,
    val problems: List<ManifestProblem>,
    /** The values of this Secret sealed at entry that can be shown after a verification, in the order of the text. */
    val sealedValues: List<SealedRow> = emptyList(),
) {
    override fun toString(): String = "ManifestObject(#$index, lines $lines, $status, ${problems.size} problems)"
}

/**
 * One sealed value of a Secret, as its line in "Sealed values" draws it: where it stands ([path], [key], the manifest's
 * own text, drawn as untrusted text) and how long it is as written, as a mask says. Never the value.
 */
@Immutable
data class SealedRow(val path: ObjectPath, val key: String, val length: Int?)

/**
 * The status of one object, each drawn with an icon and a word, never by colour alone. The reading sets [Problems] and
 * [NotPreviewed]; the review and the apply set the others, and they hold for the object's text as it was reviewed: a
 * change of that document makes it "not previewed" again.
 */
@Immutable
sealed interface ObjectStatus {
    data class Problems(val count: Int) : ObjectStatus

    /** Not previewed yet: read without a problem, and no dry run has looked at it. */
    data object NotPreviewed : ObjectStatus

    data object New : ObjectStatus

    data class Changes(val count: Int) : ObjectStatus

    data object NoChange : ObjectStatus

    data object Applied : ObjectStatus

    data object Conflict : ObjectStatus

    data object Failed : ObjectStatus

    /** The apply went out and no answer came back: neither applied nor failed; the user checks the object. */
    data object Unknown : ObjectStatus
}

/** A one-line notice above the editor or the start, about the last thing the user did. */
@Immutable
sealed interface ApplyNotice {
    /** Paste found no text on the clipboard: a notice, not an error. */
    data object ClipboardEmpty : ApplyNotice

    /** The pasted or opened text broke a rule; it never reached the editor. */
    data class Refused(val reason: TextRefusal) : ApplyNotice

    data object FileUnreadable : ApplyNotice

    data object FileUnavailable : ApplyNotice

    /** The app that holds the file did not deliver it within 30 seconds. */
    data object FileTimedOut : ApplyNotice

    /** Earlier files whose apps never answered still hold every read; closing pock8s ends them, or the user pastes. */
    data object FileBusy : ApplyNotice

    /** pock8s locked while the file was read; what was read is dropped, and the user opens it again. */
    data object FileInterrupted : ApplyNotice

    /** "Remove the server's fields" took [runs] runs of lines out; undo brings them back. */
    data class ServerFieldsRemoved(val runs: Int) : ApplyNotice

    /** The removal could not be done: the text is as it was. */
    data class RemoveFailed(val failure: KubeFailure) : ApplyNotice

    /** The text held a Secret value the app cannot seal; it never reached the editor. */
    data class NotSealable(val problem: ManifestProblem) : ApplyNotice

    /** The text could not be sealed (the cluster's session did not open); it never reached the editor. */
    data class SealFailed(val failure: KubeFailure) : ApplyNotice

    /**
     * A [SealFailed] after a pin, a login or a consent renewed the cluster (not a lock, an unlock or changed connection
     * settings, after which the failure may stand): the text was not taken then and is not taken now, so the user
     * pastes or opens it again. Its way to the trust or login screen would open a screen already done with.
     */
    data object PasteAgain : ApplyNotice

    /** A character typed into a Secret's value was taken out again: values come in by paste or file. */
    data object ValueTyped : ApplyNotice

    /** A paste into the editor was not taken: the text changed while its values were sealed. */
    data object PasteOvertaken : ApplyNotice

    /** A shown sealed value was copied, marked sensitive: when the clipboard clears it, as after a Secret's Copy. */
    data object ValueCopied : ApplyNotice

    /** The system refused the copy of a shown sealed value (too large); the clipboard is as it was. */
    data object ValueNotCopied : ApplyNotice
}
