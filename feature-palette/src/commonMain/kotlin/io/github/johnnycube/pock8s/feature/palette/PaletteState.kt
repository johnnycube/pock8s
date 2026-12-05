package io.github.johnnycube.pock8s.feature.palette

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.palette.Destination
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
        val filter: ListFilter? = null,
    ) : Preview

    data class SwitchCluster(val cluster: ClusterBadge) : Preview

    data class SwitchNamespace(val scope: NamespaceScope) : Preview

    data class OpenPicker(val slot: ContextSlot) : Preview

    data class Open(val destination: Destination) : Preview

    data class Filter(val filter: ListFilter) : Preview

    data class Search(val text: String) : Preview

    /** Shown with its reason; Enter does nothing. Write verbs land here in v0.1. */
    data class NotAvailable(val verb: String, val reason: Unavailable) : Preview

    /** The word names kinds of several groups; the qualified choices follow as rows. */
    data class Choose(val word: String) : Preview

    data class Invalid(val input: String) : Preview

    /** The detail of the selected object (`yaml`, `describe`). */
    data class OpenDetail(val ref: ObjectRef) : Preview
}

/** One row of the palette. Every row runs a line of text, except objects, which open directly. */
@Immutable
sealed interface PaletteRow {
    val key: String

    /** The resolved line itself, at the top. Enter runs it. */
    data class Command(val input: String, val preview: Preview, val pinned: Boolean) : PaletteRow {
        override val key: String get() = "command"
        val runnable: Boolean get() = preview !is Preview.NotAvailable && preview !is Preview.Invalid && preview !is Preview.Choose
    }

    /** A kind that completes the first word: `dep` offers `deployments  deploy  apps`. */
    data class Kind(
        val kind: GroupKind,
        val plural: String,
        val shortNames: List<String>,
        val group: String,
        val input: String,
    ) : PaletteRow {
        override val key: String get() = "kind-$kind"
    }

    /** One of several kinds the word names; the palette never guesses between groups. */
    data class Choice(val qualifiedName: String, val input: String) : PaletteRow {
        override val key: String get() = "choice-$qualifiedName"
    }

    /** An object of the list in view whose name matches the text. */
    data class Object(val ref: ObjectRef, val health: HealthState, val reason: String?) : PaletteRow {
        override val key: String get() = "object-${ref.namespace}/${ref.name}"
    }

    data class Recent(val input: String, val pinned: Boolean) : PaletteRow {
        override val key: String get() = "recent-$input"
    }

    data class Pin(val input: String) : PaletteRow {
        override val key: String get() = "pin-$input"
    }
}

@Immutable
data class PaletteState(
    val input: String = "",
    val rows: List<PaletteRow> = emptyList(),
    /** False until the active cluster's kinds are known; kind words cannot resolve before that. */
    val kindsKnown: Boolean = false,
)

sealed interface PaletteIntent {
    data class Open(val requestId: Long, val prefill: String) : PaletteIntent

    data class Type(val input: String) : PaletteIntent

    /** Runs a row; [PaletteRow.Command] runs the line typed. */
    data class Run(val row: PaletteRow) : PaletteIntent

    data class Pin(val input: String, val pinned: Boolean) : PaletteIntent

    data object Close : PaletteIntent
}

/** What the palette asks of the shell around it. The two features never see each other; the app root connects them. */
sealed interface PaletteEffect {
    data object Close : PaletteEffect

    data class OpenPicker(val slot: ContextSlot) : PaletteEffect
}
