package io.github.johnnycube.pock8s.feature.palette

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SearchScope
import io.github.johnnycube.pock8s.domain.model.SearchStatus
import io.github.johnnycube.pock8s.domain.model.SelectorProblem
import io.github.johnnycube.pock8s.domain.palette.Destination
import io.github.johnnycube.pock8s.domain.palette.GrammarPart
import io.github.johnnycube.pock8s.domain.palette.PaletteEdit
import io.github.johnnycube.pock8s.domain.palette.TextMatch
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.usecase.browse.Unavailable
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.context.ContextSlot

/**
 * What the line typed so far would do, in data, so the screen words it in the user's language. Mirrors the domain's
 * `PaletteResolution` with the names the screen needs already looked up.
 */
sealed interface Preview {
    data class GoTo(
        val kind: GroupKind,
        val plural: String,
        val namespace: NamespaceScope? = null,
        val cluster: ClusterBadge? = null,
        val filter: ListFilter.Text? = null,
        /** The label filter the list opens with. */
        val labels: LabelSelector? = null,
        /** RBAC denies listing this kind where the line goes. The line still runs; the list names the permission. */
        val restricted: Boolean = false,
    ) : Preview

    data class SwitchCluster(val cluster: ClusterBadge) : Preview

    data class SwitchNamespace(val scope: NamespaceScope) : Preview

    data class OpenPicker(val slot: ContextSlot) : Preview

    data class Open(val destination: Destination) : Preview

    data class Filter(val filter: ListFilter.Text? = null, val labels: LabelSelector? = null) : Preview

    data class Search(val text: String) : Preview

    /** Shown with its reason; Enter does nothing. Write verbs land here in v0.1. */
    data class NotAvailable(val verb: String, val reason: Unavailable) : Preview

    /** The word names kinds of several groups; the qualified choices follow as rows. */
    data class Choose(val word: String) : Preview

    data class Invalid(val input: String) : Preview

    /**
     * A label selector the server would refuse, with the reason; nothing is sent. The reason shows quietly while the
     * user types; Enter on the line [refused] it, and only then is it announced.
     */
    data class InvalidSelector(val problem: SelectorProblem, val refused: Boolean = false) : Preview

    /** The detail of the selected object (`yaml`, `describe`). */
    data class OpenDetail(val ref: ObjectRef) : Preview

    /** The log of the selected pod or workload (`logs`). */
    data class OpenLogs(val ref: ObjectRef) : Preview

    /**
     * A verb the cluster is known to deny on the selected object: shown with the [missing] permission ("needs get on
     * pods/log in namespace shop") and, when there is one, its `kubectl auth can-i` command to copy; Enter does nothing.
     */
    data class Denied(val verb: String, val missing: MissingPermission) : Preview
}

/**
 * One row of the palette. A tap (or Enter) acts: it runs the line the row stands for. A row with an [edit] also
 * completes: long-press, its trailing insert arrow, its accessibility action and Tab put [edit] into the input and keep
 * the palette open for the next word.
 */
@Immutable
sealed interface PaletteRow {
    val key: String

    /** [key] for a test tag, which Android shows other apps as a resource id: a cluster by its code, never by its id. */
    val tag: String get() = key

    /** The input after completing this row; null for rows that only act. */
    val edit: PaletteEdit? get() = null

    /** What [edit] adds after the caret, drawn as ghost text while the row is the completion Tab would take. */
    val ghost: String? get() = null

    /** The resolved line itself, at the top: the top hit. Enter runs it. */
    data class Command(val input: String, val preview: Preview, val pinned: Boolean) : PaletteRow {
        override val key: String get() = "command"
        val runnable: Boolean
            get() = preview !is Preview.NotAvailable && preview !is Preview.Invalid && preview !is Preview.Choose &&
                preview !is Preview.Denied && preview !is Preview.InvalidSelector
    }

    /** A kind that completes the first word: `dep` offers `deployments  deploy  apps`. */
    data class Kind(
        val kind: GroupKind,
        val plural: String,
        val shortNames: List<String>,
        val group: String,
        val match: TextMatch?,
        override val edit: PaletteEdit,
        override val ghost: String?,
        /** RBAC denies listing it in the namespace being browsed: found and labelled, never left out. */
        val restricted: Boolean = false,
    ) : PaletteRow {
        override val key: String get() = "kind-$kind"
    }

    /** One of several kinds the word names; the palette never guesses between groups. */
    data class Choice(val qualifiedName: String, override val edit: PaletteEdit) : PaletteRow {
        override val key: String get() = "choice-$qualifiedName"
    }

    /** A namespace of the target cluster for the word at the caret. */
    data class Namespace(
        val name: String,
        val match: TextMatch,
        val current: Boolean,
        override val edit: PaletteEdit,
        override val ghost: String?,
    ) : PaletteRow {
        override val key: String get() = "namespace-$name"
    }

    /** `-A`, in every namespace slot. */
    data class AllNamespaces(val current: Boolean, override val edit: PaletteEdit, override val ghost: String?) : PaletteRow {
        override val key: String get() = "namespace-all"
    }

    /** Goes to [line] and opens the full namespace picker, for the names beyond the list. */
    data class NamespacePicker(val line: String) : PaletteRow {
        override val key: String get() = "namespace-picker"
    }

    /** A cluster for `@context` or `ctx`, with its code and environment. */
    data class Cluster(
        val cluster: ClusterBadge,
        val nameMatch: TextMatch?,
        val codeMatch: TextMatch?,
        val active: Boolean,
        override val edit: PaletteEdit,
        override val ghost: String?,
    ) : PaletteRow {
        override val key: String get() = "cluster-${cluster.id.value}"
        override val tag: String get() = "cluster-${cluster.code}"
    }

    /** A part of the grammar that may follow: `@`, `/` or `-l`. Tapping inserts it; there is nothing to run yet. */
    data class Grammar(val part: GrammarPart, override val edit: PaletteEdit) : PaletteRow {
        override val key: String get() = "grammar-$part"
    }

    /**
     * An object whose name matches the text: of the list in view, or with [cluster] set, found by the search across
     * clusters, where only the name is known. [health] is null then, and for an object that has none.
     */
    data class Object(
        val ref: ObjectRef,
        val health: HealthState?,
        val reason: String?,
        val cluster: ClusterBadge? = null,
    ) : PaletteRow {
        override val key: String get() = keyIn(cluster?.id?.value)
        override val tag: String get() = keyIn(cluster?.code)

        private fun keyIn(cluster: String?) = "object-" + cluster?.let { "$it-${ref.kind}-" }.orEmpty() + "${ref.namespace}/${ref.name}"
    }

    /**
     * Where plain text searches: the list in view of this cluster, or every cluster (spec, "Command palette": removing the
     * cluster pill searches all clusters). Shown under the line while it is a search.
     */
    data class Scope(val scope: SearchScope) : PaletteRow {
        override val key: String get() = "scope"
    }

    /**
     * One cluster's result in the search across clusters, above its hits: how far the search got there and why it found
     * nothing when it did not. [SearchStatus.SIGN_IN], [SearchStatus.REVIEW_SERVER], [SearchStatus.NOT_TRUSTED_YET],
     * [SearchStatus.CONFIRM_IDENTITY] and [SearchStatus.ADD_CREDENTIAL] act on a tap, and only on a tap: the search itself
     * never opens their screens.
     */
    data class ClusterResult(
        val cluster: ClusterBadge,
        val status: SearchStatus,
        val found: Int,
        val more: Int,
        /** "First N per kind" when a kind had more names than a page. */
        val cutAt: Int? = null,
    ) : PaletteRow {
        override val key: String get() = "result-${cluster.id.value}"
        override val tag: String get() = "result-${cluster.code}"
    }

    data class Recent(val input: String, val pinned: Boolean) : PaletteRow {
        override val key: String get() = "recent-$input"
        override val edit: PaletteEdit get() = lineEdit(input)
    }

    data class Pin(val input: String) : PaletteRow {
        override val key: String get() = "pin-$input"
        override val edit: PaletteEdit get() = lineEdit(input)
    }
}

/** A past line to edit on: the whole line, a space, the caret at the end. */
private fun lineEdit(line: String): PaletteEdit = PaletteEdit("$line ", line.length + 1)

/** Why the namespace list is not the cluster's own, said quietly in the namespace section. */
enum class PaletteNotice {
    /** Shown only after a short delay, so a fast list never flashes it. */
    LOADING,
    FORBIDDEN,
    UNAVAILABLE,
}

@Immutable
data class PaletteState(
    val input: String = "",
    /** Where the caret is in [input]; completions replace the word it touches. */
    val caret: Int = input.length,
    val rows: List<PaletteRow> = emptyList(),
    /** False until the active cluster's kinds are known; kind words cannot resolve before that. */
    val kindsKnown: Boolean = false,
    /** What Tab takes while no completing row is highlighted: the best match, or the space after a complete kind. */
    val accept: PaletteEdit? = null,
    /** Ghost text of [accept]. */
    val ghost: String? = null,
    val notice: PaletteNotice? = null,
    /** Where plain text searches; the switch shows while the line is a search. */
    val scope: SearchScope = SearchScope.CLUSTER,
    /** The last change of the field that [input] knows of (`rememberFieldText`). */
    val typed: Int = 0,
)

sealed interface PaletteIntent {
    data class Open(val requestId: Long, val prefill: String) : PaletteIntent

    /** The field changed: new text, or only the caret moved. [edit] is the field's number of the change. */
    data class Type(val input: String, val caret: Int = input.length, val edit: Int = 0) : PaletteIntent

    /** A tap or Enter on a row: runs it. [PaletteRow.Command] runs the line typed; a grammar row inserts its token. */
    data class Run(val row: PaletteRow) : PaletteIntent

    /** Long-press, the insert arrow or Tab: puts [row]'s edit into the input; null takes [PaletteState.accept]. */
    data class Complete(val row: PaletteRow? = null) : PaletteIntent

    data class Pin(val input: String, val pinned: Boolean) : PaletteIntent

    /** The scope switch: this cluster or all clusters. */
    data class SetScope(val scope: SearchScope) : PaletteIntent

    data object Close : PaletteIntent
}

/** What the palette asks of the shell around it. The two features never see each other; the app root connects them. */
sealed interface PaletteEffect {
    data object Close : PaletteEffect

    data class OpenPicker(val slot: ContextSlot) : PaletteEffect

    /** A hit of another cluster: the shell switches to its cluster, namespace and kind and opens it, as Home does. */
    data class OpenObject(val cluster: ClusterId, val ref: ObjectRef) : PaletteEffect
}
