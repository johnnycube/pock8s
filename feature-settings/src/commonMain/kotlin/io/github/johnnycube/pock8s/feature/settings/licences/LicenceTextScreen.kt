package io.github.johnnycube.pock8s.feature.settings.licences

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.settings.generated.Res
import io.github.johnnycube.pock8s.feature.settings.generated.back
import io.github.johnnycube.pock8s.feature.settings.generated.licences_text_loading
import io.github.johnnycube.pock8s.feature.settings.generated.licences_text_missing
import io.github.johnnycube.pock8s.feature.settings.generated.licences_text_unknown
import io.github.johnnycube.pock8s.feature.settings.generated.licences_title
import io.github.johnnycube.pock8s.feature.settings.generated.licences_unavailable
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * The texts of one entry: its licence and note, then each text under its file name as a heading, whole and in order.
 * Paragraphs are set again for the width of the screen; tables, rules and runs of short lines keep their lines in the
 * monospace face. A new text starts at the top, and a screen of its own keeps its own scroll position.
 */
@Composable
fun LicenceTextScreen(state: LicenceTextState, onIntent: (LicenceTextIntent) -> Unit, modifier: Modifier = Modifier) {
    val title = (state as? LicenceTextState.Ready)?.entry?.name ?: stringResource(Res.string.licences_title)
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onIntent(LicenceTextIntent.Back) },
                modifier = Modifier.size(Dimensions.MinTouchTarget).testTag(LicencesTags.BACK),
            ) { Icon(Pock8sIcons.Back, contentDescription = stringResource(Res.string.back)) }
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.screenTitle())
        }
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(
                    max = Dimensions.ProseMaxWidth,
                ).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = listEndRoom(least = 32.dp))
                    .testTag(LicencesTags.TEXT),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (state) {
                    LicenceTextState.Loading -> Text(
                        stringResource(Res.string.licences_text_loading),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LicenceTextState.Unknown -> Text(
                        stringResource(Res.string.licences_text_unknown),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LicenceTextState.Unavailable -> Column(Modifier.testTag(LicencesTags.UNAVAILABLE)) {
                        Text(stringResource(Res.string.licences_unavailable), style = MaterialTheme.typography.bodyMedium)
                        RetryButton { onIntent(LicenceTextIntent.Retry) }
                    }
                    is LicenceTextState.Ready -> {
                        Text(state.entry.licence, style = MaterialTheme.typography.bodyMedium)
                        if (state.entry.note.isNotBlank()) {
                            Text(state.entry.note, style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
                        }
                        state.bodies.forEach { body -> Body(body) { onIntent(LicenceTextIntent.Retry) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun Body(body: LicenceBody, onRetry: () -> Unit) {
    Text(
        body.file,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
    val text = body.text
    if (text == null) {
        Column(Modifier.testTag(LicencesTags.TEXT_MISSING)) {
            Text(stringResource(Res.string.licences_text_missing), style = MaterialTheme.typography.bodyMedium)
            RetryButton(onRetry)
        }
    } else {
        LicenceBlocks.of(text).forEach { block ->
            Text(
                block.text,
                style = if (block.keepsLines) Pock8sTheme.type.monoSmall else MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
