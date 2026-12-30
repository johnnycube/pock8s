package io.github.johnnycube.pock8s.ui.overlay

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics

/**
 * Which parts of the window the open sheets leave in reach of a screen reader and the keyboard. One for a window; the shell
 * provides it. A sheet ([Overlay]) is drawn in the window's own layout, so nothing but this closes off what is around it.
 *
 * The parts are [Region]s ([SheetRegion]). A sheet belongs to the region it is composed in, and every region without it
 * steps back while it is open: the other pane, the content of the screen the sheet stands over, the dock.
 */
@Stable
class SheetCover {
    /** A part of the window. It knows how many of the open sheets are in it, or in a region inside it. */
    @Stable
    class Region internal constructor(internal val parent: Region?) {
        internal var holds by mutableIntStateOf(0)
        internal var keeps by mutableIntStateOf(0)
    }

    /** One open [Overlay]. */
    @Stable
    internal class OpenPanel(val region: Region)

    /** The window itself: a sheet composed in no other region covers them all. */
    val root = Region(null)

    /** The open sheets, the one opened last at the end. */
    private val sheets = mutableStateListOf<OpenPanel>()

    /** Any sheet is open. */
    val any: Boolean get() = sheets.isNotEmpty()

    private var questions by mutableIntStateOf(0)

    /** A question before a write or a paste is open, in a sheet or in a screen of its own ([HoldsKeys]). */
    val asks: Boolean get() = questions > 0

    internal fun asked() {
        questions++
    }

    internal fun answered() {
        questions--
    }

    /** [region] steps back: a sheet is open outside it, and nothing in it has to stay in reach ([StaysInReach]). */
    internal fun covers(region: Region): Boolean = sheets.size > region.holds && region.keeps == 0

    internal fun covers(sheet: OpenPanel): Boolean = sheet in sheets && sheets.last() !== sheet

    internal fun opened(sheet: OpenPanel) {
        sheets += sheet
        sheet.region.andAround().forEach { it.holds++ }
    }

    internal fun closed(sheet: OpenPanel) {
        sheets -= sheet
        sheet.region.andAround().forEach { it.holds-- }
    }

    internal fun Region.andAround(): Sequence<Region> = generateSequence(this) { it.parent }
}

/** While this is shown the keys of the shell stay off, so that what is typed at a question opens nothing over it. */
@Composable
internal fun HoldsKeys() {
    val cover = LocalSheetCover.current ?: return
    DisposableEffect(cover) {
        cover.asked()
        onDispose { cover.answered() }
    }
}

/** Null where a sheet stands alone. */
val LocalSheetCover = staticCompositionLocalOf<SheetCover?> { null }

/** The region a sheet composed here belongs to; null for the window itself. */
internal val LocalSheetRegion = staticCompositionLocalOf<SheetCover.Region?> { null }

/** One [SheetCover] for [content]: the one that is there already, or a new one, as for a screen outside the shell. */
@Composable
fun ProvideSheetCover(content: @Composable () -> Unit) {
    val cover = LocalSheetCover.current ?: remember { SheetCover() }
    CompositionLocalProvider(LocalSheetCover provides cover, content = content)
}

/**
 * A part of the window that steps back while a sheet is open elsewhere: no screen reader finds anything in it and no key
 * moves the focus into it. A sheet composed inside belongs to it and leaves it in reach. So a screen puts what it shows into
 * a region and its sheets beside that region, not into it.
 */
@Composable
fun SheetRegion(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val cover = LocalSheetCover.current
    if (cover == null) {
        Box(modifier, content = content)
        return
    }
    val parent = LocalSheetRegion.current ?: cover.root
    val region = remember(parent) { SheetCover.Region(parent) }
    Box(modifier.stepsBack { cover.covers(region) }) {
        CompositionLocalProvider(LocalSheetRegion provides region) { content() }
    }
}

/**
 * Whether the region around this place steps back now, for what speaks by itself and has to wait until it is heard. It
 * reads state, so a snapshot flow can follow it. False where nothing provides a [SheetCover].
 */
@Composable
fun rememberSteppedBack(): () -> Boolean {
    val cover = LocalSheetCover.current
    val region = LocalSheetRegion.current
    return remember(cover, region) { { cover != null && region != null && cover.covers(region) } }
}

/** For a part of the window that never holds a sheet, as the dock: it steps back while any sheet is open. */
@Composable
fun Modifier.outOfReachUnderSheets(): Modifier {
    val cover = LocalSheetCover.current ?: return this
    return stepsBack { cover.any }
}

/**
 * While [on], the regions around this place stay in reach of a sheet beside them, for a countdown that can still be
 * cancelled. What else is in them has to be in a region of its own, which steps back.
 */
@Composable
fun StaysInReach(on: Boolean) {
    val cover = LocalSheetCover.current ?: return
    val region = LocalSheetRegion.current ?: return
    DisposableEffect(cover, region, on) {
        val kept = if (on) with(cover) { region.andAround() }.toList() else emptyList()
        kept.forEach { it.keeps++ }
        onDispose { kept.forEach { it.keeps-- } }
    }
}

/**
 * The state is read when the focus is asked for and not kept from the composition, so a sheet that closes gives the focus
 * back to a control in here at once.
 */
@Composable
internal fun Modifier.stepsBack(covered: () -> Boolean): Modifier = this
    .focusProperties { if (covered()) onEnter = { cancelFocusChange() } }
    .then(if (covered()) Modifier.clearAndSetSemantics {} else Modifier)
    .focusGroup()

/** On the panel of a sheet, for tests. */
val SheetPanel = SemanticsPropertyKey<Unit>("SheetPanel")
