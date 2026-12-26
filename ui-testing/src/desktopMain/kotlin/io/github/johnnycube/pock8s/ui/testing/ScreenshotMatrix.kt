package io.github.johnnycube.pock8s.ui.testing

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.ThresholdValidator
import io.github.johnnycube.pock8s.ui.activity.ActivityTiming
import io.github.johnnycube.pock8s.ui.activity.LocalActivityTiming
import io.github.johnnycube.pock8s.ui.layout.AdaptiveLayout
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLargeRows
import io.github.johnnycube.pock8s.ui.layout.ProvideLayoutClass
import io.github.johnnycube.pock8s.ui.overlay.ProvideSheetCover
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import io.github.takahirom.roborazzi.captureRoboImage
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Window sizes of the matrix, one per [LayoutClass], in dp at density 1. Compact is a phone in portrait, medium an
 * unfolded foldable or a small tablet, expanded a tablet in landscape or a desktop window.
 */
enum class ScreenshotSize(val layoutClass: LayoutClass, val width: Int, val height: Int) {
    COMPACT(LayoutClass.COMPACT, 400, 860),
    MEDIUM(LayoutClass.MEDIUM, 720, 960),
    EXPANDED(LayoutClass.EXPANDED, 1280, 800),
}

/** Themes of the matrix. True black is the dark palette on black and is captured only where it differs in layout. */
enum class ScreenshotTheme(val variant: ThemeVariant) {
    DARK(ThemeVariant.DARK),
    LIGHT(ThemeVariant.LIGHT),
    TRUE_BLACK(ThemeVariant.TRUE_BLACK),
}

/** One cell of the matrix, handed to the content so it can adapt its sample data. */
data class ScreenshotVariant(val size: ScreenshotSize, val theme: ScreenshotTheme) {
    val layoutClass: LayoutClass get() = size.layoutClass
    val fileName: String get() = "${size.name.lowercase()}-${theme.name.lowercase().replace('_', '-')}.png"
}

/**
 * The screenshot matrix every UI task needs (CONTRIBUTING.md, "Tests"): compact, medium and expanded width, in dark
 * and light. Renders on the JVM desktop target with Roborazzi (decision 0001), so no emulator and no Robolectric.
 *
 * Golden images live next to the tests, in `<module>/screenshots/<name>/<size>-<theme>.png`, and are committed.
 * `./gradlew build` verifies them (`roborazzi.test.verify=true` in `gradle.properties`); record new ones with
 * `./gradlew recordRoborazziDesktop`. The fonts are bundled in ui-kit, so text renders the same on every machine; a
 * tiny pixel threshold absorbs anti-aliasing differences between JDKs.
 *
 * Usage from any UI module's `desktopTest`:
 *
 *     @Test fun dock() = ScreenshotMatrix.capture("context-dock", height = 140) { ContextDock(sampleState, actions) }
 */
@OptIn(ExperimentalTestApi::class)
object ScreenshotMatrix {
    val sizes: List<ScreenshotSize> = ScreenshotSize.entries
    val themes: List<ScreenshotTheme> = listOf(ScreenshotTheme.DARK, ScreenshotTheme.LIGHT)

    /**
     * How long one rendering may take. The default of a minute is too short when `./gradlew build` runs lint, native
     * compilations and several test JVMs in parallel on a small machine; a slow render is not a failed one. Nothing in a
     * test waits for this time: it only ends a test that hangs. The root build file sets the same limit for the runTest
     * that Compose wraps around every desktop test, which does not know this one.
     */
    val TEST_TIMEOUT: Duration = 5.minutes

    /** Share of pixels that may differ before a comparison fails: anti-aliasing, not layout. */
    const val CHANGE_THRESHOLD: Float = 0.002f

    val options: RoborazziOptions = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(resultValidator = ThresholdValidator(CHANGE_THRESHOLD)),
    )

    /**
     * Captures [content] in every cell of [sizes] by [themes], and checks that a screen reader hears each control once
     * ([assertSaidOnce]) and that each is large enough for a finger ([assertTouchTargets]), as every capture here does. [height] overrides the window height for components that
     * do not need a whole screen. [interact] runs after the first composition, for states reached by input such as an
     * open picker; it receives the cell so it can find size-specific nodes.
     */
    fun capture(
        name: String,
        sizes: List<ScreenshotSize> = this.sizes,
        themes: List<ScreenshotTheme> = this.themes,
        height: Int? = null,
        interact: DesktopComposeUiTest.(ScreenshotVariant) -> Unit = {},
        content: @Composable (ScreenshotVariant) -> Unit,
    ) {
        for (size in sizes) {
            for (theme in themes) {
                val variant = ScreenshotVariant(size, theme)
                render(variant, height ?: size.height, content = content) {
                    interact(variant)
                    waitForIdle()
                    assertSaidOnce()
                    assertTouchTargets()
                    onRoot().captureRoboImage("screenshots/$name/${variant.fileName}", roborazziOptions = options)
                }
            }
        }
    }

    /** Width of the large-font cell: the narrowest phone, in dp. */
    const val LARGE_FONT_WIDTH: Int = 320

    /** Android's font size setting at 200 %, the scale WCAG asks text to survive. */
    const val LARGE_FONT_SCALE: Float = 2f

    /**
     * Captures [content] with large text: font scale [LARGE_FONT_SCALE] in a compact window [LARGE_FONT_WIDTH] dp wide, in
     * every theme of [themes], as `screenshots/<name>/large-font-<theme>.png`. [height] is the window's: tall enough by
     * default to show a whole settings page, so a golden shows every line wrapping and nothing cut. [nonLinear] scales
     * the font as Android 14 and newer do ([NonLinearFontScale]) instead of doubling every size.
     */
    fun captureLargeFont(
        name: String,
        themes: List<ScreenshotTheme> = this.themes,
        height: Int = 1600,
        nonLinear: Boolean = false,
        content: @Composable (ScreenshotVariant) -> Unit,
    ) {
        for (theme in themes) {
            val variant = ScreenshotVariant(ScreenshotSize.COMPACT, theme)
            runDesktopComposeUiTest(width = LARGE_FONT_WIDTH, height = height, testTimeout = TEST_TIMEOUT) {
                setContent {
                    val density = LocalDensity.current
                    val scaled = if (nonLinear) NonLinearFontScale(density.density) else Density(density.density, LARGE_FONT_SCALE)
                    CompositionLocalProvider(LocalDensity provides scaled) {
                        Themed(variant) { content(variant) }
                    }
                }
                waitForIdle()
                val file = "large-font-${theme.name.lowercase().replace('_', '-')}.png"
                assertSaidOnce()
                assertTouchTargets()
                onRoot().captureRoboImage("screenshots/$name/$file", roborazziOptions = options)
            }
        }
    }

    /** A phone held sideways, in dp: wide as a tablet, and as low as no other window. */
    const val SIDEWAYS_WIDTH: Int = 915
    const val SIDEWAYS_HEIGHT: Int = 412

    /**
     * Renders [content] on a phone held sideways, with the size class that the app's root ([AdaptiveLayout]) gives such a
     * window, and not a forced one.
     */
    fun renderSideways(theme: ScreenshotTheme, content: @Composable () -> Unit, block: DesktopComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = SIDEWAYS_WIDTH, height = SIDEWAYS_HEIGHT, testTimeout = TEST_TIMEOUT) {
            setContent { Themed(ScreenshotVariant(ScreenshotSize.COMPACT, theme)) { AdaptiveLayout { content() } } }
            waitForIdle()
            block()
        }

    /** [renderSideways] as `screenshots/<name>/sideways-<theme>.png`, in every theme of [themes]. */
    fun captureSideways(name: String, themes: List<ScreenshotTheme> = this.themes, content: @Composable () -> Unit) {
        for (theme in themes) {
            renderSideways(theme, content) {
                val file = "sideways-${theme.name.lowercase().replace('_', '-')}.png"
                assertSaidOnce()
                assertTouchTargets()
                onRoot().captureRoboImage("screenshots/$name/$file", roborazziOptions = options)
            }
        }
    }

    /**
     * Renders [content] in a window of any size, in dp, at [fontScale], with the size class that the app's root
     * ([AdaptiveLayout]) gives such a window: for widths between the cells of the matrix and for a phone held sideways with
     * large text.
     */
    fun renderWindow(
        width: Int,
        height: Int,
        theme: ScreenshotTheme = ScreenshotTheme.DARK,
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
        block: DesktopComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = width, height = height, testTimeout = TEST_TIMEOUT) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                Themed(ScreenshotVariant(ScreenshotSize.COMPACT, theme)) { AdaptiveLayout { content() } }
            }
        }
        waitForIdle()
        block()
    }

    /** [renderWindow] as `screenshots/<name>/<file>-<theme>.png`, in every theme of [themes], after [interact]. */
    fun captureWindow(
        name: String,
        file: String,
        width: Int,
        height: Int,
        themes: List<ScreenshotTheme> = this.themes,
        fontScale: Float = 1f,
        interact: DesktopComposeUiTest.() -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        for (theme in themes) {
            renderWindow(width, height, theme, fontScale, content) {
                interact()
                waitForIdle()
                val image = "$file-${theme.name.lowercase().replace('_', '-')}.png"
                assertSaidOnce()
                assertTouchTargets()
                onRoot().captureRoboImage("screenshots/$name/$image", roborazziOptions = options)
            }
        }
    }

    /**
     * Renders [content] in one cell without capturing, for Compose UI tests that need a forced size class and the real
     * theme (fonts included, so text measures as in the app).
     */
    fun render(
        variant: ScreenshotVariant,
        height: Int = variant.size.height,
        content: @Composable (ScreenshotVariant) -> Unit,
        block: DesktopComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = variant.size.width, height = height, testTimeout = TEST_TIMEOUT) {
        setContent { Themed(variant) { content(variant) } }
        waitForIdle()
        block()
    }
}

/** [content] as the app shows it when the user chose large rows and keys in its settings. */
@Composable
fun LargeRows(content: @Composable () -> Unit) = CompositionLocalProvider(LocalLargeRows provides true, content = content)

/**
 * Theme, size class and a canvas-coloured background, as the app provides them at its root. Activity indicators get
 * [ActivityTiming.Still]: busy states show without the delay and draw one fixed frame, so their screenshots are
 * deterministic. A test of the timing itself provides [ActivityTiming.Default] inside its content.
 */
@Composable
fun Themed(variant: ScreenshotVariant, content: @Composable () -> Unit) {
    Pock8sTheme(variant.theme.variant) {
        ProvideLayoutClass(variant.layoutClass) {
            CompositionLocalProvider(LocalActivityTiming provides ActivityTiming.Still) {
                Surface(Modifier.fillMaxSize(), color = Pock8sTheme.colors.canvas, contentColor = Pock8sTheme.colors.text) {
                    // As in the shell: what an open sheet covers is out of reach for a test too.
                    ProvideSheetCover(content)
                }
            }
        }
    }
}
