package io.github.johnnycube.pock8s.app.settings

import android.app.UiModeManager
import io.github.johnnycube.pock8s.app.applicationNightModeOf
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import org.junit.Test
import kotlin.test.assertEquals

class NightModeTest {
    @Test
    fun `system follows Android and every other theme fixes the night mode`() {
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, applicationNightModeOf(ThemeChoice.SYSTEM))
        assertEquals(UiModeManager.MODE_NIGHT_YES, applicationNightModeOf(ThemeChoice.DARK))
        assertEquals(UiModeManager.MODE_NIGHT_YES, applicationNightModeOf(ThemeChoice.TRUE_BLACK))
        assertEquals(UiModeManager.MODE_NIGHT_NO, applicationNightModeOf(ThemeChoice.LIGHT))
    }
}
