package io.github.johnnycube.pock8s.feature.palette

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.palette.resources.Res
import io.github.johnnycube.pock8s.feature.palette.resources.palette_empty
import io.github.johnnycube.pock8s.feature.palette.resources.palette_footer_close
import io.github.johnnycube.pock8s.feature.palette.resources.palette_footer_complete
import io.github.johnnycube.pock8s.feature.palette.resources.palette_footer_run
import io.github.johnnycube.pock8s.feature.palette.resources.palette_hint
import io.github.johnnycube.pock8s.feature.palette.resources.palette_key_close
import io.github.johnnycube.pock8s.feature.palette.resources.palette_key_complete
import io.github.johnnycube.pock8s.feature.palette.resources.palette_key_run
import io.github.johnnycube.pock8s.feature.palette.resources.palette_kinds_loading
import io.github.johnnycube.pock8s.feature.palette.resources.palette_pin
import io.github.johnnycube.pock8s.feature.palette.resources.palette_section_choices
import io.github.johnnycube.pock8s.feature.palette.resources.palette_section_kinds
import io.github.johnnycube.pock8s.feature.palette.resources.palette_section_objects
import io.github.johnnycube.pock8s.feature.palette.resources.palette_section_pinned
import io.github.johnnycube.pock8s.feature.palette.resources.palette_section_recent
import io.github.johnnycube.pock8s.feature.palette.resources.palette_title
import io.github.johnnycube.pock8s.feature.palette.resources.palette_token_all
import io.github.johnnycube.pock8s.feature.palette.resources.palette_token_context
import io.github.johnnycube.pock8s.feature.palette.resources.palette_token_filter
import io.github.johnnycube.pock8s.feature.palette.resources.palette_token_labels
import io.github.johnnycube.pock8s.feature.palette.resources.palette_token_namespace
import io.github.johnnycube.pock8s.feature.palette.resources.palette_unpin
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.TokenKey
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private const val HIGHLIGHT_ALPHA = 0.14f

object PaletteTags {
    const val INPUT = "palette-input"
    const val LIST = "palette-list"
    fun row(row: PaletteRow): String = "palette-row-${row.key}"
    fun token(token: String): String = "palette-token-$token"
}

/**
 * The palette, stateless. Compact and medium windows show a sheet with the input at the bottom, next to the
 * keyboard and the thumb, and a row of grammar tokens above it so `@`, `-A` or `/` is one tap rather than a hunt on a
 * phone keyboard. Expanded windows show a dialog under the top edge with the input first, as in desktop tools.
 *
 * It opens with the keyboard up (spec, open question answered: chips open without it, the palette with it). Enter runs
 * the highlighted row, the arrows move the highlight, Tab completes a kind or a past line, Esc closes.
 */
@Composable
fun PaletteScreen(state: PaletteState, onIntent: (PaletteIntent) -> Unit, modifier: Modifier = Modifier) {
    val layoutClass = LocalLayoutClass.current
    val placement = OverlayPlacement.forPalette(layoutClass)
    val rows = state.rows
    // Until the arrows move it, the highlight sits on the first row Enter can run: a choice when the word is ambiguous.
    var moved by rememberSaveable(state.input) { mutableIntStateOf(-1) }
    val highlight = if (moved >= 0) moved else rows.indexOfFirst { it !is PaletteRow.Command || it.runnable }.coerceAtLeast(0)
    val selected = rows.getOrNull(highlight.coerceAtMost(rows.lastIndex))
    Overlay(
        title = stringResource(Res.string.palette_title),
        placement = placement,
        onDismiss = { onIntent(PaletteIntent.Close) },
        modifier = modifier,
        heightFraction = if (layoutClass == LayoutClass.COMPACT) 0.85f else 0.7f,
        showTitle = false,
    ) {
        val input = @Composable {
            CommandInput(
                text = state.input,
                onChange = { onIntent(PaletteIntent.Type(it)) },
                onRun = { selected?.let { onIntent(PaletteIntent.Run(it)) } },
                onMove = { delta -> if (rows.isNotEmpty()) moved = (highlight + delta).coerceIn(0, rows.lastIndex) },
                onComplete = { completion(selected)?.let { onIntent(PaletteIntent.Type(it)) } },
                onClose = { onIntent(PaletteIntent.Close) },
            )
        }
        if (!placement.growsUpward) {
            input()
            HorizontalDivider(color = Pock8sTheme.colors.line)
        }
        if (rows.isEmpty()) {
            val loading = state.input.isNotBlank() && !state.kindsKnown
            Hint(stringResource(if (loading) Res.string.palette_kinds_loading else Res.string.palette_empty))
        }
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth().testTag(PaletteTags.LIST),
            reverseLayout = placement.growsUpward,
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            sections(rows, selected, placement.growsUpward, onIntent)
        }
        if (placement.growsUpward) {
            HorizontalDivider(color = Pock8sTheme.colors.line)
            Tokens(state.input) { onIntent(PaletteIntent.Type(it)) }
            input()
        } else {
            Footer()
        }
    }
}

/** Groups rows under headers, in the order [PaletteRows] built them; sheets stack them upward from the input. */
private fun LazyListScope.sections(rows: List<PaletteRow>, selected: PaletteRow?, upward: Boolean, onIntent: (PaletteIntent) -> Unit) {
    val groups = rows.groupBy { it::class }.entries.toList()
    groups.forEach { (_, members) ->
        val header = headerOf(members.first())
        val headerItem: LazyListScope.() -> Unit = {
            if (header != null) item(key = "header-${members.first()::class.simpleName}") { SectionHeader(header) }
        }
        if (!upward) headerItem()
        // Within a group the most relevant row sits nearest the input: lowest in a sheet, highest in a dialog.
        members.forEach { row ->
            item(key = row.key) { PaletteRowItem(row, highlighted = row == selected, onIntent) }
        }
        if (upward) headerItem()
    }
}

private fun headerOf(row: PaletteRow) = when (row) {
    is PaletteRow.Command -> null
    is PaletteRow.Choice -> Res.string.palette_section_choices
    is PaletteRow.Kind -> Res.string.palette_section_kinds
    is PaletteRow.Object -> Res.string.palette_section_objects
    is PaletteRow.Pin -> Res.string.palette_section_pinned
    is PaletteRow.Recent -> Res.string.palette_section_recent
}

/** What Tab puts in the input: the row's line and a space, ready for the next word. */
private fun completion(row: PaletteRow?): String? = when (row) {
    is PaletteRow.Kind -> row.input + " "
    is PaletteRow.Choice -> row.input + " "
    is PaletteRow.Recent -> row.input
    is PaletteRow.Pin -> row.input
    else -> null
}

@Composable
private fun SectionHeader(text: StringResource) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.labelMedium,
        color = Pock8sTheme.colors.textMuted,
        modifier = Modifier.padding(start = 20.dp, top = 10.dp, bottom = 2.dp).semantics { heading() },
    )
}

@Composable
private fun PaletteRowItem(row: PaletteRow, highlighted: Boolean, onIntent: (PaletteIntent) -> Unit) {
    val colors = Pock8sTheme.colors
    val enabled = (row as? PaletteRow.Command)?.runnable ?: true
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .testTag(PaletteTags.row(row))
            // Enter runs this row: a tint of the accent, plus the selected state for screen readers.
            .background(if (highlighted) colors.accent.copy(alpha = HIGHLIGHT_ALPHA) else Color.Transparent)
            .semantics(mergeDescendants = true) { selected = highlighted }
            .clickable(enabled = enabled, role = Role.Button) { onIntent(PaletteIntent.Run(row)) }
            .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PaletteRowContent(row, Modifier.weight(1f))
        when (row) {
            is PaletteRow.Command -> if (row.runnable) PinToggle(row.input, row.pinned, onIntent)
            is PaletteRow.Recent -> PinToggle(row.input, row.pinned, onIntent)
            is PaletteRow.Pin -> PinToggle(row.input, pinned = true, onIntent)
            else -> Box(Modifier.size(Dimensions.MinTouchTarget))
        }
    }
}

@Composable
private fun PaletteRowContent(row: PaletteRow, modifier: Modifier) {
    val colors = Pock8sTheme.colors
    val type = Pock8sTheme.type
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        when (row) {
            is PaletteRow.Command -> {
                Icon(
                    PreviewText.icon(row.preview),
                    contentDescription = null,
                    tint = PreviewText.tint(row.preview),
                    modifier = Modifier.size(20.dp),
                )
                Column(Modifier.weight(1f)) {
                    UntrustedText(PreviewText.title(row.preview), style = MaterialTheme.typography.bodyLarge, maxLines = 2)
                    PreviewText.body(row.preview)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.textMuted) }
                }
            }
            is PaletteRow.Kind -> {
                Icon(Pock8sIcons.Kind, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(20.dp))
                Text(row.plural, style = type.mono)
                if (row.shortNames.isNotEmpty()) Text(row.shortNames.joinToString(" "), style = type.monoSmall, color = colors.accent)
                Box(Modifier.weight(1f))
                if (row.group.isNotEmpty()) UntrustedText(row.group, style = type.monoSmall, color = colors.textMuted)
            }
            is PaletteRow.Choice -> {
                Icon(Pock8sIcons.Kind, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
                UntrustedText(row.qualifiedName, style = type.mono)
            }
            is PaletteRow.Object -> {
                StatusGlyph(row.health, size = 18.dp)
                Column(Modifier.weight(1f)) {
                    UntrustedText(row.ref.name, style = type.mono)
                    val detail = listOfNotNull(row.ref.namespace, row.reason).joinToString("  ")
                    if (detail.isNotEmpty()) UntrustedText(detail, style = type.monoSmall, color = colors.textMuted)
                }
            }
            is PaletteRow.Pin -> {
                Icon(Pock8sIcons.StarFilled, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                UntrustedText(row.input, style = type.mono)
            }
            is PaletteRow.Recent -> {
                Icon(Pock8sIcons.History, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(18.dp))
                UntrustedText(row.input, style = type.mono)
            }
        }
    }
}

@Composable
private fun PinToggle(line: String, pinned: Boolean, onIntent: (PaletteIntent) -> Unit) {
    IconAction(
        if (pinned) Pock8sIcons.StarFilled else Pock8sIcons.Star,
        stringResource(if (pinned) Res.string.palette_unpin else Res.string.palette_pin, line),
        onClick = { onIntent(PaletteIntent.Pin(line, !pinned)) },
        tint = if (pinned) Pock8sTheme.colors.accent else Pock8sTheme.colors.textMuted,
    )
}

@Composable
private fun CommandInput(
    text: String,
    onChange: (String) -> Unit,
    onRun: () -> Unit,
    onMove: (Int) -> Unit,
    onComplete: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = Pock8sTheme.colors
    val focus = remember { FocusRequester() }
    // The field owns its selection; the ViewModel owns the text. A text set from outside (Tab, a token) moves the cursor
    // to the end.
    var field by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    if (field.text != text) field = TextFieldValue(text, TextRange(text.length))
    val hint = stringResource(Res.string.palette_hint)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(":", style = Pock8sTheme.type.command, color = colors.accent)
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = colors.textMuted)
            BasicTextField(
                value = field,
                onValueChange = {
                    field = it
                    onChange(it.text)
                },
                singleLine = true,
                textStyle = Pock8sTheme.type.command.copy(color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = { onRun() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .testTag(PaletteTags.INPUT)
                    .semantics { contentDescription = hint }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.Enter, Key.NumPadEnter -> true.also { onRun() }
                            Key.DirectionDown -> true.also { onMove(1) }
                            Key.DirectionUp -> true.also { onMove(-1) }
                            Key.Tab -> true.also { onComplete() }
                            Key.Escape -> true.also { onClose() }
                            else -> false
                        }
                    },
            )
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** The grammar's punctuation, one tap each, for phone keyboards that bury `@`, `-` and `/`. */
@Composable
private fun Tokens(text: String, onChange: (String) -> Unit) {
    val tokens = listOf(
        "@" to Res.string.palette_token_context,
        "ns " to Res.string.palette_token_namespace,
        "-A" to Res.string.palette_token_all,
        "/" to Res.string.palette_token_filter,
        "-l " to Res.string.palette_token_labels,
    )
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tokens.forEach { (token, description) ->
            TokenKey(token.trim(), stringResource(description), onClick = {
                val separator = if (text.isEmpty() || text.endsWith(' ')) "" else " "
                onChange(text + separator + token)
            }, modifier = Modifier.testTag(PaletteTags.token(token.trim())))
        }
    }
}

@Composable
private fun Footer() {
    val colors = Pock8sTheme.colors
    HorizontalDivider(color = colors.line)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(
            Res.string.palette_key_run to Res.string.palette_footer_run,
            Res.string.palette_key_complete to Res.string.palette_footer_complete,
            Res.string.palette_key_close to Res.string.palette_footer_close,
        ).forEach { (key, label) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(key),
                    style = Pock8sTheme.type.monoSmall,
                    color = colors.textMuted,
                    modifier = Modifier.background(colors.surface, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                )
                Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted, modifier = Modifier.padding(20.dp))
}
