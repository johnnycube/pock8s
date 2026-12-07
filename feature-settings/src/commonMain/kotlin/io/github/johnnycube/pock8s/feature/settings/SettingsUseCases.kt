package io.github.johnnycube.pock8s.feature.settings

import io.github.johnnycube.pock8s.domain.usecase.cluster.Reauthenticate
import io.github.johnnycube.pock8s.domain.usecase.settings.ChangeLockTimeout
import io.github.johnnycube.pock8s.domain.usecase.settings.ChangeTheme
import io.github.johnnycube.pock8s.domain.usecase.settings.ObserveAppSettings
import io.github.johnnycube.pock8s.navigation.Navigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** The use cases of the app's settings, provided by the app graph; the navigator per call. */
class SettingsUseCases(
    val observeAppSettings: ObserveAppSettings,
    val changeTheme: ChangeTheme,
    val changeLockTimeout: ChangeLockTimeout,
    val reauthenticate: Reauthenticate,
) {
    fun viewModel(
        navigator: Navigator,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): SettingsViewModel = SettingsViewModel(this, navigator, scope)
}
