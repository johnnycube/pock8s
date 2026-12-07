package io.github.johnnycube.pock8s.feature.resources

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.QuickFilter
import io.github.johnnycube.pock8s.feature.resources.generated.Res
import io.github.johnnycube.pock8s.feature.resources.generated.filter_clear
import io.github.johnnycube.pock8s.feature.resources.generated.filter_failing
import io.github.johnnycube.pock8s.feature.resources.generated.filter_field_chip
import io.github.johnnycube.pock8s.feature.resources.generated.filter_label_chip
import io.github.johnnycube.pock8s.feature.resources.generated.filter_label_hint
import io.github.johnnycube.pock8s.feature.resources.generated.filter_placeholder
import io.github.johnnycube.pock8s.feature.resources.generated.filter_remove
import io.github.johnnycube.pock8s.feature.resources.generated.filter_route_chip
import io.github.johnnycube.pock8s.feature.resources.generated.filter_text_chip
import io.github.johnnycube.pock8s.feature.resources.generated.filter_text_chip_inverse
import io.github.johnnycube.pock8s.feature.resources.generated.filter_warnings
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import org.jetbrains.compose.resources.stringResource

internal const val FILTER_FIELD_TAG = "list-filter"

/**
 * The filter field and the chip row under the header (spec, "Lists and drill-down": quick filter chips, then every
 * active filter as a removable chip). The drill's selector is a plain chip without remove: it is the route.
 */
@Composable
internal fun FilterBar(filter: FilterModel, onIntent: (ListIntent) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        OutlinedTextField(
            value = filter.draft,
            onValueChange = { onIntent(ListIntent.FilterChanged(it)) },
            modifier = Modifier.fillMaxWidth().testTag(FILTER_FIELD_TAG),
            singleLine = true,
            placeholder = { Text(stringResource(Res.string.filter_placeholder)) },
            supportingText = if (filter.draftIsLabelSelector) {
                { Text(stringResource(Res.string.filter_label_hint)) }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onIntent(ListIntent.FilterSubmitted) }),
            textStyle = MaterialTheme.typography.bodyMedium,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = QuickFilter.FAILING in filter.quick,
                onClick = { onIntent(ListIntent.ToggleQuickFilter(QuickFilter.FAILING)) },
                label = { Text(stringResource(Res.string.filter_failing, filter.failing)) },
            )
            FilterChip(
                selected = QuickFilter.WARNINGS in filter.quick,
                onClick = { onIntent(ListIntent.ToggleQuickFilter(QuickFilter.WARNINGS)) },
                label = { Text(stringResource(Res.string.filter_warnings, filter.warnings)) },
            )
            filter.routeSelector?.let { selector ->
                AssistChip(onClick = {}, enabled = false, label = { UntrustedText(stringResource(Res.string.filter_route_chip, selector)) })
            }
            filter.fieldSelector?.let { selector ->
                AssistChip(onClick = {}, enabled = false, label = { UntrustedText(stringResource(Res.string.filter_field_chip, selector)) })
            }
            filter.text?.let { text ->
                val label = stringResource(if (filter.inverse) Res.string.filter_text_chip_inverse else Res.string.filter_text_chip, text)
                RemovableChip(label) { onIntent(ListIntent.RemoveTextFilter) }
            }
            filter.tappedLabel?.let { selector ->
                RemovableChip(stringResource(Res.string.filter_label_chip, selector)) { onIntent(ListIntent.RemoveTappedLabel) }
            }
            filter.labelSelector?.let { selector ->
                RemovableChip(stringResource(Res.string.filter_label_chip, selector)) { onIntent(ListIntent.RemoveLabelFilter) }
            }
            if (filter.active) {
                TextButton(onClick = { onIntent(ListIntent.ClearFilters) }) { Text(stringResource(Res.string.filter_clear)) }
            }
        }
    }
}

@Composable
private fun RemovableChip(label: String, onRemove: () -> Unit) {
    val description = stringResource(Res.string.filter_remove, label)
    InputChip(
        selected = true,
        onClick = onRemove,
        label = { UntrustedText(label) },
        trailingIcon = { Icon(Pock8sIcons.Close, contentDescription = null, modifier = Modifier.size(InputChipDefaults.IconSize)) },
        modifier = Modifier.semantics { contentDescription = description },
    )
}
