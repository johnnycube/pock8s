package io.github.johnnycube.pock8s.feature.shell.picker

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.Names
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.feature.shell.ShellIntent
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.picker_add_cluster
import io.github.johnnycube.pock8s.feature.shell.resources.picker_all_namespaces
import io.github.johnnycube.pock8s.feature.shell.resources.picker_close
import io.github.johnnycube.pock8s.feature.shell.resources.picker_close_write_window
import io.github.johnnycube.pock8s.feature.shell.resources.picker_close_write_window_detail
import io.github.johnnycube.pock8s.feature.shell.resources.picker_cluster
import io.github.johnnycube.pock8s.feature.shell.resources.picker_failed_groups
import io.github.johnnycube.pock8s.feature.shell.resources.picker_favourite_add
import io.github.johnnycube.pock8s.feature.shell.resources.picker_favourite_remove
import io.github.johnnycube.pock8s.feature.shell.resources.picker_helm
import io.github.johnnycube.pock8s.feature.shell.resources.picker_kind
import io.github.johnnycube.pock8s.feature.shell.resources.picker_loading_kinds
import io.github.johnnycube.pock8s.feature.shell.resources.picker_loading_namespaces
import io.github.johnnycube.pock8s.feature.shell.resources.picker_my_access
import io.github.johnnycube.pock8s.feature.shell.resources.picker_namespace
import io.github.johnnycube.pock8s.feature.shell.resources.picker_no_match
import io.github.johnnycube.pock8s.feature.shell.resources.picker_not_allowed
import io.github.johnnycube.pock8s.feature.shell.resources.picker_notice_kinds_failed
import io.github.johnnycube.pock8s.feature.shell.resources.picker_notice_namespaces_fallback
import io.github.johnnycube.pock8s.feature.shell.resources.picker_notice_namespaces_stale
import io.github.johnnycube.pock8s.feature.shell.resources.picker_notice_rules_unknown
import io.github.johnnycube.pock8s.feature.shell.resources.picker_open_write_window
import io.github.johnnycube.pock8s.feature.shell.resources.picker_open_write_window_detail
import io.github.johnnycube.pock8s.feature.shell.resources.picker_restricted
import io.github.johnnycube.pock8s.feature.shell.resources.picker_restricted_hide
import io.github.johnnycube.pock8s.feature.shell.resources.picker_restricted_open
import io.github.johnnycube.pock8s.feature.shell.resources.picker_restricted_show
import io.github.johnnycube.pock8s.feature.shell.resources.picker_search_cluster
import io.github.johnnycube.pock8s.feature.shell.resources.picker_search_kind
import io.github.johnnycube.pock8s.feature.shell.resources.picker_search_namespace
import io.github.johnnycube.pock8s.feature.shell.resources.picker_section_all_clusters
import io.github.johnnycube.pock8s.feature.shell.resources.picker_section_all_kinds
import io.github.johnnycube.pock8s.feature.shell.resources.picker_section_all_namespaces
import io.github.johnnycube.pock8s.feature.shell.resources.picker_section_favourites
import io.github.johnnycube.pock8s.feature.shell.resources.picker_section_previous
import io.github.johnnycube.pock8s.feature.shell.resources.picker_section_recents
import io.github.johnnycube.pock8s.feature.shell.resources.picker_use_namespace
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.activity.SkeletonBlock
import io.github.johnnycube.pock8s.ui.activity.SkeletonLine
import io.github.johnnycube.pock8s.ui.activity.rememberActivityShown
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.selectedRow
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import io.github.johnnycube.pock8s.ui.context.DemoMark
import io.github.johnnycube.pock8s.ui.context.countdown
import io.github.johnnycube.pock8s.ui.context.demoWord
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.environment.environmentName
import io.github.johnnycube.pock8s.ui.guard.ObscuredTouchGuard
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.input.PrivateKeyboard
import io.github.johnnycube.pock8s.ui.input.fieldName
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.keepsReach
import io.github.johnnycube.pock8s.ui.layout.keyboardOpen
import io.github.johnnycube.pock8s.ui.layout.lowWindow
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.speech.keptWhileRead
import io.github.johnnycube.pock8s.ui.speech.rowWords
import io.github.johnnycube.pock8s.ui.speech.spokenCountdown
import io.github.johnnycube.pock8s.ui.text.NAME_LINES
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.drawnWords
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.text.opens
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Test tags of picker rows: `picker-row-ALL-payments`, `picker-row-SCOPE-all`, `picker-row-ALL-Deployment.apps`. */
object PickerTags {
    const val SEARCH = "picker-search"
    const val LIST = "picker-list"
    const val RESTRICTED = "picker-restricted"
    const val ADD_CLUSTER = "picker-add-cluster"
    const val MY_ACCESS = "picker-my-access"
    const val HELM = "picker-helm"
    const val WRITE_WINDOW = "picker-write-window"
    fun row(section: SectionKind, value: PickerValue): String =
        "picker-row-${section.name}-${value.historyValue.ifEmpty { "all" }}"
}

/**
 * A context picker. On compact and medium windows it is a sheet whose rows grow upward from the search field at the
 * bottom (spec, "Context dock": previous value, favourites, recents, full list, from the thumb upward); on expanded
 * windows it is a popover under the breadcrumb that reads from the top. It opens without the keyboard, per the
 * answer to the spec's open question; the search field is one tap away. [breadcrumb] is the height the breadcrumb takes,
 * which grows with the font. [keyboard] is the platform's by default; a test hands in its own.
 *
 * The query is `rememberSaveable`, so rotating or resizing with a half-typed name keeps it.
 */
@Composable
fun PickerOverlay(
    content: PickerContent,
    layoutClass: LayoutClass,
    onIntent: (ShellIntent) -> Unit,
    breadcrumb: Dp = Dimensions.BreadcrumbHeight + Dimensions.EnvironmentBand,
    keyboard: WindowInsets = WindowInsets.ime,
) {
    val placement = OverlayPlacement.forPicker(layoutClass)
    var query by rememberSaveable(content.slot) { mutableStateOf("") }
    var showRestricted by rememberSaveable(content.slot) { mutableStateOf(false) }
    val close = { onIntent(ShellIntent.ClosePicker) }
    // Between the clock and the keyboard of a phone held sideways is the height of two rows. The list has one of them: the
    // title waits until the keyboard goes, and Close stands beside the field that was tapped to get here.
    val tight = placement.growsUpward && lowWindow() && keyboardOpen(keyboard)
    Overlay(
        title = stringResource(titleOf(content.slot)),
        placement = placement,
        onDismiss = close,
        bottomInset = Dimensions.DockHeight + Dimensions.EnvironmentBand,
        popoverOffset = PaddingValues(start = Dimensions.RailWidth + 8.dp, top = breadcrumb),
        keyboard = keyboard,
        showTitle = !tight,
    ) {
        val select: (PickerValue) -> Unit = { value -> onIntent(selectIntent(value)) }
        val manual = manualNamespace(content, query)
        val loadingShown = rememberActivityShown(content.loading)
        // At the top of the sheet, on the edge under its title; it takes no height, so nothing moves when it goes.
        ActivityBar(content.loading, loadingDescription(content.slot), shown = loadingShown)
        val search = @Composable {
            Row(Modifier.keepsReach(), verticalAlignment = Alignment.CenterVertically) {
                val padding = if (tight) PaddingValues(start = 16.dp, top = 2.dp, bottom = 2.dp) else SEARCH_PADDING
                SearchField(content.slot, query, onChange = { query = it }, Modifier.weight(1f).padding(padding)) {
                    val match = filter(content, query).flatMap { it.rows }.firstOrNull()
                    when {
                        manual != null -> select(PickerValue.Namespace(manual))
                        match != null -> select(match.value)
                    }
                }
                if (tight) {
                    IconAction(
                        Pock8sIcons.Close,
                        stringResource(Res.string.picker_close),
                        close,
                        tint = Pock8sTheme.colors.textMuted,
                    )
                }
            }
        }
        if (!placement.growsUpward) search()
        if (!tight) Notices(content)
        val sections = filter(content, query)
        // A typed name narrows the restricted kinds too, so the counter never claims a match the query does not have.
        val restricted = content.restricted.filter { matches(it, query.trim()) }
        // The full list is still missing: placeholders stand for it, and what comes after it waits.
        val waiting = content.loading && content.sections.none { it.kind == SectionKind.ALL }
        // Beside the list and not in it: with four clusters it was the row above what the sheet shows.
        val window = content.writeWindow?.takeIf { query.isEmpty() && !waiting && !tight }
        if (window != null && placement.growsUpward) WindowRow(window, onIntent)
        val list = rememberLazyListState()
        if (content.slot == ContextSlot.CLUSTER) {
            OpenAtSelected(list, listOfNotNull(MANUAL_KEY.takeIf { manual != null }), sections, placement.growsUpward)
        }
        // The one row above the keyboard is the match that Enter takes, not the row the list was at before the typing.
        LaunchedEffect(query, tight) { if (tight && query.isNotEmpty()) list.scrollToItem(0) }
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth().testTag(PickerTags.LIST),
            reverseLayout = placement.growsUpward,
            contentPadding = if (tight) PaddingValues() else PaddingValues(vertical = 4.dp),
        ) {
            if (manual != null) {
                item(key = MANUAL_KEY) {
                    val use = stringResource(Res.string.picker_use_namespace, manual.name)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clickable(role = Role.Button) { select(PickerValue.Namespace(manual)) }
                            .rowWords(use)
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Pock8sIcons.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp.scaledLikeText()),
                            tint = Pock8sTheme.colors.textMuted,
                        )
                        Text(
                            use,
                            style = Pock8sTheme.type.mono,
                            modifier = Modifier.padding(start = 12.dp).clearAndSetSemantics {},
                        )
                    }
                }
            }
            sections.forEach { section -> section(section, placement.growsUpward, bestNearField = tight, onIntent, select) }
            // Placeholder rows hold the sheet's height from the start of the load and show after the activity delay, so
            // the sheet neither jumps when they appear nor when the names replace them.
            if (waiting) {
                items(PICKER_SKELETON_ROWS, key = ::skeletonKey) { PickerSkeletonRow(it, visible = loadingShown) }
            }
            if (query.isNotEmpty() && sections.isEmpty() && restricted.isEmpty() && manual == null && !waiting) {
                item(key = "no-match") { Muted(stringResource(Res.string.picker_no_match, query)) }
            }
            if (content.slot == ContextSlot.CLUSTER && query.isEmpty() && !waiting) {
                item(key = "add-cluster") { AddClusterRow { onIntent(ShellIntent.Navigate(Route.ImportCluster)) } }
            }
            val accessNamespace = content.accessNamespace
            if (accessNamespace != null && query.isEmpty() && !waiting) {
                item(key = "my-access") { MyAccessRow(accessNamespace) { onIntent(ShellIntent.OpenAccess) } }
                item(key = "helm-releases") { HelmReleasesRow { onIntent(ShellIntent.OpenHelm) } }
            }
            // Spec, "RBAC-aware UI": the kinds the user may not list sit behind the last row, one tap away, never hidden.
            if (restricted.isNotEmpty()) {
                item(key = "restricted") {
                    RestrictedCounter(restricted.size, expanded = showRestricted, opensUpward = placement.growsUpward) {
                        showRestricted = !showRestricted
                    }
                }
                if (showRestricted) {
                    // Like the full list, they read top to bottom whichever way the sheet grows.
                    (if (placement.growsUpward) restricted.reversed() else restricted).forEach { row ->
                        // A tap opens the kind: its list asks the server, which is the authority (spec, "RBAC-aware UI").
                        item(key = "restricted-${row.value.historyValue}") {
                            PickerRowItem(row, SectionKind.ALL, onSelect = { select(row.value) }, onFavourite = {})
                        }
                    }
                }
            }
        }
        if (window != null && !placement.growsUpward) WindowRow(window, onIntent)
        if (placement.growsUpward) search()
    }
}

/** Opening the window is the decision a covered screen must not take; closing it is always safe. */
@Composable
private fun WindowRow(window: WriteWindowRow, onIntent: (ShellIntent) -> Unit) = Box(Modifier.keepsReach()) {
    if (window.left == null) {
        ObscuredTouchGuard { WriteWindowItem(window) { onIntent(ShellIntent.OpenWriteWindow(window.cluster)) } }
    } else {
        WriteWindowItem(window) { onIntent(ShellIntent.CloseWriteWindow(window.cluster)) }
    }
}

/**
 * Scrolls once, when the picker first has the current value's row, to that row if it is not on the screen. [before] are the
 * keys of the items above [sections] in the list, in its order.
 */
@Composable
private fun OpenAtSelected(list: LazyListState, before: List<String>, sections: List<PickerSection>, growsUpward: Boolean) {
    val key = sections.firstNotNullOfOrNull { section ->
        section.rows.firstOrNull { it.selected }?.let { rowKey(section.kind, it) }
    }
    // The items as the list has them, so that a place in here is a place in there: a header stands after its rows where the
    // list grows upward.
    val keys = before + sections.flatMap { section ->
        val rows = shownRows(section, growsUpward).map { rowKey(section.kind, it) }
        val header = listOfNotNull(headerKey(section.kind).takeIf { section.kind != SectionKind.SCOPE })
        if (growsUpward) rows + header else header + rows
    }
    val latest by rememberUpdatedState(keys)
    // The names may still be loading when the picker opens, and typing hides the row and brings it back.
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(key in keys) {
        if (key !in keys || opened) return@LaunchedEffect
        opened = true
        // The layout may still be that of the items before.
        val layout = snapshotFlow { list.layoutInfo }.first { now ->
            now.visibleItemsInfo.isNotEmpty() && now.visibleItemsInfo.all { it.index >= latest.size || latest[it.index] == it.key }
        }
        val shown = layout.visibleItemsInfo.any { it.key == key && it.offset >= 0 && it.offset + it.size <= layout.viewportEndOffset }
        val index = latest.indexOf(key)
        if (!shown && index >= 0) list.scrollToItem(index)
    }
}

private fun skeletonKey(index: Int): String = "skeleton-$index"

private val SEARCH_PADDING = PaddingValues(horizontal = 16.dp, vertical = 10.dp)

private const val MANUAL_KEY = "manual"

private fun rowKey(section: SectionKind, row: PickerRow): String = "${section.name}-${row.value.historyValue.ifEmpty { "all" }}"

private fun headerKey(section: SectionKind): String = "header-${section.name}"

/** Upward lists put the nearest value next to the thumb; the full list still reads top to bottom. */
private fun shownRows(section: PickerSection, growsUpward: Boolean): List<PickerRow> =
    if (growsUpward && section.kind == SectionKind.ALL) section.rows.reversed() else section.rows

@Composable
private fun loadingDescription(slot: ContextSlot): String? = when (slot) {
    ContextSlot.NAMESPACE -> stringResource(Res.string.picker_loading_namespaces)
    ContextSlot.KIND -> stringResource(Res.string.picker_loading_kinds)
    ContextSlot.CLUSTER -> null
}

/** A [PickerRowItem] without data: 56dp, the name in mono, a star where favourites have one. Decoration only. */
@Composable
private fun PickerSkeletonRow(index: Int, visible: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .alpha(if (visible) 1f else 0f)
            .clearAndSetSemantics {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SkeletonLine(Pock8sTheme.type.mono, Modifier.padding(start = 20.dp).fillMaxWidth(SKELETON_WIDTHS[index % SKELETON_WIDTHS.size]))
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(Dimensions.MinTouchTarget), contentAlignment = Alignment.Center) {
            SkeletonBlock(CircleShape, Modifier.size(18.dp.scaledLikeText()))
        }
    }
}

private const val PICKER_SKELETON_ROWS = 6
private val SKELETON_WIDTHS = floatArrayOf(0.46f, 0.32f, 0.55f, 0.4f, 0.28f, 0.5f)

/** The cluster picker's way to a new cluster: the add flow, from the place where clusters are chosen. */
@Composable
private fun AddClusterRow(onClick: () -> Unit) {
    val label = stringResource(Res.string.picker_add_cluster)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(PickerTags.ADD_CLUSTER)
            .clickable(role = Role.Button, onClick = onClick)
            .rowWords(label)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Pock8sIcons.Add,
            contentDescription = null,
            modifier = Modifier.size(18.dp.scaledLikeText()),
            tint = Pock8sTheme.colors.textMuted,
        )
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(start = 12.dp).clearAndSetSemantics {},
        )
    }
}

/** The way from the pickers to My Access: what the credential may do in the namespace being browsed. */
@Composable
private fun MyAccessRow(namespace: String, onClick: () -> Unit) {
    val words = stringResource(Res.string.picker_my_access)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(PickerTags.MY_ACCESS)
            .rowWords(words, namespace)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            Pock8sIcons.Key,
            contentDescription = null,
            modifier = Modifier.size(18.dp.scaledLikeText()),
            tint = Pock8sTheme.colors.textMuted,
        )
        val label = @Composable { Text(words, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.bodyLarge) }
        val style = Pock8sTheme.type.monoSmall
        if (largeFont()) {
            // Beside the label a large font leaves room for two letters of the namespace.
            Column(Modifier.weight(1f).clearAndSetSemantics {}) {
                label()
                UntrustedText(namespace, style = style, color = Pock8sTheme.colors.textMuted, maxLines = NAME_LINES)
            }
        } else {
            label()
            UntrustedText(namespace, Modifier.weight(1f).clearAndSetSemantics {}, style = style, color = Pock8sTheme.colors.textMuted)
        }
        Icon(Pock8sIcons.ChevronRight, contentDescription = null, tint = Pock8sTheme.colors.textMuted)
    }
}

/** The Helm releases of the context's namespace, or of all namespaces when all are chosen. */
@Composable
private fun HelmReleasesRow(onClick: () -> Unit) {
    val label = stringResource(Res.string.picker_helm)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(PickerTags.HELM)
            .rowWords(label)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            Pock8sIcons.Kind,
            contentDescription = null,
            modifier = Modifier.size(18.dp.scaledLikeText()),
            tint = Pock8sTheme.colors.textMuted,
        )
        Text(label, Modifier.weight(1f).clearAndSetSemantics {}, style = MaterialTheme.typography.bodyLarge)
        Icon(Pock8sIcons.ChevronRight, contentDescription = null, tint = Pock8sTheme.colors.textMuted)
    }
}

/**
 * Opens the active cluster's write window, or closes it early. The window is per cluster, so the row names the code;
 * the countdown is the same one the cluster chip shows.
 */
@Composable
private fun WriteWindowItem(window: WriteWindowRow, onClick: () -> Unit) {
    val open = window.left
    val words = stringResource(if (open == null) Res.string.picker_open_write_window else Res.string.picker_close_write_window, window.code)
    val detail = if (open == null) {
        stringResource(Res.string.picker_open_write_window_detail)
    } else {
        stringResource(Res.string.picker_close_write_window_detail, countdown(open))
    }
    val spokenDetail = open?.let { stringResource(Res.string.picker_close_write_window_detail, spokenCountdown(it)) } ?: detail
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(PickerTags.WRITE_WINDOW)
            .rowWords(words, keptWhileRead(PickerTags.WRITE_WINDOW, spokenDetail, subject = open == null))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (open == null) Pock8sIcons.Lock else Pock8sIcons.LockOpen,
            contentDescription = null,
            modifier = Modifier.size(18.dp.scaledLikeText()),
            tint = Pock8sTheme.colors.textMuted,
        )
        Column(Modifier.weight(1f).clearAndSetSemantics {}) {
            Text(words, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
        }
    }
}

private fun selectIntent(value: PickerValue): ShellIntent = when (value) {
    is PickerValue.Cluster -> ShellIntent.SelectCluster(value.id)
    is PickerValue.Namespace -> ShellIntent.SelectNamespace(value.scope)
    is PickerValue.Kind -> ShellIntent.SelectKind(value.kind)
}

private fun titleOf(slot: ContextSlot) = when (slot) {
    ContextSlot.CLUSTER -> Res.string.picker_cluster
    ContextSlot.NAMESPACE -> Res.string.picker_namespace
    ContextSlot.KIND -> Res.string.picker_kind
}

/** A typed, valid namespace that is not listed, offered when the list may be incomplete. */
private fun manualNamespace(content: PickerContent, query: String): NamespaceScope.Named? {
    if (content.slot != ContextSlot.NAMESPACE || !content.manualEntry) return null
    val name = query.trim()
    if (!Names.isDns1123Label(name) || content.rows.any { it.label == name }) return null
    return NamespaceScope.Named(name)
}

private fun filter(content: PickerContent, query: String): List<PickerSection> {
    val needle = query.trim()
    if (needle.isEmpty()) return content.sections
    return content.sections.mapNotNull { section ->
        val rows = section.rows.filter { matches(it, needle) }
        rows.takeIf { it.isNotEmpty() }?.let { PickerSection(section.kind, it) }
    }
}

private fun matches(row: PickerRow, needle: String): Boolean = needle.isEmpty() ||
    row.label.contains(needle, ignoreCase = true) ||
    row.shortNames?.split(' ')?.any { it.startsWith(needle, ignoreCase = true) } == true ||
    row.cluster?.code?.startsWith(needle, ignoreCase = true) == true ||
    (row.value == PickerValue.Namespace(NamespaceScope.All) && "all".startsWith(needle, ignoreCase = true))

private fun LazyListScope.section(
    section: PickerSection,
    growsUpward: Boolean,
    bestNearField: Boolean,
    onIntent: (ShellIntent) -> Unit,
    select: (PickerValue) -> Unit,
) {
    val header = section.kind
    val first = section.rows.firstOrNull()?.value
    val headerItem: LazyListScope.() -> Unit = {
        if (header != SectionKind.SCOPE) item(key = headerKey(header)) { SectionHeader(header, first) }
    }
    if (!growsUpward) headerItem()
    shownRows(section, growsUpward && !bestNearField).forEach { row ->
        item(key = rowKey(header, row)) {
            PickerRowItem(row, header, onSelect = { select(row.value) }, onFavourite = { favourite ->
                val slot = when (row.value) {
                    is PickerValue.Namespace -> ContextSlot.NAMESPACE
                    is PickerValue.Kind -> ContextSlot.KIND
                    is PickerValue.Cluster -> ContextSlot.CLUSTER
                }
                onIntent(ShellIntent.ToggleFavourite(slot, row.value.historyValue, favourite))
            })
        }
    }
    if (growsUpward) headerItem()
}

@Composable
private fun SectionHeader(kind: SectionKind, sample: PickerValue?) {
    val text = when (kind) {
        SectionKind.PREVIOUS -> Res.string.picker_section_previous
        SectionKind.FAVOURITES -> Res.string.picker_section_favourites
        SectionKind.RECENTS -> Res.string.picker_section_recents
        SectionKind.SCOPE, SectionKind.ALL -> when (sample) {
            is PickerValue.Cluster -> Res.string.picker_section_all_clusters
            is PickerValue.Kind -> Res.string.picker_section_all_kinds
            else -> Res.string.picker_section_all_namespaces
        }
    }
    Text(
        stringResource(text),
        style = MaterialTheme.typography.labelMedium,
        color = Pock8sTheme.colors.textMuted,
        modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
private fun PickerRowItem(row: PickerRow, section: SectionKind, onSelect: () -> Unit, onFavourite: (Boolean) -> Unit) {
    val colors = Pock8sTheme.colors
    val allNamespaces = row.value == PickerValue.Namespace(NamespaceScope.All)
    val label = if (allNamespaces) stringResource(Res.string.picker_all_namespaces) else row.label
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(PickerTags.row(section, row.value))
            // "Not selected" after every other row would say nothing new.
            .semantics { if (row.selected) selected = true }
            .rowWords(
                demoWord().takeIf { row.cluster?.demo == true },
                row.cluster?.code,
                label,
                row.cluster?.let { environmentName(it.environment) },
                row.detail,
                row.shortNames,
                // The name first, as of an action that is not allowed.
                stringResource(Res.string.picker_not_allowed).takeIf { row.restricted },
            )
            .clickable(
                onClickLabel = if (row.restricted) stringResource(Res.string.picker_restricted_open) else null,
                role = Role.Button,
                onClick = onSelect,
            )
            // The current value has the tint and the bar of every selected row, and says the selected state.
            .selectedRow(row.selected),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp).clearAndSetSemantics {},
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val large = largeFont()
            row.cluster?.let { cluster ->
                EnvironmentSwatch(cluster.environment, size = 10.dp.scaledLikeText(), named = false)
                if (!large) ClusterCode(cluster.code)
            }
            // Spec, "RBAC-aware UI": a restricted kind is dimmed with a lock.
            if (row.restricted) {
                Icon(
                    Pock8sIcons.Lock,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp.scaledLikeText()),
                )
            }
            // At a large font size a line holds too little to tell two names apart, so they wrap, as in the lists.
            val lines = if (large) NAME_LINES else 1
            Column(Modifier.weight(1f)) {
                if (large) row.cluster?.let { ClusterCode(it.code) }
                if (allNamespaces) {
                    Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.text)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        UntrustedText(
                            label,
                            style = Pock8sTheme.type.mono,
                            color = if (row.restricted) colors.textMuted else colors.text,
                            maxLines = lines,
                        )
                        if (row.cluster?.demo == true) DemoMark()
                    }
                }
                // The word beside the square, whose pattern not everybody can tell; the square then says nothing itself.
                row.cluster?.let {
                    Text(environmentName(it.environment), style = MaterialTheme.typography.labelMedium, color = colors.text)
                }
                row.detail?.let { UntrustedText(it, style = Pock8sTheme.type.monoSmall, color = colors.textMuted, maxLines = lines) }
            }
            row.shortNames?.let { Text(it, style = Pock8sTheme.type.monoSmall, color = colors.textMuted, maxLines = 1) }
        }
        when (row.favourite) {
            null -> Box(Modifier.width(12.dp))
            else -> {
                val description = stringResource(
                    if (row.favourite) Res.string.picker_favourite_remove else Res.string.picker_favourite_add,
                    drawnWords(label),
                )
                IconAction(
                    if (row.favourite) Pock8sIcons.StarFilled else Pock8sIcons.Star,
                    description,
                    onClick = { onFavourite(!row.favourite) },
                    tint = if (row.favourite) colors.text else colors.textMuted,
                )
            }
        }
    }
}

/**
 * A cluster's code beside its name. At a large font size it stands over the name: beside it, the word of the environment
 * lost its end on a narrow phone.
 */
@Composable
private fun ClusterCode(code: String) {
    Text(code, style = Pock8sTheme.type.code, maxLines = 1, softWrap = false, modifier = Modifier.widthIn(min = 44.dp))
}

@Composable
private fun SearchField(slot: ContextSlot, query: String, onChange: (String) -> Unit, modifier: Modifier, onDone: () -> Unit) {
    val hint = stringResource(
        when (slot) {
            ContextSlot.CLUSTER -> Res.string.picker_search_cluster
            ContextSlot.NAMESPACE -> Res.string.picker_search_namespace
            ContextSlot.KIND -> Res.string.picker_search_kind
        },
    )
    // Cluster, namespace and kind names: technical text the keyboard is asked not to suggest from or learn, on a keyboard
    // of keys (PrivateKeyboard): Gboard kept its strip of suggestions here with the two flags alone.
    PrivateKeyboard(keysOnly = true) {
        OutlinedTextField(
            value = query,
            onValueChange = onChange,
            singleLine = true,
            textStyle = Pock8sTheme.type.mono,
            placeholder = { Text(hint, style = MaterialTheme.typography.bodyMedium) },
            leadingIcon = { Icon(Pock8sIcons.Search, contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onGo = { onDone() }),
            suffix = fieldName(hint, query),
            modifier = modifier.testTag(PickerTags.SEARCH),
        )
    }
}

@Composable
private fun ColumnScope.Notices(content: PickerContent) {
    val text = when (content.notice) {
        PickerNotice.NAMESPACES_STALE -> Res.string.picker_notice_namespaces_stale
        PickerNotice.NAMESPACES_FALLBACK -> Res.string.picker_notice_namespaces_fallback
        PickerNotice.KINDS_RULES_UNKNOWN -> Res.string.picker_notice_rules_unknown
        PickerNotice.KINDS_FAILED -> Res.string.picker_notice_kinds_failed
        null -> null
    }
    text?.let { Muted(stringResource(it)) }
    if (content.failedGroups.isNotEmpty()) Muted(stringResource(Res.string.picker_failed_groups, content.failedGroups.joinToString(", ")))
}

@Composable
private fun RestrictedCounter(count: Int, expanded: Boolean, opensUpward: Boolean, onToggle: () -> Unit) {
    val words = pluralStringResource(Res.plurals.picker_restricted, count, count)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(PickerTags.RESTRICTED)
            .clickable(
                onClickLabel = stringResource(if (expanded) Res.string.picker_restricted_hide else Res.string.picker_restricted_show),
                role = Role.Button,
                onClick = onToggle,
            )
            .rowWords(words)
            .opens(expanded, onToggle)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            Pock8sIcons.Lock,
            contentDescription = null,
            tint = Pock8sTheme.colors.textMuted,
            modifier = Modifier.size(18.dp.scaledLikeText()),
        )
        Text(
            words,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).clearAndSetSemantics {},
        )
        Icon(
            // The chevron points at the revealed kinds: above the row in a sheet that grows upward, below it in a popover.
            when {
                !expanded -> Pock8sIcons.ChevronRight
                opensUpward -> Pock8sIcons.ChevronUp
                else -> Pock8sIcons.ChevronDown
            },
            contentDescription = null,
            tint = Pock8sTheme.colors.textMuted,
        )
    }
}

@Composable
private fun Muted(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = Pock8sTheme.colors.textMuted,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
    )
}
