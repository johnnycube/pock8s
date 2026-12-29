package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.QuickFilter
import io.github.johnnycube.pock8s.feature.resources.generated.Res
import io.github.johnnycube.pock8s.feature.resources.generated.filter_clear
import io.github.johnnycube.pock8s.feature.resources.generated.filter_failing
import io.github.johnnycube.pock8s.feature.resources.generated.filter_field_chip
import io.github.johnnycube.pock8s.feature.resources.generated.filter_label_chip_description
import io.github.johnnycube.pock8s.feature.resources.generated.filter_label_hint
import io.github.johnnycube.pock8s.feature.resources.generated.filter_placeholder
import io.github.johnnycube.pock8s.feature.resources.generated.filter_remove
import io.github.johnnycube.pock8s.feature.resources.generated.filter_route_chip
import io.github.johnnycube.pock8s.feature.resources.generated.filter_text_chip
import io.github.johnnycube.pock8s.feature.resources.generated.filter_text_chip_inverse
import io.github.johnnycube.pock8s.feature.resources.generated.filter_warnings
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.chips.ToggleChip
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.input.LineField
import io.github.johnnycube.pock8s.ui.input.PrivateKeyboard
import io.github.johnnycube.pock8s.ui.input.rememberFieldText
import io.github.johnnycube.pock8s.ui.labels.selectorProblemText
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

internal const val FILTER_FIELD_TAG = "list-filter"
internal const val FILTER_PROBLEM_TAG = "list-filter-problem"
internal const val LABEL_FILTER_CHIP_TAG = "list-label-filter"

/** The flag as typed, not a word: the chip shows what the user typed or would type. */
private const val LABEL_FLAG = "-l"
private const val LABEL_MAX_LENGTH = 1024
private const val PROBLEM_MAX_LINES = 4

/**
 * The filter field and the chip row under the header (spec, "Lists and drill-down": quick filter chips, then every
 * active filter as a removable chip). The drill's selector is a plain chip without remove: it is the route.
 *
 * The label filter has a line of its own above the row, because a selector of several requirements is read whole
 * rather than scrolled to: it wraps after its commas and is removed by a tap anywhere on it. A selector the field
 * refused is named under the field, announced as it appears.
 *
 * [fieldOnly]: above the keyboard of a phone held sideways the chips give their place to the rows, and the field is tight.
 * [onFocus] says whether the user is in the field.
 */
@Composable
internal fun FilterBar(
    filter: FilterModel,
    onIntent: (ListIntent) -> Unit,
    modifier: Modifier = Modifier,
    onFocus: (Boolean) -> Unit = {},
    fieldOnly: Boolean = false,
) {
    val draft = rememberFieldText(filter.draft, filter.typed) { text, edit -> onIntent(ListIntent.FilterChanged(text, edit)) }
    val problem = filter.selectorProblem?.let { selectorProblemText(it) }
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        // Names and label selectors: technical text the keyboard is asked not to suggest from or learn, on a keyboard of
        // keys (PrivateKeyboard).
        PrivateKeyboard(keysOnly = true) {
            LineField(
                draft,
                name = stringResource(Res.string.filter_placeholder),
                modifier = Modifier.fillMaxWidth().onFocusChanged { onFocus(it.isFocused) }.testTag(FILTER_FIELD_TAG),
                tight = fieldOnly,
                problem = problem?.let { UntrustedString.of(it).visibleText },
                supportingText = when {
                    problem != null -> {
                        {
                            UntrustedText(
                                problem,
                                modifier = Modifier.testTag(FILTER_PROBLEM_TAG).semantics { liveRegion = LiveRegionMode.Polite },
                                maxLines = PROBLEM_MAX_LINES,
                            )
                        }
                    }
                    filter.draftHasSelector -> {
                        { Text(stringResource(Res.string.filter_label_hint)) }
                    }
                    else -> null
                },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onIntent(ListIntent.FilterSubmitted) }),
                textStyle = MaterialTheme.typography.bodyMedium,
            )
        }
        if (fieldOnly) return@Column
        filter.labelFilter?.let { selector -> LabelFilterChip(selector) { onIntent(ListIntent.RemoveLabelFilter) } }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (QuickFilter.FAILING in filter.offered) {
                ToggleChip(
                    selected = QuickFilter.FAILING in filter.quick,
                    onClick = { onIntent(ListIntent.ToggleQuickFilter(QuickFilter.FAILING)) },
                    label = { Text(stringResource(Res.string.filter_failing, filter.failing)) },
                )
            }
            if (QuickFilter.WARNINGS in filter.offered) {
                ToggleChip(
                    selected = QuickFilter.WARNINGS in filter.quick,
                    onClick = { onIntent(ListIntent.ToggleQuickFilter(QuickFilter.WARNINGS)) },
                    label = { Text(stringResource(Res.string.filter_warnings, filter.warnings)) },
                )
            }
            filter.routeSelector?.let { selector ->
                ScopeChip(stringResource(Res.string.filter_route_chip, selector))
            }
            filter.fieldSelector?.let { selector ->
                ScopeChip(stringResource(Res.string.filter_field_chip, selector))
            }
            filter.text?.let { text ->
                val label = stringResource(if (filter.inverse) Res.string.filter_text_chip_inverse else Res.string.filter_text_chip, text)
                RemovableChip(label) { onIntent(ListIntent.RemoveTextFilter) }
            }
            if (filter.active) {
                TextAction(onClick = { onIntent(ListIntent.ClearFilters) }) { Text(stringResource(Res.string.filter_clear)) }
            }
        }
    }
}

/**
 * The list's label filter, `-l` and the selector as the server gets it, on as many lines as it takes. The whole chip
 * removes it, as the other filter chips do, and a screen reader hears "Label filter app=web, remove".
 */
@Composable
private fun LabelFilterChip(selector: LabelSelector, onRemove: () -> Unit) {
    val colors = Pock8sTheme.colors
    val description = stringResource(Res.string.filter_label_chip_description, selector.text)
    Surface(
        onClick = onRemove,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(2.dp, colors.accent),
        color = colors.selectedChip,
        contentColor = colors.text,
        modifier = Modifier
            .padding(top = 4.dp)
            .defaultMinSize(minHeight = InputChipDefaults.Height)
            .testTag(LABEL_FILTER_CHIP_TAG)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick {
                    onRemove()
                    true
                }
            },
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            // The flag stays on the selector's first line when it wraps; the remove icon stays in the middle.
            verticalAlignment = Alignment.Top,
        ) {
            Text(LABEL_FLAG, style = Pock8sTheme.type.mono)
            UntrustedText(
                selector.text,
                modifier = Modifier.weight(1f, fill = false),
                style = Pock8sTheme.type.mono,
                maxLength = LABEL_MAX_LENGTH,
                maxLines = Int.MAX_VALUE,
                overflow = TextOverflow.Clip,
                // A selector is read like a command: a line ends at a space, after a comma or after the one `/` of a
                // key's prefix, not after the `-` of `part-of` or the `!` of `!canary`, which would read as two words.
                // Only a part longer than the line breaks elsewhere.
                softBreakAfter = ",/",
                breakAtSpacesOnly = true,
            )
            Icon(
                Pock8sIcons.Close,
                contentDescription = null,
                modifier = Modifier.align(Alignment.CenterVertically).size(InputChipDefaults.IconSize),
            )
        }
    }
}

/** The selector that came with a drill: no control, so it takes no tap, but words to read, in the ink of the other chips. */
@Composable
private fun ScopeChip(label: String) = AssistChip(
    onClick = {},
    enabled = false,
    label = { UntrustedText(label) },
    colors = AssistChipDefaults.assistChipColors(disabledLabelColor = Pock8sTheme.colors.textMuted),
)

@Composable
private fun RemovableChip(label: String, onRemove: () -> Unit) {
    val description = stringResource(Res.string.filter_remove, label)
    InputChip(
        selected = true,
        onClick = onRemove,
        label = { UntrustedText(label, spoken = description) },
        trailingIcon = { Icon(Pock8sIcons.Close, contentDescription = null, modifier = Modifier.size(InputChipDefaults.IconSize)) },
        border = InputChipDefaults.inputChipBorder(
            enabled = true,
            selected = true,
            selectedBorderColor = Pock8sTheme.colors.accent,
            selectedBorderWidth = 2.dp,
        ),
    )
}
