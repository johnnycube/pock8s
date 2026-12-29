package io.github.johnnycube.pock8s.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.RowSize
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.domain.model.WebLink
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.settings.generated.Res
import io.github.johnnycube.pock8s.feature.settings.generated.about_licences
import io.github.johnnycube.pock8s.feature.settings.generated.about_licences_meaning
import io.github.johnnycube.pock8s.feature.settings.generated.about_link_not_opened
import io.github.johnnycube.pock8s.feature.settings.generated.about_privacy
import io.github.johnnycube.pock8s.feature.settings.generated.about_privacy_meaning
import io.github.johnnycube.pock8s.feature.settings.generated.about_title
import io.github.johnnycube.pock8s.feature.settings.generated.action_log_demo
import io.github.johnnycube.pock8s.feature.settings.generated.action_log_export
import io.github.johnnycube.pock8s.feature.settings.generated.action_log_failed
import io.github.johnnycube.pock8s.feature.settings.generated.action_log_hint
import io.github.johnnycube.pock8s.feature.settings.generated.action_log_saved
import io.github.johnnycube.pock8s.feature.settings.generated.action_log_size
import io.github.johnnycube.pock8s.feature.settings.generated.action_log_title
import io.github.johnnycube.pock8s.feature.settings.generated.appearance_title
import io.github.johnnycube.pock8s.feature.settings.generated.back
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_open
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_open_meaning
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_section_title
import io.github.johnnycube.pock8s.feature.settings.generated.dismiss
import io.github.johnnycube.pock8s.feature.settings.generated.lock_busy
import io.github.johnnycube.pock8s.feature.settings.generated.lock_hint
import io.github.johnnycube.pock8s.feature.settings.generated.lock_immediately
import io.github.johnnycube.pock8s.feature.settings.generated.lock_immediately_meaning
import io.github.johnnycube.pock8s.feature.settings.generated.lock_label
import io.github.johnnycube.pock8s.feature.settings.generated.lock_minutes_5
import io.github.johnnycube.pock8s.feature.settings.generated.lock_minutes_5_meaning
import io.github.johnnycube.pock8s.feature.settings.generated.lock_seconds_30
import io.github.johnnycube.pock8s.feature.settings.generated.lock_seconds_30_meaning
import io.github.johnnycube.pock8s.feature.settings.generated.lock_seconds_60
import io.github.johnnycube.pock8s.feature.settings.generated.lock_seconds_60_meaning
import io.github.johnnycube.pock8s.feature.settings.generated.lock_title
import io.github.johnnycube.pock8s.feature.settings.generated.notice_cancelled
import io.github.johnnycube.pock8s.feature.settings.generated.notice_refused
import io.github.johnnycube.pock8s.feature.settings.generated.rows_compact
import io.github.johnnycube.pock8s.feature.settings.generated.rows_compact_meaning
import io.github.johnnycube.pock8s.feature.settings.generated.rows_label
import io.github.johnnycube.pock8s.feature.settings.generated.rows_large
import io.github.johnnycube.pock8s.feature.settings.generated.rows_large_meaning
import io.github.johnnycube.pock8s.feature.settings.generated.settings_title
import io.github.johnnycube.pock8s.feature.settings.generated.theme_dark
import io.github.johnnycube.pock8s.feature.settings.generated.theme_dark_meaning
import io.github.johnnycube.pock8s.feature.settings.generated.theme_label
import io.github.johnnycube.pock8s.feature.settings.generated.theme_light
import io.github.johnnycube.pock8s.feature.settings.generated.theme_light_meaning
import io.github.johnnycube.pock8s.feature.settings.generated.theme_system
import io.github.johnnycube.pock8s.feature.settings.generated.theme_system_meaning
import io.github.johnnycube.pock8s.feature.settings.generated.theme_true_black
import io.github.johnnycube.pock8s.feature.settings.generated.theme_true_black_meaning
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.focusBackAfter
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.speech.rowWords
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

object SettingsTags {
    const val EXPORT_ACTION_LOG = "settings-export-action-log"
    const val BACK = "settings-back"
    const val THEME_GROUP = "settings-theme-group"
    const val ROW_SIZE_GROUP = "settings-rows-group"
    const val LOCK_GROUP = "settings-lock-group"
    const val NOTICE = "settings-notice"
    const val LICENCES = "settings-licences"
    const val DESCRIPTORS = "settings-descriptors"
    const val PRIVACY = "settings-privacy"

    fun theme(choice: ThemeChoice): String = "settings-theme-${choice.name.lowercase()}"

    fun rowSize(size: RowSize): String = "settings-rows-${size.name.lowercase()}"

    fun lockTimeout(timeout: LockTimeout): String = "settings-lock-${timeout.name.lowercase()}"
}

/**
 * The app's settings: theme, size of rows and keys, and lock timeout, each a radio group whose rows say what the choice means, so a screen
 * reader speaks "5 minutes, Locks 5 minutes after you leave pock8s" and not a bare number. Every row is a 48 dp target
 * or taller. Two columns on expanded windows, one otherwise, never wider than a reading width. The About section below
 * them opens the Licences screen, and the privacy policy in the browser.
 */
@Composable
fun SettingsScreen(state: SettingsState, onIntent: (SettingsIntent) -> Unit, modifier: Modifier = Modifier) {
    val wide = LocalLayoutClass.current == LayoutClass.EXPANDED
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onIntent(SettingsIntent.Back) },
                modifier = Modifier.size(Dimensions.MinTouchTarget).testTag(SettingsTags.BACK),
            ) { Icon(Pock8sIcons.Back, contentDescription = stringResource(Res.string.back)) }
            Text(
                stringResource(Res.string.settings_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.screenTitle(),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = if (wide) WideMaxWidth else Dimensions.ProseMaxWidth).fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = listEndRoom(least = 32.dp)),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        AppearanceSection(state, onIntent, Modifier.weight(1f))
                        LockSection(state, onIntent, Modifier.weight(1f))
                    }
                } else {
                    AppearanceSection(state, onIntent)
                    LockSection(state, onIntent)
                }
                ActionLogSection(state, onIntent)
                DescriptorsSection(onIntent)
                AboutSection(state, onIntent)
            }
        }
    }
}

@Composable
private fun AppearanceSection(state: SettingsState, onIntent: (SettingsIntent) -> Unit, modifier: Modifier = Modifier) {
    Section(stringResource(Res.string.appearance_title), modifier) {
        ChoiceGroup(
            groupLabel = stringResource(Res.string.theme_label),
            options = state.themes,
            selected = state.theme,
            label = { stringResource(it.label) },
            meaning = { stringResource(it.meaning) },
            onSelect = { onIntent(SettingsIntent.SetTheme(it)) },
            tag = SettingsTags::theme,
            groupTag = SettingsTags.THEME_GROUP,
            trailing = { ThemeSwatch(it) },
        )
        ChoiceGroup(
            groupLabel = stringResource(Res.string.rows_label),
            options = state.rowSizes,
            selected = state.rowSize,
            label = { stringResource(it.label) },
            meaning = { stringResource(it.meaning) },
            onSelect = { onIntent(SettingsIntent.SetRowSize(it)) },
            tag = SettingsTags::rowSize,
            groupTag = SettingsTags.ROW_SIZE_GROUP,
        )
        state.appearanceNotice?.let { notice -> Notice(noticeText(notice), onDismiss = { onIntent(SettingsIntent.DismissNotice) }) }
    }
}

@Composable
private fun LockSection(state: SettingsState, onIntent: (SettingsIntent) -> Unit, modifier: Modifier = Modifier) {
    Section(stringResource(Res.string.lock_title), modifier) {
        ChoiceGroup(
            groupLabel = stringResource(Res.string.lock_label),
            options = state.lockTimeouts,
            selected = state.lockTimeout,
            label = { stringResource(it.label) },
            meaning = { stringResource(it.meaning) },
            onSelect = { onIntent(SettingsIntent.SetLockTimeout(it)) },
            tag = SettingsTags::lockTimeout,
            groupTag = SettingsTags.LOCK_GROUP,
            enabled = !state.busy,
        )
        if (state.busy) {
            Text(
                stringResource(Res.string.lock_busy),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        state.notice?.let { notice -> Notice(noticeText(notice), onDismiss = { onIntent(SettingsIntent.DismissNotice) }) }
        Text(stringResource(Res.string.lock_hint), style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
    }
}

/** The user's descriptor files, a screen of their own. */
@Composable
private fun DescriptorsSection(onIntent: (SettingsIntent) -> Unit, modifier: Modifier = Modifier) {
    Section(stringResource(Res.string.descriptors_section_title), modifier) {
        OpenRow(
            stringResource(Res.string.descriptors_open),
            stringResource(Res.string.descriptors_open_meaning),
            SettingsTags.DESCRIPTORS,
        ) { onIntent(SettingsIntent.OpenDescriptors) }
    }
}

/** What pock8s is made of, the licences, a screen of their own; and the privacy policy, a page of the website. */
@Composable
private fun AboutSection(state: SettingsState, onIntent: (SettingsIntent) -> Unit, modifier: Modifier = Modifier) {
    Section(stringResource(Res.string.about_title), modifier) {
        OpenRow(
            stringResource(Res.string.about_licences),
            stringResource(Res.string.about_licences_meaning),
            SettingsTags.LICENCES,
        ) { onIntent(SettingsIntent.OpenLicences) }
        OpenRow(
            stringResource(Res.string.about_privacy),
            stringResource(Res.string.about_privacy_meaning, WebLink.PRIVACY.address),
            SettingsTags.PRIVACY,
            leavesApp = true,
        ) { onIntent(SettingsIntent.OpenLink(WebLink.PRIVACY)) }
        if (state.linkNotOpened == WebLink.PRIVACY) {
            Notice(
                stringResource(Res.string.about_link_not_opened),
                onDismiss = { onIntent(SettingsIntent.DismissNotice) },
                modifier = Modifier.broughtIntoViewOnce(),
            )
        }
    }
}

/**
 * A row that opens a screen of its own: one target of at least 48 dp, its label and meaning read together. One that
 * [leavesApp] has no arrow, which stands for a screen of pock8s; its meaning says where it goes.
 */
@Composable
private fun OpenRow(label: String, meaning: String, tag: String, leavesApp: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Dimensions.MinTouchTarget)
            .clip(RoundedCornerShape(8.dp))
            .focusReturnsHere(tag)
            .clickable(role = Role.Button, onClick = onClick)
            .rowWords(label, meaning)
            .testTag(tag)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (leavesApp) {
                // An address has no spaces: a line may end after a dot of it, not within a name.
                WholeUntrustedText(
                    meaning,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Pock8sTheme.colors.textMuted,
                    softBreakAfter = ".",
                )
            } else {
                Text(meaning, style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
            }
        }
        if (!leavesApp) {
            Icon(
                Pock8sIcons.ChevronRight,
                contentDescription = null,
                tint = Pock8sTheme.colors.textMuted,
                modifier = Modifier.padding(start = 8.dp).size(20.dp),
            )
        }
    }
}

/**
 * The action log (spec, "Production guard rails"): how many writes it holds and the export. It stays on the device;
 * the export is the only way out, and only to a place the user picks.
 */
@Composable
private fun ActionLogSection(state: SettingsState, onIntent: (SettingsIntent) -> Unit, modifier: Modifier = Modifier) {
    Section(stringResource(Res.string.action_log_title), modifier) {
        Text(stringResource(Res.string.action_log_size, state.actionLogSize), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(Res.string.action_log_hint), style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
        if (state.demo) {
            Text(
                stringResource(Res.string.action_log_demo),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
            )
        }
        OutlinedButton(
            onClick = { onIntent(SettingsIntent.ExportActionLog) },
            enabled = !state.exporting && state.actionLogSize > 0,
            modifier = Modifier
                .focusBackAfter(state.exporting)
                .heightIn(min = Dimensions.MinTouchTarget)
                .testTag(SettingsTags.EXPORT_ACTION_LOG),
        ) { Text(stringResource(Res.string.action_log_export)) }
        state.exportNotice?.let { notice ->
            val text = when (notice) {
                ExportNotice.SAVED -> stringResource(Res.string.action_log_saved)
                ExportNotice.FAILED -> stringResource(Res.string.action_log_failed)
            }
            Notice(
                text,
                onDismiss = { onIntent(SettingsIntent.DismissNotice) },
                modifier = Modifier.broughtIntoViewOnce(),
                done = notice == ExportNotice.SAVED,
            )
        }
    }
}

/** A titled group with a hairline border, as on the cluster pages. */
@Composable
private fun Section(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().border(1.dp, Pock8sTheme.colors.line, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        content()
    }
}

/**
 * One choice out of [options]: the [groupLabel] as a heading, then a `selectableGroup` of rows with the radio button
 * role, each row one target of at least 48 dp whose label and meaning are read together. Disabled rows are greyed out, words included, not only the radio buttons.
 */
@Composable
private fun <T> ChoiceGroup(
    groupLabel: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    meaning: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    tag: (T) -> String,
    groupTag: String,
    enabled: Boolean = true,
    trailing: (@Composable (T) -> Unit)? = null,
) {
    val colors = Pock8sTheme.colors
    val alpha = if (enabled) 1f else DISABLED_ALPHA
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // A heading a screen reader stops on and reads once, right before the radio group it names.
        Text(
            groupLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textMuted,
            modifier = Modifier.semantics { heading() },
        )
        Column(Modifier.fillMaxWidth().selectableGroup().testTag(groupTag)) {
            options.forEach { option ->
                val isSelected = option == selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = Dimensions.MinTouchTarget)
                        .clip(RoundedCornerShape(8.dp))
                        .focusBackAfter(!enabled)
                        .selectable(selected = isSelected, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(option) })
                        .rowWords(label(option), meaning(option))
                        .testTag(tag(option))
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = isSelected,
                        onClick = null,
                        enabled = enabled,
                        colors = RadioButtonDefaults.colors(selectedColor = colors.accent, unselectedColor = colors.textMuted),
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    // The radio button greys itself when disabled; the words follow it.
                    Column(
                        Modifier.weight(1f).padding(end = 4.dp).alpha(alpha).clearAndSetSemantics {},
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        // The swatch sits beside the label, not beside the meaning, so the meaning keeps the full width
                        // and wraps between words at large text sizes.
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(label(option), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false))
                            trailing?.invoke(option)
                        }
                        Text(meaning(option), style = MaterialTheme.typography.bodyMedium, color = colors.textMuted)
                    }
                }
            }
        }
    }
}

/** The background and accent of a theme, decorative: the row's words carry the meaning. System shows dark and light. */
@Composable
private fun ThemeSwatch(choice: ThemeChoice) {
    val shape = RoundedCornerShape(8.dp)
    val variants = when (choice) {
        ThemeChoice.SYSTEM -> listOf(ThemeVariant.DARK, ThemeVariant.LIGHT)
        ThemeChoice.DARK -> listOf(ThemeVariant.DARK)
        ThemeChoice.LIGHT -> listOf(ThemeVariant.LIGHT)
        ThemeChoice.TRUE_BLACK -> listOf(ThemeVariant.TRUE_BLACK)
    }
    Row(Modifier.size(width = 36.dp, height = 20.dp).clip(shape).border(1.dp, Pock8sTheme.colors.line, shape)) {
        variants.forEach { variant ->
            val colors = Pock8sColors.of(variant)
            Box(Modifier.weight(1f).fillMaxHeight().background(colors.canvas), contentAlignment = Alignment.Center) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(colors.accent))
            }
        }
    }
}

/**
 * Scrolls to what this is on when it appears. An export ends while the system's dialog is in front, and pock8s may lock
 * meanwhile: the page then opens at its top, far from what the export says. Once, so a page the user comes back to stays
 * where it was.
 */
@Composable
private fun Modifier.broughtIntoViewOnce(): Modifier {
    val place = remember { BringIntoViewRequester() }
    var shown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (shown) return@LaunchedEffect
        // When the page opens the effect runs before the first layout, and there is no place to scroll to yet.
        withFrameNanos {}
        place.bringIntoView()
        // Last, so that a page recreated while it still scrolled goes there again.
        shown = true
    }
    return bringIntoViewRequester(place)
}

/** Why a choice was not saved, with a shape that is not colour alone, announced when it appears. */
@Composable
private fun Notice(text: String, onDismiss: () -> Unit, modifier: Modifier = Modifier, done: Boolean = false) {
    val colors = Pock8sTheme.colors
    Surface(
        color = colors.raised,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().testTag(SettingsTags.NOTICE).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            // A finished export is good news: no warning triangle for it.
            if (done) {
                Icon(Pock8sIcons.Info, null, tint = colors.status(HealthState.HEALTHY), modifier = Modifier.size(20.dp))
            } else {
                Icon(Pock8sIcons.Insecure, null, tint = colors.status(HealthState.WARNING), modifier = Modifier.size(20.dp))
            }
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 6.dp).spokenInRow(text),
            )
            TextAction(onClick = onDismiss, modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget)) {
                Text(stringResource(Res.string.dismiss))
            }
        }
    }
}

@Composable
private fun noticeText(notice: SettingsNotice): String = when (notice) {
    SettingsNotice.Cancelled -> stringResource(Res.string.notice_cancelled)
    SettingsNotice.Refused -> stringResource(Res.string.notice_refused)
    is SettingsNotice.Failed -> failureText(notice.failure)
}

private val ThemeChoice.label: StringResource
    get() = when (this) {
        ThemeChoice.SYSTEM -> Res.string.theme_system
        ThemeChoice.DARK -> Res.string.theme_dark
        ThemeChoice.LIGHT -> Res.string.theme_light
        ThemeChoice.TRUE_BLACK -> Res.string.theme_true_black
    }

private val ThemeChoice.meaning: StringResource
    get() = when (this) {
        ThemeChoice.SYSTEM -> Res.string.theme_system_meaning
        ThemeChoice.DARK -> Res.string.theme_dark_meaning
        ThemeChoice.LIGHT -> Res.string.theme_light_meaning
        ThemeChoice.TRUE_BLACK -> Res.string.theme_true_black_meaning
    }

private val RowSize.label: StringResource
    get() = when (this) {
        RowSize.COMPACT -> Res.string.rows_compact
        RowSize.LARGE -> Res.string.rows_large
    }

private val RowSize.meaning: StringResource
    get() = when (this) {
        RowSize.COMPACT -> Res.string.rows_compact_meaning
        RowSize.LARGE -> Res.string.rows_large_meaning
    }

private val LockTimeout.label: StringResource
    get() = when (this) {
        LockTimeout.IMMEDIATELY -> Res.string.lock_immediately
        LockTimeout.SECONDS_30 -> Res.string.lock_seconds_30
        LockTimeout.SECONDS_60 -> Res.string.lock_seconds_60
        LockTimeout.MINUTES_5 -> Res.string.lock_minutes_5
    }

private val LockTimeout.meaning: StringResource
    get() = when (this) {
        LockTimeout.IMMEDIATELY -> Res.string.lock_immediately_meaning
        LockTimeout.SECONDS_30 -> Res.string.lock_seconds_30_meaning
        LockTimeout.SECONDS_60 -> Res.string.lock_seconds_60_meaning
        LockTimeout.MINUTES_5 -> Res.string.lock_minutes_5_meaning
    }

private val WideMaxWidth = 960.dp

/** Material's opacity for disabled content. */
private const val DISABLED_ALPHA = 0.38f
