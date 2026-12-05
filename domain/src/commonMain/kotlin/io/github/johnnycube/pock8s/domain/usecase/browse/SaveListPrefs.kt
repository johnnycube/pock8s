package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListPrefs
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore

/** Stores sort and filters of one kind in one cluster. */
@Inject
class SaveListPrefs(private val navigation: NavigationStateStore) {
    suspend operator fun invoke(cluster: ClusterId, kind: GroupKind, prefs: ListPrefs) {
        // A blank text filter is no filter; storing it would show an empty removable chip.
        val cleaned = prefs.copy(
            text = prefs.text?.takeIf { it.pattern.isNotBlank() },
            labelSelector = prefs.labelSelector?.takeIf { it.isNotBlank() },
        )
        navigation.saveListPrefs(cluster, kind, cleaned)
    }
}
