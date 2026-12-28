package io.github.johnnycube.pock8s.feature.settings

import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.Reauthenticate
import io.github.johnnycube.pock8s.domain.usecase.settings.ChangeLockTimeout
import io.github.johnnycube.pock8s.domain.usecase.settings.ChangeRowSize
import io.github.johnnycube.pock8s.domain.usecase.settings.ChangeTheme
import io.github.johnnycube.pock8s.domain.usecase.settings.ObserveAppSettings
import io.github.johnnycube.pock8s.domain.usecase.settings.OpenWebLink
import io.github.johnnycube.pock8s.domain.usecase.write.ExportActionLog
import io.github.johnnycube.pock8s.domain.usecase.write.ObserveActionLogSize
import io.github.johnnycube.pock8s.navigation.Navigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.time.Clock
import kotlin.time.TimeSource

/** The use cases of the app's settings, provided by the app graph; the navigator per call. */
class SettingsUseCases(
    val observeAppSettings: ObserveAppSettings,
    val changeTheme: ChangeTheme,
    val changeRowSize: ChangeRowSize,
    val changeLockTimeout: ChangeLockTimeout,
    val reauthenticate: Reauthenticate,
    val observeActionLogSize: ObserveActionLogSize,
    val exportActionLog: ExportActionLog,
    val openWebLink: OpenWebLink,
    val observeClusters: ObserveClusters,
    val actionLogFiles: ActionLogFiles = ActionLogFiles.Unavailable,
    val clock: Clock = Clock.System,
    val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) {
    fun viewModel(
        navigator: Navigator,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): SettingsViewModel = SettingsViewModel(this, navigator, scope)
}
