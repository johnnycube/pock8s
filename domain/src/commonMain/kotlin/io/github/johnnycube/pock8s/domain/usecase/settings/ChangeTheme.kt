package io.github.johnnycube.pock8s.domain.usecase.settings

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.domain.port.AppSettingsStore

/** Any theme, any time: the theme protects nothing. Fails only when the store cannot write. */
@Inject
class ChangeTheme(private val store: AppSettingsStore) {
    suspend operator fun invoke(theme: ThemeChoice): Outcome<Unit> = store.setTheme(theme)
}
