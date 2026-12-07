package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.AppSettings
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.domain.port.AppSettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The settings in memory. Tests set [settings] directly to start from a stored value, and [failure] for a store that
 * cannot write: every setter then fails with it and changes nothing.
 */
class FakeAppSettingsStore(initial: AppSettings = AppSettings()) : AppSettingsStore {
    override val settings: MutableStateFlow<AppSettings> = MutableStateFlow(initial)
    var failure: KubeFailure? = null
    var lockTimeoutWrites: Int = 0
        private set

    override suspend fun setTheme(theme: ThemeChoice): Outcome<Unit> = write { it.copy(theme = theme) }

    override suspend fun setLockTimeout(timeout: LockTimeout): Outcome<Unit> {
        lockTimeoutWrites++
        return write { it.copy(lockTimeout = timeout) }
    }

    private fun write(change: (AppSettings) -> AppSettings): Outcome<Unit> {
        failure?.let { return Outcome.Failure(it) }
        settings.update(change)
        return Outcome.Success(Unit)
    }
}
