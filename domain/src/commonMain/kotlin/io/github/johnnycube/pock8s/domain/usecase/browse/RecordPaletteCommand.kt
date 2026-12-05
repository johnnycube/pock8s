package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore

/**
 * Remembers a palette line that ran, for the palette's empty state. Stored as typed (trimmed), never as its result, so
 * a recent command resolves against the cluster as it is when it runs again.
 */
@Inject
class RecordPaletteCommand(private val navigation: NavigationStateStore) {
    suspend operator fun invoke(cluster: ClusterId, input: String) {
        val text = input.trim()
        if (text.isEmpty() || text.length > MAX_LENGTH) return
        navigation.touchRecent(cluster, HistoryType.COMMAND, text)
    }

    companion object {
        /** Longer input is a paste accident, not a command worth remembering. */
        const val MAX_LENGTH: Int = 256
    }
}
