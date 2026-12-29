package io.github.johnnycube.pock8s.feature.helm

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.domain.edit.DiffLine
import io.github.johnnycube.pock8s.domain.guard.RevealEnd
import io.github.johnnycube.pock8s.domain.model.HelmManifest
import io.github.johnnycube.pock8s.domain.model.HelmOwner
import io.github.johnnycube.pock8s.domain.model.HelmRefusal
import io.github.johnnycube.pock8s.domain.model.HelmRelease
import io.github.johnnycube.pock8s.domain.model.HelmRevisionEntry
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ManifestProblem
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.usecase.helm.HelmRevisionDiff
import io.github.johnnycube.pock8s.feature.helm.generated.Res
import io.github.johnnycube.pock8s.feature.helm.generated.defaults_collapse
import io.github.johnnycube.pock8s.feature.helm.generated.defaults_none
import io.github.johnnycube.pock8s.feature.helm.generated.defaults_show
import io.github.johnnycube.pock8s.feature.helm.generated.defaults_title
import io.github.johnnycube.pock8s.feature.helm.generated.defaults_too_large
import io.github.johnnycube.pock8s.feature.helm.generated.diff_compare_with
import io.github.johnnycube.pock8s.feature.helm.generated.diff_from
import io.github.johnnycube.pock8s.feature.helm.generated.diff_loading
import io.github.johnnycube.pock8s.feature.helm.generated.diff_none
import io.github.johnnycube.pock8s.feature.helm.generated.diff_not_read
import io.github.johnnycube.pock8s.feature.helm.generated.diff_same
import io.github.johnnycube.pock8s.feature.helm.generated.diff_sealed
import io.github.johnnycube.pock8s.feature.helm.generated.diff_side
import io.github.johnnycube.pock8s.feature.helm.generated.diff_title
import io.github.johnnycube.pock8s.feature.helm.generated.diff_unified
import io.github.johnnycube.pock8s.feature.helm.generated.diff_withheld
import io.github.johnnycube.pock8s.feature.helm.generated.field_app_version
import io.github.johnnycube.pock8s.feature.helm.generated.field_apply_method
import io.github.johnnycube.pock8s.feature.helm.generated.field_chart
import io.github.johnnycube.pock8s.feature.helm.generated.field_deleted
import io.github.johnnycube.pock8s.feature.helm.generated.field_description
import io.github.johnnycube.pock8s.feature.helm.generated.field_first_deployed
import io.github.johnnycube.pock8s.feature.helm.generated.field_last_deployed
import io.github.johnnycube.pock8s.feature.helm.generated.field_none
import io.github.johnnycube.pock8s.feature.helm.generated.field_revision
import io.github.johnnycube.pock8s.feature.helm.generated.field_status
import io.github.johnnycube.pock8s.feature.helm.generated.history_diff
import io.github.johnnycube.pock8s.feature.helm.generated.history_from_labels
import io.github.johnnycube.pock8s.feature.helm.generated.history_open
import io.github.johnnycube.pock8s.feature.helm.generated.history_shown
import io.github.johnnycube.pock8s.feature.helm.generated.hook_row
import io.github.johnnycube.pock8s.feature.helm.generated.hooks_body
import io.github.johnnycube.pock8s.feature.helm.generated.hooks_title
import io.github.johnnycube.pock8s.feature.helm.generated.list_more
import io.github.johnnycube.pock8s.feature.helm.generated.list_refresh
import io.github.johnnycube.pock8s.feature.helm.generated.list_revision
import io.github.johnnycube.pock8s.feature.helm.generated.list_unreadable
import io.github.johnnycube.pock8s.feature.helm.generated.list_updated
import io.github.johnnycube.pock8s.feature.helm.generated.list_updated_unknown
import io.github.johnnycube.pock8s.feature.helm.generated.manifest_empty
import io.github.johnnycube.pock8s.feature.helm.generated.manifest_sealed
import io.github.johnnycube.pock8s.feature.helm.generated.manifest_sealed_label
import io.github.johnnycube.pock8s.feature.helm.generated.notes_collapse
import io.github.johnnycube.pock8s.feature.helm.generated.notes_none
import io.github.johnnycube.pock8s.feature.helm.generated.notes_show
import io.github.johnnycube.pock8s.feature.helm.generated.notes_title
import io.github.johnnycube.pock8s.feature.helm.generated.notes_warning
import io.github.johnnycube.pock8s.feature.helm.generated.owner_argo
import io.github.johnnycube.pock8s.feature.helm.generated.owner_body
import io.github.johnnycube.pock8s.feature.helm.generated.owner_flux
import io.github.johnnycube.pock8s.feature.helm.generated.owner_title
import io.github.johnnycube.pock8s.feature.helm.generated.refusal_bad_gzip
import io.github.johnnycube.pock8s.feature.helm.generated.refusal_inflated_too_large
import io.github.johnnycube.pock8s.feature.helm.generated.refusal_mismatch
import io.github.johnnycube.pock8s.feature.helm.generated.refusal_not_a_release
import io.github.johnnycube.pock8s.feature.helm.generated.refusal_not_base64
import io.github.johnnycube.pock8s.feature.helm.generated.refusal_not_json
import io.github.johnnycube.pock8s.feature.helm.generated.refusal_not_storage
import io.github.johnnycube.pock8s.feature.helm.generated.refusal_reveal_too_large
import io.github.johnnycube.pock8s.feature.helm.generated.refusal_too_complex
import io.github.johnnycube.pock8s.feature.helm.generated.refusal_too_large
import io.github.johnnycube.pock8s.feature.helm.generated.release_failed_title
import io.github.johnnycube.pock8s.feature.helm.generated.release_loading
import io.github.johnnycube.pock8s.feature.helm.generated.release_refused_title
import io.github.johnnycube.pock8s.feature.helm.generated.release_title
import io.github.johnnycube.pock8s.feature.helm.generated.reveal_cancelled
import io.github.johnnycube.pock8s.feature.helm.generated.reveal_ended_hidden
import io.github.johnnycube.pock8s.feature.helm.generated.reveal_ended_locked
import io.github.johnnycube.pock8s.feature.helm.generated.reveal_ended_timeout
import io.github.johnnycube.pock8s.feature.helm.generated.reveal_interrupted
import io.github.johnnycube.pock8s.feature.helm.generated.reveal_not_accepted
import io.github.johnnycube.pock8s.feature.helm.generated.reveal_not_recorded
import io.github.johnnycube.pock8s.feature.helm.generated.reveal_not_shown
import io.github.johnnycube.pock8s.feature.helm.generated.reveal_replaced
import io.github.johnnycube.pock8s.feature.helm.generated.rollback_body
import io.github.johnnycube.pock8s.feature.helm.generated.rollback_copy
import io.github.johnnycube.pock8s.feature.helm.generated.rollback_title
import io.github.johnnycube.pock8s.feature.helm.generated.tab_diff
import io.github.johnnycube.pock8s.feature.helm.generated.tab_history
import io.github.johnnycube.pock8s.feature.helm.generated.tab_manifest
import io.github.johnnycube.pock8s.feature.helm.generated.tab_overview
import io.github.johnnycube.pock8s.feature.helm.generated.tab_values
import io.github.johnnycube.pock8s.feature.helm.generated.values_empty
import io.github.johnnycube.pock8s.feature.helm.generated.values_hide
import io.github.johnnycube.pock8s.feature.helm.generated.values_intro
import io.github.johnnycube.pock8s.feature.helm.generated.values_left
import io.github.johnnycube.pock8s.feature.helm.generated.values_none
import io.github.johnnycube.pock8s.feature.helm.generated.values_reading
import io.github.johnnycube.pock8s.feature.helm.generated.values_show
import io.github.johnnycube.pock8s.feature.helm.generated.values_user
import io.github.johnnycube.pock8s.feature.helm.generated.values_verifying
import io.github.johnnycube.pock8s.feature.helm.generated.withheld_not_sealable
import io.github.johnnycube.pock8s.feature.helm.generated.withheld_other
import io.github.johnnycube.pock8s.feature.helm.generated.withheld_title
import io.github.johnnycube.pock8s.feature.helm.generated.withheld_too_complex
import io.github.johnnycube.pock8s.feature.helm.generated.withheld_too_large
import io.github.johnnycube.pock8s.feature.helm.generated.withheld_too_many
import io.github.johnnycube.pock8s.feature.helm.generated.withheld_unreadable
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.activity.rememberActivityShown
import io.github.johnnycube.pock8s.ui.chips.RowAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.chips.ToggleChip
import io.github.johnnycube.pock8s.ui.chips.selectedRow
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText
import io.github.johnnycube.pock8s.ui.diff.SidewaysScroll
import io.github.johnnycube.pock8s.ui.diff.sideBySideLineDiff
import io.github.johnnycube.pock8s.ui.diff.unifiedLineDiff
import io.github.johnnycube.pock8s.ui.failure.FailureAction
import io.github.johnnycube.pock8s.ui.failure.failureAdvice
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.guard.ObscuredTouchGuard
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.list.lazyKeys
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.status.StatusBadge
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.text.sensitiveValue
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.time.formatAge
import io.github.johnnycube.pock8s.ui.yaml.MaskedChip
import io.github.johnnycube.pock8s.ui.yaml.YamlHighlighter
import io.github.johnnycube.pock8s.ui.yaml.maskedLock
import io.github.johnnycube.pock8s.ui.yaml.render
import io.github.johnnycube.pock8s.ui.yaml.tokenStyles
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

const val HELM_RELEASE_TAG = "helm-release"
internal const val HELM_RELEASE_REFRESH_TAG = "helm-release-refresh"
internal const val HELM_WITHHELD_TAG = "helm-withheld"
internal const val HELM_VALUES_TAG = "helm-values"
internal const val HELM_SHOW_VALUES_TAG = "helm-show-values"
internal const val HELM_HIDE_VALUES_TAG = "helm-hide-values"
internal const val HELM_ROLLBACK_TAG = "helm-rollback"
internal const val HELM_NOTES_TAG = "helm-notes"
internal const val HELM_COMPARE_TAG = "helm-compare"

internal fun helmCompareTag(revision: Int): String = "helm-compare:$revision"

internal fun helmTabTag(tab: HelmTab): String = "helm-tab:${tab.name}"

internal fun helmRevisionTag(revision: Int): String = "helm-revision:$revision"

/** The longest description, hook or owner name drawn; the rest is cut with a mark. */
private const val FIELD_LENGTH: Int = 4096

/** Where a time such as `2026-12-22T07:59:15Z` breaks when it does not fit: after its date. */
private const val TIME = "T"

/** The release screen as the shell shows it. */
@Composable
fun HelmReleaseRoute(viewModel: HelmReleaseViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val copy = rememberCopyText()
    HelmReleaseScreen(state, viewModel::onIntent, modifier, onCopy = { copy(it) })
}

/**
 * One Helm release: Overview, History, Manifest, Values and Diff of the revision shown. Everything from the cluster is
 * drawn as untrusted text; the manifest's Secrets are sealed and a manifest that could not be sealed for sure is
 * withheld with the reason in words. The values, the notes and the chart's defaults are drawn only while their reveal
 * is open, read from the revealed values as they are drawn. Stateless: [state] in, [onIntent] out; [onCopy] copies the
 * rollback command, which is no secret.
 */
@Composable
fun HelmReleaseScreen(
    state: HelmReleaseState,
    onIntent: (HelmReleaseIntent) -> Unit,
    modifier: Modifier = Modifier,
    onCopy: (String) -> Unit = {},
) {
    val layout = LocalLayoutClass.current
    val horizontal = if (layout == LayoutClass.COMPACT) 16.dp else 24.dp
    val loading = state.loading
    val shown = rememberActivityShown(loading)
    val sideways = remember(state.diff) { SidewaysScroll() }
    Column(modifier.fillMaxSize().testTag(HELM_RELEASE_TAG)) {
        Header(state, horizontal, onIntent)
        Tabs(state.tab, horizontal, onIntent)
        ActivityBar(loading, stringResource(Res.string.release_loading, state.revision ?: 0, state.release), shown = shown)
        HorizontalDivider(color = Pock8sTheme.colors.line)
        val content = Modifier.fillMaxSize()
        val padding = PaddingValues(start = horizontal, top = 12.dp, end = horizontal, bottom = listEndRoom(least = 12.dp))
        LazyColumn(content, contentPadding = padding) {
            when (state.tab) {
                HelmTab.HISTORY -> history(state, onIntent)
                HelmTab.DIFF -> diff(state, sideways, onIntent)
                else -> when (val read = state.read) {
                    HelmReadState.Loading -> Unit
                    is HelmReadState.Failed -> item { Failure(read.failure, onIntent) }
                    is HelmReadState.Refused -> item {
                        Block(
                            HealthState.WARNING,
                            stringResource(Res.string.release_refused_title),
                            stringResource(refusalText(read.refusal)),
                        )
                    }
                    is HelmReadState.Read -> when (state.tab) {
                        HelmTab.OVERVIEW -> overview(read.release, state.isNewest, onIntent, onCopy)
                        HelmTab.MANIFEST -> manifest(read.release.manifest)
                        HelmTab.VALUES -> values(read.release, state.reveal, onIntent)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(state: HelmReleaseState, horizontal: Dp, onIntent: (HelmReleaseIntent) -> Unit) {
    val revision = stringResource(Res.string.list_revision, state.revision ?: 0)
    Column(Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        // Refresh stands where the list has it; the release's name keeps the whole width below.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(Res.string.release_title),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = Pock8sTheme.colors.textMuted,
            )
            OutlinedButton(
                onClick = { if (!state.loading) onIntent(HelmReleaseIntent.Retry) },
                modifier = Modifier.testTag(HELM_RELEASE_REFRESH_TAG),
            ) { Text(stringResource(Res.string.list_refresh), maxLines = 1, softWrap = false) }
        }
        // A flow, so the status goes under a name it does not fit beside, instead of breaking it.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            UntrustedText(
                state.release,
                Modifier.semantics { heading() },
                style = Pock8sTheme.type.mono,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            state.shown?.let { StatusBadge(it.entry.status.health(), reason = it.entry.statusWord.ifEmpty { null }) }
        }
        UntrustedText(
            listOfNotNull(state.namespace, state.clusterLabel, state.revision?.let { revision }).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        AnswersAge(state.answeredAt, state.now)
    }
}

/** The tabs in one row that scrolls; the one shown is brought into view, also when a row of the history chose it. */
@Composable
private fun Tabs(selected: HelmTab, horizontal: Dp, onIntent: (HelmReleaseIntent) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = horizontal, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HelmTab.entries.forEach { tab ->
            val view = remember { BringIntoViewRequester() }
            LaunchedEffect(tab == selected) {
                if (tab != selected) return@LaunchedEffect
                // When the page opens the effect runs before the first layout, and there is no place to scroll to yet.
                withFrameNanos {}
                view.bringIntoView()
            }
            ToggleChip(
                selected = tab == selected,
                onClick = { onIntent(HelmReleaseIntent.SelectTab(tab)) },
                label = { Text(stringResource(tabLabel(tab))) },
                modifier = Modifier.bringIntoViewRequester(view).testTag(helmTabTag(tab)),
            )
        }
    }
}

private fun tabLabel(tab: HelmTab): StringResource = when (tab) {
    HelmTab.OVERVIEW -> Res.string.tab_overview
    HelmTab.HISTORY -> Res.string.tab_history
    HelmTab.MANIFEST -> Res.string.tab_manifest
    HelmTab.VALUES -> Res.string.tab_values
    HelmTab.DIFF -> Res.string.tab_diff
}

@Composable
private fun Failure(failure: KubeFailure, onIntent: (HelmReleaseIntent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.release_failed_title), style = MaterialTheme.typography.titleMedium)
        UntrustedText(failureAdvice(failure), style = MaterialTheme.typography.bodyMedium, maxLines = Int.MAX_VALUE)
        FailureAction(failure, onRetry = { onIntent(HelmReleaseIntent.Retry) }, onResolve = { onIntent(HelmReleaseIntent.Resolve) })
    }
}

/** A notice block: a glyph and the title, then a sentence; the title's words say what the glyph marks. */
@Composable
private fun Block(state: HealthState?, title: String, body: String, modifier: Modifier = Modifier, content: @Composable () -> Unit = {}) {
    Surface(color = Pock8sTheme.colors.raised, modifier = modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // The glyph beside the title's words: the state is never told by colour alone.
                if (state != null) StatusGlyph(state)
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            }
            Text(body, style = MaterialTheme.typography.bodySmall)
            content()
        }
    }
}

// Overview

private fun LazyListScope.overview(
    release: HelmRelease,
    newest: Boolean,
    onIntent: (HelmReleaseIntent) -> Unit,
    onCopy: (String) -> Unit,
) {
    item(key = "fields") { Fields(release) }
    release.owner?.let { owner -> item(key = "owner") { Owner(owner, onIntent) } }
    // To the newest revision there is nothing to roll back.
    if (!newest) item(key = "rollback") { Rollback(release, onCopy) }
    if (release.hooks.isNotEmpty()) {
        item(key = "hooks") {
            Text(
                stringResource(Res.string.hooks_title),
                Modifier.padding(top = 12.dp).semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
            )
            Text(stringResource(Res.string.hooks_body), style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted)
        }
        items(release.hooks.size, key = { "hook:$it" }) { index ->
            val hook = release.hooks[index]
            UntrustedText(
                stringResource(Res.string.hook_row, "${hook.kind}/${hook.name}", hook.events.joinToString(", ")),
                Modifier.padding(vertical = 4.dp),
                style = Pock8sTheme.type.monoSmall,
                maxLength = FIELD_LENGTH,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Fields(release: HelmRelease) {
    val none = stringResource(Res.string.field_none)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(stringResource(Res.string.field_status)) {
            StatusBadge(release.entry.status.health(), reason = release.entry.statusWord.ifEmpty { null })
        }
        Field(stringResource(Res.string.field_chart), "${release.chart.name} ${release.chart.version}")
        Field(stringResource(Res.string.field_app_version), release.chart.appVersion ?: none)
        Field(stringResource(Res.string.field_revision), release.entry.revision.toString())
        Field(stringResource(Res.string.field_description), release.description.ifEmpty { none }, lines = 6)
        Field(stringResource(Res.string.field_first_deployed), release.firstDeployed.ifEmpty { none }, softBreakAfter = TIME)
        Field(stringResource(Res.string.field_last_deployed), release.lastDeployed.ifEmpty { none }, softBreakAfter = TIME)
        if (release.deleted.isNotEmpty()) Field(stringResource(Res.string.field_deleted), release.deleted, softBreakAfter = TIME)
        release.applyMethod?.let { Field(stringResource(Res.string.field_apply_method), it) }
    }
}

@Composable
private fun Field(label: String, value: String, lines: Int = 2, softBreakAfter: String = "") = Field(label) {
    UntrustedText(
        value,
        style = MaterialTheme.typography.bodyMedium,
        maxLength = FIELD_LENGTH,
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
        softBreakAfter = softBreakAfter,
    )
}

@Composable
private fun Field(label: String, value: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.textMuted)
        value()
    }
}

@Composable
private fun Owner(owner: HelmOwner, onIntent: (HelmReleaseIntent) -> Unit) {
    val muted = Pock8sTheme.colors.textMuted
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(Res.string.owner_title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() },
        )
        when (owner) {
            is HelmOwner.Flux -> RowAction(onClick = { onIntent(HelmReleaseIntent.OpenOwner) }) {
                UntrustedText(stringResource(Res.string.owner_flux, "${owner.namespace}/${owner.name}"), maxLines = 2)
            }
            is HelmOwner.ArgoCd -> UntrustedText(
                stringResource(Res.string.owner_argo, listOfNotNull(owner.namespace, owner.application).joinToString("/")),
                maxLines = 2,
            )
        }
        Text(stringResource(Res.string.owner_body), style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

@Composable
private fun Rollback(release: HelmRelease, onCopy: (String) -> Unit) {
    Block(null, stringResource(Res.string.rollback_title), stringResource(Res.string.rollback_body), Modifier.padding(top = 12.dp)) {
        UntrustedText(
            release.rollbackCommand,
            style = Pock8sTheme.type.monoSmall,
            maxLines = 12,
            overflow = TextOverflow.Ellipsis,
            breakAtSpacesOnly = true,
        )
        OutlinedButton(onClick = { onCopy(release.rollbackCommand) }, modifier = Modifier.testTag(HELM_ROLLBACK_TAG)) {
            Text(stringResource(Res.string.rollback_copy))
        }
    }
}

// History

private fun LazyListScope.history(state: HelmReleaseState, onIntent: (HelmReleaseIntent) -> Unit) {
    when (val history = state.history) {
        HelmHistoryState.Loading -> Unit
        is HelmHistoryState.Failed -> item { Failure(history.failure, onIntent) }
        is HelmHistoryState.Ready -> {
            item(key = "labels") {
                Text(
                    stringResource(Res.string.history_from_labels),
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                )
            }
            val keys = lazyKeys("revision", history.entries.map { it.revision.toString() })
            items(history.entries.size, key = { index -> keys[index] }) { index ->
                val entry = history.entries[index]
                HistoryRow(entry, entry.revision == state.revision, state.previous(entry.revision) != null, state.now, onIntent)
                HorizontalDivider(color = Pock8sTheme.colors.line)
            }
            if (history.unreadable > 0) {
                item(key = "unreadable") {
                    Notice(
                        HealthState.WARNING,
                        pluralStringResource(Res.plurals.list_unreadable, history.unreadable, history.unreadable),
                        0.dp,
                    )
                }
            }
            if (history.more) item(key = "more") { Notice(HealthState.UNKNOWN, stringResource(Res.string.list_more), 0.dp) }
        }
    }
}

@Composable
private fun HistoryRow(
    entry: HelmRevisionEntry,
    current: Boolean,
    hasPrevious: Boolean,
    now: Instant,
    onIntent: (HelmReleaseIntent) -> Unit,
) {
    val muted = Pock8sTheme.colors.textMuted
    val updated = entry.modifiedAt?.let { stringResource(Res.string.list_updated, formatAge(Instant.fromEpochSeconds(it), now)) }
        ?: stringResource(Res.string.list_updated_unknown)
    val text: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.semantics(mergeDescendants = true) {}) {
            Text(stringResource(Res.string.list_revision, entry.revision), style = MaterialTheme.typography.bodyMedium)
            StatusBadge(entry.status.health(), reason = entry.statusWord.ifEmpty { null }, ownStop = false)
            val shown = if (current) stringResource(Res.string.history_shown) else null
            Text(
                listOfNotNull(updated, shown).joinToString(" · "),
                Modifier.spokenAs(spokenUpdate(entry.modifiedAt, now)?.let { listOfNotNull(it, shown).joinToString(", ") }),
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
        }
    }
    val actions: @Composable () -> Unit = {
        // FlowRow: at large text the second button goes under the first instead of being cut.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!current) {
                RowAction(onClick = { onIntent(HelmReleaseIntent.SelectRevision(entry.revision)) }) {
                    Text(stringResource(Res.string.history_open))
                }
            }
            if (hasPrevious) {
                RowAction(onClick = { onIntent(HelmReleaseIntent.DiffWithPrevious(entry.revision)) }) {
                    Text(stringResource(Res.string.history_diff))
                }
            }
        }
    }
    val modifier = Modifier.fillMaxWidth().selectedRow(current).testTag(helmRevisionTag(entry.revision))
        .padding(horizontal = 12.dp, vertical = 6.dp)
    // Every row places Open and Diff the same way: under the text on a phone, at the end of the row on a wider screen.
    // A FlowRow put them beside the text only when both fitted, so rows of one list differed.
    if (LocalLayoutClass.current == LayoutClass.COMPACT) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            text(Modifier)
            actions()
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            text(Modifier.weight(1f))
            actions()
        }
    }
}

// Manifest

/** A sealed value's chip in a line of YAML: a lock and the word, not told by its tint alone. */
@Composable
private fun rememberYamlLine(): @Composable (String) -> AnnotatedString {
    val styles = tokenStyles()
    val colors = Pock8sTheme.colors
    val escape = Pock8sTheme.type.monoSmall.toSpanStyle().copy(color = colors.text, background = colors.escapeBackground)
    val label = stringResource(Res.string.manifest_sealed_label)
    val chip = remember(label, colors) {
        MaskedChip(label, SpanStyle(color = colors.text, background = colors.escapeBackground, fontStyle = FontStyle.Italic))
    }
    return { text ->
        remember(text, styles, escape, chip) { render(YamlHighlighter.highlight(listOf(text)).single(), styles, escape, chip) }
    }
}

private fun LazyListScope.manifest(manifest: HelmManifest) {
    when (manifest) {
        is HelmManifest.Withheld -> item(key = "withheld") {
            Block(
                HealthState.WARNING,
                stringResource(Res.string.withheld_title),
                stringResource(withheldText(manifest.problem)),
                Modifier.testTag(HELM_WITHHELD_TAG),
            )
        }
        is HelmManifest.Sealed -> {
            if (manifest.sealedValues > 0) {
                item(key = "sealed") {
                    Notice(
                        HealthState.UNKNOWN,
                        pluralStringResource(Res.plurals.manifest_sealed, manifest.sealedValues, manifest.sealedValues),
                        0.dp,
                    )
                }
            }
            if (manifest.text.isBlank()) {
                item(key = "empty") { Text(stringResource(Res.string.manifest_empty), style = MaterialTheme.typography.bodyMedium) }
            } else {
                yamlLines("manifest", manifest.text.lines(), sealed = true)
            }
        }
    }
}

/** Lines of YAML, one item each, so a long manifest or values file is drawn as it scrolls. Each line is cluster text. */
private fun LazyListScope.yamlLines(key: String, lines: List<String>, sealed: Boolean) {
    itemsIndexed(lines, key = { index, _ -> "$key:$index" }, contentType = { _, _ -> "yaml" }) { _, line ->
        val draw = if (sealed) rememberYamlLine() else rememberPlainYamlLine()
        val tint = Pock8sTheme.colors.text
        Text(
            draw(line),
            // The values and the chart's defaults may hold a password; the sealed manifest does not.
            (if (sealed) Modifier else Modifier.sensitiveValue()).fillMaxWidth().horizontalScroll(rememberScrollState()),
            style = Pock8sTheme.type.monoSmall.copy(color = Pock8sTheme.colors.text),
            softWrap = false,
            inlineContent = remember(tint) { maskedLock(tint) },
        )
    }
}

@Composable
private fun rememberPlainYamlLine(): @Composable (String) -> AnnotatedString {
    val styles = tokenStyles()
    val colors = Pock8sTheme.colors
    val escape = Pock8sTheme.type.monoSmall.toSpanStyle().copy(color = colors.text, background = colors.escapeBackground)
    return { text -> remember(text, styles, escape) { render(YamlHighlighter.highlight(listOf(text)).single(), styles, escape) } }
}

internal fun withheldText(problem: ManifestProblem.Kind?): StringResource = when (problem) {
    ManifestProblem.Kind.TOO_LARGE -> Res.string.withheld_too_large
    ManifestProblem.Kind.TOO_MANY_DOCUMENTS -> Res.string.withheld_too_many
    ManifestProblem.Kind.TOO_COMPLEX -> Res.string.withheld_too_complex
    ManifestProblem.Kind.SYNTAX, ManifestProblem.Kind.DUPLICATE_KEY, ManifestProblem.Kind.NOT_AN_OBJECT -> Res.string.withheld_unreadable
    null -> Res.string.withheld_other
    else -> Res.string.withheld_not_sealable
}

internal fun refusalText(refusal: HelmRefusal): StringResource = when (refusal) {
    HelmRefusal.NOT_STORAGE -> Res.string.refusal_not_storage
    HelmRefusal.TOO_LARGE -> Res.string.refusal_too_large
    HelmRefusal.NOT_BASE64 -> Res.string.refusal_not_base64
    HelmRefusal.BAD_GZIP -> Res.string.refusal_bad_gzip
    HelmRefusal.INFLATED_TOO_LARGE -> Res.string.refusal_inflated_too_large
    HelmRefusal.NOT_JSON -> Res.string.refusal_not_json
    HelmRefusal.TOO_COMPLEX -> Res.string.refusal_too_complex
    HelmRefusal.REVEAL_TOO_LARGE -> Res.string.refusal_reveal_too_large
    HelmRefusal.NOT_A_RELEASE -> Res.string.refusal_not_a_release
    HelmRefusal.MISMATCH -> Res.string.refusal_mismatch
}

// Values

private fun LazyListScope.values(release: HelmRelease, reveal: HelmRevealModel, onIntent: (HelmReleaseIntent) -> Unit) {
    item(key = "intro") { ValuesHeader(release, reveal, onIntent) }
    val values = reveal.values?.takeIf { reveal.open } ?: return
    // Read from the reveal as it is drawn: values whose reveal ended give null and draw nothing.
    val text = values.text() ?: return
    item(key = "user") { Heading(stringResource(Res.string.values_user)) }
    if (text.isBlank() || text == "{}\n") {
        item(key = "user-empty") { Text(stringResource(Res.string.values_empty), style = MaterialTheme.typography.bodyMedium) }
    } else {
        yamlLines("values", text.lines(), sealed = false)
    }
    item(key = "notes") {
        Collapsible(
            title = stringResource(Res.string.notes_title),
            warning = stringResource(Res.string.notes_warning),
            open = reveal.notesOpen,
            show = stringResource(Res.string.notes_show),
            collapse = stringResource(Res.string.notes_collapse),
            modifier = Modifier.testTag(HELM_NOTES_TAG),
        ) { onIntent(HelmReleaseIntent.ToggleNotes) }
    }
    if (reveal.notesOpen) {
        val notes = values.notes().orEmpty()
        if (notes.isBlank()) {
            item(key = "notes-none") { Text(stringResource(Res.string.notes_none), style = MaterialTheme.typography.bodyMedium) }
        } else {
            itemsIndexed(notes.lines(), key = { index, _ -> "notes:$index" }) { _, line ->
                UntrustedText(
                    line,
                    Modifier.sensitiveValue(),
                    style = Pock8sTheme.type.monoSmall,
                    maxLength = FIELD_LENGTH,
                    maxLines = 40,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    item(key = "defaults") {
        Collapsible(
            title = stringResource(Res.string.defaults_title),
            warning = stringResource(Res.string.notes_warning),
            open = reveal.defaultsOpen,
            show = stringResource(Res.string.defaults_show),
            collapse = stringResource(Res.string.defaults_collapse),
        ) { onIntent(HelmReleaseIntent.ToggleDefaults) }
    }
    if (reveal.defaultsOpen) {
        val defaults = values.defaults()
        when {
            values.defaultsTooLarge -> item(key = "defaults-large") {
                Text(stringResource(Res.string.defaults_too_large), style = MaterialTheme.typography.bodyMedium)
            }
            defaults.isNullOrBlank() || defaults == "{}\n" -> item(key = "defaults-none") {
                Text(stringResource(Res.string.defaults_none), style = MaterialTheme.typography.bodyMedium)
            }
            else -> yamlLines("defaults", defaults.lines(), sealed = false)
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun Collapsible(
    title: String,
    warning: String,
    open: Boolean,
    show: String,
    collapse: String,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(top = 12.dp)) {
        // A flow, so the warning goes below the title with large text instead of breaking in its words.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            // Glyph and words: the warning is never told by its colour alone.
            Row(
                Modifier.semantics(mergeDescendants = true) {
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusGlyph(HealthState.WARNING)
                Text(warning, style = MaterialTheme.typography.labelMedium)
            }
        }
        TextAction(onClick = onToggle) { Text(if (open) collapse else show) }
    }
}

@Composable
private fun ValuesHeader(release: HelmRelease, reveal: HelmRevealModel, onIntent: (HelmReleaseIntent) -> Unit) {
    Column(Modifier.fillMaxWidth().testTag(HELM_VALUES_TAG), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.values_intro), style = MaterialTheme.typography.bodyMedium)
        if (!release.hasValues) {
            Text(
                stringResource(Res.string.values_none),
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
            )
        }
        reveal.notice?.let { notice ->
            WholeUntrustedText(
                noticeText(notice),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        when (reveal.phase) {
            HelmRevealPhase.Closed -> ObscuredTouchGuard {
                OutlinedButton(
                    onClick = { onIntent(HelmReleaseIntent.ShowValues) },
                    modifier = Modifier.testTag(HELM_SHOW_VALUES_TAG),
                ) { Text(stringResource(Res.string.values_show)) }
            }
            HelmRevealPhase.Verifying -> Text(stringResource(Res.string.values_verifying), style = MaterialTheme.typography.bodySmall)
            HelmRevealPhase.Reading -> Text(stringResource(Res.string.values_reading), style = MaterialTheme.typography.bodySmall)
            HelmRevealPhase.Open -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(onClick = { onIntent(HelmReleaseIntent.HideValues) }, modifier = Modifier.testTag(HELM_HIDE_VALUES_TAG)) {
                    Text(stringResource(Res.string.values_hide))
                }
                val left = reveal.secondsLeft
                Text(
                    stringResource(Res.string.values_left, "${left / 60}:${(left % 60).toString().padStart(2, '0')}"),
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                )
            }
        }
    }
}

@Composable
private fun noticeText(notice: HelmRevealNotice): String = when (notice) {
    is HelmRevealNotice.Ended -> stringResource(
        when (notice.reason) {
            RevealEnd.LOCKED_OR_BACKGROUND -> Res.string.reveal_ended_locked
            RevealEnd.TIMED_OUT -> Res.string.reveal_ended_timeout
            else -> Res.string.reveal_ended_hidden
        },
    )
    HelmRevealNotice.Cancelled -> stringResource(Res.string.reveal_cancelled)
    HelmRevealNotice.NotAccepted -> stringResource(Res.string.reveal_not_accepted)
    HelmRevealNotice.Interrupted -> stringResource(Res.string.reveal_interrupted)
    HelmRevealNotice.Replaced -> stringResource(Res.string.reveal_replaced)
    HelmRevealNotice.NotRecorded -> stringResource(Res.string.reveal_not_recorded)
    HelmRevealNotice.NotShown -> stringResource(Res.string.reveal_not_shown)
    is HelmRevealNotice.Refused -> stringResource(refusalText(notice.refusal))
    is HelmRevealNotice.Failed -> failureText(notice.failure)
}

// Diff

private fun LazyListScope.diff(state: HelmReleaseState, sideways: SidewaysScroll, onIntent: (HelmReleaseIntent) -> Unit) {
    val from = state.diffFrom
    val to = state.diffTo
    if (to != null && from != null && state.comparable.isNotEmpty()) {
        item(key = "pair") { ComparePair(to, from, state.comparable, onIntent) }
    }
    when (val diff = state.diff) {
        HelmDiffState.None -> noDiff(state, onIntent)
        is HelmDiffState.Loading -> item(key = "loading") {
            Text(stringResource(Res.string.diff_loading, diff.from, diff.to), style = MaterialTheme.typography.bodyMedium)
        }
        is HelmDiffState.NotCompared -> item(key = "not") {
            val text = when (val why = diff.diff) {
                is HelmRevisionDiff.Withheld -> stringResource(Res.string.diff_withheld, why.revision) + " " +
                    stringResource(withheldText(why.problem))
                is HelmRevisionDiff.NotRead -> stringResource(Res.string.diff_not_read, why.revision)
                is HelmRevisionDiff.Shown -> ""
            }
            Block(HealthState.WARNING, stringResource(Res.string.tab_diff), text, Modifier.testTag(HELM_WITHHELD_TAG))
        }
        is HelmDiffState.Shown -> {
            item(key = "head") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Heading(stringResource(Res.string.diff_title, diff.diff.from, diff.diff.to))
                    Notice(HealthState.UNKNOWN, stringResource(Res.string.diff_sealed), 0.dp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ToggleChip(
                            selected = state.diffView == HelmDiffView.UNIFIED,
                            onClick = { onIntent(HelmReleaseIntent.ChooseDiffView(HelmDiffView.UNIFIED)) },
                            label = { Text(stringResource(Res.string.diff_unified)) },
                        )
                        ToggleChip(
                            selected = state.diffView == HelmDiffView.SIDE_BY_SIDE,
                            onClick = { onIntent(HelmReleaseIntent.ChooseDiffView(HelmDiffView.SIDE_BY_SIDE)) },
                            label = { Text(stringResource(Res.string.diff_side)) },
                        )
                    }
                }
            }
            // One item per line, so a diff of 3,000 lines is drawn as it scrolls.
            val line: @Composable (String) -> AnnotatedString = { rememberYamlLine()(it) }
            when {
                diff.diff.lines.all { it is DiffLine.Same || it is DiffLine.Skipped } -> item(key = "same") {
                    Text(stringResource(Res.string.diff_same), style = MaterialTheme.typography.bodyMedium)
                }
                state.diffView == HelmDiffView.SIDE_BY_SIDE -> sideBySideLineDiff(diff.sideBySide, diff.diff.truncated, line)
                else -> unifiedLineDiff(diff.diff.lines, diff.diff.truncated, sideways, line)
            }
        }
    }
}

/** Without a pair: that no older revision exists only when the history says so, else why it is not known. */
private fun LazyListScope.noDiff(state: HelmReleaseState, onIntent: (HelmReleaseIntent) -> Unit) {
    val failure = state.failure
    when {
        state.loading || state.history == HelmHistoryState.Loading -> Unit
        failure != null -> item(key = "failed") { Failure(failure, onIntent) }
        else -> item(key = "none") { Text(stringResource(Res.string.diff_none), style = MaterialTheme.typography.bodyMedium) }
    }
}

/** The newer side, and the older one to compare it with: any older revision, for example the last that worked. */
@Composable
private fun ComparePair(to: Int, from: Int, older: List<Int>, onIntent: (HelmReleaseIntent) -> Unit) {
    var open by remember { mutableStateOf(false) }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(Res.string.diff_compare_with, to), style = MaterialTheme.typography.bodyMedium)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.testTag(HELM_COMPARE_TAG)) {
                Text(stringResource(Res.string.diff_from, from))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                older.forEach { revision ->
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.diff_from, revision)) },
                        onClick = {
                            open = false
                            onIntent(HelmReleaseIntent.CompareWith(revision))
                        },
                        modifier = Modifier.testTag(helmCompareTag(revision)),
                    )
                }
            }
        }
    }
}
