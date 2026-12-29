package io.github.johnnycube.pock8s.feature.settings.licences

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.settings.generated.Res
import io.github.johnnycube.pock8s.feature.settings.generated.back
import io.github.johnnycube.pock8s.feature.settings.generated.licences_group_app
import io.github.johnnycube.pock8s.feature.settings.generated.licences_group_fonts
import io.github.johnnycube.pock8s.feature.settings.generated.licences_group_glyphs
import io.github.johnnycube.pock8s.feature.settings.generated.licences_group_libraries
import io.github.johnnycube.pock8s.feature.settings.generated.licences_group_protocol
import io.github.johnnycube.pock8s.feature.settings.generated.licences_intro
import io.github.johnnycube.pock8s.feature.settings.generated.licences_loading
import io.github.johnnycube.pock8s.feature.settings.generated.licences_title
import io.github.johnnycube.pock8s.feature.settings.generated.licences_unavailable
import io.github.johnnycube.pock8s.feature.settings.generated.retry
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.speech.rowWords
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

object LicencesTags {
    const val BACK = "licences-back"
    const val LIST = "licences-list"
    const val TEXT = "licences-text"
    const val RETRY = "licences-retry"
    const val UNAVAILABLE = "licences-unavailable"
    const val TEXT_MISSING = "licences-text-missing"

    fun item(id: String): String = "licences-item-$id"
}

/**
 * Fonts and libraries in pock8s, each with its licence name; a tap opens its text as a screen of its own, which an expanded
 * window shows beside the list (`PaneLayout`). Rows read name, what it is, then licence, so a screen reader names the part
 * before its licence. The list keeps its scroll position while a text is open. Nothing on this screen reaches the network.
 */
@Composable
fun LicencesScreen(state: LicencesState, onIntent: (LicencesIntent) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onIntent(LicencesIntent.Back) },
                modifier = Modifier.size(Dimensions.MinTouchTarget).testTag(LicencesTags.BACK),
            ) { Icon(Pock8sIcons.Back, contentDescription = stringResource(Res.string.back)) }
            Text(
                stringResource(Res.string.licences_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.screenTitle(),
            )
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).testTag(LicencesTags.LIST),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier.widthIn(
                    max = Dimensions.ProseMaxWidth,
                ).fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = listEndRoom(least = 32.dp)),
            ) {
                Text(
                    stringResource(Res.string.licences_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Pock8sTheme.colors.textMuted,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
                when (val list = state.list) {
                    LicenceList.Loading -> Text(
                        stringResource(Res.string.licences_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp),
                    )
                    LicenceList.Unavailable -> Column(Modifier.padding(12.dp).testTag(LicencesTags.UNAVAILABLE)) {
                        Text(stringResource(Res.string.licences_unavailable), style = MaterialTheme.typography.bodyMedium)
                        RetryButton { onIntent(LicencesIntent.Retry) }
                    }
                    is LicenceList.Ready -> list.sections.forEach { section ->
                        Text(
                            stringResource(section.group.title),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
                        )
                        section.entries.forEach { entry -> EntryRow(entry, entry.id == state.selected, onIntent) }
                    }
                }
            }
        }
    }
}

/** One target of at least 48 dp. The name, what it is and its licence are read together, then the action. */
@Composable
private fun EntryRow(entry: LicenceEntry, isSelected: Boolean, onIntent: (LicencesIntent) -> Unit) {
    val colors = Pock8sTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Dimensions.MinTouchTarget)
            .background(if (isSelected) colors.raised else colors.canvas, MaterialTheme.shapes.medium)
            // Selected is also a bar at the leading edge and a state for a screen reader, never the tint alone.
            .drawBehind { if (isSelected) drawRect(colors.accent, size = Size(3.dp.toPx(), size.height)) }
            .focusReturnsHere(LicencesTags.item(entry.id))
            .clickable(role = Role.Button) { onIntent(LicencesIntent.Open(entry.id)) }
            .semantics { if (isSelected) selected = true }
            .rowWords(entry.name, entry.note, entry.licence)
            .testTag(LicencesTags.item(entry.id))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(entry.name, style = MaterialTheme.typography.bodyLarge)
            if (entry.note.isNotBlank()) Text(entry.note, style = MaterialTheme.typography.bodyMedium, color = colors.textMuted)
            Text(entry.licence, style = MaterialTheme.typography.bodyMedium)
        }
        Icon(
            Pock8sIcons.ChevronRight,
            contentDescription = null,
            tint = colors.textMuted,
            modifier = Modifier.padding(start = 8.dp).size(20.dp),
        )
    }
}

@Composable
internal fun RetryButton(onClick: () -> Unit) {
    TextAction(onClick = onClick, modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(LicencesTags.RETRY)) {
        Text(stringResource(Res.string.retry))
    }
}

private val LicenceGroup.title: StringResource
    get() = when (this) {
        LicenceGroup.APP -> Res.string.licences_group_app
        LicenceGroup.FONTS -> Res.string.licences_group_fonts
        LicenceGroup.GLYPHS -> Res.string.licences_group_glyphs
        LicenceGroup.LIBRARIES -> Res.string.licences_group_libraries
        LicenceGroup.PROTOCOL -> Res.string.licences_group_protocol
    }
