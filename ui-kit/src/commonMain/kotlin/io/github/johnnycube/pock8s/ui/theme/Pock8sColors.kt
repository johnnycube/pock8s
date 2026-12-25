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
 * Every colour the app uses, by meaning. Chrome is grey without a tint; colour is reserved for what it means: status,
 * environment, and the [accent], Kubernetes blue, the app's one hue of its own. That blue is close to the blue of
 * "in progress", so it is used sparingly and always with a shape: a filled button, the bar of a selected row, the edge
 * of a selected chip, the focus, the cursor, selected text, progress and the marks of an edit. Headings, links, field
 * names and plain icons are ink. A text action is ink and underlined (`TextAction`), an action in a row has an edge
 * (`RowAction`).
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
    /** Hairlines between rows and around cards. Decoration: never the only edge of a control. */
    val line: Color,
    /**
     * The edge of a control: chips, fields, outlined buttons. At least 3:1 on canvas, surface and raised, but not on
     * [selected]: a control on a selected row has the [accent] as its edge.
     */
    val outline: Color,
    val text: Color,
    val textMuted: Color,
    /** Filled buttons, the selected and the switched-on mark, focus, cursor, progress. Never a status, a link or a heading. */
    val accent: Color,
    val onAccent: Color,
    /** Tint of a selected row or tile. A status glyph keeps 3:1 on it and text 4.5:1; a status word on it is ink. */
    val selected: Color,
    /** Tint of a selected chip, a step stronger than [selected] because a chip is small. Only [text] is written on it. */
    val selectedChip: Color,
    /** Label on a button filled with the failed colour. */
    val onFailed: Color,
    /** Tint of ink under escaped characters of untrusted text, so an escape never passes for the real text. */
    val escapeBackground: Color,
    val scrim: Color,
    private val status: Map<HealthState, Color>,
    private val environments: Map<Environment, Color>,
    private val sources: List<Color>,
) {
    /** Glyph colour of a health state. The glyph shape and the word carry the meaning; colour only speeds it up. */
    fun status(state: HealthState): Color = status.getValue(state)

    /**
     * Tint behind a whole line of YAML or of a diff: an error or a removed line, a warning, an added line. Ink and muted
     * ink keep 4.5:1 on it over canvas and surface; a status colour does not, so none is written on it.
     */
    fun lineTint(state: HealthState): Color = status(state).copy(alpha = LINE_TINT)

    /** Tint under what a filter matched in a line of text. [text] is written on it. */
    val matchTint: Color get() = accent.copy(alpha = MATCH_TINT)

    /** The same tint for a line that an edit changed. */
    val editedLineTint: Color get() = accent.copy(alpha = LINE_TINT)

    /**
     * Mark of a log source, by order of appearance. It names a source, never a state, so the hues keep away from the
     * status colours where they can. Only a mark of 3:1: the source's tag beside it is ink.
     */
    fun source(index: Int): Color = sources[index.mod(sources.size)]

    /** Tint under the tag of a source. [text] is written on it. */
    fun sourceTint(index: Int): Color = source(index).copy(alpha = SOURCE_TINT)

    /** Colour of an environment. Always shown with its pattern and name (see `EnvironmentBand`), never alone. */
    fun environment(environment: Environment): Color = environments.getValue(environment)

    /** What lies between the stripes of production's pattern: its colour, faint enough that the stripes keep 3:1 on it. */
    fun hatchGround(environment: Environment): Color = environment(environment).copy(alpha = HATCH_GROUND)

    /** Ground of a hold-to-confirm button that fills with [fill], where the fill has not come yet. [text] is written on it. */
    fun holdGround(fill: Color): Color = fill.copy(alpha = HOLD_GROUND)

    /**
     * The palette of what is known from an earlier answer, for example the last rows of a cluster that does not answer:
     * every ink is [textMuted]. Transparency over a whole row took its small text to 2.7:1. States and environments keep
     * their colours, and words beside the rows say how old they are. See [EarlierContent].
     */
    internal fun earlier(): Pock8sColors = withInk(textMuted)

    /** The palette of words on a slab of colour, where [ink] is the one colour that can be read, for example [onFailed]. */
    internal fun onSlab(ink: Color): Pock8sColors = withInk(ink)

    /** One [ink] for all text. The tint of an escape is thinner than in the full palette, so this ink keeps 4.5:1 on it. */
    private fun withInk(ink: Color) = Pock8sColors(
        isDark = isDark,
        canvas = canvas,
        surface = surface,
        raised = raised,
        line = line,
        outline = outline,
        text = ink,
        textMuted = ink,
        accent = accent,
        onAccent = onAccent,
        selected = selected,
        selectedChip = selectedChip,
        onFailed = onFailed,
        escapeBackground = ink.copy(alpha = LIGHT_ESCAPE),
        scrim = scrim,
        status = status,
        environments = environments,
        sources = sources,
    )

    companion object {
        private const val LINE_TINT = 0.16f
        private const val MATCH_TINT = 0.32f
        private const val SOURCE_TINT = 0.18f
        private const val HATCH_GROUND = 0.15f
        private const val LIGHT_ESCAPE = 0.1f
        private const val HOLD_GROUND = 0.25f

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

        private val darkSources = listOf(
            Color(0xFF7FD4E8),
            Color(0xFFE89AD8),
            Color(0xFFA4AEFF),
            Color(0xFFE3C17F),
            Color(0xFF8EDDC0),
            Color(0xFFF0A585),
            Color(0xFFC3DC7F),
            Color(0xFFD2B3F2),
        )

        val Dark: Pock8sColors = Pock8sColors(
            isDark = true,
            canvas = Color(0xFF191919),
            surface = Color(0xFF202020),
            raised = Color(0xFF292929),
            line = Color(0xFF3D3D3D),
            outline = Color(0xFF7A7A7A),
            text = Color(0xFFEAEAEA),
            textMuted = Color(0xFFA6A6A6),
            accent = Color(0xFF8FA8FF),
            onAccent = Color(0xFF0B1A4A),
            selected = Color(0x248FA8FF),
            selectedChip = Color(0x3D8FA8FF),
            onFailed = Color(0xFF191919),
            escapeBackground = Color(0x33EAEAEA),
            scrim = Color(0x99080808),
            status = darkStatus,
            environments = darkEnvironments,
            sources = darkSources,
        )

        /** Same colours as [Dark] on pure black, for OLED panels. Raised chrome keeps a faint lift so edges stay visible. */
        val TrueBlack: Pock8sColors = Pock8sColors(
            isDark = true,
            canvas = Color(0xFF000000),
            surface = Color(0xFF000000),
            raised = Color(0xFF121212),
            line = Color(0xFF303030),
            outline = Color(0xFF7A7A7A),
            text = Color(0xFFEAEAEA),
            textMuted = Color(0xFFA6A6A6),
            accent = Color(0xFF8FA8FF),
            onAccent = Color(0xFF0B1A4A),
            selected = Color(0x248FA8FF),
            selectedChip = Color(0x3D8FA8FF),
            onFailed = Color(0xFF191919),
            escapeBackground = Color(0x40EAEAEA),
            scrim = Color(0xB3000000),
            status = darkStatus,
            environments = darkEnvironments,
            sources = darkSources,
        )

        /** A grey page, a step off white. Status hues are darkened to keep 4.5:1 against white and against the canvas. */
        val Light: Pock8sColors = Pock8sColors(
            isDark = false,
            canvas = Color(0xFFF2F2F2),
            surface = Color(0xFFFFFFFF),
            raised = Color(0xFFFAFAFA),
            line = Color(0xFFD4D4D4),
            outline = Color(0xFF878787),
            text = Color(0xFF1B1B1B),
            textMuted = Color(0xFF5C5C5C),
            accent = Color(0xFF2B55CC),
            onAccent = Color(0xFFFFFFFF),
            selected = Color(0x172B55CC),
            selectedChip = Color(0x2B2B55CC),
            onFailed = Color(0xFFFFFFFF),
            escapeBackground = Color(0x261B1B1B),
            scrim = Color(0x661B1B1B),
            status = mapOf(
                HealthState.HEALTHY to Color(0xFF157B4D),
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
            sources = listOf(
                Color(0xFF006E86),
                Color(0xFFA2307C),
                Color(0xFF3D4DBA),
                Color(0xFF765700),
                Color(0xFF1C7458),
                Color(0xFFAA471C),
                Color(0xFF4B6900),
                Color(0xFF7540AA),
            ),
        )
    }
}

internal val LocalPock8sColors = staticCompositionLocalOf { Pock8sColors.Dark }
