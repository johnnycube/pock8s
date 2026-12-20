// A ui-kit candidate: logs and the M4 editor will want the same line renderer. It stays here until a second user exists.
package io.github.johnnycube.pock8s.feature.detail.yaml

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.johnnycube.pock8s.feature.detail.FoldMarker
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_collapse_all
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_copy
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_expand_all
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_folded
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_lines
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_matches
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_next
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_no_matches
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_previous
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_search
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.input.PrivateKeyboard
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

internal const val YAML_LIST_TAG = "yaml-lines"
internal const val YAML_SEARCH_TAG = "yaml-search"

internal fun yamlLineTag(line: Int): String = "yaml-line:$line"

/** Longest line drawn in full. A base64 blob on one line would otherwise lay out megabytes of text per frame. */
internal const val MAX_LINE = 2_000

/**
 * View state of one YAML document: closed folds, the search query, the current hit and the hit the view last jumped to.
 * Saved, so a rotation and a return from the editor keep the user's place in a long object.
 */
@Stable
class YamlViewerState(
    collapsed: Set<Int>,
    query: String,
    current: Int,
    val listState: LazyListState,
    private var jumpedTo: Pair<String, Int>? = null,
) {
    var collapsed: Set<Int> by mutableStateOf(collapsed)
    var query: String by mutableStateOf(query)
    var current: Int by mutableIntStateOf(current)

    /**
     * Whether the view should jump to the current hit, once: a new query or a step does, a return to the tab does not.
     * The emulator check S10 saw the view jump back to the hit after Edit YAML and Back, away from the line scrolled to.
     */
    internal fun takeJump(): Boolean {
        val hit = query to current
        if (jumpedTo == hit) return false
        jumpedTo = hit
        return true
    }

    /** A query typed: its first hit is the current one, and the view jumps to it, also when the same text is typed again. */
    fun search(text: String) {
        query = text
        current = 0
        jumpedTo = null
    }

    /** Moves to the next ([by] 1) or previous ([by] -1) of [count] matches, wrapping around. */
    fun step(by: Int, count: Int) {
        if (count > 0) current = (current + by + count) % count
    }

    companion object {
        fun saver(listState: LazyListState) = listSaver<YamlViewerState, Any>(
            save = { listOf(it.collapsed.toList(), it.query, it.current, it.jumpedTo?.toList().orEmpty()) },
            restore = {
                @Suppress("UNCHECKED_CAST")
                val jumped = (it[3] as List<Any>).takeIf { hit -> hit.size == 2 }?.let { hit -> hit[0] as String to hit[1] as Int }
                YamlViewerState((it[0] as List<Int>).toSet(), it[1] as String, it[2] as Int, listState, jumped)
            },
        )
    }
}

@Composable
fun rememberYamlViewerState(): YamlViewerState {
    val listState = rememberLazyListState()
    return rememberSaveable(saver = YamlViewerState.saver(listState)) { YamlViewerState(emptySet(), "", 0, listState) }
}

/**
 * Colours of the token kinds. Keys are ink in a heavier weight, so the structure reads first; strings and numbers are
 * ink, and a string that looks like a number keeps its quotes. No kind takes the blue of "in progress", because the
 * object's state stands above the YAML. Booleans and nulls are ink too and differ in weight or style: the amber of a warning
 * was too faint on the tint of a diff line, a mark or a search hit, and a value is no warning.
 */
@Composable
internal fun tokenStyles(): Map<YamlTokenKind, SpanStyle> {
    val colors = Pock8sTheme.colors
    return remember(colors) {
        mapOf(
            YamlTokenKind.KEY to SpanStyle(color = colors.text, fontWeight = FontWeight.SemiBold),
            YamlTokenKind.STRING to SpanStyle(color = colors.text),
            YamlTokenKind.NUMBER to SpanStyle(color = colors.text),
            YamlTokenKind.BOOLEAN to SpanStyle(color = colors.text, fontWeight = FontWeight.SemiBold),
            YamlTokenKind.NULL to SpanStyle(color = colors.text, fontStyle = FontStyle.Italic),
            YamlTokenKind.COMMENT to SpanStyle(color = colors.textMuted, fontStyle = FontStyle.Italic),
            YamlTokenKind.PUNCTUATION to SpanStyle(color = colors.textMuted),
            YamlTokenKind.META to SpanStyle(color = colors.textMuted, fontStyle = FontStyle.Italic),
            YamlTokenKind.TEXT to SpanStyle(color = colors.text),
        )
    }
}

/**
 * Read-only YAML with highlighting, folding by indentation, line numbers, search and copy (backlog M3-7). Lines are
 * a virtualised list keyed by line number; each visible line is highlighted from precomputed tokens, so scrolling a
 * 5,000-line object does constant work per frame. Cluster text passes the untrusted-text escaping per token: control,
 * bidi and zero-width characters show as `\uXXXX`.
 */
@Composable
fun YamlViewer(
    document: YamlDocument,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
    state: YamlViewerState = rememberYamlViewerState(),
) {
    val styles = tokenStyles()
    val escape = Pock8sTheme.type.monoSmall.toSpanStyle().copy(
        color = Pock8sTheme.colors.text,
        background = Pock8sTheme.colors.escapeBackground,
    )
    val matches = remember(document, state.query) { document.search(state.query) }
    val visible = remember(document, state.collapsed) { document.visibleLines(state.collapsed) }
    val currentLine = matches.getOrNull(state.current)?.line
    val gutterDigits = document.lineCount.toString().length
    val highlight = Pock8sTheme.colors.selected

    LaunchedEffect(currentLine, visible) {
        val line = currentLine ?: return@LaunchedEffect
        val index = visible.indexOf(line)
        when {
            // The hit sits in a closed fold: open it, and the next pass jumps.
            index < 0 -> state.collapsed -= document.foldsHiding(line, state.collapsed)
            // A return to the tab (from the editor, a rotation) or a fold toggled keeps the line the user scrolled to.
            state.takeJump() -> state.listState.animateScrollToItem(index)
        }
    }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // The search takes the object's own words, a Secret's keys among them: no suggestions and no learning, as the
            // editor's search (PrivateKeyboard).
            Box(Modifier.weight(1f)) {
                PrivateKeyboard {
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = state::search,
                        modifier = Modifier.fillMaxWidth().testTag(YAML_SEARCH_TAG),
                        singleLine = true,
                        placeholder = { Text(stringResource(Res.string.yaml_search)) },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { state.step(1, matches.size) }),
                        textStyle = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (state.query.isNotEmpty()) {
                Text(
                    if (matches.isEmpty()) {
                        stringResource(Res.string.yaml_no_matches)
                    } else {
                        stringResource(
                            Res.string.yaml_matches,
                            state.current + 1,
                            matches.size,
                        )
                    },
                    modifier = Modifier.padding(horizontal = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
                val previous = stringResource(Res.string.yaml_previous)
                val next = stringResource(Res.string.yaml_next)
                IconAction(Pock8sIcons.ChevronUp, previous, onClick = { state.step(-1, matches.size) })
                IconAction(Pock8sIcons.ChevronDown, next, onClick = { state.step(1, matches.size) })
            }
        }
        // Flows onto a second line when the buttons do not fit beside the count (twice the font size on 320 dp: in a row,
        // the count wrapped a letter a line and the toolbar took about 240 dp of a phone's height).
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(Res.string.yaml_lines, document.lineCount),
                modifier = Modifier.weight(1f).padding(start = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
            )
            TextAction(onClick = { state.collapsed = document.foldStarts() }) { Text(stringResource(Res.string.yaml_collapse_all)) }
            TextAction(onClick = { state.collapsed = emptySet() }) { Text(stringResource(Res.string.yaml_expand_all)) }
            TextAction(onClick = onCopy) { Text(stringResource(Res.string.yaml_copy)) }
        }
        HorizontalDivider(color = Pock8sTheme.colors.line)
        val lineStyle = Pock8sTheme.type.monoSmall
        LazyColumn(Modifier.fillMaxSize().testTag(YAML_LIST_TAG), state = state.listState) {
            items(count = visible.size, key = { visible[it] }, contentType = { "line" }) { position ->
                val line = visible[position]
                val foldEnd = document.foldEnd(line)
                val collapsed = line in state.collapsed
                YamlLineRow(
                    number = line + 1,
                    digits = gutterDigits,
                    text = remember(document, line, styles, escape) { render(document.lines[line], styles, escape) },
                    fold = if (foldEnd == null) null else collapsed,
                    folded = if (collapsed && foldEnd != null) stringResource(Res.string.yaml_folded, foldEnd - line) else null,
                    background = if (line == currentLine) highlight else Color.Transparent,
                    style = lineStyle,
                    onToggle = foldEnd?.let { { state.collapsed = if (collapsed) state.collapsed - line else state.collapsed + line } },
                    modifier = Modifier.testTag(yamlLineTag(line)),
                )
            }
        }
    }
}

@Composable
internal fun YamlLineRow(
    number: Int,
    digits: Int,
    text: AnnotatedString,
    fold: Boolean?,
    folded: String?,
    background: Color,
    style: TextStyle,
    onToggle: (() -> Unit)?,
    modifier: Modifier,
    onToggleLabel: String? = null,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
    /** The editor took lines out just above this one ([YamlEditor.removeLines]): a sign before the number says so. */
    removedHere: Boolean = false,
) {
    val gutter = Pock8sTheme.colors.textMuted
    // In sp, so the gutter grows with the font; without spaces to pad it, so the number never wraps onto the row's second
    // line, where at twice the font size it read as the next line's number (emulator check S10).
    val gutterWidth = with(LocalDensity.current) { (digits * 8 + 12).sp.toDp() }
    Row(
        modifier
            .fillMaxWidth()
            .background(background)
            .then(
                if (onToggle !=
                    null
                ) {
                    Modifier.clickable(role = Role.Button, onClickLabel = onToggleLabel, onClick = onToggle)
                } else {
                    Modifier
                },
            )
            .padding(end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            (if (removedHere) "−" else "") + number,
            modifier = Modifier.width(gutterWidth),
            style = style,
            color = gutter,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
        FoldMarker(fold, style, gutter)
        Text(
            if (folded == null) text else text + AnnotatedString("  $folded"),
            modifier = Modifier.weight(1f),
            style = style,
            inlineContent = inlineContent,
        )
    }
}

/**
 * Highlights one line from its tokens. Each span goes through [UntrustedString], so control, bidi and zero-width
 * characters show as `‹U+XXXX›` in [escape] style, as everywhere else in the app; the line as a whole is isolated
 * (FSI ... PDI), so right-to-left text in it cannot reorder the gutter. With [chip], a masked value's token
 * ([MaskedTokens]) is drawn as the chip's label in its style instead of its characters.
 */
internal fun render(
    line: YamlLine,
    styles: Map<YamlTokenKind, SpanStyle>,
    escape: SpanStyle,
    chip: MaskedChip? = null,
): AnnotatedString = buildAnnotatedString {
    append(FIRST_STRONG_ISOLATE)
    val text = line.text
    val limit = minOf(text.length, MAX_LINE)
    var position = 0
    for (token in line.tokens) {
        if (token.start >= limit) break
        if (token.start > position) appendUntrusted(text.substring(position, token.start), escape, chip)
        val end = minOf(token.end, limit)
        withStyle(styles.getValue(token.kind)) { appendUntrusted(text.substring(token.start, end), escape, chip) }
        position = end
    }
    if (position < limit) appendUntrusted(text.substring(position, limit), escape, chip)
    if (limit < text.length) withStyle(escape) { append(" … +${text.length - limit}") }
    append(POP_DIRECTIONAL_ISOLATE)
}

/**
 * How a masked value's token is drawn in a line: a lock ([MASKED_LOCK], drawn by [maskedLock]) and [label] in [style], a
 * locked chip in place of the token's text, so it is not told by its tint alone.
 */
internal class MaskedChip(val label: String, val style: SpanStyle)

/** The inline content id of the lock before a masked value's label. */
internal const val MASKED_LOCK: String = "masked-lock"

/** The lock of [MASKED_LOCK], one character cell wide, in [tint]. */
internal fun maskedLock(tint: Color): Map<String, InlineTextContent> = mapOf(
    MASKED_LOCK to InlineTextContent(Placeholder(1.em, 1.em, PlaceholderVerticalAlign.TextCenter)) {
        Icon(Pock8sIcons.Lock, contentDescription = null, modifier = Modifier.fillMaxSize(), tint = tint)
    },
)

private fun AnnotatedString.Builder.appendUntrusted(raw: String, escape: SpanStyle, chip: MaskedChip?) {
    if (chip == null || MaskedTokens.MARKER !in raw) return appendUntrusted(raw, escape)
    var position = 0
    for (token in MaskedTokens.find(raw)) {
        if (token.first > position) appendUntrusted(raw.substring(position, token.first), escape)
        withStyle(chip.style) {
            appendInlineContent(MASKED_LOCK, " ")
            append(chip.label)
        }
        position = token.last + 1
    }
    if (position < raw.length) appendUntrusted(raw.substring(position), escape)
}

private fun AnnotatedString.Builder.appendUntrusted(raw: String, escape: SpanStyle) {
    UntrustedString.of(raw, maxLength = MAX_LINE).segments.forEach { segment ->
        when (segment) {
            is UntrustedString.Segment.Plain -> append(segment.text)
            is UntrustedString.Segment.Escaped -> withStyle(escape) { append("‹${segment.label}›") }
        }
    }
}

private const val FIRST_STRONG_ISOLATE = '\u2068'
private const val POP_DIRECTIONAL_ISOLATE = '\u2069'
