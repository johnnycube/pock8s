package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.FieldDescription
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldPosition
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.SchemaUnavailable
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.detail.generated.Res
import io.github.johnnycube.pock8s.feature.detail.generated.field_about_list
import io.github.johnnycube.pock8s.feature.detail.generated.field_about_map
import io.github.johnnycube.pock8s.feature.detail.generated.field_about_type
import io.github.johnnycube.pock8s.feature.detail.generated.field_default
import io.github.johnnycube.pock8s.feature.detail.generated.field_default_of
import io.github.johnnycube.pock8s.feature.detail.generated.field_description
import io.github.johnnycube.pock8s.feature.detail.generated.field_description_of
import io.github.johnnycube.pock8s.feature.detail.generated.field_description_of_named
import io.github.johnnycube.pock8s.feature.detail.generated.field_enum
import io.github.johnnycube.pock8s.feature.detail.generated.field_enum_more
import io.github.johnnycube.pock8s.feature.detail.generated.field_failed_title
import io.github.johnnycube.pock8s.feature.detail.generated.field_forbidden
import io.github.johnnycube.pock8s.feature.detail.generated.field_forbidden_title
import io.github.johnnycube.pock8s.feature.detail.generated.field_format
import io.github.johnnycube.pock8s.feature.detail.generated.field_list_keys
import io.github.johnnycube.pock8s.feature.detail.generated.field_list_type
import io.github.johnnycube.pock8s.feature.detail.generated.field_loading
import io.github.johnnycube.pock8s.feature.detail.generated.field_map_type
import io.github.johnnycube.pock8s.feature.detail.generated.field_nearest
import io.github.johnnycube.pock8s.feature.detail.generated.field_nearest_action
import io.github.johnnycube.pock8s.feature.detail.generated.field_no_description
import io.github.johnnycube.pock8s.feature.detail.generated.field_no_openapi
import io.github.johnnycube.pock8s.feature.detail.generated.field_not_in_schema
import io.github.johnnycube.pock8s.feature.detail.generated.field_not_in_schema_title
import io.github.johnnycube.pock8s.feature.detail.generated.field_not_in_schema_unknown_fields
import io.github.johnnycube.pock8s.feature.detail.generated.field_not_published
import io.github.johnnycube.pock8s.feature.detail.generated.field_note_embedded
import io.github.johnnycube.pock8s.feature.detail.generated.field_note_immutable
import io.github.johnnycube.pock8s.feature.detail.generated.field_note_int_or_string
import io.github.johnnycube.pock8s.feature.detail.generated.field_note_item
import io.github.johnnycube.pock8s.feature.detail.generated.field_note_map_entry
import io.github.johnnycube.pock8s.feature.detail.generated.field_note_required
import io.github.johnnycube.pock8s.feature.detail.generated.field_note_unknown_fields
import io.github.johnnycube.pock8s.feature.detail.generated.field_parent
import io.github.johnnycube.pock8s.feature.detail.generated.field_parent_action
import io.github.johnnycube.pock8s.feature.detail.generated.field_patch_key
import io.github.johnnycube.pock8s.feature.detail.generated.field_patch_strategy
import io.github.johnnycube.pock8s.feature.detail.generated.field_schema
import io.github.johnnycube.pock8s.feature.detail.generated.field_title
import io.github.johnnycube.pock8s.feature.detail.generated.field_too_large
import io.github.johnnycube.pock8s.feature.detail.generated.field_type
import io.github.johnnycube.pock8s.feature.detail.generated.field_unavailable_kind_title
import io.github.johnnycube.pock8s.feature.detail.generated.field_unavailable_title
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.activity.rememberActivityShown
import io.github.johnnycube.pock8s.ui.activity.rememberRetryHold
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.text.ExpandableUntrustedText
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

const val FIELD_SHEET_TAG = "field-sheet"
internal const val FIELD_PATH_TAG = "field-path"
internal const val FIELD_PARENT_TAG = "field-parent"
internal const val FIELD_NEAREST_TAG = "field-nearest"
internal const val FIELD_DESCRIPTION_TAG = "field-description"
internal const val FIELD_CONTAINER_TAG = "field-container"
internal const val FIELD_TYPE_TAG = "field-type-description"

/**
 * How much of a description is drawn. Kubernetes' longest is under 2,400 characters; a CRD's author can write any
 * length, and what is cut is counted on screen.
 */
internal const val DESCRIPTION_LENGTH: Int = 16_384

/** A description this long is folded with "Show all": about what a phone shows without scrolling the sheet. */
private const val DESCRIPTION_LINES = 12

/** A container's or a type's text under the field's own: a glance, with the rest one tap away. */
private const val SECONDARY_LINES = 3

/** A path, a type, an allowed value, a default: literals to glance at, cut and counted beyond this. */
private const val LITERAL_LENGTH = 1024

/** The sheet follows the room the detail has, not the window: a detail in a tablet's pane is as narrow as a phone. */
private val ANCHORED_FROM = 600.dp
private val DIALOG_FROM = 840.dp

/**
 * What the cluster's schema says about one field: its path, its type and the facts the schema states, then its
 * description. Everything the app says comes first and the cluster's own text last, so a description cannot dress up as
 * a fact above it. The description is plain text: no Markdown, no links, control and direction characters escaped as
 * everywhere.
 *
 * Drawn inside the detail like the list's action sheet: a bottom sheet where the detail is narrow, a sheet of at most
 * 480dp or a dialog where it is wide. It never shows the field's value, so a hidden value stays hidden.
 */
@Composable
internal fun FieldDescriptionSheet(sheet: FieldSheet, ref: ObjectRef, onIntent: (DetailIntent) -> Unit) {
    val loading = sheet.content == FieldContent.Loading
    // A failure keeps its place while its Retry runs (spec, "Loading and waiting").
    val retryHold = rememberRetryHold<FieldContent.Failed>(loading)
    val content = retryHold.heldWhile(loading) ?: sheet.content
    val shown = rememberActivityShown(loading)
    val describe: (FieldPath) -> Unit = { onIntent(DetailIntent.DescribeField(it)) }
    // The sheet takes the focus when it opens and when it shows another field, so the keyboard and a screen reader
    // start at its top and not on the row behind the scrim.
    // Once per field: a sheet restored after recreation keeps the place it was scrolled to.
    val focus = remember { FocusRequester() }
    var focused by rememberSaveable(sheet.path.text) { mutableStateOf(false) }
    LaunchedEffect(sheet.path) {
        if (!focused) focus.requestFocus()
        focused = true
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val placement = when {
            LocalLayoutClass.current == LayoutClass.COMPACT || maxWidth < ANCHORED_FROM -> OverlayPlacement.BOTTOM_SHEET
            maxWidth < DIALOG_FROM -> OverlayPlacement.ANCHORED_SHEET
            else -> OverlayPlacement.DIALOG
        }
        Overlay(
            title = stringResource(Res.string.field_title),
            placement = placement,
            onDismiss = { onIntent(DetailIntent.CloseField) },
            heightFraction = 0.85f,
            modifier = Modifier.testTag(FIELD_SHEET_TAG),
        ) {
            ActivityBar(loading, stringResource(Res.string.field_loading), shown = shown)
            // Another field starts at its top.
            key(sheet.path) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // The way up is for a field the schema describes. Where it does not, the nearest field that it
                    // does describe is offered instead, and without a schema every step would say the same.
                    val described = content == FieldContent.Loading || (content as? FieldContent.Answered)?.lookup is FieldLookup.Described
                    PathBlock(sheet.path, ref, describe.takeIf { described }, focus)
                    when (content) {
                        FieldContent.Loading -> Unit
                        is FieldContent.Failed -> {
                            Headline(HealthState.FAILED, stringResource(Res.string.field_failed_title))
                            UntrustedText(
                                failureText(content.failure),
                                allowLineBreaks = true,
                                maxLength = MESSAGE_LENGTH,
                                maxLines = Int.MAX_VALUE,
                                overflow = TextOverflow.Ellipsis,
                            )
                            RetryButton(retrying = loading) {
                                retryHold.hold(content)
                                onIntent(DetailIntent.RetryField)
                            }
                        }
                        is FieldContent.Answered -> when (val lookup = content.lookup) {
                            is FieldLookup.Described -> Described(lookup.description)
                            is FieldLookup.NotInSchema -> NotInSchema(lookup, ref, describe)
                            is FieldLookup.Unavailable -> Unavailable(lookup.reason)
                        }
                    }
                }
            }
        }
    }
}

/** The field's path as kubectl writes it, and the way up: every parent is one tap away, the kind itself last. */
@Composable
private fun PathBlock(path: FieldPath, ref: ObjectRef, describe: ((FieldPath) -> Unit)?, focus: FocusRequester) {
    Column {
        UntrustedText(
            if (path.isEmpty) ref.kind.kind else path.text,
            Modifier.testTag(FIELD_PATH_TAG).focusRequester(focus).focusable(),
            style = Pock8sTheme.type.mono,
            maxLength = LITERAL_LENGTH,
            maxLines = Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
            // A long path breaks between its steps, not inside a name: after a dot or after the `[]` of a list.
            softBreakAfter = ".]",
        )
        if (!path.isEmpty && describe != null) {
            val parent = path.take(path.steps.size - 1)
            Step(
                label = stringResource(Res.string.field_parent),
                action = stringResource(Res.string.field_parent_action),
                name = if (parent.isEmpty) ref.kind.kind else parent.name,
                modifier = Modifier.testTag(FIELD_PARENT_TAG),
                onClick = { describe(parent) },
            )
        }
    }
}

/** A step to another field's description: a word of the app, then the field's name, which is the cluster's. */
@Composable
private fun Step(label: String, action: String, name: String, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .heightIn(min = Dimensions.MinTouchTarget)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClickLabel = action, onClick = onClick)
            .padding(end = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Pock8sIcons.ChevronUp, contentDescription = null, tint = Pock8sTheme.colors.textMuted, modifier = Modifier.size(18.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.textMuted)
        UntrustedText(
            name,
            style = Pock8sTheme.type.mono.copy(textDecoration = TextDecoration.Underline),
            color = Pock8sTheme.colors.text,
            maxLength = LITERAL_LENGTH,
        )
    }
}

@Composable
private fun Described(field: FieldDescription) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        field.type?.let { Fact(Res.string.field_type) { Literal(it) } }
        field.format?.let { Fact(Res.string.field_format) { Literal(it) } }
        if (field.enumValues.isNotEmpty()) {
            Fact(Res.string.field_enum) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // One box per value: a value may hold a comma or a space, and a box cannot be mistaken for two.
                    field.enumValues.forEach { value ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, Pock8sTheme.colors.line),
                        ) { Literal(value, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), maxLines = 2) }
                    }
                    if (field.moreEnumValues > 0) {
                        Muted(stringResource(Res.string.field_enum_more, field.moreEnumValues))
                    }
                }
            }
        }
        field.default?.takeUnless { field.required && it in ZERO_VALUES }?.let { default ->
            Fact(Res.string.field_default) {
                ExpandableUntrustedText(
                    default,
                    collapsedLines = 3,
                    of = stringResource(Res.string.field_default_of),
                    style = Pock8sTheme.type.monoSmall,
                    maxLength = LITERAL_LENGTH,
                )
            }
        }
        field.listType?.let { Fact(Res.string.field_list_type) { Literal(it) } }
        if (field.listMapKeys.isNotEmpty()) Fact(Res.string.field_list_keys) { Literal(field.listMapKeys.joinToString(", ")) }
        field.mapType?.let { Fact(Res.string.field_map_type) { Literal(it) } }
        field.patchStrategy?.let { Fact(Res.string.field_patch_strategy) { Literal(it) } }
        field.patchMergeKey?.let { Fact(Res.string.field_patch_key) { Literal(it) } }
        Fact(Res.string.field_schema) { Literal(field.gvk.label()) }
    }
    val notes = listOfNotNull(
        Res.string.field_note_required.takeIf { field.required },
        Res.string.field_note_immutable.takeIf { field.immutable },
        Res.string.field_note_int_or_string.takeIf { field.intOrString },
        Res.string.field_note_unknown_fields.takeIf { field.preservesUnknownFields },
        Res.string.field_note_embedded.takeIf { field.embeddedResource },
        when (field.position) {
            FieldPosition.MAP_ENTRY -> Res.string.field_note_map_entry
            FieldPosition.ITEM -> Res.string.field_note_item
            FieldPosition.PROPERTY -> null
        },
    )
    if (notes.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            notes.forEach { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
        }
    }
    val description = field.description
    val container = field.containerDescription
    when {
        description != null -> ClusterText(stringResource(Res.string.field_description), description, FIELD_DESCRIPTION_TAG)
        // An entry or an item without a text of its own: the map's or the list's says what it holds.
        container == null -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(stringResource(Res.string.field_description), Modifier.semantics { heading() })
            Muted(stringResource(Res.string.field_no_description))
        }
        else -> Unit
    }
    if (container != null && field.position != FieldPosition.PROPERTY) {
        val holder = field.path.take(field.path.steps.size - 1).name
        val label = if (field.position == FieldPosition.ITEM) Res.string.field_about_list else Res.string.field_about_map
        val lines = if (description == null) DESCRIPTION_LINES else SECONDARY_LINES
        ClusterText(stringResource(label, holder), container, FIELD_CONTAINER_TAG, lines, holder)
    }
    // kubectl explain prints the type's text after the field's; so does the sheet, under the type's name.
    val typeName = field.typeName
    val typeDescription = field.typeDescription
    if (typeName != null && typeDescription != null) {
        ClusterText(stringResource(Res.string.field_about_type, typeName), typeDescription, FIELD_TYPE_TAG, SECONDARY_LINES, typeName)
    }
}

/**
 * A text of the cluster under a label of the app. A rule down its side marks where the cluster's text begins and ends:
 * lines in it that look like the facts above are still inside it. Plain text: no Markdown, no links, control and
 * direction characters escaped. The label names a field or type, which is the cluster's too;
 * [holder] is that name alone, where the text is not the field's own description.
 */
@Composable
private fun ClusterText(label: String, text: String, tag: String, collapsedLines: Int = DESCRIPTION_LINES, holder: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        UntrustedText(
            label,
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
            maxLength = LITERAL_LENGTH,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val rule = Pock8sTheme.colors.line
        // Reflowed once per text, not on every recomposition.
        val readable = remember(text) { readable(text) }
        ExpandableUntrustedText(
            readable,
            collapsedLines = collapsedLines,
            of =
            holder?.let {
                stringResource(Res.string.field_description_of_named, it)
            } ?: stringResource(Res.string.field_description_of),
            modifier = Modifier
                .testTag(tag)
                .drawBehind { drawLine(rule, Offset(1.dp.toPx(), 0f), Offset(1.dp.toPx(), size.height), strokeWidth = 2.dp.toPx()) }
                .padding(start = 12.dp),
            style = MaterialTheme.typography.bodyMedium,
            maxLength = DESCRIPTION_LENGTH,
        )
    }
}

/** A default that is only the zero value of its type says nothing on a field that must be set anyway. */
private val ZERO_VALUES = setOf("\"\"", "0", "{}", "[]", "false")

/**
 * A description as it reads on a narrow screen. Generators wrap Go comments at 80 columns, so a description arrives
 * hard-wrapped: single line breaks inside a paragraph are joined and runs of spaces collapse. What carries meaning
 * stays: a blank line between paragraphs, a line that starts a list item (`- `, `* `, `1. `), and a block indented
 * after a blank line (an example), kept as it is written.
 *
 * Tabs and Windows line ends are how Kubernetes' own descriptions indent an example; drawn as escapes they would litter
 * an honest text. Every other control character stays escaped.
 */
internal fun readable(description: String): String {
    val lines = description.replace("\r\n", "\n").replace("\t", "    ").split('\n')
    val out = StringBuilder()
    var paragraph = StringBuilder()
    var verbatim = false
    var blankBefore = true
    fun flush() {
        if (paragraph.isNotEmpty()) {
            if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
            out.append(paragraph)
            paragraph = StringBuilder()
        }
    }
    for (line in lines) {
        when {
            line.isBlank() -> {
                flush()
                if (out.isNotEmpty() && !out.endsWith("\n\n")) out.append(if (out.last() == '\n') "\n" else "\n\n")
                verbatim = false
                blankBefore = true
            }
            // An indented block after a blank line is an example: kept line by line, as written.
            (blankBefore || verbatim) && line.startsWith("  ") -> {
                flush()
                if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
                out.append(line.trimEnd()).append('\n')
                verbatim = true
                blankBefore = false
            }
            LIST_ITEM.containsMatchIn(line) -> {
                flush()
                paragraph.append(SPACES.replace(line.trim(), " "))
                verbatim = false
                blankBefore = false
            }
            else -> {
                val text = SPACES.replace(line.trim(), " ")
                if (paragraph.isNotEmpty()) paragraph.append(' ')
                paragraph.append(text)
                verbatim = false
                blankBefore = false
            }
        }
    }
    flush()
    return out.toString().trimEnd()
}

private val LIST_ITEM = Regex("^\\s*([-*]|\\d+\\.) ")
private val SPACES = Regex(" {2,}")

@Composable
private fun NotInSchema(lookup: FieldLookup.NotInSchema, ref: ObjectRef, describe: (FieldPath) -> Unit) {
    Headline(HealthState.UNKNOWN, stringResource(Res.string.field_not_in_schema_title))
    Text(stringResource(Res.string.field_not_in_schema), style = MaterialTheme.typography.bodyMedium)
    if (lookup.nearestKeepsUnknownFields) {
        Text(stringResource(Res.string.field_not_in_schema_unknown_fields), style = MaterialTheme.typography.bodyMedium)
    }
    Column {
        Fact(Res.string.field_schema) { Literal(lookup.gvk.label()) }
        Step(
            label = stringResource(Res.string.field_nearest),
            action = stringResource(Res.string.field_nearest_action),
            name = if (lookup.nearest.isEmpty) ref.kind.kind else lookup.nearest.text,
            modifier = Modifier.testTag(FIELD_NEAREST_TAG),
            onClick = { describe(lookup.nearest) },
        )
    }
}

/** No schema to read: said calmly, with what to ask for where something can be asked for. Nothing else changed. */
@Composable
private fun Unavailable(reason: SchemaUnavailable) {
    val title = when (reason) {
        SchemaUnavailable.NoOpenApiV3 -> Res.string.field_unavailable_title
        is SchemaUnavailable.NotPublished -> Res.string.field_unavailable_kind_title
        is SchemaUnavailable.Forbidden -> Res.string.field_forbidden_title
        is SchemaUnavailable.TooLarge -> Res.string.field_failed_title
    }
    val health = when (reason) {
        is SchemaUnavailable.Forbidden -> HealthState.SUSPENDED
        is SchemaUnavailable.TooLarge -> HealthState.FAILED
        else -> HealthState.UNKNOWN
    }
    Headline(health, stringResource(title))
    // The kind and the URL are the cluster's words.
    val text = when (reason) {
        SchemaUnavailable.NoOpenApiV3 -> stringResource(Res.string.field_no_openapi)
        is SchemaUnavailable.NotPublished -> stringResource(Res.string.field_not_published, reason.gvk.label())
        is SchemaUnavailable.Forbidden -> stringResource(Res.string.field_forbidden, reason.url)
        is SchemaUnavailable.TooLarge ->
            stringResource(Res.string.field_too_large, reason.url, megabytes(reason.bytes), megabytes(reason.limit))
    }
    UntrustedText(
        text,
        style = MaterialTheme.typography.bodyMedium,
        maxLength = MESSAGE_LENGTH,
        maxLines = Int.MAX_VALUE,
        overflow = TextOverflow.Ellipsis,
        breakAtSpacesOnly = true,
    )
}

/** Bytes as megabytes with one decimal, as a size is said: 8 MiB is "8.0 MB". */
internal fun megabytes(bytes: Long): String {
    val tenths = (bytes * 10 + MIB / 2) / MIB
    return "${tenths / 10}.${tenths % 10}"
}

private const val MIB = 1024L * 1024L

/** `Deployment, apps/v1`: the kind and version whose schema was read. */
private fun GroupVersionKind.label(): String = "${groupKind.kind}, $apiVersion"

@Composable
private fun Fact(label: StringResource, value: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(stringResource(label), Modifier.weight(0.34f))
        Column(Modifier.weight(0.66f)) { value() }
    }
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
}

@Composable
private fun Literal(text: String, modifier: Modifier = Modifier, maxLines: Int = 4) {
    UntrustedText(
        text,
        modifier,
        style = Pock8sTheme.type.monoSmall,
        maxLength = LITERAL_LENGTH,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}
