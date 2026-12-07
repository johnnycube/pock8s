package io.github.johnnycube.pock8s.domain.usecase.browse

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/**
 * Texts set on a kind's list from outside its filter field, the palette's `/text`, for the list on screen. The list
 * takes its text from the store when it opens and from here while it is shown; it never has to guess whether a text
 * the store shows back was its own. One per app: the app graph holds the single instance.
 */
class ListTextChanges {
    private val changes = MutableSharedFlow<Change>(extraBufferCapacity = BUFFER)

    internal fun emit(cluster: ClusterId, kind: GroupKind, text: ListFilter.Text?) {
        changes.tryEmit(Change(cluster, kind, text))
    }

    internal fun of(cluster: ClusterId, kind: GroupKind): Flow<ListFilter.Text?> =
        changes.filter { it.cluster == cluster && it.kind == kind }.map { it.text }

    private data class Change(val cluster: ClusterId, val kind: GroupKind, val text: ListFilter.Text?)

    private companion object {
        /** A list that is busy for a moment still gets the change; one typed line never makes more than a few. */
        const val BUFFER = 16
    }
}
