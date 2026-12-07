package io.github.johnnycube.pock8s.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.domain.status.HealthState

/**
 * The app theme. Material components read [MaterialTheme]; app components read [Pock8sTheme.colors] and
 * [Pock8sTheme.type], which carry the meanings Material has no slot for (status, environment, monospace).
 */
@Composable
fun Pock8sTheme(variant: ThemeVariant = ThemeVariant.DARK, content: @Composable () -> Unit) {
    val colors = Pock8sColors.of(variant)
    val sans = sansFamily()
    val mono = monoFamily()
    val typography = remember(sans) { materialTypography(sans) }
    val type = remember(mono) { pock8sType(mono) }
    CompositionLocalProvider(
        LocalPock8sColors provides colors,
        LocalPock8sType provides type,
        LocalTextSelectionColors provides TextSelectionColors(colors.accent, colors.accent.copy(alpha = 0.35f)),
    ) {
        MaterialTheme(colorScheme = colors.toColorScheme(), typography = typography, shapes = Pock8sShapes, content = content)
    }
}

/**
 * The palette of the user's [choice]. [ThemeChoice.SYSTEM] follows Android's dark theme setting,
 * [systemDark]: dark or light, never true black, which is a choice of its own.
 */
fun themeVariantOf(choice: ThemeChoice, systemDark: Boolean): ThemeVariant = when (choice) {
    ThemeChoice.SYSTEM -> if (systemDark) ThemeVariant.DARK else ThemeVariant.LIGHT
    ThemeChoice.DARK -> ThemeVariant.DARK
    ThemeChoice.LIGHT -> ThemeVariant.LIGHT
    ThemeChoice.TRUE_BLACK -> ThemeVariant.TRUE_BLACK
}

object Pock8sTheme {
    val colors: Pock8sColors
        @Composable @ReadOnlyComposable get() = LocalPock8sColors.current

    val type: Pock8sType
        @Composable @ReadOnlyComposable get() = LocalPock8sType.current
}

/**
 * Small radii for controls and rows, one larger radius for surfaces that float (sheets, dialogs). Hierarchy shows in the
 * shape, so a chip never looks like a card.
 */
private val Pock8sShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private fun Pock8sColors.toColorScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = accent.copy(alpha = 0.18f),
        onPrimaryContainer = text,
        secondary = textMuted,
        onSecondary = canvas,
        background = canvas,
        onBackground = text,
        surface = surface,
        onSurface = text,
        surfaceVariant = raised,
        onSurfaceVariant = textMuted,
        surfaceContainerLowest = canvas,
        surfaceContainerLow = surface,
        surfaceContainer = raised,
        surfaceContainerHigh = raised,
        surfaceContainerHighest = raised,
        outline = line,
        outlineVariant = line,
        error = status(HealthState.FAILED),
        scrim = scrim,
    )
}
