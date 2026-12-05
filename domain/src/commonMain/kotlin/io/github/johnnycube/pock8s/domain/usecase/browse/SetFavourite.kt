package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Names
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore

/**
 * Stars a namespace or kind in its picker, or pins a palette command. A pinned command is text only and is parsed
 * again on every run, so pinning never stores a decision (spec, "Command palette"). Values are checked here because a
 * favourite outlives the list it was picked from.
 */
@Inject
class SetFavourite(private val navigation: NavigationStateStore) {
    suspend operator fun invoke(cluster: ClusterId, type: HistoryType, value: String, favourite: Boolean): Outcome<Unit> {
        val text = value.trim()
        val valid = when (type) {
            HistoryType.NAMESPACE -> Names.isDns1123Label(text)
            HistoryType.KIND, HistoryType.COMMAND -> text.isNotEmpty() && text.length <= RecordPaletteCommand.MAX_LENGTH
        }
        if (!valid) return Outcome.Failure(KubeFailure.InvalidName(value))
        navigation.setFavourite(cluster, type, text, favourite)
        return Outcome.Success(Unit)
    }
}
