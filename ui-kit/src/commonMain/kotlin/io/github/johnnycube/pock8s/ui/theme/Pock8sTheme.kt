package io.github.johnnycube.pock8s.ui.theme

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.LocalRippleThemeConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.RippleDefaults
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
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
        MaterialTheme(colorScheme = colors.toColorScheme(), typography = typography, shapes = Pock8sShapes) {
            FocusRing(content)
        }
    }
}

/**
 * The one mark of the keyboard's focus, for every control of the app: a ring at the control's edge in ink with a line of the
 * canvas inside it, so it stands out on a plain row, a filled button and a selected chip alike. Material's own mark, a tenth
 * of the content colour over the control, was at 1.2:1. The ink and not the accent: the accent is the edge of what is
 * selected, and the two must be told apart.
 */
@Composable
private fun FocusRing(content: @Composable () -> Unit) {
    val colors = Pock8sTheme.colors
    val ring = remember(colors) {
        RippleConfiguration(
            focus = RippleConfiguration.Focus.InsetRing(outerStrokeColor = colors.text, innerStrokeColor = colors.canvas),
        )
    }
    CompositionLocalProvider(
        LocalRippleThemeConfiguration provides RippleDefaults.InsetFocusRingThemeConfiguration,
        LocalRippleConfiguration provides ring,
        // A plain `clickable` takes this one; a control with a shape of its own names it (`shapedIndication`).
        LocalIndication provides remember { ripple(focusRingShape = PlainFocusShape) },
        content = content,
    )
}

private val PlainFocusShape = RoundedCornerShape(8.dp)

/**
 * The palette of the user's [choice]. [ThemeChoice.SYSTEM] follows Android's dark theme setting, [systemDark]: dark or
 * light, never true black, which is a choice of its own.
 */
fun themeVariantOf(choice: ThemeChoice, systemDark: Boolean): ThemeVariant = when (choice) {
    ThemeChoice.SYSTEM -> if (systemDark) ThemeVariant.DARK else ThemeVariant.LIGHT
    ThemeChoice.DARK -> ThemeVariant.DARK
    ThemeChoice.LIGHT -> ThemeVariant.LIGHT
    ThemeChoice.TRUE_BLACK -> ThemeVariant.TRUE_BLACK
}

/**
 * [content] as it was last known while [earlier]: its words are in muted ink, which is still readable, and not dimmed as a
 * whole. The muted ink alone says nothing, so words beside it say how old the content is. The same [content] stays in place
 * when [earlier] changes. Rows that are about to be replaced are not this but `StaleContent`.
 */
@Composable
fun EarlierContent(earlier: Boolean, content: @Composable () -> Unit) {
    val colors = Pock8sTheme.colors
    ProvideInk(if (earlier) remember(colors) { colors.earlier() } else colors, earlier, content)
}

/** Words on a slab filled with a colour, all in [ink]: names, hints and the marks of escaped characters. */
@Composable
internal fun OnSlab(ink: Color, content: @Composable () -> Unit) {
    val colors = Pock8sTheme.colors
    ProvideInk(remember(colors, ink) { colors.onSlab(ink) }, true, content)
}

@Composable
private fun ProvideInk(colors: Pock8sColors, changed: Boolean, content: @Composable () -> Unit) = CompositionLocalProvider(
    LocalPock8sColors provides colors,
    LocalContentColor provides if (changed) colors.text else LocalContentColor.current,
    content = content,
)

object Pock8sTheme {
    val colors: Pock8sColors
        @Composable @ReadOnlyComposable
        get() = LocalPock8sColors.current

    val type: Pock8sType
        @Composable @ReadOnlyComposable
        get() = LocalPock8sType.current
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

/**
 * Every role a Material component of the app can reach is set from the app's tokens, so none falls back to Material's
 * baseline purple. Both outline roles are [Pock8sColors.outline], because Material draws its buttons and chips with the
 * variant: a divider therefore names [Pock8sColors.line] itself.
 */
internal fun Pock8sColors.toColorScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    val failed = status(HealthState.FAILED)
    val chip = selectedChip.compositeOver(canvas)
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = selected.compositeOver(canvas),
        onPrimaryContainer = text,
        inversePrimary = accent,
        secondary = textMuted,
        onSecondary = canvas,
        secondaryContainer = chip,
        onSecondaryContainer = text,
        tertiary = accent,
        onTertiary = onAccent,
        tertiaryContainer = chip,
        onTertiaryContainer = text,
        background = canvas,
        onBackground = text,
        surface = surface,
        onSurface = text,
        surfaceVariant = raised,
        onSurfaceVariant = textMuted,
        surfaceTint = Color.Transparent,
        inverseSurface = text,
        inverseOnSurface = canvas,
        surfaceBright = raised,
        surfaceDim = canvas,
        surfaceContainerLowest = canvas,
        surfaceContainerLow = surface,
        surfaceContainer = raised,
        surfaceContainerHigh = raised,
        surfaceContainerHighest = raised,
        outline = outline,
        outlineVariant = outline,
        error = failed,
        onError = onFailed,
        errorContainer = failed.copy(alpha = 0.18f).compositeOver(canvas),
        onErrorContainer = text,
        scrim = scrim,
    )
}
