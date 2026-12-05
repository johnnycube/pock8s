package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import kotlinx.coroutines.flow.Flow

/** Sort and filters of one kind in one cluster, persisted across restarts. */
@Inject
class ObserveListPrefs(private val navigation: NavigationStateStore) {
    operator fun invoke(cluster: ClusterId, kind: GroupKind): Flow<ListPrefs> = navigation.listPrefs(cluster, kind)
}
