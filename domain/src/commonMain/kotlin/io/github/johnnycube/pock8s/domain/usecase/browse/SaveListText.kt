package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import kotlinx.coroutines.flow.first

/**
 * Sets the text filter of one kind in one cluster where the list's own filter field keeps it, and leaves sort and quick
 * filters as they are: the palette's `/text` on the list on screen. A list opened later reads it from the store; the
 * list on screen is told through [ListTextChanges] and puts it into its field.
 *
 * The read and the write run outside the list's own serialized saves. That window is acceptable: a save of the list
 * that lands in it can overwrite the text, but the list saves the text it was told again after its own saves, so the
 * text is restored; only a quick-filter toggle or sort change in the same milliseconds could be overwritten by this
 * write and lost.
 */
@Inject
class SaveListText(private val navigation: NavigationStateStore, private val changes: ListTextChanges) {
    suspend operator fun invoke(cluster: ClusterId, kind: GroupKind, text: ListFilter.Text?) {
        val cleaned = text?.takeIf { it.pattern.isNotBlank() }
        val prefs = navigation.listPrefs(cluster, kind).first()
        navigation.saveListPrefs(cluster, kind, prefs.copy(text = cleaned))
        changes.emit(cluster, kind, cleaned)
    }
}
