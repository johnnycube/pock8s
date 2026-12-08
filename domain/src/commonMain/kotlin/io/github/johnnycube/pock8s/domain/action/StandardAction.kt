package io.github.johnnycube.pock8s.domain.action

import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.MetadataField
import io.github.johnnycube.pock8s.domain.guard.Propagation
import io.github.johnnycube.pock8s.domain.guard.StandardActions
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KeyProblem
import io.github.johnnycube.pock8s.domain.model.LabelSyntax
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions

/**
 * The standard actions of the action sheet and the detail (spec, "The standard actions"), in the order the sheet lists
 * them: reversible ones first, delete last. Each ends in one [ActionVerb] of the guard.
 */
enum class StandardAction(val verb: ActionVerb) {
    SCALE(ActionVerb.SCALE),
    RESTART(ActionVerb.RESTART),
    PAUSE_ROLLOUT(ActionVerb.PAUSE_ROLLOUT),
    RESUME_ROLLOUT(ActionVerb.RESUME_ROLLOUT),
    UNDO_ROLLOUT(ActionVerb.UNDO_ROLLOUT),
    CORDON(ActionVerb.CORDON),
    UNCORDON(ActionVerb.UNCORDON),
    SUSPEND(ActionVerb.SUSPEND),
    RESUME(ActionVerb.RESUME),
    RUN_NOW(ActionVerb.RUN_NOW),
    EDIT_LABELS(ActionVerb.LABEL),
    EDIT_ANNOTATIONS(ActionVerb.ANNOTATE),
    DELETE(ActionVerb.DELETE),
    ;

    /** What the user has to say before it can be planned; the rest need nothing but the object. */
    val needsInput: Boolean get() = this in setOf(SCALE, UNDO_ROLLOUT, EDIT_LABELS, EDIT_ANNOTATIONS, DELETE)
}

/** What the user said for an action that needs it ([StandardAction.needsInput]). */
sealed interface ActionInput {
    data object None : ActionInput

    data class Replicas(val count: Int) : ActionInput

    data class Revision(val revision: Long) : ActionInput

    /** One change per line, as kubectl spells them: `key=value` sets, `key-` removes. */
    data class MetadataLines(val text: String) : ActionInput {
        override fun toString(): String = "MetadataLines(${text.length} chars)"
    }

    data class DeleteWith(val propagation: Propagation) : ActionInput
}

/** One action as the sheet and the detail offer it, with the permission it needs from [ActionPermissions]. */
data class OfferedAction(val action: StandardAction, val permission: AccessQuery)

/**
 * Which standard actions an object offers. [detail] is the object as last read, when the screen has it: it tells cordon
 * from uncordon, suspend from resume and pause from resume. Without it both of each pair are offered, and the action
 * reads the object again before it plans anyway. Labels, annotations and delete are offered on every kind, as the
 * generic tier promises; a kind that does not serve the verb answers so when it is sent.
 */
object OfferedActions {
    private val restartable = setOf(GroupKind.DEPLOYMENT, GroupKind.STATEFUL_SET, GroupKind.DAEMON_SET)

    fun of(type: ResourceType, name: String, detail: ObjectDetail? = null): List<OfferedAction> {
        val kind = type.groupKind
        val actions = buildList {
            if (type.hasScale) add(StandardAction.SCALE)
            if (kind in restartable) add(StandardAction.RESTART)
            if (kind == GroupKind.DEPLOYMENT) {
                addAll(toggle(detail, PAUSED, StandardAction.RESUME_ROLLOUT, StandardAction.PAUSE_ROLLOUT))
                add(StandardAction.UNDO_ROLLOUT)
            }
            if (kind == GroupKind.NODE) addAll(toggle(detail, UNSCHEDULABLE, StandardAction.UNCORDON, StandardAction.CORDON))
            if (kind == GroupKind.CRON_JOB) {
                addAll(toggle(detail, SUSPEND, StandardAction.RESUME, StandardAction.SUSPEND))
                add(StandardAction.RUN_NOW)
            }
            add(StandardAction.EDIT_LABELS)
            add(StandardAction.EDIT_ANNOTATIONS)
            add(StandardAction.DELETE)
        }
        return actions.map { OfferedAction(it, ActionPermissions.of(it.verb, type, name)) }
    }

    /** [whenOn] when the field [path] is true, [whenOff] when it is not; both when nobody read the object. */
    private fun toggle(detail: ObjectDetail?, path: List<String>, whenOn: StandardAction, whenOff: StandardAction): List<StandardAction> =
        when (detail) {
            null -> listOf(whenOff, whenOn)
            else -> listOf(if (isOn(detail, path)) whenOn else whenOff)
        }

    internal fun isOn(detail: ObjectDetail, path: List<String>): Boolean =
        (detail.content.at(*path.toTypedArray()) as? FieldNode.Bool)?.value == true

    internal val PAUSED = listOf("spec", "paused")
    internal val UNSCHEDULABLE = listOf("spec", "unschedulable")
    internal val SUSPEND = listOf("spec", "suspend")
}

/** A metadata edit as typed, read into what it sets and removes, or the first line that is not one. */
sealed interface MetadataEdit {
    data class Parsed(val set: Map<String, String>, val remove: Set<String>) : MetadataEdit

    /** [line] counts from 1. */
    data class Refused(val line: Int, val problem: Problem) : MetadataEdit

    enum class Problem {
        /** No line holds a change. */
        EMPTY,

        /** Neither `key=value` nor `key-`. */
        NOT_A_CHANGE,

        /** The key is not a qualified name. [keyProblem] of [Refused] says more when the screen wants it. */
        KEY,

        /** A label value longer than 63 characters or outside the label syntax. */
        LABEL_VALUE,

        /** The same key twice. */
        DUPLICATE,

        /** The last-applied configuration, which the app masks: not edited here. */
        MASKED,

        /** More than [StandardActions.MAX_ANNOTATION_EDIT_CHARS] characters in all. */
        TOO_LONG,
    }

    companion object {
        /**
         * Reads [text] for [field]. Each line is trimmed at both ends; blank lines are skipped. An annotation value is the
         * rest of its line after the first `=`, as typed; a label value is checked against the label syntax.
         */
        fun parse(text: String, field: MetadataField): MetadataEdit {
            if (text.length > StandardActions.MAX_ANNOTATION_EDIT_CHARS) return Refused(1, Problem.TOO_LONG)
            val set = linkedMapOf<String, String>()
            val remove = linkedSetOf<String>()
            text.lines().forEachIndexed { index, raw ->
                val line = raw.trim()
                if (line.isEmpty()) return@forEachIndexed
                val number = index + 1
                val equals = line.indexOf('=')
                val (key, value) = when {
                    equals > 0 -> line.substring(0, equals).trim() to line.substring(equals + 1).trim()
                    equals < 0 && line.endsWith('-') && line.length > 1 -> line.dropLast(1).trim() to null
                    else -> return Refused(number, Problem.NOT_A_CHANGE)
                }
                val problem = when {
                    LabelSyntax.keyProblem(key) != null -> Problem.KEY
                    key == SecretMasking.LAST_APPLIED -> Problem.MASKED
                    key in set || key in remove -> Problem.DUPLICATE
                    value != null && field == MetadataField.LABELS && LabelSyntax.valueProblem(value) != null -> Problem.LABEL_VALUE
                    else -> null
                }
                if (problem != null) return Refused(number, problem)
                if (value == null) remove += key else set[key] = value
            }
            return if (set.isEmpty() && remove.isEmpty()) Refused(1, Problem.EMPTY) else Parsed(set, remove)
        }

        /** Why [key] is not a qualified name, for the line [Refused] names. Null when it is one. */
        fun keyProblem(key: String): KeyProblem? = LabelSyntax.keyProblem(key)
    }
}
