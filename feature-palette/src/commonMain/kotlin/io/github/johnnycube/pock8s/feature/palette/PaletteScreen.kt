package io.github.johnnycube.pock8s.feature.palette

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.SearchScope
import io.github.johnnycube.pock8s.domain.model.SearchStatus
import io.github.johnnycube.pock8s.domain.palette.GrammarPart
import io.github.johnnycube.pock8s.feature.palette.resources.Res
import io.github.johnnycube.pock8s.feature.palette.resources.palette_add_credential
import io.github.johnnycube.pock8s.feature.palette.resources.palette_all_namespaces
import io.github.johnnycube.pock8s.feature.palette.resources.palette_close
import io.github.johnnycube.pock8s.feature.palette.resources.palette_confirm_identity
import io.github.johnnycube.pock8s.feature.palette.resources.palette_current
import io.github.johnnycube.pock8s.feature.palette.resources.palette_empty
import io.github.johnnycube.pock8s.feature.palette.resources.palette_footer_close
import io.github.johnnycube.pock8s.feature.palette.resources.palette_footer_complete
import io.github.johnnycube.pock8s.feature.palette.resources.palette_footer_run
import io.github.johnnycube.pock8s.feature.palette.resources.palette_hint
import io.github.johnnycube.pock8s.feature.palette.resources.palette_insert
import io.github.johnnycube.pock8s.feature.palette.resources.palette_insert_value
import io.github.johnnycube.pock8s.feature.palette.resources.palette_key_close
import io.github.johnnycube.pock8s.feature.palette.resources.palette_key_complete
import io.github.johnnycube.pock8s.feature.palette.resources.palette_key_run
import io.github.johnnycube.pock8s.feature.palette.resources.palette_kinds_loading
import io.github.johnnycube.pock8s.feature.palette.resources.palette_namespace_picker
import io.github.johnnycube.pock8s.feature.palette.resources.palette_namespaces_forbidden
import io.github.johnnycube.pock8s.feature.palette.resources.palette_namespaces_loading
import io.github.johnnycube.pock8s.feature.palette.resources.palette_namespaces_unavailable
import io.github.johnnycube.pock8s.feature.palette.resources.palette_part_context
import io.github.johnnycube.pock8s.feature.palette.resources.palette_part_filter
import io.github.johnnycube.pock8s.feature.palette.resources.palette_part_selector
import io.github.johnnycube.pock8s.feature.palette.resources.palette_pin
import io.github.johnnycube.pock8s.feature.palette.resources.palette_restricted
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_confirm_identity
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_credential_missing
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_cut
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_forbidden
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_found
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_locked
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_more
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_none
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_not_trusted_yet
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_partial
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_review_server
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_searching
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_sign_in
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_unreachable
import io.github.johnnycube.pock8s.feature.palette.resources.palette_result_waiting
import io.github.johnnycube.pock8s.feature.palette.resources.palette_review_server
import io.github.johnnycube.pock8s.feature.palette.resources.palette_scope_all
import io.github.johnnycube.pock8s.feature.palette.resources.palette_scope_cluster
import io.github.johnnycube.pock8s.feature.palette.resources.palette_scope_label
import io.github.johnnycube.pock8s.feature.palette.resources.palette_section_choices
import io.github.johnnycube.pock8s.feature.palette.resources.palette_section_clusters
import io.github.johnnycube.pock8s.feature.palette.resources.palette_section_kinds
import io.github.johnnycube.pock8s.feature.palette.resources.palette_section_namespaces
import io.github.johnnycube.pock8s.feature.palette.resources.palette_section_next
import io.github.johnnycube.pock8s.feature.palette.resources.palette_section_objects
import io.github.johnnycube.pock8s.feature.palette.resources.palette_section_pinned
import io.github.johnnycube.pock8s.feature.palette.resources.palette_section_recent
import io.github.johnnycube.pock8s.feature.palette.resources.palette_sign_in
import io.github.johnnycube.pock8s.feature.palette.resources.palette_title
import io.github.johnnycube.pock8s.feature.palette.resources.palette_token_all
import io.github.johnnycube.pock8s.feature.palette.resources.palette_token_context
import io.github.johnnycube.pock8s.feature.palette.resources.palette_token_filter
import io.github.johnnycube.pock8s.feature.palette.resources.palette_token_labels
import io.github.johnnycube.pock8s.feature.palette.resources.palette_token_namespace
import io.github.johnnycube.pock8s.feature.palette.resources.palette_unpin
import io.github.johnnycube.pock8s.ui.access.CommandText
import io.github.johnnycube.pock8s.ui.access.CopyCheckLabel
import io.github.johnnycube.pock8s.ui.access.missingPermissionText
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.RowAction
import io.github.johnnycube.pock8s.ui.chips.ToggleChip
import io.github.johnnycube.pock8s.ui.chips.TokenKey
import io.github.johnnycube.pock8s.ui.chips.selectedRow
import io.github.johnnycube.pock8s.ui.context.DemoMark
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.environment.environmentName
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.input.FieldText
import io.github.johnnycube.pock8s.ui.input.PrivateKeyboard
import io.github.johnnycube.pock8s.ui.input.onSecondaryClick
import io.github.johnnycube.pock8s.ui.input.rememberFieldText
import io.github.johnnycube.pock8s.ui.labels.selectorProblemText
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.lowWindow
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.NAME_LINES
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The token of the all-namespaces row: the grammar's own word, not text to translate. */
private const val ALL_NAMESPACES = "-A"
private const val SELECTOR_PROBLEM_MAX_LINES = 4

/** The share of a low window's width the grammar's keys may take beside the input; more of them scroll. */
private const val TOKENS_SHARE = 0.45f

object PaletteTags {
    const val INPUT = "palette-input"
    const val CLOSE = "palette-close"
    const val LIST = "palette-list"
    const val NOTICE = "palette-notice"
    const val COPY = "palette-copy-command"
    const val SELECTOR_PROBLEM = "palette-selector-problem"
    fun row(row: PaletteRow): String = "palette-row-${row.tag}"
    fun insert(row: PaletteRow): String = "palette-insert-${row.tag}"
    fun token(token: String): String = "palette-token-$token"
    fun scope(scope: SearchScope): String = "palette-scope-$scope"
    fun resolve(row: PaletteRow.ClusterResult): String = "palette-resolve-${row.cluster.code}"
}

/**
 * The palette, stateless. Compact and medium windows show a sheet with the input at the bottom, next to the
 * keyboard and the thumb, and a row of grammar tokens above it so `@`, `-A` or `/` is one tap rather than a hunt on a
 * phone keyboard. Expanded windows show a dialog under the top edge with the input first, as in desktop tools.
 *
 * It opens with the keyboard up (spec, open question answered: chips open without it, the palette with it), and the
 * list stays reachable above the keyboard. A tap on a row acts, Enter does the same for the highlighted row. A row that
 * completes (a kind, a namespace, a cluster, a past line) also has a trailing insert arrow; long-press, a right click,
 * the arrow, its accessibility action and Tab put it into the line instead and keep the palette open for the next
 * word. The best completion shows as ghost text after the caret, Tab or the right arrow takes it, the arrows move the
 * highlight, Esc closes.
 */
@Composable
fun PaletteScreen(
    state: PaletteState,
    onIntent: (PaletteIntent) -> Unit,
    modifier: Modifier = Modifier,
    /** Copies the `kubectl auth can-i` command of a verb RBAC denies. */
    onCopy: (String) -> Unit = {},
    /** The platform's by default; a test hands in its own. */
    keyboard: WindowInsets = WindowInsets.ime,
) {
    val layoutClass = LocalLayoutClass.current
    val placement = OverlayPlacement.forPalette(layoutClass)
    val rows = state.rows
    // Until the arrows move it, the highlight sits on the first row Enter can run: a choice when the word is ambiguous.
    var moved by rememberSaveable(state.input) { mutableIntStateOf(-1) }
    val highlight = if (moved >= 0) moved else rows.indexOfFirst { it !is PaletteRow.Command || it.runnable }.coerceAtLeast(0)
    val selected = rows.getOrNull(highlight.coerceAtMost(rows.lastIndex))
    // Tab takes the highlighted row when it completes, else the best match; the ghost text shows which one.
    val target = selected?.takeIf { it.edit != null }
    val ghost = when {
        target != null -> target.ghost
        selected == null || selected is PaletteRow.Command -> state.ghost
        else -> null
    }
    // The field owns its text while the user types; the ViewModel's own changes (a completion, a pinned line) reach it.
    val line = rememberFieldText(state.input, state.caret, state.typed, clean = ::cleanInput) { text, caret, edit ->
        onIntent(PaletteIntent.Type(text, caret, edit))
    }
    Overlay(
        title = stringResource(Res.string.palette_title),
        placement = placement,
        onDismiss = { onIntent(PaletteIntent.Close) },
        modifier = modifier,
        heightFraction = if (layoutClass == LayoutClass.COMPACT) 0.85f else 0.7f,
        showTitle = false,
        keyboard = keyboard,
    ) {
        val input = @Composable {
            CommandInput(
                line = line,
                // Ghost text completes the line the model answered to; while the field is ahead of it, there is none.
                ghost = ghost?.takeIf { line.text == state.input && line.caret == state.caret },
                onRun = { selected?.let { onIntent(PaletteIntent.Run(it)) } },
                onMove = { delta -> if (rows.isNotEmpty()) moved = (highlight + delta).coerceIn(0, rows.lastIndex) },
                onComplete = { onIntent(PaletteIntent.Complete(target)) },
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
            sections(rows, selected, state.notice, placement.growsUpward, onIntent, onCopy)
        }
        if (placement.growsUpward) {
            HorizontalDivider(color = Pock8sTheme.colors.line)
            // Above the keyboard of a phone held sideways a line of keys would take the first suggestion's place: they stand
            // beside the input there. The input keeps its place in the tree, and so its focus.
            val low = lowWindow()
            if (!low) Tokens(line.text, line.caret, line::set, Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { input() }
                if (low) {
                    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
                    Tokens(line.text, line.caret, line::set, Modifier.widthIn(max = window * TOKENS_SHARE))
                }
            }
        } else {
            Footer()
        }
    }
}

private enum class Section(val header: StringResource?) {
    TOP(null),
    SCOPE(null),
    CHOICES(Res.string.palette_section_choices),
    KINDS(Res.string.palette_section_kinds),
    NAMESPACES(Res.string.palette_section_namespaces),
    CLUSTERS(Res.string.palette_section_clusters),
    NEXT(Res.string.palette_section_next),
    OBJECTS(Res.string.palette_section_objects),
    PINNED(Res.string.palette_section_pinned),
    RECENT(Res.string.palette_section_recent),
}

private fun sectionOf(row: PaletteRow): Section = when (row) {
    is PaletteRow.Command -> Section.TOP
    is PaletteRow.Choice -> Section.CHOICES
    is PaletteRow.Kind -> Section.KINDS
    is PaletteRow.Namespace, is PaletteRow.AllNamespaces, is PaletteRow.NamespacePicker -> Section.NAMESPACES
    is PaletteRow.Cluster -> Section.CLUSTERS
    is PaletteRow.Grammar -> Section.NEXT
    is PaletteRow.Scope -> Section.SCOPE
    is PaletteRow.Object, is PaletteRow.ClusterResult -> Section.OBJECTS
    is PaletteRow.Pin -> Section.PINNED
    is PaletteRow.Recent -> Section.RECENT
}

/**
 * Groups rows under headers, in the order [PaletteRows] built them; sheets stack them upward from the input. The
 * namespace header carries the [notice] when the list is not the cluster's own.
 */
private fun LazyListScope.sections(
    rows: List<PaletteRow>,
    selected: PaletteRow?,
    notice: PaletteNotice?,
    upward: Boolean,
    onIntent: (PaletteIntent) -> Unit,
    onCopy: (String) -> Unit,
) {
    rows.groupBy(::sectionOf).forEach { (section, members) ->
        val headerItem: LazyListScope.() -> Unit = {
            val header = section.header
            if (header != null) {
                item(key = "header-$section") { SectionHeader(header, notice.takeIf { section == Section.NAMESPACES }) }
            }
        }
        if (!upward) headerItem()
        // Within a group the most relevant row sits nearest the input: lowest in a sheet, highest in a dialog. A cluster's
        // result row stays above its hits either way.
        val ordered = if (upward && section == Section.OBJECTS) resultsAboveHits(members) else members
        ordered.forEach { row ->
            item(key = row.key) {
                if (row is PaletteRow.Scope) {
                    ScopeSwitch(row.scope, highlighted = row == selected, onIntent)
                } else {
                    PaletteRowItem(row, highlighted = row == selected, onIntent, onCopy)
                }
            }
        }
        if (upward) headerItem()
    }
}

/** In a sheet the list runs upward, so each cluster's block is turned: its hits first, its result row after them. */
private fun resultsAboveHits(rows: List<PaletteRow>): List<PaletteRow> {
    val blocks = mutableListOf<MutableList<PaletteRow>>()
    rows.forEach { row -> if (row is PaletteRow.ClusterResult || blocks.isEmpty()) blocks += mutableListOf(row) else blocks.last() += row }
    return blocks.flatMap { block -> if (block.first() is PaletteRow.ClusterResult) block.drop(1) + block.first() else block }
}

/**
 * Where plain text searches: two chips, the selected one marked, so the scope is never told by colour alone. A chip that
 * does not fit beside the others stands under them: in a single row the last one had no width left with large text.
 */
@Composable
private fun ScopeSwitch(scope: SearchScope, highlighted: Boolean, onIntent: (PaletteIntent) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).selectedRow(highlighted).padding(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(Res.string.palette_scope_label),
            style = MaterialTheme.typography.bodyMedium,
            color = Pock8sTheme.colors.textMuted,
        )
        listOf(
            SearchScope.CLUSTER to Res.string.palette_scope_cluster,
            SearchScope.ALL_CLUSTERS to Res.string.palette_scope_all,
        ).forEach { (option, label) ->
            ToggleChip(
                selected = scope == option,
                onClick = { onIntent(PaletteIntent.SetScope(option)) },
                label = { Text(stringResource(label)) },
                modifier = Modifier.testTag(PaletteTags.scope(option)),
            )
        }
    }
}

@Composable
private fun SectionHeader(text: StringResource, notice: PaletteNotice?) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 2.dp)) {
        Text(
            stringResource(text),
            style = MaterialTheme.typography.labelMedium,
            color = Pock8sTheme.colors.textMuted,
            modifier = Modifier.semantics { heading() },
        )
        if (notice != null) {
            Text(
                stringResource(
                    when (notice) {
                        PaletteNotice.LOADING -> Res.string.palette_namespaces_loading
                        PaletteNotice.FORBIDDEN -> Res.string.palette_namespaces_forbidden
                        PaletteNotice.UNAVAILABLE -> Res.string.palette_namespaces_unavailable
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
                modifier = Modifier.padding(top = 2.dp).testTag(PaletteTags.NOTICE),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PaletteRowItem(row: PaletteRow, highlighted: Boolean, onIntent: (PaletteIntent) -> Unit, onCopy: (String) -> Unit) {
    val enabled = (row as? PaletteRow.Command)?.runnable ?: true
    val insertLabel = stringResource(Res.string.palette_insert)
    val complete: (() -> Unit)? = if (row.edit != null) ({ onIntent(PaletteIntent.Complete(row)) }) else null
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .testTag(PaletteTags.row(row))
            // Enter runs this row: a tint and a bar of the accent, plus the selected state for screen readers.
            .selectedRow(highlighted)
            .semantics(mergeDescendants = true) {
                if (highlighted) selected = true
                if (complete != null) {
                    customActions = listOf(
                        CustomAccessibilityAction(insertLabel) {
                            complete()
                            true
                        },
                    )
                }
            }
            // Long-press gives the LongPress haptic and gives way to a scroll that starts first.
            .combinedClickable(
                enabled = enabled,
                role = Role.Button,
                onLongClickLabel = insertLabel.takeIf { complete != null },
                onLongClick = complete,
                onClick = { onIntent(PaletteIntent.Run(row)) },
            )
            .then(if (complete != null) Modifier.onSecondaryClick(complete) else Modifier)
            .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (largeFont() && (row is PaletteRow.Pin || row is PaletteRow.Recent)) {
            // Beside two buttons a line has nine characters on a small phone, and words break where they stand.
            Column(Modifier.weight(1f)) {
                PaletteRowContent(row, Modifier.fillMaxWidth())
                Row(Modifier.align(Alignment.End)) { RowActions(row, highlighted, onIntent, onCopy) }
            }
        } else {
            PaletteRowContent(row, Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) { RowActions(row, highlighted, onIntent, onCopy) }
        }
    }
}

/** What else a row offers: its pin, the way into the input, a command to copy or the way to a login. */
@Composable
private fun RowActions(row: PaletteRow, highlighted: Boolean, onIntent: (PaletteIntent) -> Unit, onCopy: (String) -> Unit) {
    when (row) {
        is PaletteRow.Command -> {
            // Spec, "RBAC-aware UI": the missing permission comes with its `kubectl auth can-i` command to copy,
            // unless a word of the cluster in it is not plain. Then there is no command and no button.
            val command = (row.preview as? Preview.Denied)?.missing?.kubectl()
            when {
                row.runnable -> PinToggle(row.input, row.pinned, onIntent)
                command != null -> RowAction(
                    onClick = { onCopy(command) },
                    modifier = Modifier.testTag(PaletteTags.COPY),
                    onSelectedRow = highlighted,
                ) { CopyCheckLabel(short = true) }
                else -> NoAction()
            }
        }
        is PaletteRow.Recent -> {
            PinToggle(row.input, row.pinned, onIntent)
            InsertButton(row.input, row, onIntent)
        }
        is PaletteRow.Pin -> {
            PinToggle(row.input, pinned = true, onIntent)
            InsertButton(row.input, row, onIntent)
        }
        is PaletteRow.Kind -> InsertButton(row.plural, row, onIntent)
        is PaletteRow.Choice -> InsertButton(row.qualifiedName, row, onIntent)
        is PaletteRow.Namespace -> InsertButton(row.name, row, onIntent)
        is PaletteRow.AllNamespaces -> InsertButton(ALL_NAMESPACES, row, onIntent)
        is PaletteRow.Cluster -> InsertButton(row.cluster.name, row, onIntent)
        is PaletteRow.ClusterResult -> ResolveButton(row, highlighted, onIntent)
        // A tap on a grammar row already inserts; objects and the picker have nothing to insert.
        is PaletteRow.Grammar, is PaletteRow.Object, is PaletteRow.NamespacePicker, is PaletteRow.Scope -> NoAction()
    }
}

/** The one way from a search to a login or a server review: a tap here. The search itself never opens either. */
@Composable
private fun ResolveButton(row: PaletteRow.ClusterResult, highlighted: Boolean, onIntent: (PaletteIntent) -> Unit) {
    val label = when (row.status) {
        SearchStatus.SIGN_IN -> Res.string.palette_sign_in
        SearchStatus.REVIEW_SERVER, SearchStatus.NOT_TRUSTED_YET -> Res.string.palette_review_server
        SearchStatus.CONFIRM_IDENTITY -> Res.string.palette_confirm_identity
        SearchStatus.ADD_CREDENTIAL -> Res.string.palette_add_credential
        else -> return NoAction()
    }
    RowAction(
        onClick = { onIntent(PaletteIntent.Run(row)) },
        modifier = Modifier.testTag(PaletteTags.resolve(row)),
        onSelectedRow = highlighted,
    ) { Text(stringResource(label)) }
}

@Composable
private fun NoAction() = Box(Modifier.size(Dimensions.MinTouchTarget))

/** The visible twin of long-press: no completion is reachable by a hidden gesture only. */
@Composable
private fun InsertButton(value: String, row: PaletteRow, onIntent: (PaletteIntent) -> Unit) {
    IconAction(
        Pock8sIcons.InsertIntoField,
        stringResource(Res.string.palette_insert_value, value),
        onClick = { onIntent(PaletteIntent.Complete(row)) },
        tint = Pock8sTheme.colors.textMuted,
        modifier = Modifier.testTag(PaletteTags.insert(row)),
    )
}

@Composable
private fun PaletteRowContent(row: PaletteRow, modifier: Modifier) {
    val colors = Pock8sTheme.colors
    val type = Pock8sTheme.type
    // At a large font size a line holds too little to tell two names apart, so they wrap, as in the lists.
    val lines = if (largeFont()) NAME_LINES else 1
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
                    val title = PreviewText.title(row.preview)
                    UntrustedText(
                        title,
                        Modifier.spokenInRow(title, UntrustedString.DEFAULT_MAX_LENGTH),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                    )
                    val preview = row.preview
                    if (preview is Preview.Denied) {
                        // The namespace in both lines is the cluster's text. Neither is cut: the permission is what the
                        // user sends to an admin, and next to the copy button a phone has some twenty characters a line.
                        WholeUntrustedText(
                            missingPermissionText(preview.missing),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                        )
                        preview.missing.kubectl()?.let { CommandText(it, color = colors.textMuted) }
                    } else if (preview is Preview.InvalidSelector) {
                        // What the user typed, quoted in the reason. Quiet while typing, so it is not read on every
                        // keystroke; once Enter refused the line it is a new live node, announced once.
                        key(preview.refused) {
                            val live = if (preview.refused) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier
                            val problem = selectorProblemText(preview.problem)
                            UntrustedText(
                                problem,
                                modifier = Modifier.testTag(PaletteTags.SELECTOR_PROBLEM).then(live)
                                    .spokenInRow(problem, UntrustedString.DEFAULT_MAX_LENGTH),
                                style = MaterialTheme.typography.bodySmall,
                                // Ink: red on the tint of the marked row is below 4.5:1. The sign before it says refused.
                                color = Pock8sTheme.colors.text,
                                maxLines = SELECTOR_PROBLEM_MAX_LINES,
                            )
                        }
                    } else {
                        PreviewText.body(preview)?.let {
                            Text(it, Modifier.spokenInRow(it), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
                        }
                    }
                }
            }
            is PaletteRow.Kind -> {
                // Spec, "RBAC-aware UI": the palette still finds a kind the user may not list, and labels it restricted.
                Icon(
                    if (row.restricted) Pock8sIcons.Lock else Pock8sIcons.Kind,
                    // The word beside the name says it.
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(20.dp),
                )
                val name = @Composable {
                    UntrustedText(
                        row.plural,
                        style = type.mono,
                        color = if (row.restricted) colors.textMuted else Color.Unspecified,
                        highlights = row.match?.ranges.orEmpty(),
                        maxLines = lines,
                    )
                }
                val tags = @Composable {
                    if (row.shortNames.isNotEmpty()) {
                        Text(row.shortNames.joinToString(" "), style = type.monoSmall, color = colors.textMuted)
                    }
                    if (row.restricted) {
                        Text(
                            stringResource(Res.string.palette_restricted),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted,
                        )
                    }
                }
                val group = @Composable {
                    if (row.group.isNotEmpty()) UntrustedText(row.group, style = type.monoSmall, color = colors.textMuted, maxLines = lines)
                }
                if (largeFont()) {
                    // The name has the line to itself; what else is known of the kind stands under it.
                    Column(Modifier.weight(1f)) {
                        name()
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) { tags() }
                        group()
                    }
                } else {
                    // What a line does not hold beside a long name stands under it: in what is left there, a word broke
                    // into its letters.
                    FlowRow(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        name()
                        tags()
                        // The group stands at the end of a line it shares, and at the start of its own.
                        Box(Modifier.weight(1f))
                        group()
                    }
                }
            }
            is PaletteRow.Choice -> {
                Icon(Pock8sIcons.Kind, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(20.dp))
                UntrustedText(row.qualifiedName, style = type.mono, maxLines = lines)
            }
            is PaletteRow.Namespace -> {
                Icon(Pock8sIcons.Namespace, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(20.dp))
                NameAndCurrent(row.name, row.match.ranges, row.current)
            }
            is PaletteRow.AllNamespaces -> {
                Icon(Pock8sIcons.Namespace, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(20.dp))
                Text(ALL_NAMESPACES, style = type.mono)
                val all = stringResource(Res.string.palette_all_namespaces)
                Text(all, style = MaterialTheme.typography.bodyMedium, color = colors.textMuted)
                if (row.current) CurrentTag()
            }
            is PaletteRow.NamespacePicker -> {
                Icon(Pock8sIcons.ChevronRight, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(20.dp))
                Text(stringResource(Res.string.palette_namespace_picker), style = MaterialTheme.typography.bodyMedium)
            }
            is PaletteRow.Cluster -> {
                EnvironmentSwatch(row.cluster.environment, size = 10.dp.scaledLikeText(), named = false)
                val code = @Composable { ClusterCode(highlighted(row.cluster.code, row.codeMatch?.ranges.orEmpty())) }
                val large = largeFont()
                if (!large) code()
                NameAndCurrent(
                    row.cluster.name,
                    row.nameMatch?.ranges.orEmpty(),
                    row.active,
                    above = if (large) code else null,
                    below = { EnvironmentWord(row.cluster.environment) },
                ) {
                    if (row.cluster.demo) DemoMark()
                    if (row.cluster.readOnly) {
                        val size = Modifier.size(16.dp.scaledLikeText())
                        Icon(Pock8sIcons.Lock, contentDescription = null, tint = colors.textMuted, modifier = size)
                    }
                }
            }
            is PaletteRow.Grammar -> {
                Text(
                    row.part.token,
                    style = type.monoSmall,
                    modifier = Modifier
                        .border(1.dp, colors.line, RoundedCornerShape(8.dp))
                        .background(colors.raised, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
                Text(
                    stringResource(
                        when (row.part) {
                            GrammarPart.CONTEXT -> Res.string.palette_part_context
                            GrammarPart.FILTER -> Res.string.palette_part_filter
                            GrammarPart.SELECTOR -> Res.string.palette_part_selector
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            is PaletteRow.Object -> if (row.cluster != null) {
                // Found by name only: no health is known, so no status glyph stands for one.
                Icon(Pock8sIcons.Kind, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(18.dp))
                Column(Modifier.weight(1f)) {
                    UntrustedText(row.ref.name, style = type.mono, maxLines = lines)
                    val detail = listOfNotNull(row.ref.kind.kind.lowercase(), row.ref.namespace).joinToString("  ")
                    UntrustedText(detail, style = type.monoSmall, color = colors.textMuted, maxLines = lines)
                }
            } else {
                val health = row.health
                if (health == null) {
                    Icon(Pock8sIcons.Kind, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(18.dp))
                } else {
                    StatusGlyph(health, size = 18.dp)
                }
                Column(Modifier.weight(1f)) {
                    UntrustedText(row.ref.name, style = type.mono, maxLines = lines)
                    val detail = listOfNotNull(row.ref.namespace, row.reason).joinToString("  ")
                    if (detail.isNotEmpty()) UntrustedText(detail, style = type.monoSmall, color = colors.textMuted, maxLines = lines)
                }
            }
            is PaletteRow.ClusterResult -> {
                EnvironmentSwatch(row.cluster.environment, size = 10.dp.scaledLikeText(), named = false)
                val large = largeFont()
                if (!large) ClusterCode(AnnotatedString(row.cluster.code))
                Column(Modifier.weight(1f)) {
                    if (large) ClusterCode(AnnotatedString(row.cluster.code))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        UntrustedText(row.cluster.name, style = type.mono, maxLines = lines)
                        if (row.cluster.demo) DemoMark()
                    }
                    EnvironmentWord(row.cluster.environment)
                    Text(resultText(row), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
                }
            }
            // Drawn by ScopeSwitch, never as a plain row.
            is PaletteRow.Scope -> Unit
            is PaletteRow.Pin -> {
                Icon(Pock8sIcons.StarFilled, contentDescription = null, tint = colors.text, modifier = Modifier.size(18.dp))
                UntrustedText(row.input, style = type.mono, maxLines = lines)
            }
            is PaletteRow.Recent -> {
                Icon(Pock8sIcons.History, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(18.dp))
                UntrustedText(row.input, style = type.mono, maxLines = lines)
            }
        }
    }
}

/**
 * A name of the user's context, with its [sign] and the mark of the current one after it. At a large font size both stand
 * under the name, which keeps the line and wraps. [above] and [below] stand over and under the name at every size; the sign
 * stands beside what is above.
 */
@Composable
private fun RowScope.NameAndCurrent(
    name: String,
    highlights: List<IntRange>,
    current: Boolean,
    above: (@Composable () -> Unit)? = null,
    below: @Composable () -> Unit = {},
    sign: @Composable () -> Unit = {},
) {
    val large = largeFont()
    Column(Modifier.weight(1f, fill = false)) {
        if (above != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                above()
                sign()
            }
        }
        UntrustedText(name, style = Pock8sTheme.type.mono, highlights = highlights, maxLines = if (large) NAME_LINES else 1)
        below()
        if (large && above == null) sign()
        if (large && current) CurrentTag()
    }
    if (!large && above == null) sign()
    if (!large && current) CurrentTag()
}

/**
 * A cluster's code beside its name. At a large font size it stands over the name: beside it, the name and the word of the
 * environment broke in the middle on a narrow phone.
 */
@Composable
private fun ClusterCode(code: AnnotatedString) {
    Text(code, style = Pock8sTheme.type.code, maxLines = 1, softWrap = false, modifier = Modifier.widthIn(min = 44.dp))
}

/** The environment in words beside its square, whose pattern not everybody can tell; the square then says nothing itself. */
@Composable
private fun EnvironmentWord(environment: Environment) {
    Text(environmentName(environment), style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.text)
}

/** How far the search got in one cluster, and how much it found there. */
@Composable
private fun resultText(row: PaletteRow.ClusterResult): String {
    val found = if (row.found == 0) {
        stringResource(Res.string.palette_result_none)
    } else {
        pluralStringResource(Res.plurals.palette_result_found, row.found, row.found)
    }
    val parts = buildList {
        when (row.status) {
            SearchStatus.WAITING -> add(stringResource(Res.string.palette_result_waiting))
            SearchStatus.SEARCHING -> {
                if (row.found > 0) add(found)
                add(stringResource(Res.string.palette_result_searching))
            }
            SearchStatus.DONE -> add(found)
            SearchStatus.CUT -> {
                add(found)
                row.cutAt?.let { add(stringResource(Res.string.palette_result_cut, it)) }
            }
            SearchStatus.PARTIAL -> {
                add(found)
                add(stringResource(Res.string.palette_result_partial))
            }
            SearchStatus.FORBIDDEN -> add(stringResource(Res.string.palette_result_forbidden))
            SearchStatus.SIGN_IN -> add(stringResource(Res.string.palette_result_sign_in))
            SearchStatus.REVIEW_SERVER -> add(stringResource(Res.string.palette_result_review_server))
            SearchStatus.NOT_TRUSTED_YET -> add(stringResource(Res.string.palette_result_not_trusted_yet))
            SearchStatus.CONFIRM_IDENTITY -> add(stringResource(Res.string.palette_result_confirm_identity))
            SearchStatus.ADD_CREDENTIAL -> add(stringResource(Res.string.palette_result_credential_missing))
            SearchStatus.LOCKED -> add(stringResource(Res.string.palette_result_locked))
            SearchStatus.UNREACHABLE -> add(stringResource(Res.string.palette_result_unreachable))
        }
        if (row.more > 0) add(stringResource(Res.string.palette_result_more, row.more))
    }
    return parts.joinToString(" · ")
}

/** The cluster code is the user's own, checked to `[A-Z0-9]{2,4}`, so it needs no untrusted rendering. */
@Composable
private fun highlighted(text: String, ranges: List<IntRange>): AnnotatedString {
    val ink = Pock8sTheme.colors.text
    return remember(text, ranges, ink) {
        buildAnnotatedString {
            append(text)
            ranges.forEach { range ->
                val end = minOf(range.last + 1, text.length)
                if (range.first < end) addStyle(SpanStyle(color = ink, fontWeight = FontWeight.SemiBold), range.first, end)
            }
        }
    }
}

@Composable
private fun CurrentTag() {
    Text(stringResource(Res.string.palette_current), style = MaterialTheme.typography.labelSmall, color = Pock8sTheme.colors.textMuted)
}

@Composable
private fun PinToggle(line: String, pinned: Boolean, onIntent: (PaletteIntent) -> Unit) {
    IconAction(
        if (pinned) Pock8sIcons.StarFilled else Pock8sIcons.Star,
        stringResource(if (pinned) Res.string.palette_unpin else Res.string.palette_pin, line),
        onClick = { onIntent(PaletteIntent.Pin(line, !pinned)) },
        tint = if (pinned) Pock8sTheme.colors.text else Pock8sTheme.colors.textMuted,
    )
}

@Composable
private fun CommandInput(
    line: FieldText,
    ghost: String?,
    onRun: () -> Unit,
    onMove: (Int) -> Unit,
    onComplete: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = Pock8sTheme.colors
    val focus = remember { FocusRequester() }
    val showGhost = !ghost.isNullOrEmpty() && line.value.selection.collapsed
    val ghostStyle = SpanStyle(color = colors.textMuted)
    val hint = stringResource(Res.string.palette_hint)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 20.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(":", style = Pock8sTheme.type.command, color = colors.textMuted)
        Box(Modifier.weight(1f)) {
            if (line.text.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = colors.textMuted)
            // Kinds, names and namespaces: technical text the keyboard is asked not to suggest from or learn, on a keyboard
            // of keys (PrivateKeyboard).
            PrivateKeyboard(keysOnly = true) {
                BasicTextField(
                    value = line.value,
                    onValueChange = line::change,
                    singleLine = true,
                    textStyle = Pock8sTheme.type.command.copy(color = colors.text),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onGo = { onRun() }),
                    visualTransformation = if (showGhost) GhostText(ghost, line.caret, ghostStyle) else VisualTransformation.None,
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
                                // Only while ghost text shows; otherwise the arrow moves the caret as usual.
                                Key.DirectionRight -> showGhost.also { if (it) onComplete() }
                                Key.Escape -> true.also { onClose() }
                                else -> false
                            }
                        },
                )
            }
        }
        // Esc, Back and a tap beside the palette close it as well; a screen reader and a switch need something to press.
        IconAction(
            Pock8sIcons.Close,
            stringResource(Res.string.palette_close),
            onClose,
            Modifier.testTag(PaletteTags.CLOSE),
            tint = colors.textMuted,
        )
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/**
 * Draws [ghost] after the caret in a muted colour without making it part of the text: the caret stays before it and
 * no offset inside it can be selected.
 */
private data class GhostText(val ghost: String, val at: Int, val style: SpanStyle) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val position = at.coerceIn(0, text.length)
        val shown = buildAnnotatedString {
            append(text.subSequence(0, position))
            withStyle(style) { append(ghost) }
            append(text.subSequence(position, text.length))
        }
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = if (offset <= position) offset else offset + ghost.length
            override fun transformedToOriginal(offset: Int): Int = when {
                offset <= position -> offset
                offset <= position + ghost.length -> position
                else -> offset - ghost.length
            }
        }
        return TransformedText(shown, mapping)
    }
}

/** The grammar's punctuation, one tap each, for phone keyboards that bury `@`, `-` and `/`. Inserted at the caret. */
@Composable
private fun Tokens(text: String, caret: Int, onChange: (String, Int) -> Unit, modifier: Modifier) {
    val tokens = listOf(
        "@" to Res.string.palette_token_context,
        "ns " to Res.string.palette_token_namespace,
        "-A" to Res.string.palette_token_all,
        "/" to Res.string.palette_token_filter,
        "-l " to Res.string.palette_token_labels,
    )
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tokens.forEach { (token, description) ->
            TokenKey(token.trim(), stringResource(description), onClick = {
                val before = text.substring(0, caret.coerceIn(0, text.length))
                val separator = if (before.isEmpty() || before.last().isWhitespace()) "" else " "
                val inserted = before + separator + token
                onChange(inserted + text.substring(before.length), inserted.length)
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
