package io.github.johnnycube.pock8s.feature.settings.descriptors

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorIssue
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReviewedDescriptor
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptorFile
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptorState
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptors
import io.github.johnnycube.pock8s.feature.settings.generated.Res
import io.github.johnnycube.pock8s.feature.settings.generated.back
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_checking
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_close
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_empty_body
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_empty_title
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_file_in_use
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_file_meta
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_file_not_trusted
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_for_kind
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_import
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_intro
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_invalid_body
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_invalid_title
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_keep
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_loading
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_already
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_failed
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_file_busy
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_file_control
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_file_interrupted
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_file_not_utf8
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_file_timed_out
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_file_too_large
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_file_unavailable
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_file_unreadable
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_gone
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_removed
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_too_many
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_notice_trusted
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_reading
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_refused_body
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_refused_document
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_refused_title
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_remove
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_remove_meaning
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_remove_question
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_review
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_size_bytes
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_size_kib
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_state_broken
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_state_conflict
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_state_in_use
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_state_in_use_replacing
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_state_loading
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_state_not_loaded
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_state_not_trusted
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_title
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_actions
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_actions_inert
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_aliases
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_any_version
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_cancel
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_changed
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_columns
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_document
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_drill
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_drill_yes
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_file
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_hash
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_health
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_health_none
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_health_rules
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_kind
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_label_shared
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_none
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_relations
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_replaces_builtin
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_replaces_yours
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_sections
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_size
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_title
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_use
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_versions
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_trust_warning
import io.github.johnnycube.pock8s.feature.settings.generated.descriptors_unavailable
import io.github.johnnycube.pock8s.feature.settings.generated.dismiss
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.descriptor.descriptorProblemText
import io.github.johnnycube.pock8s.ui.empty.EmptyState
import io.github.johnnycube.pock8s.ui.guard.ObscuredTouchGuard
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.input.FilePickFailure
import io.github.johnnycube.pock8s.ui.input.TextRefusal
import io.github.johnnycube.pock8s.ui.keys.focusBackAfter
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.speech.spokenInRow
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

object DescriptorsTags {
    const val BACK = "descriptors-back"
    const val IMPORT = "descriptors-import"
    const val NOTICE = "descriptors-notice"
    const val PROMPT = "descriptors-prompt"
    const val USE = "descriptors-use"
    const val CANCEL = "descriptors-cancel"
    const val CLOSE = "descriptors-close"
    const val CHANGED = "descriptors-changed"
    const val CONFIRM_REMOVE = "descriptors-confirm-remove"
    const val KEEP = "descriptors-keep"

    fun file(id: Long): String = "descriptors-file-$id"

    fun review(id: Long): String = "descriptors-review-$id"

    fun remove(id: Long): String = "descriptors-remove-$id"
}

/**
 * Settings › Descriptors: the user's files, each with its trust and what every descriptor in it does now, and the
 * import. The trust prompt and the problems of a refused file take the screen's place while open, as a sheet would, with
 * their own buttons; Back closes them first. Every name and call from a file goes through [UntrustedText]. Status words
 * carry every state, the glyph repeats them.
 */
@Composable
fun DescriptorsScreen(state: DescriptorsState, onIntent: (DescriptorsIntent) -> Unit, onImport: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onIntent(DescriptorsIntent.Back) },
                modifier = Modifier.size(Dimensions.MinTouchTarget).testTag(DescriptorsTags.BACK),
            ) { Icon(Pock8sIcons.Back, contentDescription = stringResource(Res.string.back)) }
            Text(
                stringResource(
                    when (state.prompt) {
                        is DescriptorPrompt.Trust -> Res.string.descriptors_trust_title
                        is DescriptorPrompt.Refused -> Res.string.descriptors_refused_title
                        is DescriptorPrompt.NoLongerValid -> Res.string.descriptors_invalid_title
                        null -> Res.string.descriptors_title
                    },
                ),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.screenTitle(),
            )
        }
        // The list keeps its place under a sheet; each sheet starts at its top.
        val listScroll = rememberScrollState()
        val promptScroll = key(sheetOf(state.prompt)) { rememberScrollState() }
        val scroll = if (state.prompt == null) listScroll else promptScroll
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(
                    max = Dimensions.ProseMaxWidth,
                ).fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = listEndRoom(least = 32.dp)),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (val prompt = state.prompt) {
                    is DescriptorPrompt.Trust -> TrustPrompt(prompt, state.busy, onIntent)
                    is DescriptorPrompt.Refused -> Problems(stringResource(Res.string.descriptors_refused_body), prompt.issues) {
                        OutlinedButton(
                            onClick = { onIntent(DescriptorsIntent.ClosePrompt) },
                            modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(DescriptorsTags.CLOSE),
                        ) { Text(stringResource(Res.string.descriptors_close)) }
                    }
                    is DescriptorPrompt.NoLongerValid -> Problems(stringResource(Res.string.descriptors_invalid_body), prompt.issues) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onIntent(DescriptorsIntent.Discard) },
                                enabled = !state.busy,
                                modifier = Modifier
                                    .focusBackAfter(state.busy)
                                    .heightIn(min = Dimensions.MinTouchTarget)
                                    .testTag(DescriptorsTags.CANCEL),
                            ) { Text(stringResource(Res.string.descriptors_remove)) }
                            TextAction(
                                onClick = { onIntent(DescriptorsIntent.ClosePrompt) },
                                modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(DescriptorsTags.CLOSE),
                            ) { Text(stringResource(Res.string.descriptors_close)) }
                        }
                    }
                    null -> ListContent(state, onIntent, onImport)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.ListContent(state: DescriptorsState, onIntent: (DescriptorsIntent) -> Unit, onImport: () -> Unit) {
    Text(stringResource(Res.string.descriptors_intro), style = MaterialTheme.typography.bodyMedium)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = onImport,
            enabled = !state.busy && !state.readingFile,
            modifier = Modifier
                .focusBackAfter(state.busy || state.readingFile)
                .heightIn(min = Dimensions.MinTouchTarget)
                .testTag(DescriptorsTags.IMPORT),
        ) { Text(stringResource(Res.string.descriptors_import)) }
        val progress = when {
            state.readingFile -> Res.string.descriptors_reading
            state.busy -> Res.string.descriptors_checking
            else -> null
        }
        if (progress != null) {
            Text(
                stringResource(progress),
                style = MaterialTheme.typography.bodyMedium,
                color = Pock8sTheme.colors.textMuted,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
    state.notice?.let { notice ->
        Notice(noticeText(notice), done = notice.isGood, onDismiss = { onIntent(DescriptorsIntent.DismissNotice) })
    }
    when (val list = state.list) {
        UserDescriptors.Loading -> Text(stringResource(Res.string.descriptors_loading), style = MaterialTheme.typography.bodyMedium)
        UserDescriptors.Unavailable -> Text(stringResource(Res.string.descriptors_unavailable), style = MaterialTheme.typography.bodyMedium)
        is UserDescriptors.Listed -> if (list.files.isEmpty()) {
            EmptyState(
                Pock8sIcons.Kind,
                stringResource(Res.string.descriptors_empty_title),
                stringResource(Res.string.descriptors_empty_body),
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        } else {
            list.files.forEach { file -> FileCard(file, removing = state.removing?.id == file.id, busy = state.busy, onIntent = onIntent) }
        }
    }
}

@Composable
private fun FileCard(file: UserDescriptorFile, removing: Boolean, busy: Boolean, onIntent: (DescriptorsIntent) -> Unit) {
    val colors = Pock8sTheme.colors
    val trusted = file.trust == DescriptorTrust.TRUSTED
    Column(
        Modifier.fillMaxWidth().border(1.dp, colors.line, RoundedCornerShape(12.dp)).padding(16.dp).testTag(DescriptorsTags.file(file.id)),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.semantics(mergeDescendants = true) {
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusGlyph(if (trusted) HealthState.HEALTHY else HealthState.WARNING)
            Column(Modifier.weight(1f)) {
                Text(file.label, style = Pock8sTheme.type.mono)
                Text(
                    stringResource(if (trusted) Res.string.descriptors_file_in_use else Res.string.descriptors_file_not_trusted),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(Res.string.descriptors_file_meta, size(file.bytes), day(file.importedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }
        file.descriptors.forEach { descriptor ->
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                UntrustedText(descriptor.described.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(Res.string.descriptors_for_kind, kindText(descriptor.described.kind)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusGlyph(descriptor.state.health, size = 12.dp)
                    Text(stateText(descriptor.state), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (removing) {
            Surface(color = colors.raised, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(Res.string.descriptors_remove_question, file.label), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(Res.string.descriptors_remove_meaning), style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onIntent(DescriptorsIntent.ConfirmRemove) },
                            enabled = !busy,
                            modifier = Modifier
                                .focusBackAfter(busy)
                                .heightIn(min = Dimensions.MinTouchTarget)
                                .testTag(DescriptorsTags.CONFIRM_REMOVE),
                        ) { Text(stringResource(Res.string.descriptors_remove)) }
                        TextAction(
                            onClick = { onIntent(DescriptorsIntent.CancelRemove) },
                            modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(DescriptorsTags.KEEP),
                        ) { Text(stringResource(Res.string.descriptors_keep)) }
                    }
                }
            }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!trusted) {
                    OutlinedButton(
                        onClick = { onIntent(DescriptorsIntent.Review(file.id)) },
                        enabled = !busy,
                        modifier = Modifier
                            .focusBackAfter(busy)
                            .heightIn(min = Dimensions.MinTouchTarget)
                            .testTag(DescriptorsTags.review(file.id)),
                    ) { Text(stringResource(Res.string.descriptors_review)) }
                }
                TextAction(
                    onClick = { onIntent(DescriptorsIntent.AskRemove(file.id)) },
                    modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(DescriptorsTags.remove(file.id)),
                ) { Text(stringResource(Res.string.descriptors_remove)) }
            }
        }
    }
}

/**
 * The trust prompt: the warning first, then the file and, per descriptor, what it replaces and adds, its inert actions
 * with their calls. "Use descriptor" is the only way a file comes to apply.
 */
@Composable
private fun TrustPrompt(prompt: DescriptorPrompt.Trust, busy: Boolean, onIntent: (DescriptorsIntent) -> Unit) {
    val review = prompt.review
    // A prompt that changed under the user's finger: the focus goes to what changed, and "Use descriptor" waits.
    val changedFocus = remember { FocusRequester() }
    LaunchedEffect(review, prompt.changed) { if (prompt.changed) changedFocus.requestFocus() }
    Column(Modifier.fillMaxWidth().testTag(DescriptorsTags.PROMPT), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (prompt.changed) {
            Warning(
                stringResource(Res.string.descriptors_trust_changed),
                live = true,
                modifier = Modifier.focusRequester(changedFocus).focusable().testTag(DescriptorsTags.CHANGED),
            )
        }
        if (review.labelShared) Warning(stringResource(Res.string.descriptors_trust_label_shared, review.label))
        Warning(stringResource(Res.string.descriptors_trust_warning))
        Block {
            Fact(stringResource(Res.string.descriptors_trust_file), review.label, mono = true)
            Fact(stringResource(Res.string.descriptors_trust_size), size(review.bytes))
            Fact(stringResource(Res.string.descriptors_trust_hash), review.sha256.chunked(HASH_GROUP).joinToString(" "), mono = true)
            review.replaces.forEach { replaced ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusGlyph(HealthState.WARNING, size = 12.dp)
                    Text(
                        stringResource(Res.string.descriptors_trust_replaces_yours, replaced.label),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        review.descriptors.forEach { Reviewed(it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ObscuredTouchGuard {
                Button(
                    onClick = { onIntent(DescriptorsIntent.Trust) },
                    enabled = !busy && !prompt.settling,
                    modifier = Modifier
                        .focusBackAfter(busy || prompt.settling)
                        .heightIn(min = Dimensions.MinTouchTarget)
                        .testTag(DescriptorsTags.USE),
                ) { Text(stringResource(Res.string.descriptors_trust_use)) }
            }
            OutlinedButton(
                onClick = { onIntent(DescriptorsIntent.Discard) },
                enabled = !busy,
                modifier = Modifier
                    .focusBackAfter(busy)
                    .heightIn(min = Dimensions.MinTouchTarget)
                    .testTag(DescriptorsTags.CANCEL),
            ) { Text(stringResource(Res.string.descriptors_trust_cancel)) }
        }
    }
}

@Composable
private fun Reviewed(reviewed: ReviewedDescriptor) {
    val preview = reviewed.preview
    val none = stringResource(Res.string.descriptors_trust_none)
    Block {
        Text(stringResource(Res.string.descriptors_trust_document, preview.document + 1), style = MaterialTheme.typography.labelMedium)
        UntrustedText(preview.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Fact(stringResource(Res.string.descriptors_trust_kind), kindText(preview.kind))
        Fact(
            stringResource(Res.string.descriptors_trust_versions),
            preview.versions.sorted().joinToString(", ").ifEmpty { stringResource(Res.string.descriptors_trust_any_version) },
        )
        reviewed.replacesBuiltIn?.let { builtIn ->
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusGlyph(HealthState.WARNING, size = 12.dp, modifier = Modifier.padding(top = 3.dp))
                Text(stringResource(Res.string.descriptors_trust_replaces_builtin, builtIn), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Fact(stringResource(Res.string.descriptors_trust_columns), preview.columns.joinToString(", ").ifEmpty { none }, untrusted = true)
        Fact(
            stringResource(Res.string.descriptors_trust_health),
            if (preview.healthRules > 0) {
                stringResource(Res.string.descriptors_trust_health_rules, preview.healthRules)
            } else {
                stringResource(Res.string.descriptors_trust_health_none)
            },
        )
        Fact(stringResource(Res.string.descriptors_trust_sections), preview.sections.joinToString(", ").ifEmpty { none }, untrusted = true)
        Fact(
            stringResource(Res.string.descriptors_trust_relations),
            preview.relations.joinToString(", ").ifEmpty {
                none
            },
            untrusted = true,
        )
        if (preview.aliases.isNotEmpty()) {
            Fact(stringResource(Res.string.descriptors_trust_aliases), preview.aliases.joinToString(", "), untrusted = true)
        }
        if (preview.drills) Fact(stringResource(Res.string.descriptors_trust_drill), stringResource(Res.string.descriptors_trust_drill_yes))
        if (preview.inertActions.isNotEmpty()) {
            Text(stringResource(Res.string.descriptors_trust_actions), style = MaterialTheme.typography.labelLarge)
            Text(stringResource(Res.string.descriptors_trust_actions_inert), style = MaterialTheme.typography.bodyMedium)
            preview.inertActions.forEach { action ->
                Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                    UntrustedText(action.id, style = Pock8sTheme.type.monoSmall, color = Pock8sTheme.colors.textMuted)
                    UntrustedText(action.call, style = Pock8sTheme.type.mono, maxLines = Int.MAX_VALUE, allowLineBreaks = true)
                }
            }
        }
    }
}

@Composable
private fun Problems(body: String, issues: List<DescriptorIssue>, actions: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag(DescriptorsTags.PROMPT), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(body, style = MaterialTheme.typography.bodyMedium)
        issues.forEach { issue ->
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusGlyph(HealthState.FAILED, modifier = Modifier.padding(top = 2.dp))
                Column(Modifier.weight(1f)) {
                    val where = listOfNotNull(
                        issue.document?.let { stringResource(Res.string.descriptors_refused_document, it + 1) },
                        issue.name,
                        issue.kind?.let(::kindText),
                    ).joinToString(", ")
                    if (where.isNotEmpty()) UntrustedText(where, style = MaterialTheme.typography.labelMedium)
                    UntrustedText(
                        descriptorProblemText(issue.problem),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = Int.MAX_VALUE,
                        allowLineBreaks = true,
                    )
                }
            }
        }
        actions()
    }
}

@Composable
private fun Block(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().border(1.dp, Pock8sTheme.colors.line, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

/** A label and its value, read together. [untrusted]: the value is the file's words. */
@Composable
private fun Fact(label: String, value: String, mono: Boolean = false, untrusted: Boolean = false) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.textMuted)
        val style = if (mono) Pock8sTheme.type.mono else MaterialTheme.typography.bodyMedium
        if (untrusted || mono) {
            UntrustedText(value, style = style, maxLines = Int.MAX_VALUE, allowLineBreaks = true)
        } else {
            Text(value, style = style)
        }
    }
}

@Composable
private fun Warning(text: String, live: Boolean = false, modifier: Modifier = Modifier) {
    Surface(color = Pock8sTheme.colors.raised, shape = RoundedCornerShape(12.dp), modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(14.dp).semantics { if (live) liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(Pock8sIcons.Insecure, null, tint = Pock8sTheme.colors.status(HealthState.WARNING), modifier = Modifier.size(20.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** What happened last, with a shape that is not colour alone, announced when it appears. */
@Composable
private fun Notice(text: String, done: Boolean, onDismiss: () -> Unit) {
    val colors = Pock8sTheme.colors
    Surface(
        color = colors.raised,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().testTag(DescriptorsTags.NOTICE).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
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
private fun noticeText(notice: DescriptorsNotice): String = when (notice) {
    is DescriptorsNotice.FileRefused -> stringResource(
        when (notice.reason) {
            TextRefusal.TOO_LARGE -> Res.string.descriptors_notice_file_too_large
            TextRefusal.NOT_UTF8 -> Res.string.descriptors_notice_file_not_utf8
            TextRefusal.CONTROL_CHARACTER -> Res.string.descriptors_notice_file_control
        },
    )
    is DescriptorsNotice.FileFailed -> stringResource(
        when (notice.reason) {
            FilePickFailure.UNREADABLE -> Res.string.descriptors_notice_file_unreadable
            FilePickFailure.UNAVAILABLE -> Res.string.descriptors_notice_file_unavailable
            FilePickFailure.TIMED_OUT -> Res.string.descriptors_notice_file_timed_out
            FilePickFailure.BUSY -> Res.string.descriptors_notice_file_busy
            FilePickFailure.INTERRUPTED -> Res.string.descriptors_notice_file_interrupted
        },
    )
    is DescriptorsNotice.AlreadyInUse -> stringResource(Res.string.descriptors_notice_already, notice.label)
    is DescriptorsNotice.TooMany -> stringResource(Res.string.descriptors_notice_too_many, notice.limit)
    is DescriptorsNotice.Trusted -> stringResource(Res.string.descriptors_notice_trusted, notice.label)
    is DescriptorsNotice.Removed -> stringResource(Res.string.descriptors_notice_removed, notice.label)
    DescriptorsNotice.Gone -> stringResource(Res.string.descriptors_notice_gone)
    DescriptorsNotice.Failed -> stringResource(Res.string.descriptors_notice_failed)
}

/** Which sheet is open, so each starts at its top; the same sheet with new content keeps its place. */
private fun sheetOf(prompt: DescriptorPrompt?): Int = when (prompt) {
    null -> 0
    is DescriptorPrompt.Trust -> 1
    is DescriptorPrompt.Refused -> 2
    is DescriptorPrompt.NoLongerValid -> 3
}

private val DescriptorsNotice.isGood: Boolean get() = this is DescriptorsNotice.Trusted || this is DescriptorsNotice.Removed

private val UserDescriptorState.State.health: HealthState
    get() = when (this) {
        is UserDescriptorState.State.InUse -> HealthState.HEALTHY
        UserDescriptorState.State.NotTrusted -> HealthState.SUSPENDED
        UserDescriptorState.State.Loading -> HealthState.PROGRESSING
        UserDescriptorState.State.NotLoaded -> HealthState.WARNING
        UserDescriptorState.State.Conflict -> HealthState.WARNING
        is UserDescriptorState.State.Broken -> HealthState.FAILED
    }

@Composable
private fun stateText(state: UserDescriptorState.State): String = when (state) {
    UserDescriptorState.State.NotTrusted -> stringResource(Res.string.descriptors_state_not_trusted)
    UserDescriptorState.State.Loading -> stringResource(Res.string.descriptors_state_loading)
    UserDescriptorState.State.NotLoaded -> stringResource(Res.string.descriptors_state_not_loaded)
    is UserDescriptorState.State.InUse -> state.replacesBuiltIn?.let { stringResource(Res.string.descriptors_state_in_use_replacing, it) }
        ?: stringResource(Res.string.descriptors_state_in_use)
    UserDescriptorState.State.Conflict -> stringResource(Res.string.descriptors_state_conflict)
    is UserDescriptorState.State.Broken -> stringResource(Res.string.descriptors_state_broken, descriptorProblemText(state.problem))
}

/** `Widget (example.com)`, or the kind alone for the core group. */
private fun kindText(kind: GroupKind): String = if (kind.group.isEmpty()) kind.kind else "${kind.kind} (${kind.group})"

@Composable
private fun size(bytes: Int): String = if (bytes < KIB) {
    stringResource(Res.string.descriptors_size_bytes, bytes)
} else {
    stringResource(Res.string.descriptors_size_kib, ((bytes * TENTHS / KIB) / TENTHS.toDouble()).toString())
}

/** The day of the import, `2026-12-22`, in UTC as the rest of the settings show days. */
private fun day(at: Instant): String = at.toString().take(DATE_LENGTH)

private const val KIB = 1024
private const val TENTHS = 10
private const val DATE_LENGTH = 10
private const val HASH_GROUP = 8
