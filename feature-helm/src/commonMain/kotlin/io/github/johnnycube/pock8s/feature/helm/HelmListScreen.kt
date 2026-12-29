package io.github.johnnycube.pock8s.feature.helm

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.domain.model.HelmReleaseSummary
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.helm.generated.Res
import io.github.johnnycube.pock8s.feature.helm.generated.list_all_namespaces
import io.github.johnnycube.pock8s.feature.helm.generated.list_app_version
import io.github.johnnycube.pock8s.feature.helm.generated.list_chart_not_read
import io.github.johnnycube.pock8s.feature.helm.generated.list_chart_reading
import io.github.johnnycube.pock8s.feature.helm.generated.list_charts_shown
import io.github.johnnycube.pock8s.feature.helm.generated.list_empty_body
import io.github.johnnycube.pock8s.feature.helm.generated.list_empty_title
import io.github.johnnycube.pock8s.feature.helm.generated.list_failed_title
import io.github.johnnycube.pock8s.feature.helm.generated.list_forbidden_body
import io.github.johnnycube.pock8s.feature.helm.generated.list_forbidden_title
import io.github.johnnycube.pock8s.feature.helm.generated.list_from_labels
import io.github.johnnycube.pock8s.feature.helm.generated.list_incomplete
import io.github.johnnycube.pock8s.feature.helm.generated.list_loading
import io.github.johnnycube.pock8s.feature.helm.generated.list_more
import io.github.johnnycube.pock8s.feature.helm.generated.list_refresh
import io.github.johnnycube.pock8s.feature.helm.generated.list_revision
import io.github.johnnycube.pock8s.feature.helm.generated.list_revisions
import io.github.johnnycube.pock8s.feature.helm.generated.list_show_charts
import io.github.johnnycube.pock8s.feature.helm.generated.list_title
import io.github.johnnycube.pock8s.feature.helm.generated.list_unreadable
import io.github.johnnycube.pock8s.feature.helm.generated.list_updated
import io.github.johnnycube.pock8s.feature.helm.generated.list_updated_unknown
import io.github.johnnycube.pock8s.ui.access.CommandText
import io.github.johnnycube.pock8s.ui.access.CopyCheckLabel
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.activity.rememberActivityShown
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText
import io.github.johnnycube.pock8s.ui.empty.EmptyPane
import io.github.johnnycube.pock8s.ui.failure.FailureAction
import io.github.johnnycube.pock8s.ui.failure.failureAdvice
import io.github.johnnycube.pock8s.ui.failure.kubectl
import io.github.johnnycube.pock8s.ui.failure.missingPermission
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.speech.AnnounceOn
import io.github.johnnycube.pock8s.ui.speech.keptWhileRead
import io.github.johnnycube.pock8s.ui.speech.spokenAge
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.status.StatusBadge
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.time.formatAge
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

const val HELM_LIST_TAG = "helm-list"
internal const val HELM_REFRESH_TAG = "helm-refresh"
internal const val HELM_COPY_CAN_I_TAG = "helm-copy-can-i"
internal const val HELM_SHOW_CHARTS_TAG = "helm-show-charts"

internal fun helmRowTag(namespace: String, release: String): String = "helm-row:$namespace/$release"

/** The release list as the shell shows it. */
@Composable
fun HelmListRoute(viewModel: HelmListViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val copy = rememberCopyText()
    HelmListScreen(state, viewModel::onIntent, modifier, onCopy = { copy(it) })
}

/**
 * The Helm releases of a namespace or of all: one row per release with what the storage Secrets' labels say, its status
 * by glyph and word, its newest revision and when it changed. Its chart only after Show charts, read when the row is
 * drawn; before that tap the list reads no storage Secret. A release whose revisions may go on past a cut list says so,
 * and Secrets that make no revision are counted below, never hidden. Names are the cluster's text. Expanded windows
 * show the row's facts in columns. A denied list says which permission is missing, as every denied list does, with the
 * `kubectl auth can-i` command to copy. Stateless: [state] in, [onIntent] out, [onCopy] copies the command.
 */
@Composable
fun HelmListScreen(
    state: HelmListState,
    onIntent: (HelmListIntent) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    onCopy: (String) -> Unit = {},
) {
    val layout = LocalLayoutClass.current
    val horizontal = if (layout == LayoutClass.COMPACT) 16.dp else 24.dp
    val shown = rememberActivityShown(state.loading)
    val where = state.namespace ?: stringResource(Res.string.list_all_namespaces)
    val description = stringResource(Res.string.list_loading, where)
    Column(modifier.fillMaxSize()) {
        Header(state, where, horizontal, onIntent)
        ActivityBar(state.loading, description, shown = shown)
        HorizontalDivider(color = Pock8sTheme.colors.line)
        val failure = (state.phase as? HelmListPhase.Failed)?.failure
        // Below what the reader is on, and once: a list that failed says no more than that.
        val refused = when (failure) {
            null -> ""
            is KubeFailure.Forbidden -> stringResource(Res.string.list_forbidden_title)
            else -> stringResource(Res.string.list_failed_title)
        }
        AnnounceOn(refused, refused)
        when {
            failure is KubeFailure.Forbidden -> Forbidden(failure, horizontal, onCopy)
            failure != null -> Column(
                Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(Res.string.list_failed_title),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                )
                UntrustedText(failureAdvice(failure), style = MaterialTheme.typography.bodyMedium, maxLines = Int.MAX_VALUE)
                FailureAction(failure, onRetry = { onIntent(HelmListIntent.Refresh) }, onResolve = { onIntent(HelmListIntent.Resolve) })
            }
            state.listed && state.releases.isEmpty() && state.unreadable == 0 -> EmptyPane(
                Pock8sIcons.Kind,
                stringResource(Res.string.list_empty_title),
                stringResource(Res.string.list_empty_body, where),
            )
            else -> Releases(state, listState, layout == LayoutClass.EXPANDED, horizontal, onIntent)
        }
    }
}

@Composable
private fun Header(state: HelmListState, where: String, horizontal: Dp, onIntent: (HelmListIntent) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(Res.string.list_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).screenTitle(),
            )
            OutlinedButton(
                onClick = { if (!state.loading) onIntent(HelmListIntent.Refresh) },
                modifier = Modifier.testTag(HELM_REFRESH_TAG),
            ) { Text(stringResource(Res.string.list_refresh), maxLines = 1, softWrap = false) }
        }
        // The whole width under the title and the button: beside the button, "all namespaces" at large text had less room
        // than its longest word and broke inside it.
        UntrustedText(
            listOfNotNull(where, state.clusterLabel).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = Pock8sTheme.colors.textMuted,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (state.phase !is HelmListPhase.Failed) AnswersAge(state.answeredAt, state.now)
    }
}

@Composable
private fun Releases(state: HelmListState, listState: LazyListState, wide: Boolean, horizontal: Dp, onIntent: (HelmListIntent) -> Unit) {
    val muted = Pock8sTheme.colors.textMuted
    LazyColumn(
        Modifier.fillMaxSize().testTag(HELM_LIST_TAG),
        state = listState,
        contentPadding = PaddingValues(bottom = listEndRoom()),
    ) {
        item(key = "labels") {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    stringResource(if (state.chartsAsked) Res.string.list_charts_shown else Res.string.list_from_labels),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
                // Reading a chart reads a storage Secret: only on the user's own tap, never by drawing the list.
                if (!state.chartsAsked) {
                    OutlinedButton(onClick = { onIntent(HelmListIntent.ShowCharts) }, modifier = Modifier.testTag(HELM_SHOW_CHARTS_TAG)) {
                        Text(stringResource(Res.string.list_show_charts))
                    }
                }
            }
        }
        items(state.releases, key = { "${it.namespace}/${it.name}" }) { release ->
            // A row drawn asks for its chart; one scrolled away before its turn is not read.
            val row = HelmRowKey.of(release)
            DisposableEffect(row) {
                onIntent(HelmListIntent.RowShown(row))
                onDispose { onIntent(HelmListIntent.RowHidden(row)) }
            }
            ReleaseRow(
                release,
                state.chartsAsked,
                state.chart(release),
                showNamespace = state.namespace == null,
                state.now,
                wide,
                horizontal,
            ) {
                onIntent(HelmListIntent.Open(release.namespace, release.name))
            }
            HorizontalDivider(Modifier.padding(start = horizontal), color = Pock8sTheme.colors.line)
        }
        if (state.unreadable > 0) {
            item(key = "unreadable") {
                Notice(
                    HealthState.WARNING,
                    pluralStringResource(Res.plurals.list_unreadable, state.unreadable, state.unreadable),
                    horizontal,
                )
            }
        }
        if (state.more) item(key = "more") { Notice(HealthState.UNKNOWN, stringResource(Res.string.list_more), horizontal) }
    }
}

@Composable
private fun ReleaseRow(
    release: HelmReleaseSummary,
    chartsAsked: Boolean,
    chart: HelmChartCell?,
    showNamespace: Boolean,
    now: Instant,
    wide: Boolean,
    horizontal: Dp,
    onOpen: () -> Unit,
) {
    val muted = Pock8sTheme.colors.textMuted
    val latest = release.latest
    val revision = stringResource(Res.string.list_revision, latest.revision)
    val revisions = pluralStringResource(Res.plurals.list_revisions, release.revisions, release.revisions)
    val updated = latest.modifiedAt?.let { stringResource(Res.string.list_updated, formatAge(Instant.fromEpochSeconds(it), now)) }
        ?: stringResource(Res.string.list_updated_unknown)
    val tag = helmRowTag(release.namespace, release.name)
    val spoken = spokenUpdate(latest.modifiedAt, keptWhileRead(tag, now, subject = release))
    val status: @Composable () -> Unit = {
        StatusBadge(latest.status.health(), reason = latest.statusWord.ifEmpty { null }, ownStop = false)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(tag)
            .focusReturnsHere(tag)
            .semantics(mergeDescendants = true) {}
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = horizontal, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            UntrustedText(release.name, style = Pock8sTheme.type.mono, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (showNamespace) UntrustedText(release.namespace, style = Pock8sTheme.type.monoSmall, color = muted, maxLines = 1)
            if (!wide) {
                if (chartsAsked) ChartText(chart, MaterialTheme.typography.bodySmall)
                status()
                Text(
                    "$revision · $revisions · $updated",
                    Modifier.spokenAs(spoken?.let { "$revision, $revisions, $it" }),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
            }
            if (release.mayBeIncomplete) Incomplete()
        }
        if (wide) {
            if (chartsAsked) Column(Modifier.width(200.dp)) { ChartText(chart, MaterialTheme.typography.bodyMedium) }
            Column(Modifier.width(160.dp)) { status() }
            Text(revision, Modifier.width(112.dp), style = MaterialTheme.typography.bodyMedium)
            Text(revisions, Modifier.width(112.dp), style = MaterialTheme.typography.bodyMedium, color = muted)
            Text(updated, Modifier.width(160.dp).spokenAs(spoken), style = MaterialTheme.typography.bodyMedium, color = muted)
        }
    }
}

/** "updated 5 minutes ago" for a screen reader, or null where the screen says that the time is not known. */
@Composable
internal fun spokenUpdate(modifiedAt: Long?, now: Instant): String? =
    modifiedAt?.let { stringResource(Res.string.list_updated, spokenAge(Instant.fromEpochSeconds(it), now)) }

/** The chart as `helm list` writes it (name-version) and its app version; both are the cluster's text. */
@Composable
private fun ChartText(cell: HelmChartCell?, style: TextStyle) {
    val muted = Pock8sTheme.colors.textMuted
    when (cell) {
        is HelmChartCell.Read -> {
            val chart = cell.chart
            val app = chart.appVersion?.takeIf { it.isNotEmpty() }?.let { stringResource(Res.string.list_app_version, it) }
            UntrustedText(
                "${chart.name}-${chart.version}" + app?.let { " · $it" }.orEmpty(),
                style = style,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HelmChartCell.NotRead -> Text(stringResource(Res.string.list_chart_not_read), style = style, color = muted)
        HelmChartCell.Reading, null -> Text(stringResource(Res.string.list_chart_reading), style = style, color = muted)
    }
}

/** The list was denied: what to ask for, and the command an admin checks it with when its words are plain. */
@Composable
private fun Forbidden(failure: KubeFailure.Forbidden, horizontal: Dp, onCopy: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusGlyph(HealthState.SUSPENDED)
            Text(
                stringResource(Res.string.list_forbidden_title),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
        }
        // The namespace is the cluster's text.
        WholeUntrustedText(stringResource(Res.string.list_forbidden_body, failure.missingPermission()))
        failure.kubectl()?.let { command ->
            CommandText(command)
            OutlinedButton(onClick = { onCopy(command) }, modifier = Modifier.testTag(HELM_COPY_CAN_I_TAG)) { CopyCheckLabel() }
        }
    }
}

/** "may be incomplete": glyph and word, the newest revision of this release may lie past the cut list. */
@Composable
private fun Incomplete() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusGlyph(HealthState.UNKNOWN)
        Text(stringResource(Res.string.list_incomplete), style = MaterialTheme.typography.labelMedium, color = Pock8sTheme.colors.text)
    }
}

@Composable
internal fun Notice(state: HealthState, text: String, horizontal: Dp) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 12.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StatusGlyph(state)
        Text(text, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.text)
    }
}
