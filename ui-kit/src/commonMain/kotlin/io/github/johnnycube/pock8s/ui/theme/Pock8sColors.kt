package io.github.johnnycube.pock8s.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.status.HealthState

/**
 * The three palettes: dark, true black for OLED, and light. The user picks one, or the system setting picks dark or
 * light ([themeVariantOf]).
 */
enum class ThemeVariant { DARK, TRUE_BLACK, LIGHT }

/**
 * Every colour the app uses, by meaning. Chrome is a quiet blue-grey slate; colour is reserved for what it means:
 * status, environment and focus. The accent is violet on purpose, because green, blue, amber, red and grey are all
 * taken by the six health states, and an accent that looks like a status would lie.
 */
@Immutable
class Pock8sColors(
    val isDark: Boolean,
    /** Behind everything. */
    val canvas: Color,
    /** Lists and panes. */
    val surface: Color,
    /** Dock, rail, breadcrumb, sheets: the chrome that floats above content. */
    val raised: Color,
    /** Hairlines between rows and around chips. */
    val line: Color,
    val text: Color,
    val textMuted: Color,
    /** Focus, the command button, the selected row. Never a status. */
    val accent: Color,
    val onAccent: Color,
    /** Tint under escaped characters of untrusted text, so an escape never passes for the real text. */
    val escapeBackground: Color,
    val scrim: Color,
    private val status: Map<HealthState, Color>,
    private val environments: Map<Environment, Color>,
) {
    /** Glyph colour of a health state. The glyph shape and the word carry the meaning; colour only speeds it up. */
    fun status(state: HealthState): Color = status.getValue(state)

    /** Colour of an environment. Always shown with its pattern and name (see `EnvironmentBand`), never alone. */
    fun environment(environment: Environment): Color = environments.getValue(environment)

    companion object {
        fun of(variant: ThemeVariant): Pock8sColors = when (variant) {
            ThemeVariant.DARK -> Dark
            ThemeVariant.TRUE_BLACK -> TrueBlack
            ThemeVariant.LIGHT -> Light
        }

        private val darkStatus = mapOf(
            HealthState.HEALTHY to Color(0xFF4FC48C),
            HealthState.PROGRESSING to Color(0xFF62A8F2),
            HealthState.WARNING to Color(0xFFE9B44C),
            HealthState.FAILED to Color(0xFFF2675C),
            HealthState.SUSPENDED to Color(0xFFA3ADB5),
            HealthState.UNKNOWN to Color(0xFFA3ADB5),
        )

        private val darkEnvironments = mapOf(
            Environment.PRODUCTION to Color(0xFFFF5F6D),
            Environment.STAGING to Color(0xFFF59E4B),
            Environment.DEVELOPMENT to Color(0xFF3CC2B4),
            Environment.LAB to Color(0xFFC8B88A),
        )

        val Dark: Pock8sColors = Pock8sColors(
            isDark = true,
            canvas = Color(0xFF151B20),
            surface = Color(0xFF1A2228),
            raised = Color(0xFF212B33),
            line = Color(0xFF34414B),
            text = Color(0xFFE4EAEE),
            textMuted = Color(0xFF97A5AF),
            accent = Color(0xFFB9A4FF),
            onAccent = Color(0xFF1D1440),
            escapeBackground = Color(0x33B9A4FF),
            scrim = Color(0x99070A0C),
            status = darkStatus,
            environments = darkEnvironments,
        )

        /** Same hues as [Dark] on pure black, for OLED panels. Raised chrome keeps a faint lift so edges stay visible. */
        val TrueBlack: Pock8sColors = Pock8sColors(
            isDark = true,
            canvas = Color(0xFF000000),
            surface = Color(0xFF000000),
            raised = Color(0xFF0F1316),
            line = Color(0xFF29323A),
            text = Color(0xFFE4EAEE),
            textMuted = Color(0xFF97A5AF),
            accent = Color(0xFFB9A4FF),
            onAccent = Color(0xFF1D1440),
            escapeBackground = Color(0x40B9A4FF),
            scrim = Color(0xB3000000),
            status = darkStatus,
            environments = darkEnvironments,
        )

        /** Cool paper, not cream. Status and environment hues are darkened to keep 4.5:1 against white. */
        val Light: Pock8sColors = Pock8sColors(
            isDark = false,
            canvas = Color(0xFFEDF1F3),
            surface = Color(0xFFFFFFFF),
            raised = Color(0xFFF7F9FA),
            line = Color(0xFFC9D3D9),
            text = Color(0xFF172027),
            textMuted = Color(0xFF52606A),
            accent = Color(0xFF5B3FD0),
            onAccent = Color(0xFFFFFFFF),
            escapeBackground = Color(0x265B3FD0),
            scrim = Color(0x66172027),
            status = mapOf(
                HealthState.HEALTHY to Color(0xFF1B7F50),
                HealthState.PROGRESSING to Color(0xFF2264B0),
                HealthState.WARNING to Color(0xFF8F5F00),
                HealthState.FAILED to Color(0xFFC0332A),
                HealthState.SUSPENDED to Color(0xFF5F6B74),
                HealthState.UNKNOWN to Color(0xFF5F6B74),
            ),
            environments = mapOf(
                Environment.PRODUCTION to Color(0xFFCC2536),
                Environment.STAGING to Color(0xFFB4560C),
                Environment.DEVELOPMENT to Color(0xFF0D7D72),
                Environment.LAB to Color(0xFF7D6B3E),
            ),
        )
    }
}

internal val LocalPock8sColors = staticCompositionLocalOf { Pock8sColors.Dark }
