package io.github.johnnycube.pock8s.feature.detail.yaml

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.text.SpanStyle
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.detail.compactLight
import io.github.johnnycube.pock8s.feature.detail.uiTest
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import io.github.johnnycube.pock8s.ui.yaml.YamlTokenKind
import io.github.johnnycube.pock8s.ui.yaml.tokenStyles
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** YAML has no colour of its own: a value that looked like a state would be read as one. */
@OptIn(ExperimentalTestApi::class)
class YamlTokenColoursTest {
    @Test
    fun noNumberTakesTheColourOfInProgress() = everyTheme { theme, colors, styles ->
        assertNotEquals(colors.status(HealthState.PROGRESSING), styles.getValue(YamlTokenKind.NUMBER).color, "$theme")
    }

    /** Only ink and muted ink are measured on the tints of diff lines, marks and search hits (Pock8sColorsContrastTest). */
    @Test
    fun everyTokenIsInkOrMutedInk() = everyTheme { theme, colors, styles ->
        YamlTokenKind.entries.forEach { kind ->
            assertTrue(styles.getValue(kind).color in setOf(colors.text, colors.textMuted), "$theme: $kind")
        }
    }

    private fun everyTheme(check: (ThemeVariant, Pock8sColors, Map<YamlTokenKind, SpanStyle>) -> Unit) =
        ThemeVariant.entries.forEach { theme ->
            uiTest(compactLight) {
                var styles = emptyMap<YamlTokenKind, SpanStyle>()
                setContent { Pock8sTheme(theme) { styles = tokenStyles() } }
                waitForIdle()
                check(theme, Pock8sColors.of(theme), styles)
            }
        }
}
