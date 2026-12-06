package io.github.johnnycube.pock8s.feature.shell.picker

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.Names
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.feature.shell.ShellIntent
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.picker_add_cluster
import io.github.johnnycube.pock8s.feature.shell.resources.picker_all_namespaces
import io.github.johnnycube.pock8s.feature.shell.resources.picker_cluster
import io.github.johnnycube.pock8s.feature.shell.resources.picker_failed_groups
import io.github.johnnycube.pock8s.feature.shell.resources.picker_favourite_add
import io.github.johnnycube.pock8s.feature.shell.resources.picker_favourite_remove
import io.github.johnnycube.pock8s.feature.shell.resources.picker_kind
import io.github.johnnycube.pock8s.feature.shell.resources.picker_loading_kinds
import io.github.johnnycube.pock8s.feature.shell.resources.picker_loading_namespaces
import io.github.johnnycube.pock8s.feature.shell.resources.picker_namespace
import io.github.johnnycube.pock8s.feature.shell.resources.picker_no_match
import io.github.johnnycube.pock8s.feature.shell.resources.picker_not_allowed
import io.github.johnnycube.pock8s.feature.shell.resources.picker_notice_kinds_failed
import io.github.johnnycube.pock8s.feature.shell.resources.picker_notice_namespaces_fallback
import io.github.johnnycube.pock8s.feature.shell.resources.picker_notice_namespaces_stale
import io.github.johnnycube.pock8s.feature.shell.resources.picker_notice_rules_unknown
import io.github.johnnycube.pock8s.feature.shell.resources.picker_restricted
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
import io.github.johnnycube.pock8s.ui.context.ContextSlot
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Test tags of picker rows: `picker-row-ALL-payments`, `picker-row-SCOPE-all`, `picker-row-ALL-Deployment.apps`. */
object PickerTags {
    const val SEARCH = "picker-search"
    const val LIST = "picker-list"
    const val RESTRICTED = "picker-restricted"
    const val ADD_CLUSTER = "picker-add-cluster"
    fun row(section: SectionKind, value: PickerValue): String =
        "picker-row-${section.name}-${value.historyValue.ifEmpty { "all" }}"
}

/**
 * A context picker. On compact and medium windows it is a sheet whose rows grow upward from the search field at the
 * bottom (spec, "Context dock": previous value, favourites, recents, full list, from the thumb upward); on expanded
 * windows it is a popover under the breadcrumb that reads from the top. It opens without the keyboard, per the
 * answer to the spec's open question; the search field is one tap away.
 *
 * The query is `rememberSaveable`, so rotating or resizing with a half-typed name keeps it.
 */
@Composable
fun PickerOverlay(content: PickerContent, layoutClass: LayoutClass, onIntent: (ShellIntent) -> Unit) {
    val placement = OverlayPlacement.forPicker(layoutClass)
    var query by rememberSaveable(content.slot) { mutableStateOf("") }
    var showRestricted by rememberSaveable(content.slot) { mutableStateOf(false) }
    Overlay(
        title = stringResource(titleOf(content.slot)),
        placement = placement,
        onDismiss = { onIntent(ShellIntent.ClosePicker) },
        bottomInset = Dimensions.DockHeight + Dimensions.EnvironmentBand,
        popoverOffset = PaddingValues(start = Dimensions.RailWidth + 8.dp, top = Dimensions.BreadcrumbHeight + Dimensions.EnvironmentBand),
    ) {
        val select: (PickerValue) -> Unit = { value -> onIntent(selectIntent(value)) }
        val manual = manualNamespace(content, query)
        val loadingShown = rememberActivityShown(content.loading)
        // At the top of the sheet, on the edge under its title; it takes no height, so nothing moves when it goes.
        ActivityBar(content.loading, loadingDescription(content.slot), shown = loadingShown)
        val search = @Composable {
            SearchField(content.slot, query, onChange = { query = it }) {
                val match = filter(content, query).flatMap { it.rows }.firstOrNull { it.enabled }
                when {
                    manual != null -> select(PickerValue.Namespace(manual))
                    match != null -> select(match.value)
                }
            }
        }
        if (!placement.growsUpward) search()
        Notices(content)
        val sections = filter(content, query)
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth().testTag(PickerTags.LIST),
            reverseLayout = placement.growsUpward,
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            // Placeholder rows hold the sheet's height from the start of the load and show after the activity delay, so
            // the sheet neither jumps when they appear nor when the names replace them.
            if (content.loading) {
                items(PICKER_SKELETON_ROWS, key = { "skeleton-$it" }) { PickerSkeletonRow(it, visible = loadingShown) }
            }
            if (manual != null) {
                item(key = "manual") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clickable(role = Role.Button) { select(PickerValue.Namespace(manual)) }
                            .padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Pock8sIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp), tint = Pock8sTheme.colors.accent)
                        Text(
                            stringResource(Res.string.picker_use_namespace, manual.name),
                            style = Pock8sTheme.type.mono,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }
            sections.forEach { section -> section(section, placement.growsUpward, onIntent, select) }
            if (query.isNotEmpty() && sections.isEmpty() && manual == null && !content.loading) {
                item(key = "no-match") { Muted(stringResource(Res.string.picker_no_match, query)) }
            }
            if (content.slot == ContextSlot.CLUSTER && query.isEmpty() && !content.loading) {
                item(key = "add-cluster") { AddClusterRow { onIntent(ShellIntent.Navigate(Route.ImportCluster)) } }
            }
            if (content.restricted.isNotEmpty()) {
                item(key = "restricted") {
                    RestrictedCounter(content.restricted.size, expanded = showRestricted) { showRestricted = !showRestricted }
                }
                if (showRestricted) {
                    content.restricted.forEach { row ->
                        item(key = "restricted-${row.value.historyValue}") { PickerRowItem(row, SectionKind.ALL, {}, {}) }
                    }
                }
            }
        }
        if (placement.growsUpward) search()
    }
}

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
            SkeletonBlock(CircleShape, Modifier.size(18.dp))
        }
    }
}

private const val PICKER_SKELETON_ROWS = 6
private val SKELETON_WIDTHS = floatArrayOf(0.46f, 0.32f, 0.55f, 0.4f, 0.28f, 0.5f)

/** The cluster picker's way to a new cluster: the add flow, from the place where clusters are chosen. */
@Composable
private fun AddClusterRow(onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(PickerTags.ADD_CLUSTER)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Pock8sIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp), tint = Pock8sTheme.colors.accent)
        Text(
            stringResource(Res.string.picker_add_cluster),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(start = 12.dp),
        )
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
        val rows = section.rows.filter { row ->
            row.label.contains(needle, ignoreCase = true) ||
                row.shortNames?.split(' ')?.any { it.startsWith(needle, ignoreCase = true) } == true ||
                row.cluster?.code?.startsWith(needle, ignoreCase = true) == true ||
                (row.value == PickerValue.Namespace(NamespaceScope.All) && "all".startsWith(needle, ignoreCase = true))
        }
        rows.takeIf { it.isNotEmpty() }?.let { PickerSection(section.kind, it) }
    }
}

private fun LazyListScope.section(
    section: PickerSection,
    growsUpward: Boolean,
    onIntent: (ShellIntent) -> Unit,
    select: (PickerValue) -> Unit,
) {
    val header = section.kind
    val first = section.rows.firstOrNull()?.value
    // Upward lists put the nearest value next to the thumb; the full list still reads top to bottom.
    val rows = if (growsUpward && section.kind == SectionKind.ALL) section.rows.reversed() else section.rows
    val headerItem: LazyListScope.() -> Unit = {
        if (header != SectionKind.SCOPE) item(key = "header-${header.name}") { SectionHeader(header, first) }
    }
    if (!growsUpward) headerItem()
    rows.forEach { row ->
        item(key = "${header.name}-${row.value.historyValue.ifEmpty { "all" }}") {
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
            .semantics(mergeDescendants = true) { selected = row.selected }
            .clickable(enabled = row.enabled, role = Role.Button, onClick = onSelect)
            // The current value is marked by an accent edge and by the selected state, not by colour alone.
            .drawBehind { if (row.selected) drawRect(colors.accent, size = Size(4.dp.toPx(), size.height)) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            row.cluster?.let { cluster ->
                EnvironmentSwatch(cluster.environment, size = 10.dp)
                Text(cluster.code, style = Pock8sTheme.type.code, modifier = Modifier.width(44.dp))
            }
            if (!row.enabled) Icon(
                Pock8sIcons.Blocked,
                contentDescription = stringResource(Res.string.picker_not_allowed),
                tint = colors.textMuted,
                modifier = Modifier.size(16.dp),
            )
            Column(Modifier.weight(1f)) {
                if (allNamespaces) {
                    Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.text)
                } else {
                    UntrustedText(label, style = Pock8sTheme.type.mono, color = if (row.enabled) colors.text else colors.textMuted)
                }
                row.detail?.let { UntrustedText(it, style = Pock8sTheme.type.monoSmall, color = colors.textMuted) }
            }
            row.shortNames?.let { Text(it, style = Pock8sTheme.type.monoSmall, color = colors.textMuted, maxLines = 1) }
        }
        when (row.favourite) {
            null -> Box(Modifier.width(12.dp))
            else -> {
                val description = stringResource(
                    if (row.favourite) Res.string.picker_favourite_remove else Res.string.picker_favourite_add,
                    label,
                )
                IconAction(
                    if (row.favourite) Pock8sIcons.StarFilled else Pock8sIcons.Star,
                    description,
                    onClick = { onFavourite(!row.favourite) },
                    tint = if (row.favourite) colors.accent else colors.textMuted,
                )
            }
        }
    }
}

@Composable
private fun SearchField(slot: ContextSlot, query: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    val hint = stringResource(
        when (slot) {
            ContextSlot.CLUSTER -> Res.string.picker_search_cluster
            ContextSlot.NAMESPACE -> Res.string.picker_search_namespace
            ContextSlot.KIND -> Res.string.picker_search_kind
        },
    )
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        textStyle = Pock8sTheme.type.mono,
        placeholder = { Text(hint, style = MaterialTheme.typography.bodyMedium) },
        leadingIcon = { Icon(Pock8sIcons.Search, contentDescription = null) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onGo = { onDone() }),
        colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Pock8sTheme.colors.line),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).testTag(PickerTags.SEARCH),
    )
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
private fun RestrictedCounter(count: Int, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(PickerTags.RESTRICTED)
            .clickable(role = Role.Button, onClick = onToggle)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Pock8sIcons.Blocked, contentDescription = null, tint = Pock8sTheme.colors.textMuted, modifier = Modifier.size(18.dp))
        Text(
            pluralStringResource(Res.plurals.picker_restricted, count, count),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Icon(
            if (expanded) Pock8sIcons.ChevronDown else Pock8sIcons.ChevronRight,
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
