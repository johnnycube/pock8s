package io.github.johnnycube.pock8s.domain.usecase.settings

import io.github.johnnycube.pock8s.domain.model.AppSettings
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.domain.testing.FakeAppSettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ObserveAppSettingsTest {
    private val store = FakeAppSettingsStore()

    @Test
    fun `the choices are immediately or 30 seconds or 60 seconds or 5 minutes and nothing longer`() {
        assertEquals(listOf(Duration.ZERO, 30.seconds, 60.seconds, 5.minutes), LockTimeout.entries.map { it.duration })
    }

    @Test
    fun `a new install follows the system theme and locks after 60 seconds`() {
        assertEquals(AppSettings(ThemeChoice.SYSTEM, LockTimeout.SECONDS_60), AppSettings())
        assertEquals(AppSettings(), ObserveAppSettings(store)().value)
    }
}
