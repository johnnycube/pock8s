package io.github.johnnycube.pock8s.feature.detail.yaml

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.editor_done
import io.github.johnnycube.pock8s.feature.detail.generated.editor_edit_lines
import io.github.johnnycube.pock8s.feature.detail.generated.editor_editing_lines
import io.github.johnnycube.pock8s.feature.detail.generated.editor_field
import io.github.johnnycube.pock8s.feature.detail.generated.editor_masked
import io.github.johnnycube.pock8s.feature.detail.generated.editor_redo
import io.github.johnnycube.pock8s.feature.detail.generated.editor_tap_hint
import io.github.johnnycube.pock8s.feature.detail.generated.editor_too_long
import io.github.johnnycube.pock8s.feature.detail.generated.editor_undo
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_collapse_all
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_expand_all
import io.github.johnnycube.pock8s.feature.detail.generated.yaml_folded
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
import io.github.johnnycube.pock8s.ui.yaml.MaskedChip
import io.github.johnnycube.pock8s.ui.yaml.MaskedTokens
import io.github.johnnycube.pock8s.ui.yaml.YamlHighlighter
import io.github.johnnycube.pock8s.ui.yaml.YamlTokenKind
import io.github.johnnycube.pock8s.ui.yaml.maskedLock
import io.github.johnnycube.pock8s.ui.yaml.render
import io.github.johnnycube.pock8s.ui.yaml.tokenStyles
import org.jetbrains.compose.resources.stringResource

internal const val EDITOR_LIST_TAG = "yaml-editor-lines"
internal const val EDITOR_SECTION_TAG = "yaml-editor-section"
internal const val EDITOR_GUTTER_TAG = "yaml-editor-gutter"
internal const val EDITOR_SEARCH_TAG = "yaml-editor-search"
internal const val EDITOR_OPEN_LABEL_TAG = "yaml-editor-open-label"
internal const val EDITOR_TOO_LONG_TAG = "yaml-editor-too-long"

internal fun editorLineTag(line: Int): String = "yaml-editor-line:$line"

/**
 * The YAML editor of 0.3, the app's own section editing: the document is a virtualised, read-only list of highlighted
 * lines with line numbers, error marks, folding and search, as the YAML viewer draws it, and a tap on a line opens only
 * its block in a `BasicTextField`: the largest fold around the line that fits [EditorLimits], else as many lines around
 * it as fit. One text field lays out its whole text on every keystroke, so the field never holds more than the limit,
 * and a keystroke costs the same in a 5,000-line object as in a 50-line one. A document within the limit is one open
 * block from the start: the whole of it is edited at once.
 *
 * The open block is highlighted from the YAML highlighter's tokens, but only the lines near the viewport carry styles,
 * which is what layout pays for. Tokens of masked values are locked: [MaskedTokens.allows] judges every edit, and one
 * that would split, change, paste or type a token is not taken. The keyboard is asked for no correction, no capitals
 * and, through [PrivateKeyboard], no suggestions and no learning.
 *
 * Undo goes through the open block's own history first, then back through the blocks closed before, one block at a
 * time. The state lives in this object, which the screen's ViewModel holds in memory: a rotation keeps the draft, the
 * open block, its undo, the folds and the search; nothing of it reaches saved state.
 */
@Stable
class SectionYamlEditor(
    text: String,
    private val onChange: () -> Unit,
    private val limits: EditorLimits = EditorLimits.DEFAULT,
) : YamlEditor {
    /** An open block: lines [first] to [last] of the document, edited in [field]. */
    private class Section(val first: Int, val last: Int, val head: String, val tail: String, val original: String) {
        val field: TextFieldState = TextFieldState(original)
        val focus: FocusRequester = FocusRequester()
    }

    private var committed by mutableStateOf(text)
    private var section by mutableStateOf<Section?>(null)
    private var undone by mutableStateOf(emptyList<String>())
    private var redone by mutableStateOf(emptyList<String>())
    private val document by derivedStateOf { YamlDocument.parse(committed) }
    private val lines by derivedStateOf { committed.split('\n') }

    internal var collapsed: Set<Int> by mutableStateOf(emptySet())
    internal var query: String by mutableStateOf("")
    internal var current: Int by mutableIntStateOf(0)

    /** The line the user tapped when it is longer than one block may be: it stays read-only, and a notice above it says why. */
    internal var tooLong: Int? by mutableStateOf(null)

    /** The open block takes the focus once it is composed: it was opened by a tap, a key or a problem's row. */
    private var focusing by mutableStateOf(false)

    /** The open block's field has the focus, so the keyboard is up on a phone. */
    private var fieldFocused by mutableStateOf(false)

    private val searchFocus = FocusRequester()

    /** The line the list should bring into view next, in the document's lines. */
    private var revealing by mutableStateOf<Int?>(null)

    /** For a line inside the open block: how far below the block's first line it stands, so the list scrolls to it. */
    private var revealingWithin = 0
    internal val listState: LazyListState = LazyListState()

    override var diagnostics: List<YamlDiagnostic> by mutableStateOf(emptyList())

    override var insertions: InsertionGuard? = null

    /** An insertion [insertions] held: the text before and the text it would have made, handed over after the edit. */
    private var held by mutableStateOf<Pair<String, String>?>(null)

    /**
     * Where the cursor stood after the last held insertion: the text before it, the text it would have made and the
     * cursor in that text. [change] puts the cursor back there when the screen's text keeps what stood after it.
     */
    private var heldCursor: Triple<String, String, Int>? = null

    /** Lines (0-based) where [removeLines] took lines out, marked until the next change; [markedText] is the text they mark. */
    internal var removedMarks: Set<Int> by mutableStateOf(emptySet())
        private set
    private var markedText: String? = null

    override val editing: Boolean get() = fieldFocused && section != null

    /** The text the user's changes are counted from: [onChange] runs when [text] differs from it, then it moves on. */
    private var reported: String = text

    init {
        if (fits(committed)) openSection(0, document.lineCount - 1)
    }

    override val text: String
        get() = section?.let { it.head + it.field.text + it.tail } ?: committed

    /** The open block is the whole document; read from the block's bounds, so a keystroke does not join the whole text. */
    override val wholeEditable: Boolean
        get() = section?.let { it.head.isEmpty() && (it.tail.isEmpty() || it.tail == "\n") } == true

    override val canUndo: Boolean
        get() = section?.let { it.field.undoState.canUndo || it.field.text.toString() != it.original } == true || undone.isNotEmpty()

    override val canRedo: Boolean get() = section?.field?.undoState?.canRedo == true || redone.isNotEmpty()

    override fun replaceText(text: String) {
        committed = text
        section = null
        undone = emptyList()
        redone = emptyList()
        collapsed = emptySet()
        diagnostics = emptyList()
        tooLong = null
        removedMarks = emptySet()
        markedText = null
        if (fits(text)) openSection(0, document.lineCount - 1)
        reported = text
    }

    override fun removeLines(text: String, removed: List<IntRange>) {
        commit()
        if (text == committed) return
        undone = (undone + committed).takeLast(MAX_UNDO)
        redone = emptyList()
        tooLong = null
        // The problems were found in the old lines; the next check marks the new ones.
        diagnostics = emptyList()
        restore(text)
        // The empty line after a final newline is never drawn: a run removed at the end marks the last line drawn.
        val drawn = lineCount(text) - if (text.endsWith('\n') && text.length > 1) 1 else 0
        var gone = 0
        // Each run of lines that went marks the line that stands in its place now, counted after the runs above it went.
        removedMarks = removed.sortedBy { it.first }.mapTo(HashSet()) { range ->
            (range.first - 1 - gone).coerceIn(0, maxOf(drawn - 1, 0)).also { gone += range.last - range.first + 1 }
        }
        markedText = text
        changed()
    }

    /**
     * The screen's text for a held insertion ([insertions]), as one change: the cursor at the end of the insertion in
     * [text] and the block around it open, with the focus when the field had it, as if the field had taken it.
     */
    override fun change(text: String) {
        val before = this.text
        val hint = heldCursor?.takeIf { it.first == before }
        heldCursor = null
        val focused = fieldFocused
        removeLines(text, emptyList())
        if (text == before) return
        val cursor = cursorAfter(before, text, hint?.second, hint?.third)
        val line = text.subSequence(0, cursor).count { it == '\n' }
        if (section?.let { line in it.first..it.last } != true) {
            val range = blockAround(line) ?: return
            openSection(range.first, range.last)
        }
        section?.let { open -> open.field.edit { selection = TextRange((cursor - open.head.length).coerceIn(0, open.field.text.length)) } }
        if (focused) focusing = true
    }

    override fun undo() {
        val open = section
        if (open != null && open.field.undoState.canUndo) {
            open.field.undoState.undo()
        } else {
            commit()
            val previous = undone.lastOrNull() ?: return
            undone = undone.dropLast(1)
            redone = redone + committed
            restore(previous)
        }
        changed()
    }

    override fun redo() {
        val open = section
        if (open != null && open.field.undoState.canRedo) {
            open.field.undoState.redo()
        } else {
            commit()
            val next = redone.lastOrNull() ?: return
            redone = redone.dropLast(1)
            undone = undone + committed
            restore(next)
        }
        changed()
    }

    /** Runs [onChange] once for every change of [text] since the last; a rotation or a newly opened block is none. */
    private fun changed() {
        val now = text
        if (now == reported) return
        reported = now
        if (now != markedText) {
            removedMarks = emptySet()
            markedText = null
        }
        onChange()
    }

    override fun search(query: String): List<YamlMatch> {
        if (query.isEmpty()) return emptyList()
        val matches = ArrayList<YamlMatch>()
        text.split('\n').forEachIndexed { index, line ->
            var from = line.indexOf(query, ignoreCase = true)
            while (from >= 0) {
                matches += YamlMatch(index, from, from + query.length)
                from = line.indexOf(query, from + query.length, ignoreCase = true)
            }
        }
        return matches
    }

    override fun reveal(match: YamlMatch) {
        val open = section
        val sectionLines = open?.let { lineCount(it.field.text) } ?: 0
        if (open != null && match.line >= open.first && match.line < open.first + sectionLines) {
            val text = open.field.text
            var offset = 0
            repeat(match.line - open.first) { offset = text.indexOf('\n', offset) + 1 }
            open.field.edit { selection = TextRange(offset + match.start, offset + match.end) }
            revealingWithin = match.line - open.first
            revealing = open.first
            return
        }
        // Below an open block the document's lines are shifted by the lines the block gained or lost.
        val shift = if (open != null && match.line >= open.first + sectionLines) sectionLines - (open.last - open.first + 1) else 0
        val line = match.line - shift
        if (line !in 0 until document.lineCount) return
        collapsed = collapsed - document.foldsHiding(line, collapsed)
        revealing = line
    }

    override fun edit(line: Int) {
        val open = section
        val count = open?.let { lineCount(it.field.text) } ?: 0
        if (open != null && line >= open.first && line < open.first + count) {
            open.field.edit { selection = TextRange(offsetOfLine(open.field.text, line - open.first)) }
            focusing = true
            revealing = open.first
            return
        }
        // Lines of the text below an open block are the document's, shifted by what the block gained or lost; closing
        // the block first makes them the same.
        commit()
        openAt(line)
    }

    /** Opens the block around [line] of the document for editing, after the open one is closed, the cursor on the line. */
    internal fun openAt(line: Int) {
        commit()
        if (line !in 0 until document.lineCount) return
        val range = blockAround(line)
        if (range == null) {
            tooLong = line
            revealing = line
            return
        }
        tooLong = null
        openSection(range.first, range.last)
        section?.let { open -> open.field.edit { selection = TextRange(offsetOfLine(open.field.text, line - range.first)) } }
        focusing = true
        // A block opened by a tap is on screen already; one opened otherwise is brought into view.
        revealing = range.first
    }

    /** Closes the open block; its text becomes the document's, one step of undo. */
    internal fun commit() {
        val open = section ?: return
        val edited = open.field.text.toString()
        if (edited != open.original) {
            undone = (undone + committed).takeLast(MAX_UNDO)
            redone = emptyList()
            committed = open.head + edited + open.tail
            collapsed = emptySet()
        }
        section = null
        // A document that fits stays open whole: closing it would only move the cursor away.
        if (fits(committed)) openSection(0, document.lineCount - 1)
        changed()
    }

    /** The open block's text, for tests. */
    internal fun openText(): String? = section?.field?.text?.toString()

    /** The open block's field, for tests that type without a screen. */
    internal fun openField(): TextFieldState? = section?.field

    private fun restore(text: String) {
        committed = text
        section = null
        collapsed = emptySet()
        if (fits(text)) openSection(0, document.lineCount - 1)
    }

    private fun fits(text: String): Boolean = text.length <= limits.sectionChars && lineCount(text) <= limits.sectionLines

    private fun openSection(first: Int, last: Int) {
        val all = lines
        val head = if (first == 0) "" else all.subList(0, first).joinToString("\n") + "\n"
        val tail = if (last >= all.lastIndex) "" else "\n" + all.subList(last + 1, all.size).joinToString("\n")
        // A document that ends with a line break keeps it after its last line, outside the block.
        val body = all.subList(first, minOf(last + 1, all.size)).joinToString("\n")
        section = Section(first, last, head, tail, body)
    }

    /**
     * The block a tap on [line] opens: the largest fold that holds the line and fits the limits, else the lines around
     * it that fit, else null when the line alone is too long.
     */
    private fun blockAround(line: Int): IntRange? {
        val doc = document
        var best: IntRange? = if (size(line, line) <= limits.sectionChars) line..line else return null
        var candidate = line
        var indent = Int.MAX_VALUE
        while (candidate >= 0) {
            val text = doc.lines[candidate]
            val end = doc.foldEnd(candidate)
            if (!text.isBlank && text.indent <= indent && end != null && end >= line) {
                indent = text.indent
                if (end - candidate + 1 <= limits.sectionLines && size(candidate, end) <= limits.sectionChars) {
                    best = candidate..end
                } else {
                    break
                }
            }
            candidate--
        }
        val found = best ?: return null
        if (found.first != found.last) return found
        // No fold around the line fits: as many lines around it as fit, the tapped one in the middle.
        var first = line
        var last = line
        while (last - first + 1 < limits.sectionLines) {
            val up = first > 0 && size(first - 1, last) <= limits.sectionChars
            if (up) first--
            val down = last < doc.lineCount - 1 && last - first + 1 < limits.sectionLines && size(first, last + 1) <= limits.sectionChars
            if (down) last++
            if (!up && !down) break
        }
        return first..last
    }

    private fun size(first: Int, last: Int): Int = (first..last).sumOf { document.lines[it].text.length + 1 }

    /** Handles the editor's keys on a hardware keyboard: undo, redo, search and closing the block. */
    private fun onKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val command = event.isCtrlPressed || event.isMetaPressed
        return when {
            command && event.key == Key.Z && event.isShiftPressed -> true.also { redo() }
            command && event.key == Key.Z -> true.also { undo() }
            command && event.key == Key.Y -> true.also { redo() }
            command && event.key == Key.F -> true.also { searchFocus.requestFocus() }
            event.key == Key.Escape && section != null && !wholeEditable -> true.also { commit() }
            else -> false
        }
    }

    @Composable
    override fun Content(modifier: Modifier, end: Dp) {
        val styles = tokenStyles()
        val colors = Pock8sTheme.colors
        val escape = Pock8sTheme.type.monoSmall.toSpanStyle().copy(color = colors.text, background = colors.escapeBackground)
        val chipStyle = SpanStyle(color = colors.text, background = colors.escapeBackground, fontStyle = FontStyle.Italic)
        val label = stringResource(Res.string.editor_masked)
        val chip = remember(label, chipStyle) { MaskedChip(label, chipStyle) }
        val lock = remember(colors.textMuted) { maskedLock(colors.textMuted) }
        val lineStyle = Pock8sTheme.type.monoSmall
        val doc = document
        val open = section
        val matches = if (query.isEmpty()) {
            emptyList()
        } else {
            val now = text
            remember(now, query) { search(query) }
        }
        val currentMatch = matches.getOrNull(current)
        LaunchedEffect(Unit) {
            // Every change of the text counts, typed, pasted or undone with a key: the screen drops its preview.
            snapshotFlow { text }.collect { changed() }
        }
        LaunchedEffect(Unit) {
            // Outside the field's edit: the screen may change the text when it took the insertion.
            snapshotFlow { held }.collect { insertion ->
                if (insertion != null) {
                    held = null
                    insertions?.take(insertion.first, insertion.second)
                }
            }
        }

        Column(modifier.fillMaxSize().onPreviewKeyEvent(::onKey)) {
            Toolbar(matches)
            HorizontalDivider(color = Pock8sTheme.colors.line)
            if (open == null) Notice(stringResource(Res.string.editor_tap_hint))
            val visible = remember(doc, collapsed) { doc.visibleLines(collapsed) }
            val before = if (open == null) visible else visible.filter { it < open.first }.toIntArray()
            val after = if (open == null) IntArray(0) else visible.filter { it > open.last }.toIntArray()
            val sectionLines = open?.let { lineCount(it.field.text) } ?: 0
            val shift = if (open == null) 0 else sectionLines - (open.last - open.first + 1)
            val removals = removedMarks
            // A line where lines were removed carries a sign before its number: the gutter grows by one cell for it.
            val digits = (doc.lineCount + maxOf(shift, 0)).toString().length + if (removals.isEmpty()) 0 else 1
            val rowGutter = rememberGutterWidth(digits, lineStyle, (digits * 8 + 12).sp)
            val marked = remember(diagnostics) { diagnostics.associate { it.line - 1 to it.blocking } }
            val highlight = Pock8sTheme.colors.selected

            val opened = if (open == null) 0 else 1
            val lineHeight = with(LocalDensity.current) { lineStyle.lineHeight.toPx().coerceAtLeast(1f) }
            LaunchedEffect(revealing) {
                val line = revealing ?: return@LaunchedEffect
                val within = revealingWithin
                revealingWithin = 0
                // The notice of a line that is too long is one more item before the lines below it, and the item revealed for it.
                val notice = tooLong?.let { if (it < line) 1 else 0 } ?: 0
                val index = when {
                    open != null && line == open.first -> before.size
                    else -> before.indexOf(line).takeIf { it >= 0 }?.plus(notice)
                        ?: after.indexOf(line).takeIf { it >= 0 }?.plus(before.size + opened + notice)
                }
                if (index != null && open != null && line == open.first && within > 0) {
                    // A line deep in a tall open block: to the line itself, a few lines of context above it.
                    val offset = ((within - REVEAL_CONTEXT).coerceAtLeast(0) * lineHeight).toInt()
                    listState.animateScrollToItem(index, offset)
                } else if (index != null && listState.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                    listState.animateScrollToItem(index)
                }
                revealing = null
            }

            val keyboard = LocalSoftwareKeyboardController.current
            // The field is as high as its text. A tap in the empty space below it, most of the editor in a short document,
            // goes to the end of the text, as in any other editor.
            val below = if (open == null || after.isNotEmpty()) {
                Modifier
            } else {
                Modifier.pointerInput(open) {
                    detectTapGestures { tap ->
                        val end = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "section" }?.let { it.offset + it.size }
                        if (end == null || tap.y < end) return@detectTapGestures
                        open.field.edit { selection = TextRange(length) }
                        open.focus.requestFocus()
                        keyboard?.show()
                    }
                }
            }
            LazyColumn(
                Modifier.fillMaxSize().then(below).testTag(EDITOR_LIST_TAG),
                state = listState,
                contentPadding = PaddingValues(bottom = end),
            ) {
                fun row(line: Int, shown: Int) {
                    // Above its line, which may wrap past the window's height; revealing the line shows the notice.
                    if (tooLong == line) {
                        item(key = "too-long", contentType = "notice") {
                            Notice(
                                stringResource(Res.string.editor_too_long, shown + 1, limits.sectionChars / KIB),
                                Modifier.testTag(EDITOR_TOO_LONG_TAG),
                            )
                        }
                    }
                    item(key = "line:$line", contentType = "line") {
                        val foldEnd = doc.foldEnd(line)
                        val folded = line in collapsed
                        // What a tap opens, named for TalkBack and a keyboard: the block, in the lines shown.
                        val block = remember(doc, line) { blockAround(line) }
                        val label = when {
                            foldEnd != null && folded -> null
                            block == null -> null
                            else -> {
                                val offset = shown - line + 1
                                stringResource(Res.string.editor_edit_lines, block.first + offset, block.last + offset)
                            }
                        }
                        YamlLineRow(
                            number = shown + 1,
                            digits = digits,
                            gutterWidth = rowGutter,
                            text = remember(doc, line, styles, escape, chip) { render(doc.lines[line], styles, escape, chip) },
                            fold = if (foldEnd == null) null else folded,
                            folded = if (folded && foldEnd != null) stringResource(Res.string.yaml_folded, foldEnd - line) else null,
                            background = when {
                                marked[shown] == true -> colors.lineTint(HealthState.FAILED)
                                marked[shown] == false -> colors.lineTint(HealthState.WARNING)
                                shown in removals -> colors.editedLineTint
                                currentMatch?.line == shown -> highlight
                                else -> Color.Transparent
                            },
                            style = lineStyle,
                            onToggle = {
                                if (foldEnd != null && folded) collapsed = collapsed - line else openAt(line)
                            },
                            modifier = Modifier.testTag(editorLineTag(line)),
                            inlineContent = lock,
                            onToggleLabel = label,
                            removedHere = shown in removals,
                        )
                    }
                }
                before.forEach { row(it, it) }
                if (open != null) {
                    item(key = "section", contentType = "section") {
                        SectionField(open, digits, sectionLines, marked, removals, styles, chipStyle, lineStyle)
                    }
                }
                after.forEach { row(it, it + shift) }
            }
        }
    }

    @Composable
    private fun Toolbar(matches: List<YamlMatch>) {
        YamlToolbar(end = true, search = {
            // A search may be for a Secret's key: the keyboard is asked not to learn it.
            PrivateKeyboard {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        current = 0
                    },
                    modifier = Modifier.weight(1f).focusRequester(searchFocus).testTag(EDITOR_SEARCH_TAG),
                    singleLine = true,
                    placeholder = { Text(stringResource(Res.string.yaml_search)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onSearch = { step(1, matches) }),
                    textStyle = MaterialTheme.typography.bodyMedium,
                )
            }
            if (query.isNotEmpty()) {
                Text(
                    if (matches.isEmpty()) {
                        stringResource(Res.string.yaml_no_matches)
                    } else {
                        stringResource(Res.string.yaml_matches, current + 1, matches.size)
                    },
                    modifier = Modifier.padding(horizontal = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
                IconAction(Pock8sIcons.ChevronUp, stringResource(Res.string.yaml_previous), onClick = { step(-1, matches) })
                IconAction(Pock8sIcons.ChevronDown, stringResource(Res.string.yaml_next), onClick = { step(1, matches) })
            }
        }) {
            TextAction(onClick = { collapsed = document.foldStarts() }) { Text(stringResource(Res.string.yaml_collapse_all)) }
            TextAction(onClick = { collapsed = emptySet() }) { Text(stringResource(Res.string.yaml_expand_all)) }
            TextAction(onClick = ::undo, enabled = canUndo) { Text(stringResource(Res.string.editor_undo)) }
            TextAction(onClick = ::redo, enabled = canRedo) { Text(stringResource(Res.string.editor_redo)) }
            // A whole document stays open; a block closes into the document.
            if (section != null && !wholeEditable) TextAction(onClick = ::commit) { Text(stringResource(Res.string.editor_done)) }
        }
    }

    private fun step(by: Int, matches: List<YamlMatch>) {
        if (matches.isEmpty()) return
        current = (current + by + matches.size) % matches.size
        reveal(matches[current])
    }

    @Composable
    private fun Notice(text: String, modifier: Modifier = Modifier) {
        Text(
            text,
            modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
        )
    }

    /**
     * The open block: its line numbers beside a text field as wide as its longest line, so a line never wraps and each
     * number stands beside its line. Styles are applied to the lines near the viewport only ([SectionHighlight]).
     */
    @Composable
    private fun SectionField(
        open: Section,
        digits: Int,
        count: Int,
        marked: Map<Int, Boolean>,
        removals: Set<Int>,
        styles: Map<YamlTokenKind, SpanStyle>,
        chipStyle: SpanStyle,
        style: TextStyle,
    ) {
        val colors = Pock8sTheme.colors
        val lineHeight = with(LocalDensity.current) { style.lineHeight.toPx().coerceAtLeast(1f) }
        val page by remember(open) {
            derivedStateOf {
                val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "section" }
                val top = if (item == null) 0 else maxOf(0, -item.offset)
                (top / lineHeight).toInt() / PAGE
            }
        }
        val escape = style.toSpanStyle().copy(color = colors.text, background = colors.escapeBackground)
        val transformation = remember(open, page, styles, chipStyle, escape) {
            SectionHighlight(page * PAGE - WINDOW, page * PAGE + PAGE + WINDOW, styles, chipStyle, escape)
        }
        val guard = remember(open) {
            InputTransformation {
                if (length > limits.maxSectionChars || !MaskedTokens.allows(originalText, asCharSequence())) {
                    revertAllChanges()
                } else {
                    // A paste that may bring a Secret's values never becomes the field's text, its undo or what the
                    // keyboard reads: the field keeps the text as it was, and the screen seals the insertion.
                    val asked = insertions
                    val after = asCharSequence()
                    if (asked != null && (inserted(originalText, after) > 1 || replacesSelection(originalText, originalSelection, after))) {
                        val whole = open.head + after + open.tail
                        if (asked.holds(whole)) {
                            val before = open.head + originalText + open.tail
                            heldCursor = Triple(before, whole, open.head.length + selection.end)
                            held = before to whole
                            revertAllChanges()
                        }
                    }
                }
            }
        }
        val description = stringResource(Res.string.editor_field, open.first + 1, open.first + count)
        LaunchedEffect(open, focusing) {
            if (focusing) {
                open.focus.requestFocus()
                focusing = false
            }
        }
        // The open block is marked by a border and a label, not by its tint alone.
        Column(Modifier.fillMaxWidth().border(2.dp, colors.accent).background(colors.raised)) {
            Text(
                stringResource(Res.string.editor_editing_lines, open.first + 1, open.first + count),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp).testTag(EDITOR_OPEN_LABEL_TAG),
                style = MaterialTheme.typography.labelMedium,
                color = colors.text,
            )
            SectionRows(open, digits, count, marked, removals, style, transformation, guard, description)
        }
    }

    @Composable
    private fun SectionRows(
        open: Section,
        digits: Int,
        count: Int,
        marked: Map<Int, Boolean>,
        removals: Set<Int>,
        style: TextStyle,
        transformation: OutputTransformation,
        guard: InputTransformation,
        description: String,
    ) {
        val colors = Pock8sTheme.colors
        val masked = stringResource(Res.string.editor_masked)
        var layout by remember(open) { mutableStateOf<(() -> TextLayoutResult?)?>(null) }
        val lock = rememberVectorPainter(Pock8sIcons.Lock)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            // One text for all numbers: lines of one text are spaced as the field's are, while a text per line would
            // trim its line height and drift from the field's lines.
            val numbers = buildAnnotatedString {
                for (index in 0 until count) {
                    val line = open.first + index
                    if (index > 0) append('\n')
                    val color = when {
                        marked[line] == true -> colors.status(HealthState.FAILED)
                        marked[line] == false -> colors.status(HealthState.WARNING)
                        line in removals -> colors.accent
                        else -> colors.textMuted
                    }
                    val number = (if (line in removals) REMOVED_SIGN.toString() else "") + (line + 1)
                    withStyle(SpanStyle(color = color)) { append(number) }
                }
            }
            // Without padding: a padded number wrapped at a space at twice the font size and pushed every number below it
            // off its line, as in the viewer. As wide as the widest number in the font as drawn, so a scale that grows
            // large text less than small text cannot wrap it either; never narrower than the width it had before, so a
            // short object keeps its look.
            val before = with(LocalDensity.current) {
                maxOf((digits * 8 + 16).dp + style.fontSize.value.dp, (digits * 8).sp.toDp() + 8.dp)
            }
            val gutterWidth = maxOf(before, rememberGutterWidth(digits, style, 0.sp))
            Text(
                numbers,
                style = style,
                textAlign = TextAlign.End,
                // The field's description names the lines; a screen reader reading every number would only stall.
                modifier = Modifier.width(gutterWidth).testTag(EDITOR_GUTTER_TAG).clearAndSetSemantics {},
            )
            BoxWithConstraints(Modifier.weight(1f)) {
                val width = maxWidth
                PrivateKeyboard {
                    BasicTextField(
                        state = open.field,
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .widthIn(min = width)
                            .focusRequester(open.focus)
                            .onFocusChanged { fieldFocused = it.isFocused }
                            .semantics {
                                contentDescription = description
                                editableText = AnnotatedString(spokenBlock(open.field.text, masked))
                            }
                            .drawWithContent {
                                drawContent()
                                drawLocks(open.field.text, layout?.invoke(), lock, colors.textMuted)
                            }
                            .testTag(EDITOR_SECTION_TAG),
                        inputTransformation = guard,
                        outputTransformation = transformation,
                        onTextLayout = { result -> layout = result },
                        textStyle = style.copy(color = colors.text),
                        lineLimits = TextFieldLineLimits.MultiLine(),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Default,
                        ),
                    )
                }
            }
        }
    }

    /**
     * A lock in the first cell of each masked value's token, which [SectionHighlight] leaves blank: the token is a locked
     * chip by its lock and its text, not by its tint alone, as in the read-only lines.
     */
    private fun DrawScope.drawLocks(text: CharSequence, layout: TextLayoutResult?, lock: VectorPainter, tint: Color) {
        if (layout == null || MaskedTokens.MARKER !in text) return
        for (token in MaskedTokens.find(text)) {
            if (token.first >= layout.layoutInput.text.length) break
            val cell = layout.getBoundingBox(token.first)
            val side = minOf(cell.width * LOCK_SCALE, cell.height)
            translate(cell.center.x - side / 2, cell.center.y - side / 2) {
                with(lock) { draw(Size(side, side), colorFilter = ColorFilter.tint(tint)) }
            }
        }
    }

    private companion object {
        /** Closed blocks kept for undo; each is the document's text before a block was closed. */
        const val MAX_UNDO = 50

        /** Lines of the open block styled around the viewport, in pages of 50 lines, 100 lines either side. */
        const val PAGE = 50
        const val WINDOW = 100

        /** Lines shown above a line revealed inside the open block. */
        const val REVEAL_CONTEXT = 2

        /** Before the number of a line where [removeLines] took lines out: a sign, so the mark is not its tint alone. */
        const val REMOVED_SIGN: Char = '−'

        /**
         * The lock's body is 13 of the icon's 24 units wide: drawn this much larger than the cell, the body fills the cell
         * and only the icon's empty margins reach the cells beside it.
         */
        const val LOCK_SCALE = 24f / 13f

        const val KIB = 1024

        fun lineCount(text: CharSequence): Int = text.count { it == '\n' } + 1

        /** Where line [line] (0-based) of [text] starts; past the last line, the end. */
        fun offsetOfLine(text: CharSequence, line: Int): Int {
            var offset = 0
            repeat(line) {
                val next = text.indexOf('\n', offset)
                if (next < 0) return text.length
                offset = next + 1
            }
            return offset
        }
    }
}

/**
 * Highlights lines [first] to [last] of an open block (styling only a window around the viewport keeps layout cheap)
 * and every masked value's token, from the YAML highlighter's tokens of the block's text. Only a token's two brackets
 * are drawn otherwise, one character for one (a blank cell for the lock, [LOCK_CELL], and [MaskedTokens.SHOWN_CLOSE]):
 * the offsets stay as they are, so selection, undo and the input checks see the real text.
 *
 * A character untrusted text never shows as it is, a bidi control, a zero-width or another invisible one
 * ([UntrustedString.hidesAt]; an emoji's one presentation selector is not), is drawn as [STAND_IN] in [escape] style,
 * one for each of its chars: the read-only lines show it as `‹U+XXXX›`, and the open block must not hide what they
 * show, nor change the bytes.
 */
internal class SectionHighlight(
    private val first: Int,
    private val last: Int,
    private val styles: Map<YamlTokenKind, SpanStyle>,
    private val chip: SpanStyle,
    private val escape: SpanStyle = chip,
) : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        val text = asCharSequence().toString()
        var index = 0
        while (index < text.length) {
            val pair = text[index].isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()
            val size = if (pair) 2 else 1
            if (UntrustedString.hidesAt(text, index)) {
                replace(index, index + size, STAND_IN.toString().repeat(size))
                addStyle(escape, index, index + size)
            }
            index += size
        }
        val tokens = MaskedTokens.find(text)
        // The token's brackets, one character for one, so every offset stays: the opening one is a blank cell the field
        // draws a lock in, the closing one the fonts' bracket.
        for (token in tokens) {
            replace(token.first, token.first + 1, LOCK_CELL.toString())
            replace(token.last, token.last + 1, MaskedTokens.SHOWN_CLOSE.toString())
        }
        val raw = text.split('\n')
        val lines = YamlHighlighter.highlight(raw)
        var offset = 0
        for (index in raw.indices) {
            if (index > last) break
            if (index >= first) {
                for (token in lines[index].tokens) styles[token.kind]?.let { addStyle(it, offset + token.start, offset + token.end) }
            }
            offset += raw[index].length + 1
        }
        for (token in tokens) addStyle(chip, token.first, token.last + 1)
    }

    override fun equals(other: Any?): Boolean = other is SectionHighlight && other.first == first && other.last == last &&
        other.styles == styles && other.chip == chip && other.escape == escape

    override fun hashCode(): Int = (first * 31 + last) * 31 + styles.hashCode()

    companion object {
        /** The stand-in of a hidden character: the currency sign, which the bundled fonts have and YAML rarely holds. */
        const val STAND_IN: Char = '\u00A4'

        /** What a masked value's opening bracket is drawn as: a blank cell, for the lock the field draws over it. */
        const val LOCK_CELL: Char = ' '
    }
}

/**
 * What a screen reader reads of an open block: the text as [SectionHighlight] draws it, with each masked value's token as
 * [masked]. Its own spelling would be read letter by letter and mean nothing. As long as the text, so the cursor's place in
 * it stays right.
 */
internal fun spokenBlock(text: CharSequence, masked: String): String {
    val said = StringBuilder(text)
    for (index in text.indices) if (UntrustedString.hidesAt(text, index)) said[index] = SectionHighlight.STAND_IN
    for (token in MaskedTokens.find(text)) {
        val length = token.last - token.first + 1
        said.setRange(token.first, token.last + 1, masked.take(length).padEnd(length))
    }
    return said.toString()
}

/**
 * Whether [after] puts at least one character in place of [selection] of [before], a selection of more than one
 * character: a word typed, glided or dictated over a selection is an insertion, however little it differs.
 */
internal fun replacesSelection(before: CharSequence, selection: TextRange, after: CharSequence): Boolean {
    if (selection.length <= 1) return false
    val start = selection.min
    val end = selection.max
    val kept = before.length - (end - start)
    return after.length > kept && (0 until start).all { after[it] == before[it] } &&
        (0 until before.length - end).all { after[after.length - 1 - it] == before[before.length - 1 - it] }
}

/**
 * Where the cursor stands in [after], the text the screen made of a held insertion: where it stood in [wanted], the
 * text the insertion would have made ([cursor] in it), counted from the end, when [after] ends with what stood after
 * it there; else at the end of where [after] differs from [before].
 */
internal fun cursorAfter(before: CharSequence, after: CharSequence, wanted: CharSequence?, cursor: Int?): Int {
    if (wanted != null && cursor != null && cursor in 0..wanted.length) {
        val rest = wanted.length - cursor
        val kept = rest <= after.length && (0 until rest).all { after[after.length - rest + it] == wanted[cursor + it] }
        if (kept) return after.length - rest
    }
    val shorter = minOf(before.length, after.length)
    var prefix = 0
    while (prefix < shorter && before[prefix] == after[prefix]) prefix++
    var suffix = 0
    while (suffix < shorter - prefix && before[before.length - 1 - suffix] == after[after.length - 1 - suffix]) suffix++
    return after.length - suffix
}

/** How many characters [after] has where it differs from [before]: the common start and end of both left out. */
internal fun inserted(before: CharSequence, after: CharSequence): Int {
    val shorter = minOf(before.length, after.length)
    var prefix = 0
    while (prefix < shorter && before[prefix] == after[prefix]) prefix++
    var suffix = 0
    while (suffix < shorter - prefix && before[before.length - 1 - suffix] == after[after.length - 1 - suffix]) suffix++
    return after.length - prefix - suffix
}
