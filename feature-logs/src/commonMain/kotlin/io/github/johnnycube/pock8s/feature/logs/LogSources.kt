package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.feature.logs.generated.Res
import io.github.johnnycube.pock8s.feature.logs.generated.banner_cap_reached
import io.github.johnnycube.pock8s.feature.logs.generated.source_init
import io.github.johnnycube.pock8s.feature.logs.generated.sources
import io.github.johnnycube.pock8s.feature.logs.generated.sources_following
import io.github.johnnycube.pock8s.ui.chips.ToggleChip
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.keepsReach
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

internal fun sourceTag(source: LogSource): String = "source:${source.label}"

internal const val SOURCES_BUTTON_TAG = "log-sources"
internal const val SOURCE_LIST_TAG = "log-source-list"

/** Longest source name a chip or row draws. Pod names are at most 253 characters; a chip needs far less. */
private const val NAME_LENGTH = 96

/**
 * One chip per source above the log on compact and medium windows. A tap shows or hides the source; the state glyph
 * appears whenever the source is not simply streaming, and its word is the chip's state description. A source that
 * reconnects also shows the word: nothing else in view names it, and its glyph alone told it by shape and colour.
 */
@Composable
internal fun SourceChips(state: LogsScreenState, onIntent: (LogsIntent) -> Unit, horizontal: Dp) {
    LazyRow(
        Modifier.fillMaxWidth().keepsReach(),
        contentPadding = PaddingValues(horizontal = horizontal, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = SOURCES_BUTTON_TAG) {
            AssistChip(
                onClick = { onIntent(LogsIntent.OpenSources) },
                label = { Text(stringResource(Res.string.sources)) },
                modifier = Modifier.focusReturnsHere().testTag(SOURCES_BUTTON_TAG),
            )
        }
        items(state.sources, key = { it.source.label }) { item ->
            val word = item.condition.word()
            ToggleChip(
                selected = item.checked,
                onClick = { onIntent(LogsIntent.ToggleSource(item.source)) },
                label = { UntrustedText(item.label, maxLength = NAME_LENGTH) },
                leadingIcon = { SourceTagBox(item.style) },
                trailingIcon = if (item.condition != SourceCondition.STREAMING) {
                    { ChipCondition(item.condition, word) }
                } else {
                    null
                },
                modifier = Modifier.testTag(sourceTag(item.source)).semantics { stateDescription = word },
            )
        }
    }
}

/**
 * On the label's line, so the chip gets wider but not higher and the log below stays where it is; the chips before it
 * keep their place. Without semantics: the chip's state description says the word already.
 */
@Composable
private fun ChipCondition(condition: SourceCondition, word: String) {
    Row(
        Modifier.clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusGlyph(condition.health(), size = 14.dp)
        if (condition == SourceCondition.RECONNECTING) {
            Text(word, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.text, maxLines = 1)
        }
    }
}

/** The source list beside the log on expanded windows. */
@Composable
internal fun SourcePane(
    state: LogsScreenState,
    onIntent: (LogsIntent) -> Unit,
    modifier: Modifier,
    keyboard: WindowInsets = WindowInsets.ime,
) {
    Column(modifier) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(Res.string.sources),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() },
            )
            Following(state)
        }
        HorizontalDivider(color = Pock8sTheme.colors.line)
        SourceList(state, onIntent, end = listEndRoom(keyboard = keyboard))
    }
}

/** The source list as a sheet, from the chips' "Sources" or the over-cap banner, on compact and medium windows. */
@Composable
internal fun SourcesSheet(state: LogsScreenState, onIntent: (LogsIntent) -> Unit) {
    Overlay(
        title = stringResource(Res.string.sources),
        placement = OverlayPlacement.forPicker(LocalLayoutClass.current),
        onDismiss = { onIntent(LogsIntent.CloseSources) },
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Following(state)
            if (state.notice == LogsNotice.CapReached) {
                Text(
                    stringResource(Res.string.banner_cap_reached, state.maxSources),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        SourceList(state, onIntent)
    }
}

@Composable
private fun Following(state: LogsScreenState) {
    Text(
        stringResource(Res.string.sources_following, state.followed, state.sources.size, state.maxSources),
        style = MaterialTheme.typography.bodySmall,
        color = Pock8sTheme.colors.textMuted,
    )
}

/** [end] is the room below the last source: none in the sheet, which keeps clear of the bottom itself. */
@Composable
private fun SourceList(state: LogsScreenState, onIntent: (LogsIntent) -> Unit, end: Dp = 0.dp) {
    LazyColumn(Modifier.fillMaxWidth().testTag(SOURCE_LIST_TAG), contentPadding = PaddingValues(bottom = end)) {
        items(state.sources, key = { it.source.label }) { item -> SourceRow(item, onIntent) }
    }
}

@Composable
private fun SourceRow(item: SourceItem, onIntent: (LogsIntent) -> Unit) {
    val word = item.condition.word()
    val reason = item.failure?.takeIf { item.condition == SourceCondition.FAILED || item.condition == SourceCondition.WAITING }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = item.checked, role = Role.Checkbox) { onIntent(LogsIntent.ToggleSource(item.source)) }
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag(sourceTag(item.source)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Checkbox(checked = item.checked, onCheckedChange = null)
        SourceTagBox(item.style)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Pods of one workload differ at the end of their names, which one line cuts at a large font size.
            UntrustedText(item.source.pod, style = Pock8sTheme.type.mono, maxLength = NAME_LENGTH, maxLines = if (largeFont()) 4 else 1)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                UntrustedText(
                    item.source.container,
                    style = Pock8sTheme.type.monoSmall,
                    maxLength = NAME_LENGTH,
                )
                if (item.init) Text(stringResource(Res.string.source_init), style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusGlyph(item.condition.health(), size = 12.dp)
                    Text(word, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted, maxLines = 1)
                }
            }
            if (reason != null) {
                UntrustedText(
                    reasonText(reason),
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
