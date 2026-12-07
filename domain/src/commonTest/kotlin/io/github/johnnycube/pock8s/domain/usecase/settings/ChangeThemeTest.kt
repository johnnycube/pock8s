package io.github.johnnycube.pock8s.domain.usecase.settings

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.domain.testing.FakeAppSettingsStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ChangeThemeTest {
    private val store = FakeAppSettingsStore()

    @Test
    fun `the theme changes at once and needs no authentication`() = runTest {
        ThemeChoice.entries.forEach { theme ->
            ChangeTheme(store)(theme)
            assertEquals(theme, ObserveAppSettings(store)().value.theme)
        }
    }

    @Test
    fun `a theme the store cannot save is reported`() = runTest {
        store.failure = KubeFailure.Unexpected("settings file not writable")
        assertEquals(Outcome.Failure(KubeFailure.Unexpected("settings file not writable")), ChangeTheme(store)(ThemeChoice.LIGHT))
        assertEquals(ThemeChoice.SYSTEM, store.settings.value.theme)
    }
}
