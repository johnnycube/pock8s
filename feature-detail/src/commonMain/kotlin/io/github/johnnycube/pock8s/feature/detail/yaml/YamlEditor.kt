package io.github.johnnycube.pock8s.feature.detail.yaml

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.ui.yaml.MaskedTokens

/**
 * One place in the edited text that something is wrong with: from [line] and [column] to [endLine] and [endColumn], all
 * 1-based, the end column exclusive; a null column marks the whole line. [blocking] problems stop the review, the
 * others are advice (the schema's hints). The message is the screen's to show, next to the field, as untrusted text:
 * the editor only marks the place.
 */
@Immutable
data class YamlDiagnostic(
    val line: Int,
    val column: Int? = null,
    val endLine: Int = line,
    val endColumn: Int? = null,
    val blocking: Boolean = true,
)

/**
 * The YAML editor as the edit screen sees it, behind an interface so it can be swapped later. The screen's ViewModel
 * holds one in memory for the draft, never in saved state, and depends on nothing else of it: an editor built on
 * Aardink, sora or a WebView implements this and replaces [SectionYamlEditor] through the [YamlEditorFactory], without
 * a change to the domain, the edit port or the screen's state.
 *
 * Every implementation keeps these promises:
 * - [text] is the whole document as it stands, the open part included, as snapshot state: reading it in a composition
 *   or a derived state follows every change.
 * - The masked values' tokens ([MaskedTokens]) are read-only: the user can delete a token whole, but not split it, edit
 *   it, paste one or type one. The editor keeps a token's characters, not its place: renaming the keys around two tokens
 *   swaps them, and only the edit port sees that, because it refuses every token at a path other than its own.
 * - The keyboard is asked for no autocorrect, no capitals, no suggestions and no personalised learning, so it cannot
 *   learn a Secret's key or a value typed by mistake (`PrivateKeyboard`).
 * - A keystroke stays within the frame budget whatever the document's size (one text field over the whole of a large
 *   document cannot).
 * - The change callback the factory got runs on every change the user makes, undo and redo included, never on
 *   [replaceText]. [removeLines] is a change the user asked for: it runs then too.
 */
@Stable
interface YamlEditor {
    val text: String

    /** Replaces the whole text, after opening the object or a rebase, and forgets the undo history and the marks. */
    fun replaceText(text: String)

    /**
     * Replaces the whole text with [text], the current text without its [removed] lines (1-based, of the current text),
     * as one change the user made: undo brings the lines back in one step, redo takes them out again, and the change
     * callback runs. Where lines went, the editor marks the line that now stands there, until the next change. For a
     * button that takes lines out of the text for the user, visibly ("Remove the server's fields", and "Leave those
     * fields to their owners" after a conflict): the gateway knows which lines go, the editor only how to show it.
     */
    fun removeLines(text: String, removed: List<IntRange>)

    /**
     * Replaces the whole text with [text] as one change the user made: undo brings the text before back in one step and
     * the change callback runs. For a paste the screen took from the field and sealed first ([insertions]): an editor
     * with a field keeps the block open and puts the cursor at the end of the insertion, as the field would have.
     */
    fun change(text: String) = removeLines(text, emptyList())

    /**
     * Asked about every insertion of more than one character into the field (a paste, a keyboard's clip, a dropped
     * text, a glided or dictated word) and every text put in place of a selection of more than one character, before it
     * becomes the text; null asks nothing. An editor that has no field of its own ignores it.
     */
    var insertions: InsertionGuard?
        get() = null
        set(@Suppress("UNUSED_PARAMETER") value) = Unit

    /** Where the last check found problems, in [text]'s lines and columns; cleared by [replaceText]. */
    var diagnostics: List<YamlDiagnostic>

    val canUndo: Boolean
    val canRedo: Boolean

    fun undo()

    fun redo()

    /** Every place of [query] in [text], ignoring case, line by line (0-based lines). */
    fun search(query: String): List<YamlMatch>

    /** Shows [match]: scrolls to its line, opens the folds around it, and selects it where it can be edited now. */
    fun reveal(match: YamlMatch)

    /** Whether the whole document is open for editing at once, because it is small enough for the keystroke budget. */
    val wholeEditable: Boolean

    /**
     * Whether the user is typing in the editor now: its field has the focus, so a phone's keyboard is up. The screen
     * gives the text the room then.
     */
    val editing: Boolean

    /** Opens [line] (0-based, in [text]'s lines) for editing, brings it into view and puts the cursor on it. */
    fun edit(line: Int)

    /** [end] is the room below the last line, where nothing stands under the editor. */
    @Composable
    fun Content(modifier: Modifier, end: Dp = 0.dp)
}

/**
 * What the apply screen asks of an insertion into the editor's field: a paste may bring a Secret's values, which must
 * never become the field's text, its undo or what the keyboard reads. [holds] decides at once, inside the field's own
 * edit: when it is true the field does not take the insertion and keeps the text as it was. [take] then gets the text
 * before and the text the insertion would have made, after the field's edit ended; the screen seals it and puts the
 * sealed text in as one change ([YamlEditor.change]).
 */
interface InsertionGuard {
    fun holds(after: CharSequence): Boolean

    fun take(before: String, after: String)
}

/** Makes the [YamlEditor] of one edit; [onChange] runs on every change the user makes. */
fun interface YamlEditorFactory {
    fun create(text: String, onChange: () -> Unit): YamlEditor

    companion object {
        /** The editor of 0.3: a read-only document whose blocks open one at a time in a text field ([SectionYamlEditor]). */
        val Sections: YamlEditorFactory = YamlEditorFactory { text, onChange -> SectionYamlEditor(text, onChange) }
    }
}

/**
 * How much text one text field holds, set from measurements: one `BasicTextField` lays out its whole text on every
 * keystroke, about 10 to 17 ms for 100 lines with highlighting on a desktop JVM and 25 to 35 ms for 250, and a phone is
 * slower. 150 lines or 12 KiB keeps a keystroke near one frame; a larger document is edited one block at a time, and
 * the whole of it is a field only when it fits.
 */
@Immutable
data class EditorLimits(
    /** The most lines of one open block, and of a document that is edited whole. */
    val sectionLines: Int = 150,
    /** The most characters of one open block, and of a document that is edited whole. */
    val sectionChars: Int = 12 * 1024,
    /** The most characters an open block may grow to by typing or pasting; an edit beyond is not taken. */
    val maxSectionChars: Int = 64 * 1024,
) {
    companion object {
        val DEFAULT: EditorLimits = EditorLimits()
    }
}
