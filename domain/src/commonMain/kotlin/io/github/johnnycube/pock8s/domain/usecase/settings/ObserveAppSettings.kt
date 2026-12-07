package io.github.johnnycube.pock8s.domain.usecase.settings

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.AppSettings
import io.github.johnnycube.pock8s.domain.port.AppSettingsStore
import kotlinx.coroutines.flow.StateFlow

/** The app's settings as stored, current at once: the theme of the first frame and the lock's timeout. */
@Inject
class ObserveAppSettings(private val store: AppSettingsStore) {
    operator fun invoke(): StateFlow<AppSettings> = store.settings
}
