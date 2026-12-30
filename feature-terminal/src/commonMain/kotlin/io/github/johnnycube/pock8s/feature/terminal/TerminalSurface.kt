package io.github.johnnycube.pock8s.feature.terminal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import io.github.johnnycube.pock8s.feature.terminal.generated.Res
import io.github.johnnycube.pock8s.feature.terminal.generated.input_description
import io.github.johnnycube.pock8s.feature.terminal.generated.surface_click
import io.github.johnnycube.pock8s.feature.terminal.generated.surface_description
import io.github.johnnycube.pock8s.terminal.CellStyle
import io.github.johnnycube.pock8s.terminal.CursorShape
import io.github.johnnycube.pock8s.terminal.KeyModifiers
import io.github.johnnycube.pock8s.terminal.TerminalColor
import io.github.johnnycube.pock8s.terminal.TerminalKey
import io.github.johnnycube.pock8s.terminal.TerminalPalette
import io.github.johnnycube.pock8s.ui.input.PrivateKeyboard
import io.github.johnnycube.pock8s.ui.keys.TakesLooseKeys
import io.github.johnnycube.pock8s.ui.keys.rememberFocusRule
import io.github.johnnycube.pock8s.ui.keys.requestFocusIfThere
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.overlay.rememberSteppedBack
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

internal const val TERMINAL_SURFACE_TAG = "terminal-surface"
internal const val TERMINAL_INPUT_TAG = "terminal-input"

/**
 * The colours a cell falls back to, from the app's theme, so a terminal looks like the rest of the app: the default
 * foreground and background, the cursor, and the 16 basic colours. xterm's own basic colours are made for black and
 * white; its blue on the dark theme and its yellow and white on the light one can hardly be read, so each theme has
 * its own 16, each but the dark theme's black readable on that theme's background. Black is a ground more often than a text,
 * so it stays dark. The other 240 are xterm's ([TerminalPalette]). What a program draws text with is made readable where it
 * is drawn ([drawn]), as no palette can answer for the pairs a program chooses.
 */
internal class TerminalColors(val foreground: Color, val background: Color, val cursor: Color, val basic: List<Color>) {
    private val pairs = HashMap<Long, Color>()

    /** How many pairs [drawn] has answers for. */
    internal val remembered: Int get() = pairs.size

    /**
     * The colour a text of [foreground] gets on [background]: dimmed if the program asked for it, then [readable]. Kept, as a
     * screen has a few pairs and every frame asks for each of its cells; read while drawing only, so on one thread.
     */
    fun drawn(foreground: Color, background: Color, dim: Boolean): Color {
        val key = (foreground.toArgb().toLong() and RGB shl 25) or (background.toArgb().toLong() and RGB shl 1) or (if (dim) 1L else 0L)
        pairs[key]?.let { return it }
        // A program that paints a picture in 24-bit colours has no end of pairs.
        if (pairs.size >= PAIR_CACHE) pairs.clear()
        return readable(if (dim) dimmed(foreground, background) else foreground, background).also { pairs[key] = it }
    }

    companion object {
        fun of(foreground: Color, background: Color, cursor: Color): TerminalColors {
            val dark = background.luminance() < HALF
            val basic = (if (dark) DARK_BASIC else LIGHT_BASIC).map { Color(OPAQUE or it) }
            return TerminalColors(foreground, background, cursor, basic)
        }

        private const val HALF = 0.5f
        private const val RGB = 0xFFFFFFL
        private const val PAIR_CACHE = 512

        /** Black, red, green, yellow, blue, magenta, cyan, white, then the bright eight. */
        private val DARK_BASIC = intArrayOf(
            0x3B4048, 0xE06C75, 0x98C379, 0xE5C07B, 0x61AFEF, 0xC678DD, 0x56B6C2, 0xABB2BF,
            0x7F848E, 0xFF7A85, 0xB5E890, 0xFFD58A, 0x8CC8FF, 0xDD9BF0, 0x7FD7E2, 0xFFFFFF,
        ).toList()
        private val LIGHT_BASIC = intArrayOf(
            0x000000, 0xB3261E, 0x1E6B25, 0x7A5C00, 0x1F5FBF, 0x8E3DB0, 0x0B6E7A, 0x5F6368,
            0x4B5563, 0xC62828, 0x2E7D32, 0x8A6800, 0x2457C5, 0x9C3FBF, 0x00737D, 0x30343A,
        ).toList()
    }
}

/**
 * The terminal's cells on a canvas (decision 0004). Everything the program printed reaches the screen through here and
 * only here: drawn as glyphs, or as the lines and blocks of [drawCell], in cells, clipped to the surface, never as text
 * the app lays out elsewhere, so no output can draw over the app's own controls or pass for them.
 *
 * The size in cells follows the surface inside its [SURFACE_EDGE] and [fontSize]: the cell is one advance of the monospace
 * font wide and one line high. A change goes to [onResize]; the ViewModel waits for the size to hold still before the shell
 * hears of it. A tap
 * brings up the keyboard, which types into a hidden field; a drag scrolls the scrollback and a pinch scales the font.
 *
 * The hidden field takes the focus by itself as soon as the shell runs, once nothing lies over it and no question of the
 * terminal's own [asks]: the control that opened the shell is gone then, and with the focus nowhere the first key of a
 * hardware keyboard went to the first control of the window, on a tablet the rail. On Android the soft keyboard comes with
 * the focus.
 *
 * Not with a screen reader, which would follow the focus from the screen's title to a field that shows nothing, under a keyboard
 * nobody asked for. There the keys of a hardware keyboard come from the title ([TakesLooseKeys]), and the first of them brings
 * the focus along. Only after a question the field has the focus again, if it had it before or a keyboard answered.
 *
 * While a question [asks] the field takes no focus, from a tap neither: the keys are the question's.
 *
 * For a screen reader the surface says what it is, opens the keyboard and scrolls; the lines in view are nodes inside it
 * ([SpokenRows]). With a keyboard, Tab and Esc are the program's: Ctrl+Shift+Tab and Ctrl+Tab leave the terminal
 * ([leavesTerminal]), and a ring inside the surface's edge shows that the keys go there.
 */
@Composable
internal fun TerminalSurface(
    frame: TerminalFrame,
    fontSize: Float,
    onIntent: (TerminalIntent) -> Unit,
    modifier: Modifier = Modifier,
    acceptsInput: Boolean = true,
    asks: Boolean = false,
    input: TerminalInputLink = remember { TerminalInputLink() },
) {
    val measurer = rememberTextMeasurer(cacheSize = TEXT_CACHE)
    val base = Pock8sTheme.type.mono.copy(fontSize = fontSize.sp, lineHeight = (fontSize * LINE_HEIGHT).sp)
    val cell = remember(base, measurer) { cellOf(measurer, base) }
    val theme = Pock8sTheme.colors
    val colors = remember(theme) { TerminalColors.of(theme.text, theme.canvas, theme.accent) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val latestFont by rememberUpdatedState(fontSize)
    val latestIntent by rememberUpdatedState(onIntent)
    val latestAsks by rememberUpdatedState(asks)
    var area by remember { mutableStateOf(Size.Zero) }
    var typing by remember { mutableStateOf(false) }
    val ring = acceptsInput && typing && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val description = stringResource(Res.string.surface_description, frame.columns, frame.rows)
    val showKeyboard = {
        if (!latestAsks) {
            focus.requestFocusIfThere()
            keyboard?.show()
        }
    }
    val latestShow by rememberUpdatedState(showKeyboard)
    val keyboardLabel = stringResource(Res.string.surface_click)
    val window = LocalWindowInfo.current
    LaunchedEffect(input, acceptsInput, window) {
        if (!acceptsInput) return@LaunchedEffect
        input.keyboardAsked.collect {
            // The menu it is asked from is a window of its own: the keyboard comes only for one that has the focus.
            withTimeoutOrNull(MENU_CLOSES) { snapshotFlow { window.isWindowFocused }.first { it } }
            showKeyboard()
        }
    }

    val steppedBack = rememberSteppedBack()
    val rule by rememberUpdatedState(rememberFocusRule())
    val question = remember { Question() }
    LaunchedEffect(acceptsInput, asks, window) {
        if (!acceptsInput || asks) {
            question.open = acceptsInput
            question.whileTyping = acceptsInput && typing
            return@LaunchedEffect
        }
        val answered = question.open && (question.whileTyping || !rule.inTouch)
        question.open = false
        snapshotFlow { window.isWindowFocused && !steppedBack() }.first { it }
        if (!rule.reader || answered) focus.requestFocusIfThere()
    }
    TakesLooseKeys(acceptsInput && !asks) { event ->
        // Tab goes on to the first control, as from every title.
        event.key != Key.Tab && input.hardwareKey(event).also { if (it) focus.requestFocusIfThere() }
    }

    // Said again when a shell runs: what an ended one was shown in is not the size of the next.
    LaunchedEffect(area, cell, acceptsInput) {
        if (area.width <= 0f || area.height <= 0f) return@LaunchedEffect
        val columns = floor(area.width / cell.width).toInt().coerceAtLeast(1)
        val rows = floor(area.height / cell.height).toInt().coerceAtLeast(1)
        latestIntent(TerminalIntent.Resize(columns, rows))
    }

    Box(
        modifier
            .clipToBounds()
            .pointerInput(Unit) {
                detectTapGestures { latestShow() }
            }
            .pointerInput(cell) {
                var dragged = 0f
                detectTransformGestures { _, pan, zoom, _ ->
                    if (zoom != 1f) latestIntent(TerminalIntent.FontSize(latestFont * zoom))
                    dragged += pan.y
                    val lines = (dragged / cell.height).toInt()
                    if (lines != 0) {
                        dragged -= lines * cell.height
                        latestIntent(TerminalIntent.Scroll(lines))
                    }
                }
            }
            .semantics {
                contentDescription = description
                isTraversalGroup = true
                if (acceptsInput && !asks) {
                    onClick(keyboardLabel) {
                        showKeyboard()
                        true
                    }
                }
                // For a screen reader and a switch, which cannot drag: the scrollback above, the prompt at the end.
                verticalScrollAxisRange = ScrollAxisRange(
                    value = { (frame.scrollback - frame.scrolledBack).toFloat() },
                    maxValue = { frame.scrollback.toFloat() },
                )
                scrollBy { _, y ->
                    val lines = (y / cell.height).roundToInt()
                    val target = (frame.scrolledBack - lines).coerceIn(0, frame.scrollback)
                    if (target != frame.scrolledBack) latestIntent(TerminalIntent.Scroll(target - frame.scrolledBack))
                    target != frame.scrolledBack
                }
            }
            .testTag(TERMINAL_SURFACE_TAG),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(if (frame.reverseVideo) colors.foreground else colors.background)
            if (ring) drawFocusRing(theme.text, theme.canvas)
        }
        Box(
            Modifier
                .fillMaxSize()
                .insideTheEdge(cell)
                .clipToBounds()
                .onSizeChanged { area = Size(it.width.toFloat(), it.height.toFloat()) },
        ) {
            Canvas(Modifier.fillMaxSize()) { drawFrame(frame, measurer, base, cell, colors) }
            SpokenRows(frame, cell, Modifier.fillMaxSize())
        }
        if (acceptsInput) {
            // What has the focus as the question comes keeps it until the question takes it, or it would go to the window's first control.
            HiddenInput(focus, onIntent, input, takesFocus = { typing || !latestAsks }, onFocus = { typing = it })
        }
    }
}

/** A question of the terminal's own over a shell that runs. No state of Compose: nothing is drawn from it. */
private class Question {
    var open = false

    /** The keys went to the shell when it came. */
    var whileTyping = false
}

/**
 * The platform's way to type into the terminal: the node that takes the focus, opens the soft keyboard and turns what the
 * soft keyboard and a hardware keyboard send into [TerminalIntent]s. A field that is emptied while it is typed into is the
 * wrong tool on Android, where a keyboard keeps a copy of the text; the app provides an input connection of its own there
 * (`AndroidTerminalKeyboard`). Desktop and tests type into a field ([FieldKeyboard]).
 */
fun interface TerminalKeyboard {
    /**
     * [modifier] holds the size, the focus requester and the semantics the screen gives it, and comes first. [onIntent] may
     * change between compositions. Through [link] the screen tells the input what it cannot see itself.
     */
    @Composable
    fun Input(onIntent: (TerminalIntent) -> Unit, link: TerminalInputLink, modifier: Modifier)
}

/** What a [TerminalKeyboard] hears from the screen around it, at once and on the main thread. */
fun interface TerminalInputListener {
    /**
     * The shell got a key or text that is not what the keyboard typed: from the key row, a paste, or a typed key changed by
     * the latched Ctrl or Alt. What the keyboard side remembers of the line is no longer what the shell has.
     */
    fun lineChanged()

    /** A key of a hardware keyboard, pressed while the input had no focus. False if it is none for the shell. */
    fun onHardwareKey(event: KeyEvent): Boolean = false
}

/** Connects the screen with the surface and the [TerminalKeyboard] shown now, if any. */
class TerminalInputLink {
    var listener: TerminalInputListener? = null

    private val asked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal val keyboardAsked: SharedFlow<Unit> = asked.asSharedFlow()

    /** Puts the focus into the terminal and opens the keyboard, as a tap on the surface does. */
    internal fun showKeyboard() {
        asked.tryEmit(Unit)
    }

    fun lineChanged() {
        listener?.lineChanged()
    }

    internal fun hardwareKey(event: KeyEvent): Boolean = listener?.onHardwareKey(event) ?: false
}

val LocalTerminalKeyboard = staticCompositionLocalOf<TerminalKeyboard> { FieldKeyboard }

/**
 * Where the keyboard types, inside the request for a keyboard of keys that does not suggest or learn: a command can hold a
 * password or a token ([PrivateKeyboard] with `keysOnly`, the input type of a visible password). Keyboards answer that with
 * keys only, and many leave out their microphone and clipboard chip there; Actions > Paste always pastes. Text the keyboard
 * puts in at once (a clipboard chip, an accessibility Paste) is judged by the ViewModel: with a line break or a control
 * character it takes the paste path.
 */
@Composable
private fun HiddenInput(
    focus: FocusRequester,
    onIntent: (TerminalIntent) -> Unit,
    link: TerminalInputLink,
    takesFocus: () -> Boolean,
    onFocus: (Boolean) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val description = stringResource(Res.string.input_description)
    PrivateKeyboard(keysOnly = true) {
        LocalTerminalKeyboard.current.Input(
            onIntent,
            link,
            Modifier
                // Before the keyboard's own handler, which has every other key.
                .onPreviewKeyEvent { event -> leavesTerminal(event)?.let(focusManager::moveFocus) != null }
                .onFocusChanged { onFocus(it.hasFocus) }
                .focusProperties { if (!takesFocus()) canFocus = false }
                .size(1.dp)
                .alpha(0f)
                .focusReturnsHere()
                .focusRequester(focus)
                .semantics { contentDescription = description }
                .testTag(TERMINAL_INPUT_TAG),
        )
    }
}

/**
 * A hidden text field. Every edit is turned into keys against the field's text just before it ([edits]); once no word is
 * held open the field goes back to [SENTINEL], so it never fills up and a Backspace on an empty prompt still reaches the
 * shell. For platforms whose keyboard keeps no copy of the text: one that does would send a word it remembers again. The
 * field keeps no line, so of the link it needs only the keys. A letter that comes this way is typed by the event that follows it.
 */
private object FieldKeyboard : TerminalKeyboard {
    @Composable
    override fun Input(onIntent: (TerminalIntent) -> Unit, link: TerminalInputLink, modifier: Modifier) {
        // Not rememberTextFieldState: a word held open here can be part of a password, and that would go into the saved state.
        val state = remember { TextFieldState(SENTINEL, TextRange(SENTINEL.length)) }
        val latest by rememberUpdatedState(onIntent)
        val keys = remember {
            InputTransformation { edits(originalText.toString(), asCharSequence().toString()).forEach { latest(it) } }
        }
        // An edit of the program's, so no keys go to the shell; an edit that comes before it is measured against the text
        // as it is then, so the timing changes nothing.
        LaunchedEffect(state) {
            snapshotFlow { Triple(state.text.toString(), state.selection, state.composition) }.collect { (text, cursor, composition) ->
                if (composition == null && (text != SENTINEL || cursor != TextRange(SENTINEL.length))) {
                    state.edit {
                        replace(0, length, SENTINEL)
                        selection = TextRange(SENTINEL.length)
                    }
                }
            }
        }
        DisposableEffect(link) {
            val listener = object : TerminalInputListener {
                override fun lineChanged() = Unit

                override fun onHardwareKey(event: KeyEvent): Boolean =
                    hardwareKey(event)?.let(latest) != null || (event.type == KeyEventType.KeyDown && event.utf16CodePoint in TYPED)
            }
            link.listener = listener
            onDispose { if (link.listener === listener) link.listener = null }
        }
        BasicTextField(
            state = state,
            inputTransformation = keys,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
            ),
            modifier = modifier.onPreviewKeyEvent { event -> hardwareKey(event)?.let(latest) != null },
        )
    }
}

/**
 * The keys that turn [before] into [after] with the shell's cursor at the end: Backspace for each character after the first
 * difference, then the rest of the new text. A Backspace takes one code point, as a shell does.
 */
fun edits(before: String, after: String): List<TerminalIntent> {
    var same = 0
    while (same < before.length && same < after.length && before[same] == after[same]) same++
    // Not between the halves of a surrogate pair.
    if (same > 0 && before[same - 1].isHighSurrogate()) same--
    val removed = before.substring(same).count { !it.isLowSurrogate() }
    val inserted = after.substring(same)
    return List(removed) { TerminalIntent.Key(TerminalKey.Backspace) } +
        listOfNotNull(inserted.takeIf { it.isNotEmpty() }?.let { TerminalIntent.Type(it) })
}

/**
 * Where the focus goes with a key that is the terminal's own and never the program's; null for every other key. Ctrl+Tab
 * goes on to the next control and Ctrl+Shift+Tab back to the one before. No program loses a key: a terminal has no
 * encoding of its own for Tab with Ctrl.
 */
fun leavesTerminal(event: KeyEvent): FocusDirection? = when {
    event.type != KeyEventType.KeyDown || event.key != Key.Tab -> null
    !event.isCtrlPressed || event.isAltPressed || event.isMetaPressed -> null
    event.isShiftPressed -> FocusDirection.Previous
    else -> FocusDirection.Next
}

/**
 * A key of a hardware keyboard that is no text, as the terminal's key; null lets it type. Shift with Page up or Page down
 * scrolls the scrollback, as terminal emulators do; without Shift both go to the program.
 */
fun hardwareKey(event: KeyEvent): TerminalIntent? {
    if (event.type != KeyEventType.KeyDown || leavesTerminal(event) != null) return null
    val held = KeyModifiers(ctrl = event.isCtrlPressed, alt = event.isAltPressed, shift = event.isShiftPressed)
    val key = when (event.key) {
        Key.Enter, Key.NumPadEnter -> TerminalKey.Enter
        Key.Tab -> TerminalKey.Tab
        Key.Backspace -> TerminalKey.Backspace
        Key.Escape -> TerminalKey.Escape
        Key.DirectionUp -> TerminalKey.Up
        Key.DirectionDown -> TerminalKey.Down
        Key.DirectionLeft -> TerminalKey.Left
        Key.DirectionRight -> TerminalKey.Right
        Key.MoveHome -> TerminalKey.Home
        Key.MoveEnd -> TerminalKey.End
        Key.PageUp -> TerminalKey.PageUp
        Key.PageDown -> TerminalKey.PageDown
        Key.Insert -> TerminalKey.Insert
        Key.Delete -> TerminalKey.Delete
        Key.F1 -> TerminalKey.F1
        Key.F2 -> TerminalKey.F2
        Key.F3 -> TerminalKey.F3
        Key.F4 -> TerminalKey.F4
        Key.F5 -> TerminalKey.F5
        Key.F6 -> TerminalKey.F6
        Key.F7 -> TerminalKey.F7
        Key.F8 -> TerminalKey.F8
        Key.F9 -> TerminalKey.F9
        Key.F10 -> TerminalKey.F10
        Key.F11 -> TerminalKey.F11
        Key.F12 -> TerminalKey.F12
        else -> null
    }
    if (held == KeyModifiers(shift = true)) {
        if (key == TerminalKey.PageUp) return TerminalIntent.ScrollPages(1)
        if (key == TerminalKey.PageDown) return TerminalIntent.ScrollPages(-1)
    }
    if (key != null) return TerminalIntent.Key(key, held)
    // Ctrl or Alt with a character: the field would type the bare character or nothing, so the terminal takes it.
    val code = event.utf16CodePoint
    if ((held.ctrl || held.alt) && code > 0) return TerminalIntent.Type(code.toChar().toString(), held.copy(shift = false))
    return null
}

/** One cell's size in pixels. */
internal data class Cell(val width: Float, val height: Float)

internal fun cellOf(measurer: TextMeasurer, style: TextStyle): Cell {
    val sample = measurer.measure(AnnotatedString(SAMPLE), style, softWrap = false, maxLines = 1)
    return Cell(sample.size.width.toFloat() / SAMPLE.length, sample.size.height.toFloat())
}

private fun DrawScope.drawFrame(frame: TerminalFrame, measurer: TextMeasurer, base: TextStyle, cell: Cell, colors: TerminalColors) {
    val defaultForeground = if (frame.reverseVideo) colors.background else colors.foreground
    val defaultBackground = if (frame.reverseVideo) colors.foreground else colors.background
    drawRect(defaultBackground)
    frame.lines.forEachIndexed { row, line ->
        val y = row * cell.height
        var column = 0
        while (column < line.codes.size) {
            val style = CellStyle(line.styles[column])
            if (style.isWideContinuation) {
                column++
                continue
            }
            val (chosen, background) = colorsOf(style, defaultForeground, defaultBackground, colors.basic)
            // A run of plain cells of one style is drawn in one go; a wide or marked cell, or one outside ASCII, alone,
            // at its own column, so a fallback font with other advances cannot push the cells after it out of line.
            var end = column + 1
            if (isPlain(line, column)) {
                while (end < line.codes.size && line.styles[end] == line.styles[column] && isPlain(line, end)) end++
            }
            val width = if (style.isWide) 2 else end - column
            if (background != defaultBackground) {
                drawRect(background, Offset(column * cell.width, y), Size(width * cell.width, cell.height))
            }
            val drawnByCell = isDrawnByCell(line.codes[column]) && column !in line.marked
            // What the terminal draws itself needs text only for a line under or through it, which a no-break space carries.
            val text = if (drawnByCell) NO_BREAK_SPACE else textOf(line, column, end)
            if ((drawnByCell || text.isNotBlank()) && !style.isInvisible) {
                val foreground = when {
                    !isDrawing(line.codes[column]) -> colors.drawn(chosen, background, style.isDim)
                    style.isDim -> dimmed(chosen, background)
                    else -> chosen
                }
                if (drawnByCell) {
                    // Whole pixels, the same for the end of one cell and the start of the next, so that no seam shows.
                    val left = (column * cell.width).roundToInt()
                    val right = ((column + width) * cell.width).roundToInt()
                    drawCell(line.codes[column], left, y.roundToInt(), right, cell.height.roundToInt(), foreground)
                }
                if (!drawnByCell || style.isUnderline || style.isStrikethrough) {
                    drawText(measure(measurer, text, base, style, foreground), topLeft = Offset(column * cell.width, y))
                }
            }
            column = end
        }
    }
    drawCursor(frame, cell, colors)
}

private fun isPlain(line: FrameLine, column: Int): Boolean {
    val code = line.codes[column]
    return code < ASCII_END && column !in line.marked && !CellStyle(line.styles[column]).isWide
}

private fun textOf(line: FrameLine, from: Int, until: Int): String {
    line.marked[from]?.let { return it }
    val builder = StringBuilder(until - from)
    for (column in from until until) {
        val code = line.codes[column]
        when {
            code == 0 -> builder.append(' ')
            code < 0x10000 -> builder.append(code.toChar())
            else -> {
                val offset = code - 0x10000
                builder.append((0xD800 + (offset shr 10)).toChar()).append((0xDC00 + (offset and 0x3FF)).toChar())
            }
        }
    }
    return builder.toString()
}

private fun measure(measurer: TextMeasurer, text: String, base: TextStyle, style: CellStyle, foreground: Color): TextLayoutResult =
    measurer.measure(
        AnnotatedString(text),
        base.copy(
            color = foreground,
            fontWeight = if (style.isBold) FontWeight.SemiBold else FontWeight.Normal,
            fontStyle = if (style.isItalic) FontStyle.Italic else FontStyle.Normal,
            textDecoration = when {
                style.isUnderline && style.isStrikethrough ->
                    TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
                style.isUnderline -> TextDecoration.Underline
                style.isStrikethrough -> TextDecoration.LineThrough
                else -> null
            },
        ),
        softWrap = false,
        maxLines = 1,
        constraints = Constraints(),
    )

private fun colorsOf(style: CellStyle, defaultForeground: Color, defaultBackground: Color, basic: List<Color>): Pair<Color, Color> {
    val foreground = colorOf(style.foreground, defaultForeground, basic)
    val background = colorOf(style.background, defaultBackground, basic)
    return if (style.isInverse) background to foreground else foreground to background
}

private fun colorOf(color: TerminalColor, default: Color, basic: List<Color>): Color = when {
    color.isDefault -> default
    color.isIndexed && color.index < basic.size -> basic[color.index]
    color.isIndexed -> Color(OPAQUE or TerminalPalette.rgb(color.index))
    color.isRgb -> Color(OPAQUE or color.rgb)
    else -> default
}

/**
 * The theme's mark of the keyboard's focus, inside the edge: the surface reaches to the window's. Its two lines are 1 dp each and
 * lie within [SURFACE_EDGE], so they cover no character.
 */
private fun DrawScope.drawFocusRing(outer: Color, inner: Color) {
    val line = 1.dp.toPx()
    fun ring(inset: Float, color: Color) = drawRect(
        color,
        Offset(inset + line / 2, inset + line / 2),
        Size(size.width - 2 * inset - line, size.height - 2 * inset - line),
        style = Stroke(line),
    )
    ring(0f, outer)
    ring(line, inner)
}

private fun DrawScope.drawCursor(frame: TerminalFrame, cell: Cell, colors: TerminalColors) {
    if (!frame.cursorVisible || frame.cursorRow !in 0 until frame.rows) return
    val x = frame.cursorColumn.coerceIn(0, frame.columns - 1) * cell.width
    val y = frame.cursorRow * cell.height
    val bar = 2.dp.toPx().roundToInt().toFloat()
    when (frame.cursorShape) {
        CursorShape.Block -> drawRect(colors.cursor.copy(alpha = CURSOR_ALPHA), Offset(x, y), Size(cell.width, cell.height))
        CursorShape.Underline -> drawRect(colors.cursor, Offset(x, y + cell.height - bar), Size(cell.width, bar))
        CursorShape.Bar -> drawRect(colors.cursor, Offset(x, y), Size(bar, cell.height))
    }
}

/** Between the surface's edge and the first cell, on every side: room for the focus ring. */
internal val SURFACE_EDGE = 4.dp

/**
 * The room of the cells: [SURFACE_EDGE] from every side. Above the keyboard of a phone held sideways are two rows, where the
 * edge above and below gives way rather than take one of them.
 */
private fun Modifier.insideTheEdge(cell: Cell): Modifier = layout { measurable, constraints ->
    val side = SURFACE_EDGE.roundToPx()
    val rows = floor(constraints.maxHeight / cell.height)
    val spare = (constraints.maxHeight - rows * cell.height) / 2
    val end = if (rows < FEW_ROWS) minOf(side, spare.toInt()) else side
    val inner = measurable.measure(constraints.offset(-2 * side, -2 * end))
    layout(constraints.maxWidth, constraints.maxHeight) { inner.place(side, end) }
}

private const val FEW_ROWS = 4

/** What a key can type: no control character, and not what a key without a character reports. */
private val TYPED = 0x20..0xFFFE

private const val SENTINEL = "  "

/** Longest wait for the focus to come back from the menu's window. */
private val MENU_CLOSES = 1.seconds
private const val SAMPLE = "MMMMMMMMMMMMMMMMMMMM"
private const val TEXT_CACHE = 512
internal const val LINE_HEIGHT = 1.25f
private const val ASCII_END = 0x7F
private const val NO_BREAK_SPACE = "\u00A0"
private const val CURSOR_ALPHA = 0.55f
private const val OPAQUE = 0xFF000000.toInt()
