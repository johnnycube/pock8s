package io.github.johnnycube.pock8s.ui.theme

import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import kotlin.test.Test
import kotlin.test.assertEquals

class ThemeChoiceTest {
    @Test
    fun systemFollowsAndroidsDarkThemeSetting() {
        assertEquals(ThemeVariant.DARK, themeVariantOf(ThemeChoice.SYSTEM, systemDark = true))
        assertEquals(ThemeVariant.LIGHT, themeVariantOf(ThemeChoice.SYSTEM, systemDark = false))
    }

    @Test
    fun aChosenThemeIgnoresAndroidsSetting() {
        for (systemDark in listOf(true, false)) {
            assertEquals(ThemeVariant.DARK, themeVariantOf(ThemeChoice.DARK, systemDark))
            assertEquals(ThemeVariant.LIGHT, themeVariantOf(ThemeChoice.LIGHT, systemDark))
            assertEquals(ThemeVariant.TRUE_BLACK, themeVariantOf(ThemeChoice.TRUE_BLACK, systemDark))
        }
    }
}
