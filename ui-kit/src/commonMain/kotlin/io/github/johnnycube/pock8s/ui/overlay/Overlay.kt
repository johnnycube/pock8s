package io.github.johnnycube.pock8s.ui.overlay

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.PANE_FIRST
import io.github.johnnycube.pock8s.ui.keys.quietFocus
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.layout.clearOfEdges
import io.github.johnnycube.pock8s.ui.layout.keepsReach
import io.github.johnnycube.pock8s.ui.layout.screenEdges
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.overlay_close
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * Where a picker or the palette appears (spec, "Adaptive layout"): a bottom sheet on compact windows, a sheet anchored to
 * the dock and at most 480dp wide on medium ones, a popover under the breadcrumb or a centred dialog on expanded ones.
 */
enum class OverlayPlacement {
    BOTTOM_SHEET,
    ANCHORED_SHEET,
    POPOVER,
    DIALOG,
    ;

    /** Sheets grow upward from the thumb; popovers and dialogs read from the top. */
    val growsUpward: Boolean get() = this == BOTTOM_SHEET || this == ANCHORED_SHEET

    companion object {
        fun forPicker(layoutClass: LayoutClass): OverlayPlacement = when (layoutClass) {
            LayoutClass.COMPACT -> BOTTOM_SHEET
            LayoutClass.MEDIUM -> ANCHORED_SHEET
            LayoutClass.EXPANDED -> POPOVER
        }

        fun forPalette(layoutClass: LayoutClass): OverlayPlacement = when (layoutClass) {
            LayoutClass.COMPACT -> BOTTOM_SHEET
            LayoutClass.MEDIUM -> ANCHORED_SHEET
            LayoutClass.EXPANDED -> DIALOG
        }
    }
}

/**
 * Runs its argument when the system's Back is pressed, while it is composed: the app hands in Android's `BackHandler`,
 * which this module does not depend on. The handler composed last wins, so an open sheet goes before the screen and the
 * shell below it. Nothing where the system has no Back.
 */
val LocalSystemBack = staticCompositionLocalOf<@Composable (() -> Unit) -> Unit> { {} }

/**
 * A sheet, popover or dialog drawn in the window's own layout instead of a platform popup. That keeps one focus and
 * semantics tree (screen readers announce [title] as a pane) and makes every state screenshot-testable. The system's Back
 * and the keyboard's Esc close it before they reach the screen below. The scrim closes it on tap; it is invisible to
 * screen readers, which use the close button.
 *
 * While it is open nothing around it is in reach of a screen reader or the keyboard ([SheetCover]), and of several only the
 * one opened last is. The focus moves into it when it opens, without a ring on any of its buttons, so the first Tab goes to
 * the first of them, unless a field in it takes it. Tab goes round in it and the arrows stop at its edge. A screen reader is
 * brought to its title; content that shows the title itself marks it with [sheetTitle]. When it closes, the control that
 * opened it has the focus again, and the screen reader is back where it was ([FocusAfterOverlay]).
 *
 * [bottomInset] keeps an anchored sheet above the dock; [popoverOffset] places a popover under the breadcrumb. A sheet stands
 * on the [keyboard], the platform's by default, and not a dock's height above it; it ends below the status bar, and what is
 * in it stays clear of the camera's cutout and the gesture bar ([clearOfEdges]). A popover and a dialog keep their place
 * and end above the keyboard, so what is in them scrolls to its end.
 */
@Composable
fun Overlay(
    title: String,
    placement: OverlayPlacement,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
    popoverOffset: PaddingValues = PaddingValues(0.dp),
    heightFraction: Float = 0.7f,
    showTitle: Boolean = true,
    keyboard: WindowInsets = WindowInsets.ime,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = Pock8sTheme.colors
    val focusAfter = LocalFocusAfterOverlay.current
    val focus = rememberOverlayFocus()
    val cover = LocalSheetCover.current
    val region = LocalSheetRegion.current ?: cover?.root
    val covered = remember(cover, region) { region?.let(SheetCover::OpenPanel) }
    LocalSystemBack.current(onDismiss)
    DisposableEffect(focusAfter, cover, covered) {
        // The focus moves into the panel a frame from now, so this is still the control that opened it.
        val sheet = focusAfter?.opened()
        if (covered != null) cover?.opened(covered)
        onDispose {
            // First: what is around the sheet takes no focus before.
            if (covered != null) cover?.closed(covered)
            if (sheet != null) focusAfter.closed(sheet)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.scrim)
                // A tap outside dismisses; the keyboard has Esc and the close button, so Tab does not stop on the dim.
                .focusProperties { canFocus = false }
                .coversWithoutAName()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        )
        val maxPanelHeight = maxHeight * heightFraction
        val shape = if (placement.growsUpward) RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp) else RoundedCornerShape(16.dp)
        // The dock an anchored sheet stands on ends above the gesture bar.
        val dock = if (bottomInset > 0.dp) bottomInset + screenEdges().asPaddingValues().calculateBottomPadding() else 0.dp
        val panel = when (placement) {
            OverlayPlacement.BOTTOM_SHEET ->
                Modifier.align(Alignment.BottomCenter).clearOfEdges(WindowInsetsSides.Top).fillMaxWidth().aboveKeyboard(keyboard)
            OverlayPlacement.ANCHORED_SHEET ->
                Modifier
                    .align(Alignment.BottomCenter)
                    .clearOfEdges(WindowInsetsSides.Top)
                    .padding(bottom = dock)
                    .widthIn(max = Dimensions.SheetMaxWidth)
                    .fillMaxWidth()
                    .aboveKeyboard(keyboard)
            OverlayPlacement.POPOVER ->
                Modifier
                    .align(Alignment.TopStart)
                    .clearOfEdges(WindowInsetsSides.Horizontal)
                    .padding(popoverOffset)
                    .width(Dimensions.PopoverWidth)
            OverlayPlacement.DIALOG ->
                Modifier
                    .align(Alignment.TopCenter)
                    // Of the bottom only a panel feels it that would reach that far.
                    .clearOfEdges(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                    .padding(top = maxHeight * 0.12f)
                    .widthIn(max = Dimensions.PaletteDialogWidth)
                    .fillMaxWidth()
        }
        // A sheet reaches the window's edges, and what is in it stands beside the camera and above the gesture bar. After
        // aboveKeyboard: what the keyboard or the dock below the sheet covers has kept clear of the bar already.
        val inside = when (placement) {
            OverlayPlacement.BOTTOM_SHEET -> Modifier.clearOfEdges(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
            OverlayPlacement.ANCHORED_SHEET -> Modifier.clearOfEdges(WindowInsetsSides.Bottom)
            OverlayPlacement.POPOVER, OverlayPlacement.DIALOG -> Modifier
        }
        // The room a popover or a dialog may take. Around the panel and not on it: aboveKeyboard measures from where it ends,
        // and a panel that shrank would move that. A sheet stands on the keyboard and pads itself.
        val room = if (placement.growsUpward) Modifier else Modifier.aboveKeyboard(keyboard)
        Box(Modifier.fillMaxSize().then(room)) {
            Surface(
                shape = shape,
                color = colors.raised,
                contentColor = colors.text,
                border = BorderStroke(1.dp, colors.line),
                shadowElevation = 12.dp,
                modifier = modifier
                    .then(panel)
                    .heightIn(max = maxPanelHeight)
                    .escDismisses(onDismiss)
                    .overlayFocus(focus)
                    .stepsBack { covered != null && cover?.covers(covered) == true }
                    .semantics {
                        this[SheetPanel] = Unit
                        paneTitle = title
                        isTraversalGroup = true
                        traversalIndex = OVERLAY_FIRST
                    },
            ) {
                Column(inside) {
                    Box(Modifier.quietFocus(focus.start))
                    if (showTitle) {
                        Row(
                            Modifier.fillMaxWidth().keepsReach().padding(start = 20.dp, end = 4.dp, top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                title,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f).semantics { heading() }.then(focus.title.modifier).focusable(),
                            )
                            IconAction(Pock8sIcons.Close, stringResource(Res.string.overlay_close), onDismiss, tint = colors.textMuted)
                        }
                    }
                    CompositionLocalProvider(LocalOverlayFocus provides focus) { content() }
                    Box(Modifier.quietFocus(focus.end))
                }
            }
        }
        // Here and not above: the panel is composed with the box's constraints, after the effects outside it.
        ComesInto(focus)
    }
}

/** Esc with the focus in what this is on, before the shell sees it. */
internal fun Modifier.escDismisses(onDismiss: () -> Unit): Modifier = onKeyEvent { event ->
    val esc = event.key == Key.Escape && event.type == KeyEventType.KeyDown
    if (esc) onDismiss()
    esc
}

/** Before the panes, which a screen reader goes through in their own order ([PANE_FIRST]). */
private const val OVERLAY_FIRST = 2 * PANE_FIRST

/**
 * The scrim is in front of everything, so a screen reader cannot get behind it, and says nothing itself. First in the
 * chain, as it takes away only the semantics of what comes after it: behind `clickable`, its tap stayed and was read as
 * an unnamed button. Without any semantics the scrim would cover nothing for a screen reader, and what is behind the
 * sheet would be read; an empty group counts as something and has nothing to say.
 */
private fun Modifier.coversWithoutAName(): Modifier = clearAndSetSemantics { selectableGroup() }
