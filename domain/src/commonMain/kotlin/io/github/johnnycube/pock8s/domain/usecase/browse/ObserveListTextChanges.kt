package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListFilter
import kotlinx.coroutines.flow.Flow

/** The texts set on the list of [GroupKind] in a cluster from outside its filter field, each once it is stored. */
@Inject
class ObserveListTextChanges(private val changes: ListTextChanges) {
    operator fun invoke(cluster: ClusterId, kind: GroupKind): Flow<ListFilter.Text?> = changes.of(cluster, kind)
}
