package io.github.johnnycube.pock8s.feature.detail.manifest

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.model.NamespaceChoices
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.detail.edit.DiscardDraftDialog
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.apply_back
import io.github.johnnycube.pock8s.feature.detail.generated.apply_cancel
import io.github.johnnycube.pock8s.feature.detail.generated.apply_change
import io.github.johnnycube.pock8s.feature.detail.generated.apply_change_namespace
import io.github.johnnycube.pock8s.feature.detail.generated.apply_checking
import io.github.johnnycube.pock8s.feature.detail.generated.apply_clear_clipboard
import io.github.johnnycube.pock8s.feature.detail.generated.apply_clipboard_empty
import io.github.johnnycube.pock8s.feature.detail.generated.apply_clipboard_holds
import io.github.johnnycube.pock8s.feature.detail.generated.apply_clipboard_holds_refused
import io.github.johnnycube.pock8s.feature.detail.generated.apply_close_list
import io.github.johnnycube.pock8s.feature.detail.generated.apply_cluster_scoped
import io.github.johnnycube.pock8s.feature.detail.generated.apply_default_namespace
import io.github.johnnycube.pock8s.feature.detail.generated.apply_dismiss
import io.github.johnnycube.pock8s.feature.detail.generated.apply_file_busy
import io.github.johnnycube.pock8s.feature.detail.generated.apply_file_interrupted
import io.github.johnnycube.pock8s.feature.detail.generated.apply_file_timed_out
import io.github.johnnycube.pock8s.feature.detail.generated.apply_file_unavailable
import io.github.johnnycube.pock8s.feature.detail.generated.apply_file_unreadable
import io.github.johnnycube.pock8s.feature.detail.generated.apply_found
import io.github.johnnycube.pock8s.feature.detail.generated.apply_from_default
import io.github.johnnycube.pock8s.feature.detail.generated.apply_go_to_line
import io.github.johnnycube.pock8s.feature.detail.generated.apply_go_to_object
import io.github.johnnycube.pock8s.feature.detail.generated.apply_hide_objects
import io.github.johnnycube.pock8s.feature.detail.generated.apply_keep_clipboard
import io.github.johnnycube.pock8s.feature.detail.generated.apply_line
import io.github.johnnycube.pock8s.feature.detail.generated.apply_line_column
import io.github.johnnycube.pock8s.feature.detail.generated.apply_more
import io.github.johnnycube.pock8s.feature.detail.generated.apply_namespace_body
import io.github.johnnycube.pock8s.feature.detail.generated.apply_namespace_filter
import io.github.johnnycube.pock8s.feature.detail.generated.apply_namespace_invalid
import io.github.johnnycube.pock8s.feature.detail.generated.apply_namespace_loading
import io.github.johnnycube.pock8s.feature.detail.generated.apply_namespace_none
import io.github.johnnycube.pock8s.feature.detail.generated.apply_namespace_title
import io.github.johnnycube.pock8s.feature.detail.generated.apply_namespace_unlisted
import io.github.johnnycube.pock8s.feature.detail.generated.apply_namespace_use
import io.github.johnnycube.pock8s.feature.detail.generated.apply_next
import io.github.johnnycube.pock8s.feature.detail.generated.apply_no_default_namespace
import io.github.johnnycube.pock8s.feature.detail.generated.apply_no_kind
import io.github.johnnycube.pock8s.feature.detail.generated.apply_not_stored_body
import io.github.johnnycube.pock8s.feature.detail.generated.apply_not_stored_title
import io.github.johnnycube.pock8s.feature.detail.generated.apply_not_taken
import io.github.johnnycube.pock8s.feature.detail.generated.apply_not_taken_unreadable
import io.github.johnnycube.pock8s.feature.detail.generated.apply_objects
import io.github.johnnycube.pock8s.feature.detail.generated.apply_open_file
import io.github.johnnycube.pock8s.feature.detail.generated.apply_open_settings
import io.github.johnnycube.pock8s.feature.detail.generated.apply_other_namespace
import io.github.johnnycube.pock8s.feature.detail.generated.apply_paste
import io.github.johnnycube.pock8s.feature.detail.generated.apply_paste_again
import io.github.johnnycube.pock8s.feature.detail.generated.apply_paste_overtaken
import io.github.johnnycube.pock8s.feature.detail.generated.apply_position
import io.github.johnnycube.pock8s.feature.detail.generated.apply_previous
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_body_too_large
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_duplicate_key
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_duplicate_object
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_generate_name
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_identity_changed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_identity_missing
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_in_object
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_list_kind
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_live_cut
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_masked_token
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_namespace_missing
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_namespace_not_allowed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_nested_list
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_not_an_object
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_not_applicable
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_sealed_dropped
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_sealed_moved
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_sealed_not_base64
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_sealed_placeholder
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_sealed_renamed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_sealed_repeated
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_sealed_repeated_more
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_sealed_repeated_unnamed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_sealed_repeated_unnamed_more
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_sealed_too_large
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_secret_holds_marker
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_secret_not_plain
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_secret_not_sealable
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_secret_referenced
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_secret_values
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_server_field
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_syntax
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_too_complex
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_too_large
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_too_many
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_type_mismatch
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_unknown_field
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_unknown_kind
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_unknown_kind_defined
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problem_version_changed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problems
import io.github.johnnycube.pock8s.feature.detail.generated.apply_problems_of
import io.github.johnnycube.pock8s.feature.detail.generated.apply_read_failed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_reading_file
import io.github.johnnycube.pock8s.feature.detail.generated.apply_refused_control
import io.github.johnnycube.pock8s.feature.detail.generated.apply_refused_not_utf8
import io.github.johnnycube.pock8s.feature.detail.generated.apply_refused_too_large
import io.github.johnnycube.pock8s.feature.detail.generated.apply_remove_failed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_remove_server_fields
import io.github.johnnycube.pock8s.feature.detail.generated.apply_removed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_replace
import io.github.johnnycube.pock8s.feature.detail.generated.apply_replace_body
import io.github.johnnycube.pock8s.feature.detail.generated.apply_replace_clipboard
import io.github.johnnycube.pock8s.feature.detail.generated.apply_replace_file
import io.github.johnnycube.pock8s.feature.detail.generated.apply_replace_title
import io.github.johnnycube.pock8s.feature.detail.generated.apply_seal_failed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_sealed_body
import io.github.johnnycube.pock8s.feature.detail.generated.apply_sealed_collapsed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_sealed_collapsed_shown
import io.github.johnnycube.pock8s.feature.detail.generated.apply_sealed_expanded
import io.github.johnnycube.pock8s.feature.detail.generated.apply_sealed_masked
import io.github.johnnycube.pock8s.feature.detail.generated.apply_sealed_title
import io.github.johnnycube.pock8s.feature.detail.generated.apply_show_objects
import io.github.johnnycube.pock8s.feature.detail.generated.apply_start_body
import io.github.johnnycube.pock8s.feature.detail.generated.apply_start_empty
import io.github.johnnycube.pock8s.feature.detail.generated.apply_start_title
import io.github.johnnycube.pock8s.feature.detail.generated.apply_status_applied
import io.github.johnnycube.pock8s.feature.detail.generated.apply_status_changes
import io.github.johnnycube.pock8s.feature.detail.generated.apply_status_conflict
import io.github.johnnycube.pock8s.feature.detail.generated.apply_status_failed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_status_new
import io.github.johnnycube.pock8s.feature.detail.generated.apply_status_no_change
import io.github.johnnycube.pock8s.feature.detail.generated.apply_status_not_previewed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_status_problems
import io.github.johnnycube.pock8s.feature.detail.generated.apply_status_unknown
import io.github.johnnycube.pock8s.feature.detail.generated.apply_text_problems
import io.github.johnnycube.pock8s.feature.detail.generated.apply_title
import io.github.johnnycube.pock8s.feature.detail.generated.apply_try_again
import io.github.johnnycube.pock8s.feature.detail.generated.apply_unnamed
import io.github.johnnycube.pock8s.feature.detail.generated.apply_unplaced
import io.github.johnnycube.pock8s.feature.detail.generated.apply_value_typed
import io.github.johnnycube.pock8s.feature.detail.generated.collapse
import io.github.johnnycube.pock8s.feature.detail.generated.copied_value
import io.github.johnnycube.pock8s.feature.detail.generated.edit_keep_editing
import io.github.johnnycube.pock8s.feature.detail.generated.editor_masked
import io.github.johnnycube.pock8s.feature.detail.generated.expand
import io.github.johnnycube.pock8s.feature.detail.generated.reveal_hide_label
import io.github.johnnycube.pock8s.feature.detail.generated.value_not_copied
import io.github.johnnycube.pock8s.feature.detail.reveal.HideAllButton
import io.github.johnnycube.pock8s.feature.detail.reveal.REVEAL_HIDE_TAG
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealBar
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealPhase
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealToggle
import io.github.johnnycube.pock8s.feature.detail.reveal.ShownValueBlock
import io.github.johnnycube.pock8s.feature.detail.reveal.ValueProblemText
import io.github.johnnycube.pock8s.feature.detail.reveal.hiddenSpoken
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlEditor
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.chips.selectedRow
import io.github.johnnycube.pock8s.ui.clipboard.LocalTextCopier
import io.github.johnnycube.pock8s.ui.clipboard.WhenSensitiveCopyGone
import io.github.johnnycube.pock8s.ui.empty.EmptyState
import io.github.johnnycube.pock8s.ui.environment.EnvironmentBand
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.environment.environmentName
import io.github.johnnycube.pock8s.ui.failure.FailureAction
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.input.PrivateKeyboard
import io.github.johnnycube.pock8s.ui.input.TextRefusal
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.aboveKeyboard
import io.github.johnnycube.pock8s.ui.layout.keyboardOpen
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.layout.lowWindow
import io.github.johnnycube.pock8s.ui.overlay.FocusOnStep
import io.github.johnnycube.pock8s.ui.overlay.LocalSystemBack
import io.github.johnnycube.pock8s.ui.speech.AnnouncerHost
import io.github.johnnycube.pock8s.ui.speech.rememberAnnouncer
import io.github.johnnycube.pock8s.ui.speech.sentences
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal const val APPLY_TARGET_TAG = "apply-target"
internal const val APPLY_NAMESPACE_TAG = "apply-namespace"
internal const val APPLY_OBJECT_TAG = "apply-object"
internal const val APPLY_LIST_TAG = "apply-list"
internal const val APPLY_CURRENT_TAG = "apply-current"
internal const val APPLY_SEALED_TAG = "apply-sealed"
internal const val APPLY_SEALED_HEADER_TAG = "apply-sealed-header"

/** The line of a sealed value's key in the panel. It names the key's path, never a value. */
internal fun applySealedKeyTag(path: ObjectPath): String =
    "apply-sealed-key:" + path.steps.joinToString(".") { (it as? ObjectPath.Step.Key)?.name ?: "?" }
internal const val APPLY_SEAL_DROPPED_TAG = "apply-seal-dropped"
internal const val APPLY_READING_FILE_TAG = "apply-reading-file"
internal const val APPLY_CLEAR_CLIPBOARD_TAG = "apply-clear-clipboard"
internal const val APPLY_SHEET_TAG = "apply-sheet"
internal const val APPLY_REMOVE_TAG = "apply-remove-server-fields"
internal const val APPLY_PROBLEM_TAG = "apply-problem"
internal const val APPLY_NAMESPACE_FILTER_TAG = "apply-namespace-filter"
internal const val APPLY_PASTE_TAG = "apply-paste"
internal const val APPLY_OPEN_FILE_TAG = "apply-open-file"
internal const val APPLY_START_EMPTY_TAG = "apply-start-empty"
internal const val APPLY_MORE_TAG = "apply-more"
internal const val APPLY_PROBLEMS_TITLE_TAG = "apply-problems-title"

private val MEDIUM_WIDTH = 600.dp
private val EXPANDED_WIDTH = 840.dp
private val LIST_PANE_WIDTH = 320.dp
private val EDITOR_MAX_WIDTH = 900.dp
private const val MAX_PROBLEMS = 50

/**
 * The share of the height beside the editor the sealed values' panel takes at most: a third at the normal font size, a
 * quarter at twice the size, whose editor's own search and buttons are twice as high too.
 */
private fun sealedShare(fontScale: Float): Float = 1f / (2f + fontScale.coerceAtLeast(1f))

/**
 * The share the panel may grow to below its header for a value shown, so its key's line and the whole value fit: a half
 * at the normal font size, a third at twice the size, where the editor's search and buttons are twice as high.
 */
private fun sealedShareShown(fontScale: Float): Float = 1f / (1f + fontScale.coerceAtLeast(1f))

/** Below the panel's last line, inside its scroll. */
private val SEALED_BOTTOM_PADDING = 4.dp

/**
 * Lower than this times the font scale, the panel starts folded: the height below the object line on a phone with the
 * keyboard open, and a phone's whole height at twice the font size, where the editor's own search and buttons leave no
 * line beside an open panel.
 */
private val SEALED_FOLD_BELOW = 480.dp

/**
 * The apply screen up to "ready for review": the target strip on top, then the start's three buttons, or the editor
 * with the manifest's objects and problems. Compact shows one object as a line that opens the list as a sheet; medium a
 * collapsible strip of the list above the editor; expanded the list in a pane at the left.
 *
 * [onPaste] reads the clipboard: only on the button's tap, never in an effect (the route does it, as the terminal does).
 * [onOpenFile] opens the platform's picker.
 */
@Composable
fun ApplyScreen(
    state: ApplyState,
    editor: YamlEditor?,
    onIntent: (ApplyIntent) -> Unit,
    onPaste: () -> Unit,
    onOpenFile: () -> Unit,
    modifier: Modifier = Modifier,
    /** Copies a shown sealed value exactly, on its own tap; false when nothing was copied. */
    onCopySecret: (String) -> Boolean = { false },
    /** Empties the clipboard on the tap of "Clear the clipboard". */
    onClearClipboard: () -> Boolean = { false },
    /** The software keyboard's insets: the platform's, or a test's. */
    keyboard: WindowInsets = WindowInsets.ime,
) {
    BoxWithConstraints(modifier.fillMaxSize().aboveKeyboard(keyboard)) {
        val layout = when {
            // A phone held sideways is wide and stays a phone.
            LocalLayoutClass.current == LayoutClass.COMPACT -> Layout.COMPACT
            maxWidth >= EXPANDED_WIDTH -> Layout.EXPANDED
            maxWidth >= MEDIUM_WIDTH -> Layout.MEDIUM
            else -> Layout.COMPACT
        }
        // On a phone the keyboard leaves little room: while it is open over the objects, the target and the object's line
        // fold away and the text gets the height, as on Edit YAML (at twice the font size no line was left). The review
        // shows the target again before anything is sent.
        // The field keeps the keyboard while an object is checked, so the rows stay folded then too.
        val typing = layout == Layout.COMPACT && keyboardOpen(keyboard) &&
            (state.step == ApplyStep.Objects || state.step is ApplyStep.Checking)
        // On a phone held sideways the rows above and below the text left it no line: the target stands in the title's row and
        // the object beside Review, and while the user types only the text and its own row are left.
        val low = layout == Layout.COMPACT && lowWindow()
        Column(Modifier.fillMaxSize().applyEscape(state, sheet = layout == Layout.COMPACT, onIntent)) {
            if (!(low && typing)) TopBar(state, editor, onIntent, onPaste, onOpenFile, withTarget = low)
            if (!typing) {
                if (!low) {
                    TargetStrip(
                        state,
                        showNamespace = layout != Layout.EXPANDED || !state.inObjects,
                        onIntent,
                        Modifier.fillMaxWidth(),
                    )
                }
                HorizontalDivider(color = Pock8sTheme.colors.line)
            }
            state.notice?.let { Notice(it, onIntent) }
            if (state.sealDropped) SealDropped()
            if (state.readingFile) ReadingFile()
            if (state.offerClearClipboard) ClearClipboardOffer(state.clipboardRefused, onClearClipboard, onIntent)
            FocusOnStep(
                state.step.shown()?.let { it to state.attempt },
                said = foundObjects(state),
                fromField = state.fromField && state.step == ApplyStep.Objects,
            )
            AnnounceProblems(state)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (state.step) {
                    ApplyStep.Start, ApplyStep.NotStored -> Start(state.step == ApplyStep.NotStored, onPaste, onOpenFile, onIntent)
                    else -> when (layout) {
                        Layout.COMPACT -> Compact(state, editor, onIntent, onCopySecret, typing, low)
                        Layout.MEDIUM -> Medium(state, editor, onIntent, onCopySecret, keyboardOpen(keyboard))
                        Layout.EXPANDED -> Expanded(state, editor, onIntent, onCopySecret, keyboard)
                    }
                }
            }
        }
    }
    if (state.choosingNamespace && state.step.index == null) NamespacePicker(state, onIntent)
    if (state.confirmingLeave) {
        DiscardDraftDialog(onDiscard = { onIntent(ApplyIntent.Discard) }, onKeepEditing = { onIntent(ApplyIntent.KeepEditing) })
    }
    state.confirmingReplace?.let { source ->
        // The confirmation's tap is the one that reads the clipboard or opens the picker.
        AlertDialog(
            onDismissRequest = { onIntent(ApplyIntent.KeepEditing) },
            title = { Text(stringResource(Res.string.apply_replace_title)) },
            text = { Text(stringResource(Res.string.apply_replace_body)) },
            confirmButton = {
                TextAction(onClick = if (source == ReplaceSource.CLIPBOARD) onPaste else onOpenFile) {
                    Text(stringResource(Res.string.apply_replace))
                }
            },
            dismissButton = {
                TextAction(onClick = { onIntent(ApplyIntent.KeepEditing) }) { Text(stringResource(Res.string.edit_keep_editing)) }
            },
        )
    }
}

/** The step for [FocusOnStep]; null while an object is checked or applied. */
private fun ApplyStep.shown(): Any? = when (this) {
    is ApplyStep.Checking, is ApplyStep.Applying -> null
    ApplyStep.Start -> "start"
    ApplyStep.NotStored -> "not stored"
    ApplyStep.Objects -> "objects"
    is ApplyStep.NeedsWindow -> "needs window" to index
    is ApplyStep.Review -> "review" to index
    is ApplyStep.Conflict -> "conflict" to index
    is ApplyStep.Unknown -> "unknown" to index
}

/** How many objects the text holds, said when the text opens; null until it was read. */
@Composable
private fun foundObjects(state: ApplyState): String? = when {
    state.step != ApplyStep.Objects || state.outcome != null -> ""
    state.objects.isNotEmpty() -> pluralStringResource(Res.plurals.apply_found, state.objects.size, state.objects.size)
    state.reading == Reading.CURRENT -> ""
    else -> null
}

/**
 * Says once that the text cannot be reviewed any more, with its first problem, when a change of the text brought that: the
 * Review button goes or is disabled then, and the problem stands above the text, where nobody is who types. The readings that
 * follow while the text stays so say nothing. Neither does another object that was chosen, nor the opening of a text whose
 * objects are counted aloud ([foundObjects]).
 */
@Composable
private fun AnnounceProblems(state: ApplyState) {
    val announcer = rememberAnnouncer()
    val current = state.selected?.let { state.objects.getOrNull(it) }
    val text = state.textProblems.firstOrNull { it.kind.blocking }
    val problem = text ?: current?.problems?.firstOrNull { it.kind.blocking }
    val words = problem?.let {
        val title = stringResource(if (text != null) Res.string.apply_text_problems else Res.string.apply_problems)
        sentences(listOf(title, listOfNotNull(problemPlace(it), problemText(it)).joinToString(": ")))
    }
    var stopped by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    LaunchedEffect(state.step, state.reading, problem != null, state.selected) {
        if (state.step != ApplyStep.Objects || state.reading != Reading.CURRENT) return@LaunchedEffect
        val counted = stopped == null && state.objects.isNotEmpty()
        // A reading keeps the selection while its object is there, so only the user leaves one that still is.
        val chosen = selected != state.selected && state.selected != null && selected in state.objects.indices
        if (words != null && stopped != true && !counted && !chosen) announcer.say(words)
        stopped = words != null
        selected = state.selected
    }
    AnnouncerHost(announcer)
}

private enum class Layout { COMPACT, MEDIUM, EXPANDED }

@Composable
private fun TopBar(
    state: ApplyState,
    editor: YamlEditor?,
    onIntent: (ApplyIntent) -> Unit,
    onPaste: () -> Unit,
    onOpenFile: () -> Unit,
    withTarget: Boolean,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(Pock8sIcons.Back, stringResource(Res.string.apply_back), onClick = { onIntent(ApplyIntent.Leave) })
        Text(
            stringResource(Res.string.apply_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = (if (withTarget) Modifier else Modifier.weight(1f)).screenTitle(),
        )
        if (withTarget) TargetStrip(state, showNamespace = true, onIntent, Modifier.weight(1f), band = false)
        if (state.step == ApplyStep.Objects) ReplaceMenu(editor, onIntent, onPaste, onOpenFile)
    }
}

/** Replace from clipboard and Replace from file: through the intake, as at the start; with text in the editor, after asking. */
@Composable
private fun ReplaceMenu(editor: YamlEditor?, onIntent: (ApplyIntent) -> Unit, onPaste: () -> Unit, onOpenFile: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(
            Pock8sIcons.More,
            stringResource(Res.string.apply_more),
            onClick = { open = true },
            modifier = Modifier.testTag(APPLY_MORE_TAG),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            fun choose(source: ReplaceSource) {
                open = false
                when {
                    editor?.text?.isNotEmpty() == true -> onIntent(ApplyIntent.AskReplace(source))
                    source == ReplaceSource.CLIPBOARD -> onPaste()
                    else -> onOpenFile()
                }
            }
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.apply_replace_clipboard)) },
                onClick = { choose(ReplaceSource.CLIPBOARD) },
            )
            DropdownMenuItem(text = { Text(stringResource(Res.string.apply_replace_file)) }, onClick = { choose(ReplaceSource.FILE) })
        }
    }
}

/**
 * Where the manifest goes, always in view: the environment's band and code first, then the default namespace. The [band]
 * belongs to the window's edge; within the title's row it would be a stray mark, and the swatch says the same.
 */
@Composable
private fun TargetStrip(
    state: ApplyState,
    showNamespace: Boolean,
    onIntent: (ApplyIntent) -> Unit,
    modifier: Modifier,
    band: Boolean = true,
) {
    val target = state.target
    val colors = Pock8sTheme.colors
    Row(
        modifier.heightIn(min = 48.dp).testTag(APPLY_TARGET_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (target != null) {
            if (band) EnvironmentBand(target.environment, Modifier.width(8.dp).height(48.dp))
            Row(
                Modifier.padding(horizontal = 12.dp).semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EnvironmentSwatch(target.environment, named = false)
                Text(target.code, style = Pock8sTheme.type.code)
                Text(environmentName(target.environment), style = MaterialTheme.typography.labelMedium, color = colors.textMuted)
            }
        }
        if (showNamespace) {
            NamespaceButton(state, onIntent, Modifier.weight(1f))
        }
    }
}

/**
 * The default namespace, and the way to change it while the screen is in the text. Not during a review, its window's
 * question, its conflict, its apply or an unknown outcome: those are of the object in this namespace.
 */
@Composable
private fun NamespaceButton(state: ApplyState, onIntent: (ApplyIntent) -> Unit, modifier: Modifier = Modifier) {
    val colors = Pock8sTheme.colors
    val shown = state.defaultNamespace ?: stringResource(Res.string.apply_no_default_namespace)
    val label = stringResource(Res.string.apply_change_namespace, stringResource(Res.string.apply_default_namespace), spoken(shown))
    val change = stringResource(Res.string.apply_change)
    val enabled = state.step.index == null
    val action = if (enabled) {
        Modifier
            .clickable(role = Role.Button, onClickLabel = change) { onIntent(ApplyIntent.ChooseNamespace(true)) }
            .semantics(mergeDescendants = true) { contentDescription = label }
    } else {
        Modifier.semantics(mergeDescendants = true) {}
    }
    Row(
        modifier
            .heightIn(min = 48.dp)
            .then(action)
            .testTag(APPLY_NAMESPACE_TAG)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The label above the name, so a long name or large text keeps the name in view. The button's description says both.
        val said = if (enabled) Modifier.clearAndSetSemantics {} else Modifier
        Column(Modifier.weight(1f, fill = false).then(said), horizontalAlignment = Alignment.End) {
            // Wraps rather than cuts at a large font.
            Text(
                stringResource(Res.string.apply_default_namespace),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
                textAlign = TextAlign.End,
            )
            val namespace = state.defaultNamespace
            if (namespace != null) {
                UntrustedText(namespace, style = Pock8sTheme.type.mono, maxLength = 63)
            } else {
                Text(shown, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (enabled) Icon(Pock8sIcons.ChevronDown, contentDescription = null, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun Notice(notice: ApplyNotice, onIntent: (ApplyIntent) -> Unit) {
    // "Copied…" goes when the copy is gone from the clipboard, or after a lock.
    if (notice == ApplyNotice.ValueCopied) WhenSensitiveCopyGone { onIntent(ApplyIntent.CopyCleared) }
    val text = when (notice) {
        ApplyNotice.ClipboardEmpty -> stringResource(Res.string.apply_clipboard_empty)
        is ApplyNotice.Refused -> when (notice.reason) {
            TextRefusal.TOO_LARGE -> stringResource(Res.string.apply_refused_too_large)
            TextRefusal.NOT_UTF8 -> stringResource(Res.string.apply_refused_not_utf8)
            TextRefusal.CONTROL_CHARACTER -> stringResource(Res.string.apply_refused_control)
        }
        ApplyNotice.FileUnreadable -> stringResource(Res.string.apply_file_unreadable)
        ApplyNotice.FileUnavailable -> stringResource(Res.string.apply_file_unavailable)
        ApplyNotice.FileTimedOut -> stringResource(Res.string.apply_file_timed_out)
        ApplyNotice.FileBusy -> stringResource(Res.string.apply_file_busy)
        ApplyNotice.FileInterrupted -> stringResource(Res.string.apply_file_interrupted)
        is ApplyNotice.ServerFieldsRemoved -> stringResource(Res.string.apply_removed, notice.runs)
        is ApplyNotice.RemoveFailed -> stringResource(Res.string.apply_remove_failed)
        is ApplyNotice.NotSealable -> {
            val where = notice.problem.line?.let { " " + stringResource(Res.string.apply_line, it) }.orEmpty()
            // The reader's own problem: the text may hold a Secret and cannot be read, so nothing of it was taken.
            val unreadable = notice.problem.kind in UNREADABLE
            stringResource(
                if (unreadable) Res.string.apply_not_taken_unreadable else Res.string.apply_not_taken,
                problemText(notice.problem) + where,
            )
        }
        is ApplyNotice.SealFailed -> stringResource(Res.string.apply_seal_failed)
        ApplyNotice.PasteAgain -> stringResource(Res.string.apply_paste_again)
        ApplyNotice.ValueTyped -> stringResource(Res.string.apply_value_typed)
        ApplyNotice.PasteOvertaken -> stringResource(Res.string.apply_paste_overtaken)
        ApplyNotice.ValueCopied -> stringResource(Res.string.copied_value)
        ApplyNotice.ValueNotCopied -> stringResource(Res.string.value_not_copied)
    }
    Surface(color = Pock8sTheme.colors.raised, modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).padding(16.dp, 8.dp), style = MaterialTheme.typography.bodyMedium)
            // The session did not open because the server was never pinned or the login ran out: the way there.
            if (notice is ApplyNotice.SealFailed && notice.failure.opensItsScreen) {
                FailureAction(notice.failure, onRetry = {}, onResolve = { onIntent(ApplyIntent.Resolve(notice.failure)) })
            }
            IconAction(Pock8sIcons.Close, stringResource(Res.string.apply_dismiss), onClick = { onIntent(ApplyIntent.DismissNotice) })
        }
    }
}

/** Three buttons and no text field: the manifest never passes through a field the keyboard could learn from. */
@Composable
private fun Start(notStored: Boolean, onPaste: () -> Unit, onOpenFile: () -> Unit, onIntent: (ApplyIntent) -> Unit) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        EmptyState(
            if (notStored) Pock8sIcons.History else Pock8sIcons.Add,
            stringResource(if (notStored) Res.string.apply_not_stored_title else Res.string.apply_start_title),
            stringResource(if (notStored) Res.string.apply_not_stored_body else Res.string.apply_start_body),
            action = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    Button(onClick = onPaste, modifier = Modifier.heightIn(min = 48.dp).testTag(APPLY_PASTE_TAG)) {
                        Text(stringResource(Res.string.apply_paste))
                    }
                    OutlinedButton(onClick = onOpenFile, modifier = Modifier.heightIn(min = 48.dp).testTag(APPLY_OPEN_FILE_TAG)) {
                        Text(stringResource(Res.string.apply_open_file))
                    }
                    OutlinedButton(
                        onClick = { onIntent(ApplyIntent.StartEmpty) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag(APPLY_START_EMPTY_TAG),
                    ) {
                        Text(stringResource(Res.string.apply_start_empty))
                    }
                    // The action log, not a reconstruction, says which objects were applied before.
                    if (notStored) {
                        TextAction(onClick = { onIntent(ApplyIntent.OpenSettings) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(Res.string.apply_open_settings))
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun Compact(
    state: ApplyState,
    editor: YamlEditor?,
    onIntent: (ApplyIntent) -> Unit,
    onCopySecret: (String) -> Boolean,
    keyboardOpen: Boolean,
    low: Boolean,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxHeight
        Column(Modifier.fillMaxSize()) {
            ReadingBar(state, onIntent)
            val current = state.selected?.let { state.objects.getOrNull(it) }
            // Beside Review in a low window; a review and what follows have no such row.
            val beside = low && (state.step == ApplyStep.Objects || state.step is ApplyStep.Checking)
            if (current != null && !keyboardOpen && !beside) {
                CurrentObject(state, current, onIntent, Modifier.fillMaxWidth())
                HorizontalDivider(color = Pock8sTheme.colors.line)
            }
            // The review replaces the editor and its problems; the line above still names the object.
            if (state.step == ApplyStep.Objects) Problems(state, current, onIntent, Modifier.heightIn(max = 180.dp))
            // The panel takes what it needs, up to a third of the height it shares with the editor, and folds to its
            // header when that height is low; with the keyboard open it yields: the editor keeps the rest.
            if (state.step == ApplyStep.Objects) {
                SealedValuesPanel(state, current, onIntent, onCopySecret, room = room, keyboardOpen = keyboardOpen, phone = true)
            }
            Work(
                state,
                editor,
                onIntent,
                Modifier.weight(1f),
                reviewBar = !(low && keyboardOpen),
                besideReview = current?.takeIf { beside }?.let { { CurrentObject(state, it, onIntent, Modifier.weight(1f)) } },
            )
        }
        if (state.listOpen && state.objects.isNotEmpty() && state.step == ApplyStep.Objects) {
            ObjectSheet(state, onIntent, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun Medium(
    state: ApplyState,
    editor: YamlEditor?,
    onIntent: (ApplyIntent) -> Unit,
    onCopySecret: (String) -> Boolean,
    keyboardOpen: Boolean,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxHeight
        Column(Modifier.fillMaxSize()) {
            ReadingBar(state, onIntent)
            if (state.objects.isNotEmpty()) {
                ListHeader(state, onIntent)
                if (state.listOpen) ObjectList(state, onIntent, Modifier.heightIn(max = 240.dp))
                HorizontalDivider(color = Pock8sTheme.colors.line)
            }
            val current = state.selected?.let { state.objects.getOrNull(it) }
            if (state.step == ApplyStep.Objects) Problems(state, current, onIntent, Modifier.heightIn(max = 200.dp), named = true)
            if (state.step == ApplyStep.Objects) {
                SealedValuesPanel(state, current, onIntent, onCopySecret, room = room, keyboardOpen = keyboardOpen)
            }
            Work(state, editor, onIntent, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Expanded(
    state: ApplyState,
    editor: YamlEditor?,
    onIntent: (ApplyIntent) -> Unit,
    onCopySecret: (String) -> Boolean,
    keyboard: WindowInsets,
) {
    val current = state.selected?.let { state.objects.getOrNull(it) }
    // Below the last entry of the list's pane, whichever of its three parts stands last there.
    val room = listEndRoom(keyboard = keyboard)
    val sealed = state.step == ApplyStep.Objects && !current?.sealedValues.isNullOrEmpty()
    val problems = hasProblems(state, current)
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(LIST_PANE_WIDTH).fillMaxHeight()) {
            NamespaceButton(state, onIntent, Modifier.fillMaxWidth())
            HorizontalDivider(color = Pock8sTheme.colors.line)
            if (state.objects.isNotEmpty()) {
                Text(
                    stringResource(Res.string.apply_objects, state.objects.size),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(16.dp, 8.dp).semantics { heading() },
                )
                val last = !problems && !sealed
                ObjectList(state, onIntent, Modifier.weight(1f, fill = false), end = room.takeIf { last })
                if (!last) HorizontalDivider(color = Pock8sTheme.colors.line)
            }
            Problems(state, current, onIntent, Modifier.weight(1f, fill = false), named = true, end = if (sealed) 0.dp else room)
            if (state.step == ApplyStep.Objects) {
                // The list's pane holds no editor: the panel may take what the pane has left.
                SealedValuesPanel(state, current, onIntent, onCopySecret, room = null, Modifier.weight(1f, fill = false), end = room)
            }
        }
        Box(Modifier.fillMaxHeight().width(1.dp).background(Pock8sTheme.colors.line))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            ReadingBar(state, onIntent)
            // The list stays in view during the review, so the user sees what comes next.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Work(state, editor, onIntent, Modifier.widthIn(max = EDITOR_MAX_WIDTH).fillMaxSize(), keyboard = keyboard)
            }
        }
    }
}

/** A read on its way, or a read that failed with the offer to try again; nothing once the reading is in. */
@Composable
private fun ReadingBar(state: ApplyState, onIntent: (ApplyIntent) -> Unit) {
    when (state.reading) {
        Reading.PENDING -> Column(Modifier.fillMaxWidth()) {
            ActivityBar(active = true, description = null)
            Text(stringResource(Res.string.apply_checking), Modifier.padding(16.dp, 4.dp), style = MaterialTheme.typography.bodySmall)
        }
        Reading.FAILED -> Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.apply_read_failed), style = MaterialTheme.typography.bodyMedium)
                    state.readFailure?.let { WholeUntrustedText(failureText(it), style = MaterialTheme.typography.bodySmall) }
                }
                val failure = state.readFailure
                if (failure != null && failure.opensItsScreen) {
                    // A retry would fail the same way: the button opens the screen that resolves it.
                    FailureAction(
                        failure,
                        onRetry = { onIntent(ApplyIntent.Retry) },
                        onResolve = { onIntent(ApplyIntent.Resolve(failure)) },
                    )
                } else {
                    TextAction(onClick = { onIntent(ApplyIntent.Retry) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(Res.string.apply_try_again))
                    }
                }
            }
        }
        Reading.NONE, Reading.CURRENT -> Unit
    }
}

@Composable
private fun ListHeader(state: ApplyState, onIntent: (ApplyIntent) -> Unit) {
    val label = stringResource(if (state.listOpen) Res.string.apply_hide_objects else Res.string.apply_show_objects)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = label) { onIntent(ApplyIntent.ShowList(!state.listOpen)) }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(Res.string.apply_objects, state.objects.size),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        Icon(if (state.listOpen) Pock8sIcons.ChevronUp else Pock8sIcons.ChevronDown, contentDescription = null)
    }
}

/** A picked file on its way from its provider, which may be slow or offline. */
@Composable
private fun ReadingFile() {
    Column(Modifier.fillMaxWidth().testTag(APPLY_READING_FILE_TAG)) {
        ActivityBar(active = true, description = null)
        Text(stringResource(Res.string.apply_reading_file), Modifier.padding(16.dp, 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

/** The lock dropped the sealed values: said until another text comes in. */
@Composable
private fun SealDropped() {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth().testTag(APPLY_SEAL_DROPPED_TAG)) {
        Text(
            stringResource(Res.string.apply_problem_sealed_dropped),
            Modifier.padding(16.dp, 8.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/**
 * Offered once after a paste that held a Secret's values, or one not taken that may hold some: the clipboard still
 * holds them. Never cleared unasked. A change of the clipboard or a trip to the background ends the offer, which would
 * no longer say what the clipboard holds.
 */
@Composable
internal fun ClearClipboardOffer(refused: Boolean, onClearClipboard: () -> Boolean, onIntent: (ApplyIntent) -> Unit) {
    val copier = LocalTextCopier.current
    LaunchedEffect(copier) { copier?.clipboardChanges?.collect { onIntent(ApplyIntent.DismissClearClipboard) } }
    Surface(color = Pock8sTheme.colors.raised, modifier = Modifier.fillMaxWidth().testTag(APPLY_CLEAR_CLIPBOARD_TAG)) {
        FlowRow(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(if (refused) Res.string.apply_clipboard_holds_refused else Res.string.apply_clipboard_holds),
                Modifier.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextAction(
                onClick = {
                    onClearClipboard()
                    onIntent(ApplyIntent.DismissClearClipboard)
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(Res.string.apply_clear_clipboard)) }
            TextAction(onClick = { onIntent(ApplyIntent.DismissClearClipboard) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(Res.string.apply_keep_clipboard))
            }
        }
    }
}

/**
 * The sealed values of the selected Secret: each key with its mask and its own Show, which asks for a fresh
 * verification of this manifest's Secret when no reveal is open. A shown value is drawn inline below its line by the
 * reveal's own parts, as on a Secret's overview: untrusted text, password semantics and sensitive data, never
 * selectable, Copy only on its tap. The values come from the seal, never from the cluster.
 *
 * Beside the editor ([room] the height they share) the panel takes at most [sealedShare] of it and starts folded to its
 * header below [SEALED_FOLD_BELOW] times the font scale (with the keyboard open, or at twice the font size, it left the
 * editor no line). The header says the count and whether the panel is open, and a tap opens or folds it; the choice
 * holds until the height crosses the fold again. While the keyboard is open ([keyboardOpen]) on a [phone], or elsewhere
 * with the height below the fold, the panel yields to the editor: it stays folded, and the header's tap closes the
 * keyboard and opens it (opened with the keyboard up it left the editor no line).
 *
 * While a reveal is open the header holds Hide all, so it is in view without a swipe (five swipes away at twice the
 * font size), folded too, where the header's state also says how many values are shown. Below the header everything
 * scrolls, the explanation last. A value shown is scrolled into view as it appears with as much above it as fits, and
 * never further than its key's line, so the value is always seen with its name; the panel grows for it beyond its
 * share, up to its header and [sealedShareShown] below it, so the key's line and the whole value fit (cut to 13 px at
 * twice the font size). A shown value's line drops its mask, which the value below says better.
 */
@Composable
private fun SealedValuesPanel(
    state: ApplyState,
    current: ManifestObject?,
    onIntent: (ApplyIntent) -> Unit,
    onCopySecret: (String) -> Boolean,
    room: Dp?,
    modifier: Modifier = Modifier,
    keyboardOpen: Boolean = false,
    phone: Boolean = false,
    /** The room below the last line, where nothing stands under the panel. */
    end: Dp = 0.dp,
) {
    val rows = current?.sealedValues.orEmpty()
    if (rows.isEmpty()) return
    val reveal = state.reveal
    val mono = Pock8sTheme.type.monoSmall
    val density = LocalDensity.current
    val fontScale = density.fontScale.coerceAtLeast(1f)
    val low = room != null && room < SEALED_FOLD_BELOW * fontScale
    val startsOpen = !low
    var choice by rememberSaveable(startsOpen) { mutableStateOf<Boolean?>(null) }
    // On a phone the keyboard always leaves too little (the target's lines fold away, so the height alone may not say it).
    val yields = keyboardOpen && (phone || low)
    val open = !yields && (choice ?: startsOpen)
    val keyboard = LocalSoftwareKeyboardController.current
    val scroll = rememberScrollState()
    // Where each key's line starts and each shown value ends in the scrolled content, for the newest value's scroll.
    val keyTops = remember { mutableStateMapOf<ObjectPath, Int>() }
    val valueEnds = remember { mutableStateMapOf<ObjectPath, Int>() }
    var headerHeight by remember { mutableIntStateOf(0) }
    val shownPaths = reveal.shown.keys
    val newest = shownPaths.lastOrNull()
    val bounded = if (room != null && open) {
        // The newest value with its key's line, the header above them and the scroll's padding below.
        val span = newest?.let { path ->
            val top = keyTops[path]
            val end = valueEnds[path]
            if (top == null || end == null) null else with(density) { (headerHeight + end - top).toDp() + SEALED_BOTTOM_PADDING }
        }
        val shared = room * sealedShare(fontScale)
        // Below the header: at twice the font size the header can take two lines of the share.
        val grown = with(density) { headerHeight.toDp() } + room * sealedShareShown(fontScale)
        val wanted = span?.let { minOf(it, grown) }
        Modifier.heightIn(max = if (wanted != null && wanted > shared) wanted else shared)
    } else {
        Modifier
    }
    Column(modifier.then(bounded).fillMaxWidth().testTag(APPLY_SEALED_TAG)) {
        SealedHeader(
            rows.size,
            open,
            shown = shownPaths.size,
            onToggle = {
                if (yields) {
                    keyboard?.hide()
                    choice = true
                } else {
                    choice = !open
                }
            },
            // Folded too: while the keyboard folds the panel, the grant runs on and Hide all must stay at hand.
            onHideAll = if (reveal.phase == RevealPhase.Open) ({ onIntent(ApplyIntent.HideSealed) }) else null,
            modifier = Modifier.onSizeChanged { headerHeight = it.height },
        )
        if (!open) return@Column
        LaunchedEffect(shownPaths) {
            val path = newest ?: return@LaunchedEffect
            val target = snapshotFlow {
                val top = keyTops[path]
                val end = valueEnds[path]
                if (top == null || end == null || scroll.viewportSize == 0) null else minOf(top, maxOf(0, end - scroll.viewportSize))
            }.filterNotNull().first()
            scroll.scrollTo(target)
        }
        Column(
            Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(scroll)
                .padding(start = 16.dp, end = 16.dp, bottom = maxOf(SEALED_BOTTOM_PADDING, end)),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (reveal.phase != RevealPhase.Closed || reveal.notice != null) {
                RevealBar(reveal, current?.name.orEmpty(), onHide = { onIntent(ApplyIntent.HideSealed) }, withHide = false)
            }
            for (row in rows) {
                val shown = reveal.shown[row.path]
                FlowRow(
                    Modifier.fillMaxWidth()
                        .onPlaced { keyTops[row.path] = it.positionInParent().y.toInt() }
                        .testTag(applySealedKeyTag(row.path)),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    UntrustedText(row.key, style = mono.copy(fontWeight = FontWeight.SemiBold), maxLength = 253)
                    if (shown == null) {
                        val spoken = hiddenSpoken(row.length)
                        Text(
                            row.length?.let { pluralStringResource(Res.plurals.apply_sealed_masked, it, it) }
                                ?: stringResource(Res.string.editor_masked),
                            style = mono,
                            color = Pock8sTheme.colors.textMuted,
                            modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
                        )
                    }
                    // The panel's header has the one Hide all; no second one under a shown value.
                    RevealToggle(
                        row.path,
                        row.key,
                        reveal,
                        onShow = { onIntent(ApplyIntent.ShowSealed(row.path)) },
                        onHide = { onIntent(ApplyIntent.HideSealed) },
                        hideUnderValue = false,
                    )
                }
                if (shown != null) {
                    Box(Modifier.onPlaced { valueEnds[row.path] = it.positionInParent().y.toInt() + it.size.height }) {
                        ShownValueBlock(
                            row.path,
                            row.key,
                            shown,
                            // The copy says when the clipboard clears it, or that it was refused, as on a Secret's overview.
                            onCopy = { onIntent(ApplyIntent.SealedValueCopied(onCopySecret(it))) },
                            onToggleBase64 = { onIntent(ApplyIntent.ToggleSealedBase64(row.path)) },
                        )
                    }
                }
                reveal.problems[row.path]?.let { problem -> ValueProblemText(row.path, problem) }
            }
            Text(
                stringResource(Res.string.apply_sealed_body),
                Modifier.padding(top = 2.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
            )
        }
    }
}

/**
 * "Sealed values (2)" and a chevron: one line that opens and folds the panel, and says which it is; beside it Hide all
 * while a reveal is open ([onHideAll]), outside the line's tap.
 */
@Composable
private fun SealedHeader(
    count: Int,
    open: Boolean,
    shown: Int,
    onToggle: () -> Unit,
    onHideAll: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val title = stringResource(Res.string.apply_sealed_title, count)
    val action = stringResource(if (open) Res.string.collapse else Res.string.expand, title)
    val stateText = when {
        open -> stringResource(Res.string.apply_sealed_expanded)
        shown > 0 -> stringResource(Res.string.apply_sealed_collapsed_shown, shown)
        else -> stringResource(Res.string.apply_sealed_collapsed)
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = action, onClick = onToggle)
                .semantics {
                    heading()
                    stateDescription = stateText
                }
                .padding(start = 16.dp, end = if (onHideAll == null) 8.dp else 4.dp)
                .testTag(APPLY_SEALED_HEADER_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Icon(if (open) Pock8sIcons.ChevronUp else Pock8sIcons.ChevronDown, contentDescription = null)
        }
        when {
            onHideAll == null -> Unit
            // Folded, as while the keyboard is open, the header keeps to one line where it can (the editor's lines at
            // twice the font size): Hide all is the lock, named for screen readers, as the values lock again.
            !open -> IconAction(
                Pock8sIcons.Lock,
                stringResource(Res.string.reveal_hide_label),
                onHideAll,
                Modifier.padding(end = 4.dp).testTag(REVEAL_HIDE_TAG),
            )
            // Narrow padding: beside it the title keeps its width, and its lines at twice the font size.
            else -> HideAllButton(onHideAll, Modifier.padding(end = 8.dp), PaddingValues(horizontal = 12.dp))
        }
    }
}

/** "2 of 3 · Deployment web · shop · not previewed", and a chevron to the list. */
@Composable
private fun CurrentObject(state: ApplyState, current: ManifestObject, onIntent: (ApplyIntent) -> Unit, modifier: Modifier) {
    val position = stringResource(Res.string.apply_position, (state.selected ?: 0) + 1, state.objects.size)
    val label = stringResource(Res.string.apply_show_objects)
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = label) { onIntent(ApplyIntent.ShowList(true)) }
            .padding(start = 16.dp, end = 8.dp)
            .testTag(APPLY_CURRENT_TAG),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(position, style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.textMuted)
        ObjectSummary(state, current, Modifier.weight(1f))
        Icon(Pock8sIcons.ChevronUp, contentDescription = null)
    }
}

/** The list as a sheet over the editor, on a phone: the rows, Previous and Next, and Close. */
@Composable
private fun ObjectSheet(state: ApplyState, onIntent: (ApplyIntent) -> Unit, modifier: Modifier) {
    // A panel of its own and no Overlay, which would bring its rule for Back along.
    LocalSystemBack.current { onIntent(ApplyIntent.ShowList(false)) }
    Surface(
        color = Pock8sTheme.colors.raised,
        shadowElevation = 8.dp,
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth().heightIn(max = 420.dp).testTag(APPLY_SHEET_TAG),
    ) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(Res.string.apply_objects, state.objects.size),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f).padding(start = 8.dp).semantics { heading() },
                )
                IconAction(
                    Pock8sIcons.Close,
                    stringResource(Res.string.apply_close_list),
                    onClick = { onIntent(ApplyIntent.ShowList(false)) },
                )
            }
            ObjectList(state, onIntent, Modifier.weight(1f, fill = false))
            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val selected = state.selected ?: 0
                OutlinedButton(
                    onClick = { onIntent(ApplyIntent.Previous) },
                    enabled = selected > 0,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text(stringResource(Res.string.apply_previous)) }
                OutlinedButton(
                    onClick = { onIntent(ApplyIntent.Next) },
                    enabled = selected < state.objects.lastIndex,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text(stringResource(Res.string.apply_next)) }
            }
        }
    }
}

/**
 * [end] is the room below the last object, where nothing stands under the list. The line that closes the list off is then its
 * last entry, above that room.
 */
@Composable
private fun ObjectList(state: ApplyState, onIntent: (ApplyIntent) -> Unit, modifier: Modifier = Modifier, end: Dp? = null) {
    LazyColumn(modifier.fillMaxWidth().testTag(APPLY_LIST_TAG), contentPadding = PaddingValues(bottom = end ?: 0.dp)) {
        items(state.objects.size, key = { state.objects[it].index }) { position ->
            ObjectRow(state, position, onIntent)
        }
        if (end != null) item(key = "end") { HorizontalDivider(color = Pock8sTheme.colors.line) }
    }
}

/** One row per object, one node for a screen reader: kind, name, namespace and status, the status as a word. */
@Composable
private fun ObjectRow(state: ApplyState, position: Int, onIntent: (ApplyIntent) -> Unit) {
    val item = state.objects[position]
    val selected = state.selected == position
    val description = objectDescription(state, item)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(Pock8sTheme.colors.surface)
            .selectedRow(selected)
            .testTag(APPLY_OBJECT_TAG)
            .clickable(role = Role.Button) { onIntent(ApplyIntent.Select(position)) }
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                if (selected) this.selected = true
                onClick {
                    onIntent(ApplyIntent.Select(position))
                    true
                }
            }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ObjectSummary(state, item, Modifier.weight(1f))
    }
}

/** Kind and name, then namespace and status; each line wraps rather than squeezing a word letter by letter (large text). */
@Composable
private fun ObjectSummary(state: ApplyState, item: ManifestObject, modifier: Modifier) {
    val colors = Pock8sTheme.colors
    Column(modifier) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val kind = item.kind ?: stringResource(Res.string.apply_no_kind)
            UntrustedText(
                kind,
                style = MaterialTheme.typography.labelLarge,
                maxLength = 63,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
            )
            UntrustedText(
                item.name ?: stringResource(Res.string.apply_unnamed),
                style = Pock8sTheme.type.mono,
                maxLength = 253,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UntrustedText(
                namespaceText(state, item),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                maxLength = 160,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
            )
            StatusWord(item.status)
        }
    }
}

@Composable
private fun StatusWord(status: ObjectStatus) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        ObjectStatusGlyph(status)
        Text(statusText(status), style = MaterialTheme.typography.labelMedium)
    }
}

/**
 * The sign of a status. New and Changes have their own, a plus and a delta: the six health shapes keep their meanings,
 * and the half-filled circle stays free for an apply that runs.
 */
@Composable
private fun ObjectStatusGlyph(status: ObjectStatus) {
    when (status) {
        ObjectStatus.New -> Icon(
            Pock8sIcons.Add,
            contentDescription = null,
            tint = Pock8sTheme.colors.text,
            modifier = Modifier.size(14.dp),
        )
        is ObjectStatus.Changes ->
            Icon(Pock8sIcons.Delta, contentDescription = null, tint = Pock8sTheme.colors.text, modifier = Modifier.size(14.dp))
        // Neither applied nor failed: its own sign, which none of the health shapes has.
        ObjectStatus.Unknown -> Icon(
            Pock8sIcons.Info,
            contentDescription = null,
            tint = Pock8sTheme.colors.text,
            modifier = Modifier.size(14.dp),
        )
        else -> StatusGlyph(statusHealth(status), size = 14.dp)
    }
}

internal fun statusHealth(status: ObjectStatus): HealthState = when (status) {
    is ObjectStatus.Problems -> HealthState.FAILED
    ObjectStatus.NotPreviewed -> HealthState.UNKNOWN
    // Drawn with their own signs (ObjectStatusGlyph); the health state is their colour's family only.
    ObjectStatus.New -> HealthState.HEALTHY
    is ObjectStatus.Changes -> HealthState.WARNING
    ObjectStatus.NoChange -> HealthState.HEALTHY
    ObjectStatus.Applied -> HealthState.HEALTHY
    ObjectStatus.Conflict -> HealthState.WARNING
    ObjectStatus.Failed -> HealthState.FAILED
    ObjectStatus.Unknown -> HealthState.UNKNOWN
}

@Composable
internal fun statusText(status: ObjectStatus): String = when (status) {
    is ObjectStatus.Problems -> stringResource(Res.string.apply_status_problems, status.count)
    ObjectStatus.NotPreviewed -> stringResource(Res.string.apply_status_not_previewed)
    ObjectStatus.New -> stringResource(Res.string.apply_status_new)
    is ObjectStatus.Changes -> stringResource(Res.string.apply_status_changes, status.count)
    ObjectStatus.NoChange -> stringResource(Res.string.apply_status_no_change)
    ObjectStatus.Applied -> stringResource(Res.string.apply_status_applied)
    ObjectStatus.Conflict -> stringResource(Res.string.apply_status_conflict)
    ObjectStatus.Failed -> stringResource(Res.string.apply_status_failed)
    ObjectStatus.Unknown -> stringResource(Res.string.apply_status_unknown)
}

/** The namespace the apply uses, and where it comes from: "shop (default)", or "in shop, not in default". */
@Composable
private fun namespaceText(state: ApplyState, item: ManifestObject): String {
    val namespace = item.namespace ?: return stringResource(Res.string.apply_cluster_scoped)
    val default = state.defaultNamespace
    return when {
        item.fromDefault -> stringResource(Res.string.apply_from_default, namespace)
        item.otherThanDefault && default != null -> stringResource(Res.string.apply_other_namespace, namespace, default)
        else -> namespace
    }
}

@Composable
private fun objectDescription(state: ApplyState, item: ManifestObject): String = listOf(
    item.kind?.let(::spoken) ?: stringResource(Res.string.apply_no_kind),
    item.name?.let(::spoken) ?: stringResource(Res.string.apply_unnamed),
    spoken(namespaceText(state, item)),
    statusText(item.status),
).joinToString(", ")

/**
 * The manifest's own text as a screen reader gets it: escaped as it is drawn ([UntrustedString]), so a bidi override or
 * a zero-width character in a name is read out as its code point, never acted on, as the diff's lines are.
 */
internal fun spoken(raw: String): String = UntrustedString.of(raw, SPOKEN_MAX).visibleText

private const val SPOKEN_MAX = 300

/** The picker's names: favourites, then recents, then the rest, as the dock's picker lists them; each once. */
internal fun pickerNames(choices: NamespaceChoices?, typed: String): List<String> =
    choices?.let { (it.favourites + it.recents + it.names).distinct() }.orEmpty().filter { typed.isEmpty() || typed in it }

/**
 * The problems of the text as a whole, or of the object on screen, worded per kind and never quoting the text: a
 * problem with a line opens it, one that names another object selects that one. The server's fields come with the
 * button that removes them all, and the ones it could not take out are listed for removal by hand.
 */
@Composable
private fun Problems(
    state: ApplyState,
    current: ManifestObject?,
    onIntent: (ApplyIntent) -> Unit,
    modifier: Modifier = Modifier,
    /** Say whose problems these are: where the object is not named right above them (medium and expanded). */
    named: Boolean = false,
    /** The room below the last problem, where nothing stands under them. */
    end: Dp = 0.dp,
) {
    if (!hasProblems(state, current)) return
    val problems = problemsOf(state, current)
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, top = 6.dp, end = 16.dp, bottom = maxOf(6.dp, end)),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // First, so the one button stays in view however many fields it removes.
        if (state.serverFieldsFound) {
            Button(
                onClick = { onIntent(ApplyIntent.RemoveServerFields) },
                modifier = Modifier.heightIn(min = 48.dp).testTag(APPLY_REMOVE_TAG),
            ) { Text(stringResource(Res.string.apply_remove_server_fields)) }
        }
        if (problems.isNotEmpty()) {
            val title = when {
                state.textProblems.isNotEmpty() -> stringResource(Res.string.apply_text_problems)
                named && current != null -> stringResource(
                    Res.string.apply_problems_of,
                    current.kind ?: stringResource(Res.string.apply_no_kind),
                    current.name ?: stringResource(Res.string.apply_unnamed),
                )
                else -> stringResource(Res.string.apply_problems)
            }
            // Names the object in the manifest's words: drawn as untrusted text.
            UntrustedText(
                title,
                style = MaterialTheme.typography.titleSmall,
                maxLength = 400,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
                modifier = Modifier.semantics { heading() }.testTag(APPLY_PROBLEMS_TITLE_TAG),
            )
            problems.take(MAX_PROBLEMS).forEach { ProblemRow(state, it, onIntent) }
        }
        if (state.unplaced.isNotEmpty()) {
            Text(stringResource(Res.string.apply_unplaced), style = MaterialTheme.typography.titleSmall)
            state.unplaced.take(MAX_PROBLEMS).forEach { ProblemRow(state, it, onIntent) }
        }
    }
}

/** Those of the text, or of the object on screen where the text has none; none while the text is read again. */
private fun problemsOf(state: ApplyState, current: ManifestObject?): List<ManifestProblem> =
    if (state.reading == Reading.CURRENT) state.textProblems.ifEmpty { current?.problems.orEmpty() } else emptyList()

/** Whether [Problems] has anything to show. */
private fun hasProblems(state: ApplyState, current: ManifestObject?): Boolean =
    state.unplaced.isNotEmpty() ||
        (state.reading == Reading.CURRENT && (state.serverFieldsFound || problemsOf(state, current).isNotEmpty()))

@Composable
private fun problemPlace(problem: ManifestProblem): String? = problem.line?.let { line ->
    problem.column?.let { stringResource(Res.string.apply_line_column, line, it) } ?: stringResource(Res.string.apply_line, line)
}

@Composable
private fun ProblemRow(state: ApplyState, problem: ManifestProblem, onIntent: (ApplyIntent) -> Unit) {
    val colors = Pock8sTheme.colors
    val line = problem.line
    // A repeat names its Secret's document for the words; the tap goes to the line where the value stands.
    val repeat = problem.kind == ManifestProblem.Kind.SEALED_VALUE_REPEATED
    val secretName = if (repeat) problem.document?.let { document -> state.objects.firstOrNull { it.index == document }?.name } else null
    val target = problem.document?.takeIf { !repeat }?.let { document ->
        state.objects.indexOfFirst { it.index == document }.takeIf {
            it >=
                0
        }
    }
    // A problem that names another object is about that one ("apply that one first"): the tap goes there.
    val label = when {
        target != null -> stringResource(Res.string.apply_go_to_object, target + 1)
        line != null -> stringResource(Res.string.apply_go_to_line, line)
        else -> null
    }
    val place = problemPlace(problem)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(
                if (label != null) {
                    Modifier.clickable(role = Role.Button, onClickLabel = label) {
                        if (target != null) {
                            onIntent(ApplyIntent.Select(target))
                        } else if (line != null) {
                            onIntent(ApplyIntent.OpenLine(line))
                        }
                    }
                } else {
                    Modifier
                },
            )
            .semantics(mergeDescendants = true) {}
            .padding(vertical = 4.dp)
            .testTag(APPLY_PROBLEM_TAG),
        verticalArrangement = Arrangement.Center,
    ) {
        val words = listOfNotNull(place, problemText(problem, secretName)).joinToString(": ")
        Text(
            words,
            Modifier.spokenInRow(words),
            style = MaterialTheme.typography.bodySmall,
            color = if (problem.kind.blocking) colors.status(HealthState.FAILED) else colors.text,
        )
        val details = listOfNotNull(
            problem.path,
            target?.let { stringResource(Res.string.apply_problem_in_object, it + 1) },
        )
        // The path is the manifest's own text: untrusted, cut and escaped like any name.
        if (details.isNotEmpty()) {
            UntrustedText(details.joinToString(" · "), style = Pock8sTheme.type.monoSmall, color = colors.textMuted, maxLength = 300)
        }
    }
}

/**
 * The reader's problems a text that may hold a Secret is refused with when it cannot be read; a reading with one does
 * not move the text a typed value goes back to.
 */
internal val UNREADABLE = setOf(
    ManifestProblem.Kind.SYNTAX,
    ManifestProblem.Kind.DUPLICATE_KEY,
    ManifestProblem.Kind.TOO_COMPLEX,
    ManifestProblem.Kind.TOO_LARGE,
    ManifestProblem.Kind.TOO_MANY_DOCUMENTS,
)

@Composable
internal fun problemText(problem: ManifestProblem, secretName: String? = null): String = when (problem.kind) {
    ManifestProblem.Kind.TOO_LARGE -> stringResource(Res.string.apply_problem_too_large)
    ManifestProblem.Kind.TOO_MANY_DOCUMENTS -> stringResource(Res.string.apply_problem_too_many)
    ManifestProblem.Kind.TOO_COMPLEX -> stringResource(Res.string.apply_problem_too_complex)
    ManifestProblem.Kind.SYNTAX -> stringResource(Res.string.apply_problem_syntax)
    ManifestProblem.Kind.DUPLICATE_KEY -> stringResource(Res.string.apply_problem_duplicate_key)
    ManifestProblem.Kind.NOT_AN_OBJECT -> stringResource(Res.string.apply_problem_not_an_object)
    ManifestProblem.Kind.IDENTITY_MISSING -> stringResource(Res.string.apply_problem_identity_missing)
    ManifestProblem.Kind.GENERATE_NAME -> stringResource(Res.string.apply_problem_generate_name)
    ManifestProblem.Kind.NESTED_LIST -> stringResource(Res.string.apply_problem_nested_list)
    ManifestProblem.Kind.LIST_KIND -> stringResource(Res.string.apply_problem_list_kind)
    ManifestProblem.Kind.DUPLICATE_OBJECT -> stringResource(Res.string.apply_problem_duplicate_object)
    ManifestProblem.Kind.UNKNOWN_KIND -> if (problem.document != null) {
        stringResource(Res.string.apply_problem_unknown_kind_defined)
    } else {
        stringResource(Res.string.apply_problem_unknown_kind)
    }
    ManifestProblem.Kind.NOT_APPLICABLE -> stringResource(Res.string.apply_problem_not_applicable)
    ManifestProblem.Kind.NAMESPACE_NOT_ALLOWED -> stringResource(Res.string.apply_problem_namespace_not_allowed)
    ManifestProblem.Kind.NAMESPACE_MISSING -> stringResource(Res.string.apply_problem_namespace_missing)
    ManifestProblem.Kind.SERVER_FIELD -> stringResource(Res.string.apply_problem_server_field)
    ManifestProblem.Kind.MASKED_TOKEN -> stringResource(Res.string.apply_problem_masked_token)
    ManifestProblem.Kind.SECRET_VALUES -> stringResource(Res.string.apply_problem_secret_values)
    ManifestProblem.Kind.SECRET_NOT_SEALABLE -> stringResource(Res.string.apply_problem_secret_not_sealable)
    ManifestProblem.Kind.SECRET_VALUE_REFERENCED -> stringResource(Res.string.apply_problem_secret_referenced)
    ManifestProblem.Kind.SECRET_VALUE_NOT_PLAIN -> stringResource(Res.string.apply_problem_secret_not_plain)
    ManifestProblem.Kind.SECRET_VALUE_HOLDS_MARKER -> stringResource(Res.string.apply_problem_secret_holds_marker)
    ManifestProblem.Kind.SEALED_TEXT_TOO_LARGE -> stringResource(Res.string.apply_problem_sealed_too_large)
    // The Secret's name is the manifest's own text: drawn as untrusted text's visible form, never a value.
    ManifestProblem.Kind.SEALED_VALUE_REPEATED -> when {
        secretName == null && problem.count != null ->
            stringResource(Res.string.apply_problem_sealed_repeated_unnamed_more, problem.count!!)
        secretName == null -> stringResource(Res.string.apply_problem_sealed_repeated_unnamed)
        problem.count != null -> stringResource(Res.string.apply_problem_sealed_repeated_more, spoken(secretName), problem.count!!)
        else -> stringResource(Res.string.apply_problem_sealed_repeated, spoken(secretName))
    }
    ManifestProblem.Kind.SEALED_VALUES_DROPPED -> stringResource(Res.string.apply_problem_sealed_dropped)
    ManifestProblem.Kind.SEALED_VALUE_MOVED -> stringResource(Res.string.apply_problem_sealed_moved)
    // The Secret's name as written when its values were sealed: the manifest's own text, never a value.
    ManifestProblem.Kind.SEALED_SECRET_RENAMED -> stringResource(Res.string.apply_problem_sealed_renamed, spoken(problem.secret.orEmpty()))
    ManifestProblem.Kind.SEALED_VALUE_NOT_BASE64 -> stringResource(Res.string.apply_problem_sealed_not_base64)
    ManifestProblem.Kind.SEALED_VALUE_PLACEHOLDER -> stringResource(Res.string.apply_problem_sealed_placeholder)
    ManifestProblem.Kind.BODY_TOO_LARGE -> stringResource(Res.string.apply_problem_body_too_large)
    ManifestProblem.Kind.IDENTITY_CHANGED -> stringResource(Res.string.apply_problem_identity_changed)
    ManifestProblem.Kind.VERSION_CHANGED -> stringResource(Res.string.apply_problem_version_changed)
    ManifestProblem.Kind.LIVE_OBJECT_CUT -> stringResource(Res.string.apply_problem_live_cut)
    ManifestProblem.Kind.UNKNOWN_FIELD -> stringResource(Res.string.apply_problem_unknown_field)
    ManifestProblem.Kind.TYPE_MISMATCH -> stringResource(Res.string.apply_problem_type_mismatch)
}

/**
 * The default namespace, chosen from a list as in the dock's picker. The filter, which also takes a name the list does
 * not hold when listing is incomplete, sits inside [PrivateKeyboard].
 */
@Composable
private fun NamespacePicker(state: ApplyState, onIntent: (ApplyIntent) -> Unit) {
    AlertDialog(
        onDismissRequest = { onIntent(ApplyIntent.ChooseNamespace(false)) },
        title = { Text(stringResource(Res.string.apply_namespace_title)) },
        text = { NamespacePickerContent(state, onIntent) },
        confirmButton = {},
        dismissButton = {
            TextAction(onClick = { onIntent(ApplyIntent.ChooseNamespace(false)) }) { Text(stringResource(Res.string.apply_cancel)) }
        },
    )
}

/**
 * What [NamespacePicker]'s dialog holds: its sentence, the filter, and the list. Its own composable so the screenshot
 * matrix, which captures one root, draws it too (a dialog is a second root). [initialFilter] starts the filter, for its
 * goldens.
 */
@Composable
internal fun NamespacePickerContent(state: ApplyState, onIntent: (ApplyIntent) -> Unit, initialFilter: String = "") {
    var filter by remember { mutableStateOf(initialFilter) }
    val choices = state.namespaces
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.apply_namespace_body), style = MaterialTheme.typography.bodySmall)
        PrivateKeyboard {
            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                singleLine = true,
                label = { Text(stringResource(Res.string.apply_namespace_filter)) },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth().testTag(APPLY_NAMESPACE_FILTER_TAG),
            )
        }
        when {
            choices == null -> Text(stringResource(Res.string.apply_namespace_loading), style = MaterialTheme.typography.bodySmall)
            choices.failure != null && choices.names.isEmpty() ->
                Text(stringResource(Res.string.apply_namespace_unlisted), style = MaterialTheme.typography.bodySmall)
        }
        val typed = filter.trim()
        val names = pickerNames(choices, typed)
        val valid = ApplyViewModel.isNamespaceName(typed)
        if (typed.isNotEmpty() && !valid && names.isEmpty()) {
            Text(stringResource(Res.string.apply_namespace_invalid), style = MaterialTheme.typography.bodySmall)
        }
        LazyColumn(Modifier.heightIn(max = 320.dp)) {
            item { PickerRow(stringResource(Res.string.apply_namespace_none), null, state.defaultNamespace == null, onIntent) }
            if (valid && typed !in names && (choices?.manualEntry != false)) {
                item { PickerRow(stringResource(Res.string.apply_namespace_use, typed), typed, false, onIntent) }
            }
            items(names, key = { it }) { name -> PickerRow(name, name, state.defaultNamespace == name, onIntent) }
        }
    }
}

@Composable
private fun PickerRow(label: String, namespace: String?, selected: Boolean, onIntent: (ApplyIntent) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) { onIntent(ApplyIntent.SetNamespace(namespace)) }
            .semantics { if (selected) this.selected = true }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UntrustedText(
            label,
            style = if (selected) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
            maxLength = 80,
        )
    }
}

/** The login, the server's trust, the phone's prompt or a missing credential: a screen of its own resolves it, which Apply opens ([ApplyIntent.Resolve]). */
private val KubeFailure.opensItsScreen: Boolean
    get() = resolution != null && resolution != FailureResolution.LOCAL_NETWORK
