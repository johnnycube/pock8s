package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.ui.input.TextRefusal

data class ApplyArgs(val cluster: ClusterId, val namespace: String?)

/**
 * What the apply screen shows (M4-8 design 2.3). The manifest's text is not in it: the text is in the editor, which the
 * ViewModel holds in memory only. Names, namespaces and problem paths are text of the manifest and drawn as
 * untrusted text; [toString] carries counts only, so a state in a log or a test failure never quotes the manifest.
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
) {
    /** "Remove the server's fields" is offered: a server's field stands in the text, per the reading of it as it is. */
    val serverFieldsFound: Boolean
        get() = reading == Reading.CURRENT && objects.any { it.problems.any { problem -> problem.kind == ManifestProblem.Kind.SERVER_FIELD } }

    override fun toString(): String =
        "ApplyState(step=$step, objects=${objects.size}, textProblems=${textProblems.size}, reading=$reading, selected=$selected, " +
            "unplaced=${unplaced.size}, notice=$notice)"
}

/** The cluster an apply goes to, as the target strip names it: its environment's colour and its code. */
@Immutable
data class ApplyTarget(val code: String, val name: String, val environment: Environment)

/**
 * Where the screen is. This step builds [Start], [NotStored] and [Objects]; the review of one object, its outcome and a
 * field-manager conflict are steps of their own beside [Objects] (A4b), with the object list and its statuses kept in
 * [ApplyState], so the list stays in view during a review.
 */
@Immutable
sealed interface ApplyStep {
    /** Paste, Open file or Start empty. */
    data object Start : ApplyStep

    /** The process died with a manifest open: its text was never stored. The three buttons again. */
    data object NotStored : ApplyStep

    /** The text in the editor, its objects and their problems. */
    data object Objects : ApplyStep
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
 * another namespace than the default (design 3.4). Null for a cluster-scoped kind and for a document that names no
 * object. [lines] are the document's in the whole text, from 1.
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
) {
    override fun toString(): String = "ManifestObject(#$index, lines $lines, $status, ${problems.size} problems)"
}

/**
 * The status of one object, each drawn with an icon and a word, never by colour alone (design 2.3). This step sets
 * [Problems] and [NotPreviewed]; the review and the apply (A4b) set the others.
 */
@Immutable
sealed interface ObjectStatus {
    data class Problems(val count: Int) : ObjectStatus

    /** Not previewed yet: read without a problem, and no dry run has looked at it (the review, A4b). */
    data object NotPreviewed : ObjectStatus

    data object New : ObjectStatus

    data class Changes(val count: Int) : ObjectStatus

    data object NoChange : ObjectStatus

    data object Applied : ObjectStatus

    data object Conflict : ObjectStatus

    data object Failed : ObjectStatus

    data object Skipped : ObjectStatus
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

    /** "Remove the server's fields" took [runs] runs of lines out; undo brings them back. */
    data class ServerFieldsRemoved(val runs: Int) : ApplyNotice

    /** The removal could not be done: the text is as it was. */
    data class RemoveFailed(val failure: KubeFailure) : ApplyNotice
}
