package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Favourites and recents for the kind picker, the rail and the palette's empty state (spec, "Command palette": pinned
 * commands and the last ten). Namespaces get theirs inside `NamespaceChoices`, because that picker also needs the
 * listing; this is the same data for everything else.
 */
@Inject
class ObserveHistory(private val navigation: NavigationStateStore) {
    operator fun invoke(cluster: ClusterId, type: HistoryType): Flow<PickerHistory> =
        combine(navigation.favourites(cluster, type), navigation.recents(cluster, type)) { favourites, recents ->
            PickerHistory(favourites, recents.take(MAX_RECENTS))
        }.distinctUntilChanged()

    companion object {
        const val MAX_RECENTS: Int = 10
    }
}
