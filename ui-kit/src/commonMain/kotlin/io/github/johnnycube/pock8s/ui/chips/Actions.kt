package io.github.johnnycube.pock8s.ui.chips

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.activity.keptWhileBusy
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme

/**
 * A stand-alone text action: Show all, Manage, Dismiss, Cancel. Its label is ink like the text around it, so the line
 * under it, and not a colour, tells it from a label. Never inside a row of a list; use [RowAction] there. A [busy]
 * action keeps its colours; the caller ignores its taps.
 */
@Composable
fun TextAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.focusReturnsHere(),
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = Pock8sTheme.colors.text).keptWhileBusy(busy),
    ) {
        ProvideTextStyle(LocalTextStyle.current.copy(textDecoration = TextDecoration.Underline)) { content() }
    }
}

/**
 * An action inside a row: Copy check beside a missing permission, Show beside a hidden value. An edge instead of the
 * line of [TextAction], because underlined words in a list read as links. It takes the room of a text button.
 * [onSelectedRow] is true on a row with [selectedRow]: the grey edge is too faint on its tint, so the edge is the accent.
 */
@Composable
fun RowAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    onSelectedRow: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = Pock8sTheme.colors
    val edge = when {
        !enabled -> colors.line
        onSelectedRow -> colors.accent
        else -> colors.outline
    }
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.focusReturnsHere(),
        enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
        border = BorderStroke(1.dp, edge),
        contentPadding = contentPadding,
        content = content,
    )
}

/**
 * A filter or a choice as a chip. Selected, it has the accent's tint and an edge twice as wide, never the tint alone. One of
 * several of which only one can be chosen has the [role] of a radio button and stands in a `selectableGroup`.
 */
@Composable
fun ToggleChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    role: Role = Role.Checkbox,
) {
    val colors = Pock8sTheme.colors
    FocusRingInsideEdge(selected) {
        FilterChip(
            selected = selected,
            onClick = onClick,
            label = label,
            modifier = modifier.focusReturnsHere().semantics { this.role = role },
            enabled = enabled,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = colors.selectedChip, selectedLabelColor = colors.text),
            border = FilterChipDefaults.filterChipBorder(
                enabled = enabled,
                selected = selected,
                selectedBorderColor = colors.accent,
                selectedBorderWidth = 2.dp,
            ),
        )
    }
}

/** The look of a selected row: a thin tint of the accent and a bar of it at the leading edge. Draws nothing otherwise. */
@Composable
fun Modifier.selectedRow(selected: Boolean): Modifier {
    if (!selected) return this
    val colors = Pock8sTheme.colors
    return background(colors.selected).drawBehind { drawRect(colors.accent, size = Size(4.dp.toPx(), size.height)) }
}
