package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.terminal.generated.Res
import io.github.johnnycube.pock8s.feature.terminal.generated.key_alt
import io.github.johnnycube.pock8s.feature.terminal.generated.key_ctrl
import io.github.johnnycube.pock8s.feature.terminal.generated.key_dash
import io.github.johnnycube.pock8s.feature.terminal.generated.key_down
import io.github.johnnycube.pock8s.feature.terminal.generated.key_end
import io.github.johnnycube.pock8s.feature.terminal.generated.key_esc
import io.github.johnnycube.pock8s.feature.terminal.generated.key_home
import io.github.johnnycube.pock8s.feature.terminal.generated.key_left
import io.github.johnnycube.pock8s.feature.terminal.generated.key_page_down
import io.github.johnnycube.pock8s.feature.terminal.generated.key_page_up
import io.github.johnnycube.pock8s.feature.terminal.generated.key_pipe
import io.github.johnnycube.pock8s.feature.terminal.generated.key_right
import io.github.johnnycube.pock8s.feature.terminal.generated.key_slash
import io.github.johnnycube.pock8s.feature.terminal.generated.key_tab
import io.github.johnnycube.pock8s.feature.terminal.generated.key_tilde
import io.github.johnnycube.pock8s.feature.terminal.generated.key_up
import io.github.johnnycube.pock8s.feature.terminal.generated.keys_back
import io.github.johnnycube.pock8s.feature.terminal.generated.keys_more
import io.github.johnnycube.pock8s.feature.terminal.generated.latched
import io.github.johnnycube.pock8s.terminal.TerminalKey
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.LocalLargeRows
import io.github.johnnycube.pock8s.ui.layout.compactByChoice
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal const val KEY_ROW_TAG = "terminal-key-row"

internal fun keyTag(label: String) = "terminal-key-$label"

/**
 * One key of the row: what it shows, what a screen reader says, and what it sends. An arrow shows an icon instead of
 * its label: the bundled fonts have no arrow characters, and a system font would draw them differently on every OS.
 */
private sealed interface RowKey {
    val label: String
    val name: StringResource

    data class Special(
        override val label: String,
        override val name: StringResource,
        val key: TerminalKey,
        val icon: ImageVector? = null,
    ) : RowKey

    data class Character(override val label: String, override val name: StringResource) : RowKey
}

private val FIRST_PAGE: List<RowKey> = listOf(
    RowKey.Special("ESC", Res.string.key_esc, TerminalKey.Escape),
    RowKey.Special("TAB", Res.string.key_tab, TerminalKey.Tab),
    RowKey.Special("LEFT", Res.string.key_left, TerminalKey.Left, Pock8sIcons.Back),
    RowKey.Special("DOWN", Res.string.key_down, TerminalKey.Down, Pock8sIcons.ChevronDown),
    RowKey.Special("UP", Res.string.key_up, TerminalKey.Up, Pock8sIcons.ChevronUp),
    RowKey.Special("RIGHT", Res.string.key_right, TerminalKey.Right, Pock8sIcons.ChevronRight),
)

private val SECOND_PAGE: List<RowKey> = listOf(
    RowKey.Character("|", Res.string.key_pipe),
    RowKey.Character("/", Res.string.key_slash),
    RowKey.Character("-", Res.string.key_dash),
    RowKey.Character("~", Res.string.key_tilde),
    RowKey.Special("HOME", Res.string.key_home, TerminalKey.Home),
    RowKey.Special("END", Res.string.key_end, TerminalKey.End),
    RowKey.Special("PGUP", Res.string.key_page_up, TerminalKey.PageUp),
    RowKey.Special("PGDN", Res.string.key_page_down, TerminalKey.PageDown),
)

/**
 * The keys a phone keyboard lacks, in two pages (spec, "Terminal"): `ESC TAB CTRL ALT` and the arrows, then
 * `| / - ~ HOME END PGUP PGDN`. Ctrl and Alt latch for the next key, from this row or the keyboard, and release after it;
 * a second tap releases them. They stay on both pages, so a latch can reach a key of the other page.
 *
 * Every key is a button of at least 40 by 48 dp with a spoken name; the latches are toggles that say when they are
 * latched. 40 rather than 48 dp wide, so the first page fits a phone 360 dp wide; when the keys do not fit, at large font
 * sizes or on a narrower window, the row scrolls sideways and the page key stays in place. With large keys
 * ([LocalLargeRows]) each is 48 dp wide too, and they take as many lines as they need instead of scrolling.
 *
 * The row is there, dimmed and without effect, while the shell is still being opened, so the surface has its final size
 * before the shell starts and the shell does not get a second size right away. [end] stands after the page key.
 */
@Composable
internal fun KeyRow(
    state: TerminalScreenState,
    onIntent: (TerminalIntent) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    end: (@Composable () -> Unit)? = null,
) {
    Surface(
        color = Pock8sTheme.colors.raised,
        modifier = modifier.fillMaxWidth().alpha(if (enabled) 1f else DISABLED_ALPHA).testTag(KEY_ROW_TAG),
    ) {
        // Above the keyboard of a phone held sideways, where [end] stands here, every dp counts for a second line of output.
        val edge = if (end != null) 2.dp else 4.dp
        Row(Modifier.padding(horizontal = 4.dp, vertical = edge), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
            Keys(state, onIntent, enabled, Modifier.weight(1f))
            // Outside the scrolling part, so the other page is always one tap away.
            val other = if (state.keyPage == 0) Res.string.keys_more else Res.string.keys_back
            KeyFace(
                label = if (state.keyPage == 0) "…" else "‹",
                name = stringResource(other),
                tag = "pages",
                highlighted = false,
                modifier = Modifier.clickable(enabled = enabled, role = Role.Button) {
                    onIntent(TerminalIntent.KeyPage(1 - state.keyPage))
                },
            )
            end?.invoke()
        }
    }
}

@Composable
private fun Keys(state: TerminalScreenState, onIntent: (TerminalIntent) -> Unit, enabled: Boolean, modifier: Modifier) {
    val keys: @Composable () -> Unit = {
        val page = if (state.keyPage == 0) FIRST_PAGE else SECOND_PAGE
        if (state.keyPage == 0) {
            page.take(2).forEach { Key(it, enabled, onIntent) }
            Latch("CTRL", Res.string.key_ctrl, state.ctrl, enabled) { onIntent(TerminalIntent.ToggleCtrl) }
            Latch("ALT", Res.string.key_alt, state.alt, enabled) { onIntent(TerminalIntent.ToggleAlt) }
            page.drop(2).forEach { Key(it, enabled, onIntent) }
        } else {
            Latch("CTRL", Res.string.key_ctrl, state.ctrl, enabled) { onIntent(TerminalIntent.ToggleCtrl) }
            Latch("ALT", Res.string.key_alt, state.alt, enabled) { onIntent(TerminalIntent.ToggleAlt) }
            page.forEach { Key(it, enabled, onIntent) }
        }
    }
    if (LocalLargeRows.current) {
        FlowRow(modifier, Arrangement.spacedBy(2.dp), Arrangement.spacedBy(2.dp)) { keys() }
    } else {
        Row(modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) { keys() }
    }
}

@Composable
private fun Key(key: RowKey, enabled: Boolean, onIntent: (TerminalIntent) -> Unit) {
    KeyFace(
        label = key.label,
        name = stringResource(key.name),
        tag = key.label,
        highlighted = false,
        icon = (key as? RowKey.Special)?.icon,
        modifier = Modifier.clickable(enabled = enabled, role = Role.Button) {
            onIntent(
                when (key) {
                    is RowKey.Special -> TerminalIntent.Key(key.key)
                    is RowKey.Character -> TerminalIntent.Type(key.label)
                },
            )
        },
    )
}

@Composable
private fun Latch(label: String, name: StringResource, latched: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val state = if (latched) stringResource(Res.string.latched) else null
    KeyFace(
        label = label,
        name = stringResource(name),
        tag = label,
        highlighted = latched,
        state = state,
        modifier = Modifier.toggleable(value = latched, enabled = enabled, role = Role.Switch, onValueChange = { onToggle() }),
    )
}

@Composable
private fun KeyFace(
    label: String,
    name: String,
    tag: String,
    highlighted: Boolean,
    modifier: Modifier,
    state: String? = null,
    icon: ImageVector? = null,
) {
    val shape = RoundedCornerShape(6.dp)
    val colors = Pock8sTheme.colors
    Box(
        Modifier
            .defaultMinSize(if (LocalLargeRows.current) Dimensions.MinTouchTarget else 40.dp, Dimensions.MinTouchTarget)
            .clip(shape)
            .border(1.dp, if (highlighted) colors.accent else colors.outline, shape)
            .then(modifier)
            .compactByChoice()
            .semantics {
                contentDescription = name
                state?.let { stateDescription = it }
            }
            .testTag(keyTag(tag)),
        contentAlignment = Alignment.Center,
    ) {
        Surface(color = if (highlighted) colors.accent else colors.raised, shape = shape) {
            // The key's name is its content description; the glyph says nothing a screen reader should read out.
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = colors.text, modifier = Modifier.padding(4.dp).size(20.dp.scaledLikeText()))
                return@Surface
            }
            Text(
                label,
                Modifier
                    .padding(horizontal = 8.dp, vertical = 10.dp)
                    // The glyph says nothing a screen reader should read out; the key's name does.
                    .clearAndSetSemantics {},
                style = Pock8sTheme.type.mono,
                color = if (highlighted) colors.onAccent else colors.text,
                maxLines = 1,
            )
        }
    }
}

private const val DISABLED_ALPHA = 0.38f
