// The line renderer (highlighting, escapes, the masked chip) is in ui-kit since the Helm screens became its second user.
package io.github.johnnycube.pock8s.feature.detail.yaml

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.johnnycube.pock8s.feature.detail.FoldMarker
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_collapse_all
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_copy
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_expand_all
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_folded
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_line_collapsed
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_line_expanded
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_lines
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_matches
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_next
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_no_matches
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_previous
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_search
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.input.LineField
import io.github.johnnycube.pock8s.ui.input.PrivateKeyboard
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.layout.denseRow
import io.github.johnnycube.pock8s.ui.layout.keepsReach
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.layout.lowWindow
import io.github.johnnycube.pock8s.ui.layout.typingInLittleHeight
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.yaml.render
import io.github.johnnycube.pock8s.ui.yaml.tokenStyles
import org.jetbrains.compose.resources.stringResource

internal const val YAML_LIST_TAG = "yaml-lines"
internal const val YAML_SEARCH_TAG = "yaml-search"

internal fun yamlLineTag(line: Int): String = "yaml-line:$line"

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

    /** The user is in the search. */
    var searching: Boolean by mutableStateOf(false)
        internal set

    /**
     * Whether the view should jump to the current hit, once: a new query or a step does, a return to the tab does not.
     * On an emulator the view jumped back to the hit after Edit YAML and Back, away from the line scrolled to.
     */
    internal fun takeJump(): Boolean {
        val hit = query to current
        if (jumpedTo == hit) return false
        jumpedTo = hit
        return true
    }

    private var document: YamlDocument? = null

    /** Shows [next]: when it is a newer text of the object, the folds closed in the one before stay closed. */
    internal fun show(next: YamlDocument) {
        val before = document
        document = next
        if (before != null && before !== next) collapsed = next.foldsFrom(before, collapsed)
    }

    /** A newer text may have fewer matches: the current one is then the last of them, and the view stays where it is. */
    internal fun keepWithin(count: Int) {
        val last = (count - 1).coerceAtLeast(0)
        if (current <= last) return
        if (jumpedTo == query to current) jumpedTo = query to last
        current = last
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
 * Read-only YAML with highlighting, folding by indentation, line numbers, search and copy. Lines are a virtualised list
 * keyed by line number; each visible line is highlighted from precomputed tokens, so scrolling a 5,000-line object does
 * constant work per frame. Cluster text passes the untrusted-text escaping per token: control, bidi and zero-width
 * characters show as `\uXXXX`.
 */
@Composable
fun YamlViewer(
    document: YamlDocument,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
    state: YamlViewerState = rememberYamlViewerState(),
    /** One more button, before the search in the one row of a low window and in a row of its own elsewhere. */
    lead: (@Composable () -> Unit)? = null,
    keyboard: WindowInsets = WindowInsets.ime,
) {
    val styles = tokenStyles()
    val escape = Pock8sTheme.type.monoSmall.toSpanStyle().copy(
        color = Pock8sTheme.colors.text,
        background = Pock8sTheme.colors.escapeBackground,
    )
    remember(document, state) { state.show(document) }
    val matches = remember(document, state.query) { document.search(state.query).also { state.keepWithin(it.size) } }
    val visible = remember(document, state.collapsed) { document.visibleLines(state.collapsed) }
    val currentLine = matches.getOrNull(state.current)?.line
    val gutterDigits = document.lineCount.toString().length
    val gutterWidth = rememberGutterWidth(gutterDigits, Pock8sTheme.type.monoSmall, (gutterDigits * 8 + 12).sp)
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

    val tight = state.searching && typingInLittleHeight(keyboard)
    Column(modifier.fillMaxSize()) {
        YamlToolbar(end = false, lead = lead, searchOnly = tight, search = {
            // The search takes the object's own words, a Secret's keys among them: no suggestions and no learning, as the
            // editor's search (PrivateKeyboard).
            Box(Modifier.weight(1f).onFocusChanged { state.searching = it.hasFocus }) {
                PrivateKeyboard {
                    LineField(
                        value = state.query,
                        onValueChange = state::search,
                        name = stringResource(Res.string.yaml_search),
                        modifier = Modifier.fillMaxWidth().testTag(YAML_SEARCH_TAG),
                        tight = tight,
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
                    // Said as it changes: the focus stays in the field while the user types.
                    modifier = Modifier.padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall,
                )
                val previous = stringResource(Res.string.yaml_previous)
                val next = stringResource(Res.string.yaml_next)
                IconAction(Pock8sIcons.ChevronUp, previous, onClick = { state.step(-1, matches.size) })
                IconAction(Pock8sIcons.ChevronDown, next, onClick = { state.step(1, matches.size) })
            }
        }) { oneRow ->
            Text(
                stringResource(Res.string.yaml_lines, document.lineCount),
                modifier = (if (oneRow) Modifier else Modifier.weight(1f)).padding(start = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
            )
            TextAction(onClick = { state.collapsed = document.foldStarts() }) { Text(stringResource(Res.string.yaml_collapse_all)) }
            TextAction(onClick = { state.collapsed = emptySet() }) { Text(stringResource(Res.string.yaml_expand_all)) }
            TextAction(onClick = onCopy) { Text(stringResource(Res.string.yaml_copy)) }
        }
        HorizontalDivider(color = Pock8sTheme.colors.line)
        val lineStyle = Pock8sTheme.type.monoSmall
        LazyColumn(
            Modifier.fillMaxSize().aboveKeyboard(keyboard).testTag(YAML_LIST_TAG),
            state = state.listState,
            contentPadding = PaddingValues(bottom = listEndRoom(keyboard = keyboard)),
        ) {
            items(count = visible.size, key = { visible[it] }, contentType = { "line" }) { position ->
                val line = visible[position]
                val foldEnd = document.foldEnd(line)
                val collapsed = line in state.collapsed
                YamlLineRow(
                    number = line + 1,
                    digits = gutterDigits,
                    gutterWidth = gutterWidth,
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

/**
 * The [search] of a YAML text and its [actions]: two rows, or one in a low window, where two and the screen's own header left
 * no line of the text in view on a phone held sideways. The actions go on to one more row where they do not fit, as at twice
 * the font size on 320 dp. One tree in both, so the search keeps its focus when the phone is turned. [end] puts the actions at
 * the end; [actions] is told whether all is one row. [searchOnly]: above the keyboard of a phone held sideways the actions give
 * their place to the text, until the keyboard closes.
 */
@Composable
internal fun YamlToolbar(
    end: Boolean,
    search: @Composable RowScope.() -> Unit,
    lead: (@Composable () -> Unit)? = null,
    searchOnly: Boolean = false,
    actions: @Composable FlowRowScope.(oneRow: Boolean) -> Unit,
) {
    val oneRow = lowWindow()
    FlowRow(
        Modifier.fillMaxWidth().keepsReach().padding(horizontal = 8.dp),
        horizontalArrangement = if (end) Arrangement.End else Arrangement.Start,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (lead != null && !searchOnly) {
            Box(if (oneRow) Modifier.padding(start = 4.dp) else Modifier.fillMaxWidth().padding(start = 4.dp)) { lead() }
        }
        Row(
            // A fixed width, which the weight stretches: FlowRow would else ask the text field how wide it would like to be, and
            // on Android the field asks to be measured again after each such question, without end.
            (if (oneRow) Modifier.weight(1f).width(SEARCH_LEAST) else Modifier.fillMaxWidth())
                .padding(horizontal = 4.dp, vertical = if (searchOnly) 0.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = search,
        )
        if (!searchOnly) actions(oneRow)
    }
}

/** What the search keeps beside the actions; with less, the actions go to the next row. */
private val SEARCH_LEAST = 200.dp

/**
 * The width of a line-number gutter of [digits] cells in [style], a removal's sign counting as a cell: the widest such
 * number measured in the font as drawn, plus a little, so it stands whole on one line at every font size. Never narrower
 * than [atLeast], the width in sp the gutter had before, so it keeps its look where that fitted. A width in sp alone
 * fell short on Android 14 and newer, which scale large sizes less than small ones (non-linear font scaling): at the
 * largest font size four digits were cut to three on the YAML tab and wrapped over two rows in the editor (seen on an
 * emulator), while a desktop test, which scales linearly, saw them whole.
 */
@Composable
internal fun rememberGutterWidth(digits: Int, style: TextStyle, atLeast: TextUnit): Dp {
    val measurer = rememberTextMeasurer(cacheSize = 2)
    val density = LocalDensity.current
    return remember(digits, style, atLeast, density, measurer) {
        val plain = "8".repeat(digits)
        val signed = "−" + "8".repeat((digits - 1).coerceAtLeast(0))
        val widest = listOf(plain, signed).maxOf { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width }
        with(density) { maxOf(atLeast.toDp(), widest.toDp() + GUTTER_SLACK) }
    }
}

/** Without the marks that [render] sets around a line against text that runs from right to left, and without its indentation. */
private fun String.withoutIsolates(): String = filterNot { it.code in FIRST_ISOLATE..LAST_ISOLATE }.trim()

private const val FIRST_ISOLATE = 0x2066
private const val LAST_ISOLATE = 0x2069

/** What a measured gutter adds to its widest number, for rounding: a text measured to a pixel may still break in it. */
private val GUTTER_SLACK = 2.dp

/**
 * One line of YAML in the viewer and in the editor's read-only part, one stop for a screen reader: its number, its words and
 * whether its fold is open.
 */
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
    /** The gutter's width, measured once for the whole list by the caller; measured here when absent. */
    gutterWidth: Dp = rememberGutterWidth(digits, style, (digits * 8 + 12).sp),
    onNumberLayout: (TextLayoutResult) -> Unit = {},
) {
    val gutter = Pock8sTheme.colors.textMuted
    val shownNumber = (if (removedHere) "−" else "") + number
    val shownText = if (folded == null) text else text + AnnotatedString("  $folded")
    val foldState = fold?.let { stringResource(if (it) Res.string.yaml_line_collapsed else Res.string.yaml_line_expanded) }
    // Without spaces to pad it, so the number never wraps onto the row's second line, where at twice the font size it read
    // as the next line's number; as wide as the widest number in the font as drawn.
    Row(
        modifier
            .fillMaxWidth()
            .background(background)
            .then(
                if (onToggle != null) {
                    Modifier.clickable(role = Role.Button, onClickLabel = onToggleLabel, onClick = onToggle).denseRow(0.dp)
                } else {
                    // A fold beside it takes touches 48 dp high, over this lower line. A pointer input of its own has the
                    // tap end here, also a screen reader's in the middle of the line.
                    Modifier.pointerInput(Unit) {}
                },
            )
            .semantics(mergeDescendants = true) {
                this.text = AnnotatedString("$shownNumber, ${shownText.text.withoutIsolates()}")
                foldState?.let { stateDescription = it }
            }
            .padding(end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            shownNumber,
            modifier = Modifier.width(gutterWidth).clearAndSetSemantics {},
            style = style,
            color = gutter,
            textAlign = TextAlign.End,
            maxLines = 1,
            onTextLayout = onNumberLayout,
        )
        FoldMarker(fold, style, gutter)
        Text(
            shownText,
            modifier = Modifier.weight(1f).clearAndSetSemantics {},
            style = style,
            inlineContent = inlineContent,
        )
    }
}
