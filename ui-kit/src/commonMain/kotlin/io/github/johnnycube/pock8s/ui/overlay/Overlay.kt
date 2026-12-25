package io.github.johnnycube.pock8s.ui.overlay

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.layout.clearOfEdges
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
 * and the keyboard's Esc close it before they reach the screen below, the focus moves into it when it opens (unless a
 * field in it takes it), Tab and the arrows stay in it, and the control that opened it has the focus again when it closes
 * ([FocusAfterOverlay]). The scrim closes it on tap; it is invisible to screen readers, which use the close button.
 *
 * [bottomInset] keeps an anchored sheet above the dock; [popoverOffset] places a popover under the breadcrumb. A sheet stands
 * on the [keyboard], the platform's by default, and not a dock's height above it; it ends below the status bar, and what is
 * in it stays clear of the camera's cutout and the gesture bar ([clearOfEdges]).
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
    val panelFocus = remember { FocusRequester() }
    var focusInside by remember { mutableStateOf(false) }
    LocalSystemBack.current(onDismiss)
    DisposableEffect(focusAfter) {
        // The focus moves into the panel a frame from now, so this is still the control that opened it.
        val sheet = focusAfter?.opened()
        onDispose { if (sheet != null) focusAfter.closed(sheet) }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.scrim)
                // A tap outside dismisses; the keyboard has Esc and the close button, so Tab does not stop on the dim.
                .focusProperties { canFocus = false }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
                .clearAndSetSemantics {},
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
                    .clearOfEdges(WindowInsetsSides.Horizontal)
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
        Surface(
            shape = shape,
            color = colors.raised,
            contentColor = colors.text,
            border = BorderStroke(1.dp, colors.line),
            shadowElevation = 12.dp,
            modifier = modifier
                .then(panel)
                .heightIn(max = maxPanelHeight)
                .onKeyEvent { event ->
                    val esc = event.key == Key.Escape && event.type == KeyEventType.KeyDown
                    if (esc) onDismiss()
                    esc
                }
                .onFocusChanged { focusInside = it.hasFocus }
                .focusRequester(panelFocus)
                // Only the keys that walk the focus are kept in: the palette or another sheet may still take it.
                .focusProperties { onExit = { if (requestedFocusDirection in WALKING) cancelFocusChange() } }
                .focusTarget()
                .semantics {
                    paneTitle = title
                    isTraversalGroup = true
                    traversalIndex = -1f
                },
        ) {
            Column(inside) {
                if (showTitle) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
                        IconAction(Pock8sIcons.Close, stringResource(Res.string.overlay_close), onDismiss, tint = colors.textMuted)
                    }
                }
                content()
            }
        }
        // Here and not above: the panel is composed with the box's constraints, after the effects outside it.
        LaunchedEffect(Unit) {
            // A field of the content that asked for the focus as it appeared keeps it.
            withFrameNanos { }
            if (!focusInside) panelFocus.requestFocus()
        }
    }
}

private val WALKING = setOf(
    FocusDirection.Next,
    FocusDirection.Previous,
    FocusDirection.Up,
    FocusDirection.Down,
    FocusDirection.Left,
    FocusDirection.Right,
)
