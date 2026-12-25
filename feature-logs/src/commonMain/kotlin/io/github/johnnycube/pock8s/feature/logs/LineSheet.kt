package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.feature.logs.generated.Res
import io.github.johnnycube.pock8s.feature.logs.generated.copy_json
import io.github.johnnycube.pock8s.feature.logs.generated.copy_line
import io.github.johnnycube.pock8s.feature.logs.generated.line_cut
import io.github.johnnycube.pock8s.feature.logs.generated.line_json
import io.github.johnnycube.pock8s.feature.logs.generated.line_no_time
import io.github.johnnycube.pock8s.feature.logs.generated.line_source
import io.github.johnnycube.pock8s.feature.logs.generated.line_text
import io.github.johnnycube.pock8s.feature.logs.generated.line_time
import io.github.johnnycube.pock8s.feature.logs.generated.line_title
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

const val LINE_SHEET_TAG = "log-line-sheet"

/** Room for a pretty-printed line: the indentation of a deeply nested 16K line roughly triples it. */
private const val JSON_LENGTH = 4 * LogLine.MAX_LENGTH

/**
 * One line in full (spec, "Log lines"): its source, its timestamp, the whole text, and the text as indented JSON when it
 * is one JSON object or array. The text is selectable for partial copies. A bottom sheet on compact windows, a centred
 * dialog on expanded ones, like the palette, since a line is read rather than picked.
 */
@Composable
internal fun LineSheet(row: LogRow.Line, onIntent: (LogsIntent) -> Unit, onCopy: (String) -> Unit) {
    val line = row.line
    val json = remember(line) { JsonPretty.format(line.text) }
    Overlay(
        title = stringResource(Res.string.line_title),
        placement = OverlayPlacement.forPalette(LocalLayoutClass.current),
        onDismiss = { onIntent(LogsIntent.CloseLine) },
        heightFraction = 0.85f,
        modifier = Modifier.testTag(LINE_SHEET_TAG),
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Field(stringResource(Res.string.line_source)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    row.style?.let { SourceTagBox(it) }
                    UntrustedText(line.source.label, style = Pock8sTheme.type.mono, maxLength = 512, maxLines = Int.MAX_VALUE)
                }
            }
            Field(stringResource(Res.string.line_time)) {
                val timestamp = line.timestamp
                if (timestamp != null) {
                    Text(timestamp.toString(), style = Pock8sTheme.type.monoSmall)
                } else {
                    Text(stringResource(Res.string.line_no_time), color = Pock8sTheme.colors.textMuted)
                }
            }
            Field(stringResource(Res.string.line_text)) {
                SelectionContainer {
                    UntrustedText(
                        line.text,
                        style = Pock8sTheme.type.monoSmall,
                        maxLength = LogLine.MAX_LENGTH,
                        maxLines = Int.MAX_VALUE,
                        overflow = TextOverflow.Clip,
                    )
                }
                if (line.truncated) {
                    Text(
                        stringResource(Res.string.line_cut, LogLine.MAX_LENGTH),
                        style = MaterialTheme.typography.bodySmall,
                        color = Pock8sTheme.colors.textMuted,
                    )
                }
            }
            if (json != null) {
                Field(stringResource(Res.string.line_json)) {
                    Surface(color = Pock8sTheme.colors.surface, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SelectionContainer {
                            UntrustedText(
                                json,
                                Modifier.padding(12.dp),
                                style = Pock8sTheme.type.monoSmall,
                                allowLineBreaks = true,
                                maxLength = JSON_LENGTH,
                                maxLines = Int.MAX_VALUE,
                                overflow = TextOverflow.Clip,
                            )
                        }
                    }
                }
            }
            // At a large font size one under the other: beside the first, the second broke inside its words.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onCopy(line.text) }) { Text(stringResource(Res.string.copy_line)) }
                if (json != null) OutlinedButton(onClick = { onCopy(json) }) { Text(stringResource(Res.string.copy_json)) }
            }
        }
    }
}

@Composable
private fun Field(label: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.textMuted)
        content()
    }
}
