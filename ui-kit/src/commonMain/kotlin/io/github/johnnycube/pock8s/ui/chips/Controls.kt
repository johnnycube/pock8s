package io.github.johnnycube.pock8s.ui.chips

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.input.onSecondaryClick
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme

/**
 * A context value: cluster, namespace or kind. A tap opens its picker, a long press or a right click jumps back to the
 * previous value (spec, "Context dock"). The touch target is 48dp high whatever the visible pill, and screen readers
 * get both actions by name.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContextChip(
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    clickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    longClickLabel: String? = null,
    border: Color = Pock8sTheme.colors.outline,
    selected: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = Pock8sTheme.colors
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = Dimensions.MinTouchTarget, minHeight = Dimensions.MinTouchTarget)
            .focusReturnsHere()
            .combinedClickable(
                onClickLabel = clickLabel,
                role = Role.Button,
                onLongClickLabel = longClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .semantics { contentDescription = description }
            .then(if (onLongClick != null) Modifier.onSecondaryClick(onLongClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) colors.accent else border),
            color = if (selected) colors.selected else Color.Transparent,
            contentColor = colors.text,
            // The chip's description says it all; the drawn text would only repeat it.
            modifier = Modifier.heightIn(min = 38.dp).clearAndSetSemantics {},
        ) {
            Row(
                modifier = Modifier.heightIn(min = 38.dp).padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/** A square icon button with a 48dp target. The icon grows with the text beside it as far as the target has room, as in poctos. */
@Composable
fun IconAction(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Pock8sTheme.colors.text,
    size: Dp = Dimensions.MinTouchTarget,
) {
    Box(
        modifier = modifier
            .sizeIn(minWidth = Dimensions.MinTouchTarget, minHeight = Dimensions.MinTouchTarget)
            .size(size)
            .clip(CircleShape)
            .focusReturnsHere()
            .clickable(interactionSource = null, indication = shapedIndication(CircleShape), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(minOf(22.dp.scaledLikeText(), size - 8.dp)))
    }
}

/**
 * The command button: a colon in the accent colour, the k9s key that opens command mode. Text, not an icon, because the
 * colon is the thing an expert recognises.
 */
@Composable
fun CommandButton(description: String, onClick: () -> Unit, modifier: Modifier = Modifier, label: String = ":") {
    val colors = Pock8sTheme.colors
    Box(
        modifier = modifier
            .size(Dimensions.MinTouchTarget)
            .clip(CommandShape)
            .focusReturnsHere()
            .clickable(interactionSource = null, indication = shapedIndication(CommandShape), role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Surface(color = colors.accent, contentColor = colors.onAccent, shape = RoundedCornerShape(12.dp), modifier = Modifier.size(42.dp)) {
            Box(contentAlignment = Alignment.Center) {
                // Said in place of the colon and not beside it.
                Text(
                    label,
                    Modifier.spokenAs(description),
                    style = Pock8sTheme.type.code.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize),
                )
            }
        }
    }
}

private val CommandShape = RoundedCornerShape(14.dp)

/** A removable scope pill in the palette input: removing the namespace pill searches all namespaces. */
@Composable
fun ScopePill(
    label: String,
    removeDescription: String,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    leading: @Composable () -> Unit = {},
) {
    val colors = Pock8sTheme.colors
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = colors.raised,
        border = BorderStroke(1.dp, colors.outline),
        contentColor = colors.text,
        modifier = modifier.heightIn(min = Dimensions.MinTouchTarget),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 10.dp)) {
            leading()
            Text(label, style = Pock8sTheme.type.monoSmall, modifier = Modifier.padding(start = 6.dp))
            IconAction(Pock8sIcons.Close, removeDescription, onRemove, tint = colors.textMuted, size = Dimensions.MinTouchTarget)
        }
    }
}

/** A key of the palette's token row: inserts a sigil that would otherwise need a keyboard layer switch. */
@Composable
fun TokenKey(text: String, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Pock8sTheme.colors
    Box(
        modifier = modifier
            .sizeIn(minWidth = Dimensions.MinTouchTarget, minHeight = Dimensions.MinTouchTarget)
            .focusReturnsHere()
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = colors.raised,
            border = BorderStroke(1.dp, colors.outline),
            contentColor = colors.text,
        ) {
            Text(
                text,
                style = Pock8sTheme.type.monoSmall,
                modifier = Modifier.spokenAs(description).padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}
