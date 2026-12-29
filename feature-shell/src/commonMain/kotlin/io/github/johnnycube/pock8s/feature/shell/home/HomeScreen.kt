package io.github.johnnycube.pock8s.feature.shell.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.SummaryGap
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.shell.ClusterRow
import io.github.johnnycube.pock8s.feature.shell.ShellIntent
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.home_active
import io.github.johnnycube.pock8s.feature.shell.resources.home_add_cluster
import io.github.johnnycube.pock8s.feature.shell.resources.home_add_credential
import io.github.johnnycube.pock8s.feature.shell.resources.home_attention
import io.github.johnnycube.pock8s.feature.shell.resources.home_attention_as_of
import io.github.johnnycube.pock8s.feature.shell.resources.home_attention_count
import io.github.johnnycube.pock8s.feature.shell.resources.home_attention_none
import io.github.johnnycube.pock8s.feature.shell.resources.home_attention_not_checked
import io.github.johnnycube.pock8s.feature.shell.resources.home_attention_open
import io.github.johnnycube.pock8s.feature.shell.resources.home_attention_remembered
import io.github.johnnycube.pock8s.feature.shell.resources.home_attention_show_all
import io.github.johnnycube.pock8s.feature.shell.resources.home_attention_show_all_of
import io.github.johnnycube.pock8s.feature.shell.resources.home_attention_show_fewer
import io.github.johnnycube.pock8s.feature.shell.resources.home_attention_show_fewer_of
import io.github.johnnycube.pock8s.feature.shell.resources.home_attention_since
import io.github.johnnycube.pock8s.feature.shell.resources.home_check
import io.github.johnnycube.pock8s.feature.shell.resources.home_check_result
import io.github.johnnycube.pock8s.feature.shell.resources.home_checked_ago
import io.github.johnnycube.pock8s.feature.shell.resources.home_checked_spoken
import io.github.johnnycube.pock8s.feature.shell.resources.home_column_access
import io.github.johnnycube.pock8s.feature.shell.resources.home_column_checked
import io.github.johnnycube.pock8s.feature.shell.resources.home_column_cluster
import io.github.johnnycube.pock8s.feature.shell.resources.home_column_environment
import io.github.johnnycube.pock8s.feature.shell.resources.home_column_health
import io.github.johnnycube.pock8s.feature.shell.resources.home_column_latency
import io.github.johnnycube.pock8s.feature.shell.resources.home_column_nodes
import io.github.johnnycube.pock8s.feature.shell.resources.home_column_version
import io.github.johnnycube.pock8s.feature.shell.resources.home_confirm_identity
import io.github.johnnycube.pock8s.feature.shell.resources.home_empty_body
import io.github.johnnycube.pock8s.feature.shell.resources.home_empty_title
import io.github.johnnycube.pock8s.feature.shell.resources.home_gap_failed
import io.github.johnnycube.pock8s.feature.shell.resources.home_gap_forbidden
import io.github.johnnycube.pock8s.feature.shell.resources.home_gap_namespace_only
import io.github.johnnycube.pock8s.feature.shell.resources.home_gap_not_running
import io.github.johnnycube.pock8s.feature.shell.resources.home_gap_truncated
import io.github.johnnycube.pock8s.feature.shell.resources.home_gap_truncated_unknown
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_ca_changed
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_checking
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_confirm
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_credential_missing
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_failed
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_healthy
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_lists_not_read
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_local_network
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_login
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_no_access
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_not_checked
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_not_trusted_yet
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_nothing_found
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_progressing
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_timed_out
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_unreachable
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_untrusted
import io.github.johnnycube.pock8s.feature.shell.resources.home_health_warnings
import io.github.johnnycube.pock8s.feature.shell.resources.home_import
import io.github.johnnycube.pock8s.feature.shell.resources.home_insecure
import io.github.johnnycube.pock8s.feature.shell.resources.home_last_answer
import io.github.johnnycube.pock8s.feature.shell.resources.home_latency
import io.github.johnnycube.pock8s.feature.shell.resources.home_log_in
import io.github.johnnycube.pock8s.feature.shell.resources.home_manage
import io.github.johnnycube.pock8s.feature.shell.resources.home_nodes
import io.github.johnnycube.pock8s.feature.shell.resources.home_nodes_spoken
import io.github.johnnycube.pock8s.feature.shell.resources.home_partial
import io.github.johnnycube.pock8s.feature.shell.resources.home_partial_known
import io.github.johnnycube.pock8s.feature.shell.resources.home_pinned
import io.github.johnnycube.pock8s.feature.shell.resources.home_read_only
import io.github.johnnycube.pock8s.feature.shell.resources.home_refresh
import io.github.johnnycube.pock8s.feature.shell.resources.home_refreshed
import io.github.johnnycube.pock8s.feature.shell.resources.home_refreshed_found
import io.github.johnnycube.pock8s.feature.shell.resources.home_refreshed_none
import io.github.johnnycube.pock8s.feature.shell.resources.home_refreshing
import io.github.johnnycube.pock8s.feature.shell.resources.home_review_server
import io.github.johnnycube.pock8s.feature.shell.resources.home_settings
import io.github.johnnycube.pock8s.feature.shell.resources.home_switch_cluster
import io.github.johnnycube.pock8s.feature.shell.resources.home_title
import io.github.johnnycube.pock8s.feature.shell.resources.home_writable
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.activity.ButtonProgress
import io.github.johnnycube.pock8s.ui.chips.RowAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.chips.shapedIndication
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.context.DemoMark
import io.github.johnnycube.pock8s.ui.context.TryDemo
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.environment.EnvironmentTag
import io.github.johnnycube.pock8s.ui.environment.environmentName
import io.github.johnnycube.pock8s.ui.failure.failureText
import io.github.johnnycube.pock8s.ui.failure.missingPermission
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.layout.pullByTouchOnly
import io.github.johnnycube.pock8s.ui.list.lazyKeys
import io.github.johnnycube.pock8s.ui.overlay.focusReturnsHere
import io.github.johnnycube.pock8s.ui.speech.AnnounceOn
import io.github.johnnycube.pock8s.ui.speech.keptWhileRead
import io.github.johnnycube.pock8s.ui.speech.spokenAge
import io.github.johnnycube.pock8s.ui.speech.spokenAs
import io.github.johnnycube.pock8s.ui.speech.spokenLatency
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.status.stateBeside
import io.github.johnnycube.pock8s.ui.status.statusWord
import io.github.johnnycube.pock8s.ui.text.NAME_LINES
import io.github.johnnycube.pock8s.ui.text.UntrustedParts
import io.github.johnnycube.pock8s.ui.text.UntrustedString
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.foldButton
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.EarlierContent
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.time.formatAge
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

object HomeTags {
    const val IMPORT = "home-import"
    const val ADD = "home-add-cluster"
    const val MANAGE = "home-manage-clusters"
    const val SETTINGS = "home-settings"
    const val LIST = "home-list"
    const val REFRESH = "home-refresh"
    const val SHOW_ALL = "home-attention-show-all"
    const val ATTENTION_STATE = "home-attention-state"
    fun cluster(code: String): String = "home-cluster-$code"
    fun check(code: String): String = "home-check-$code"
    fun resolve(code: String): String = "home-resolve-$code"
    fun health(code: String): String = "home-health-$code"

    /** One for each row of the [feed], by its object: another one may take its place while the object is open. */
    fun attention(feed: List<FeedRow>): List<String> = lazyKeys("home-attention", feed.map { "${it.item.cluster.value}:${it.item.ref}" })
}

/**
 * Home across clusters (spec, "Home across clusters"): "Needs attention", one feed of every cluster's problems, then
 * one row per cluster with its health, version, nodes, latency and the age of what is shown.
 *
 * Compact windows show two-line feed rows and cluster rows that stack their facts; wider windows use the width for
 * columns rather than bigger rows. A pull or the Refresh button asks every cluster, a row's own button asks that
 * cluster; nothing here asks by itself. A failure only the user resolves shows its action on the row and opens its
 * screen on a tap, never by itself. Without [home] (no ViewModel, as in the shell's own previews) the rows show the
 * configuration only.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    clusters: List<ClusterRow>,
    ready: Boolean,
    onIntent: (ShellIntent) -> Unit,
    modifier: Modifier = Modifier,
    home: HomeState = HomeState(),
    onHomeIntent: (HomeIntent) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
) {
    if (ready && clusters.isEmpty()) {
        EmptyHome(home.demoFailed, onIntent, { onHomeIntent(HomeIntent.TryDemo) }, modifier)
        return
    }
    val wide = LocalLayoutClass.current != LayoutClass.COMPACT
    val pull = rememberPullToRefreshState()
    val refresh = { onHomeIntent(HomeIntent.Refresh) }
    val tableNeeds = tableNeeds()
    BoxWithConstraints(modifier.fillMaxSize().pullToRefresh(isRefreshing = false, state = pull, onRefresh = refresh)) {
        val table = LocalLayoutClass.current == LayoutClass.EXPANDED && maxWidth >= tableNeeds
        // Where the text is too large for the columns, the facts stand under the name as on a medium window.
        val layout = if (wide && !table) LayoutClass.MEDIUM else LocalLayoutClass.current
        LazyColumn(
            Modifier.fillMaxSize().pullByTouchOnly().testTag(HomeTags.LIST),
            state = listState,
            contentPadding = PaddingValues(bottom = listEndRoom(least = 16.dp)),
        ) {
            attention(clusters, home, wide, onIntent, onHomeIntent, refresh)
            item(key = "title") { TitleRow(onIntent) }
            if (table) item(key = "header") { HeaderRow() }
            items(clusters, key = { it.badge.id.value }) { row ->
                val health = ClusterHealth.of(home.clusters[row.badge.id])
                ClusterLine(row, health, row.badge.id in home.pinned, layout, home.now, onIntent, onHomeIntent)
                HorizontalDivider(color = Pock8sTheme.colors.line, modifier = Modifier.padding(start = 20.dp))
            }
        }
        ActivityBar(home.refreshing, stringResource(Res.string.home_refreshing), Modifier.align(Alignment.TopStart), announced = false)
        RefreshAnnouncement(home, clusters.size)
        // The pull only shows how far it is; the wait itself is the bar's and the rows' (spec, "Loading and waiting").
        PullToRefreshDefaults.Indicator(state = pull, isRefreshing = false, modifier = Modifier.align(Alignment.TopCenter))
    }
}

/**
 * Says that a refresh the user asked for started, and what it found. Home's own check when it opens says nothing: it would
 * be said each time the user comes back to Home.
 */
@Composable
private fun RefreshAnnouncement(home: HomeState, clusters: Int) {
    val running = home.asked && home.refreshing
    val count = home.feed.size
    val found = if (count == 0) {
        stringResource(Res.string.home_refreshed_none)
    } else {
        pluralStringResource(Res.plurals.home_refreshed_found, count, count)
    }
    AnnounceOn(
        running,
        if (running) {
            stringResource(Res.string.home_refreshing)
        } else {
            pluralStringResource(Res.plurals.home_refreshed, clusters, home.answered, clusters, found)
        },
    )
}

private fun LazyListScope.attention(
    clusters: List<ClusterRow>,
    home: HomeState,
    wide: Boolean,
    onIntent: (ShellIntent) -> Unit,
    onHomeIntent: (HomeIntent) -> Unit,
    refresh: () -> Unit,
) {
    val feed = home.feed
    item(key = "attention-title") { AttentionTitle(feed.size, refresh) }
    if (feed.isEmpty()) {
        item(key = "attention-state") { AttentionState(home) }
    } else {
        val shown = if (home.feedExpanded) feed else feed.take(FEED_COLLAPSED_ROWS)
        val codes = clusters.associate { it.badge.id to it.badge }
        val tags = HomeTags.attention(shown)
        items(shown.size, key = { index -> tags[index] }) { index ->
            val row = shown[index]
            FeedLine(
                row,
                codes[row.item.cluster],
                wide,
                home.now,
                keptWhileRead(tags[index], home.now, subject = row),
                Modifier.focusReturnsHere(tags[index]).testTag(tags[index]),
            ) {
                onIntent(ShellIntent.OpenObject(row.item.cluster, row.item.ref))
            }
        }
        if (feed.size > FEED_COLLAPSED_ROWS) {
            item(key = "attention-more") {
                val open = home.feedExpanded
                val toggle = { onHomeIntent(HomeIntent.ShowAll(!open)) }
                val name = if (open) {
                    stringResource(Res.string.home_attention_show_fewer_of)
                } else {
                    stringResource(Res.string.home_attention_show_all_of, feed.size)
                }
                TextAction(
                    onClick = toggle,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .heightIn(min = Dimensions.MinTouchTarget)
                        .testTag(HomeTags.SHOW_ALL)
                        .foldButton(name, open, toggle),
                ) {
                    val words = if (open) {
                        stringResource(Res.string.home_attention_show_fewer)
                    } else {
                        stringResource(Res.string.home_attention_show_all, feed.size)
                    }
                    // The button's name begins with these words.
                    Text(words, Modifier.clearAndSetSemantics {})
                }
            }
        }
    }
    item(key = "attention-end") { Spacer(Modifier.size(8.dp)) }
}

@Composable
private fun AttentionTitle(count: Int, onRefresh: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (count == 0) stringResource(Res.string.home_attention) else stringResource(Res.string.home_attention_count, count),
            style = MaterialTheme.typography.titleMedium,
            // The first heading of the screen: a reader that opened at the clusters below it passed it by.
            modifier = Modifier.weight(1f).screenTitle(),
        )
        IconButton(onClick = onRefresh, modifier = Modifier.testTag(HomeTags.REFRESH)) {
            Icon(Pock8sIcons.Refresh, contentDescription = stringResource(Res.string.home_refresh), modifier = Modifier.size(iconIn(20.dp)))
        }
    }
}

/** The feed is empty: say why, so an empty feed never stands for "nothing was checked". */
@Composable
private fun AttentionState(home: HomeState) {
    val colors = Pock8sTheme.colors
    val remembered = home.clusters.values.any { it.summary == null && (it.known?.let { k -> k.failed + k.warnings > 0 } == true) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) {}
            .testTag(HomeTags.ATTENTION_STATE),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val answered = home.answered
        when {
            answered > 0 && !remembered -> {
                StatusGlyph(HealthState.HEALTHY)
                Text(
                    pluralStringResource(Res.plurals.home_attention_none, answered, answered),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            remembered -> Text(
                stringResource(Res.string.home_attention_remembered),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted,
            )
            else -> Text(
                stringResource(Res.string.home_attention_not_checked),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted,
            )
        }
    }
}

/**
 * One object that needs attention: glyph and reason (never colour alone), the object, its namespace and cluster, and
 * since when. A row of a cluster that did not answer the latest check is in muted ink and says as of when it is known.
 * [heard] is the time a screen reader's words are of ([keptWhileRead]).
 */
@Composable
private fun FeedLine(
    row: FeedRow,
    badge: ClusterBadge?,
    wide: Boolean,
    now: Instant,
    heard: Instant,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val item = row.item
    val state = item.verdict.state
    val word = statusWord(state)
    val asOf = if (row.stale) stringResource(Res.string.home_attention_as_of, formatAge(row.checkedAt, now)) else null
    val spokenAsOf = if (row.stale) stringResource(Res.string.home_attention_as_of, spokenAge(row.checkedAt, heard)) else null
    val since = item.since?.let { formatAge(it, now) }
    val spokenSince = item.since?.let { stringResource(Res.string.home_attention_since, spokenAge(it, heard)) }
    val reason = item.verdict.reason ?: word
    EarlierContent(row.stale) {
        val muted = Pock8sTheme.colors.textMuted
        Row(
            modifier
                .fillMaxWidth()
                .heightIn(min = if (wide) 48.dp else 56.dp)
                .semantics(mergeDescendants = true) { stateBeside(reason, word)?.let { stateDescription = it } }
                .clickable(role = Role.Button, onClickLabel = stringResource(Res.string.home_attention_open), onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatusGlyph(state)
            if (wide) {
                ClusterCode(badge, Modifier.width(72.dp))
                UntrustedText(item.ref.label, style = Pock8sTheme.type.code, modifier = Modifier.weight(1.6f))
                UntrustedText(
                    item.ref.namespace.orEmpty(),
                    style = Pock8sTheme.type.monoSmall,
                    color = muted,
                    modifier = Modifier.weight(1f),
                )
                UntrustedText(reason, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.2f))
                Text(
                    listOfNotNull(since, asOf).joinToString(" · "),
                    Modifier.weight(0.7f).spokenAs(listOfNotNull(spokenSince, spokenAsOf).joinToString(", ")),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                    maxLines = 2,
                )
            } else {
                // A line of large text holds too little to tell two objects apart, so there everything wraps.
                val large = largeFont()
                Column(Modifier.weight(1f)) {
                    UntrustedText(item.ref.label, style = Pock8sTheme.type.code, maxLines = if (large) NAME_LINES else 1)
                    val small = MaterialTheme.typography.bodySmall
                    if (large) {
                        UntrustedText(reason, style = small, maxLines = 2)
                        item.ref.namespace?.let { UntrustedText(it, style = small, color = muted, maxLines = 2) }
                        since?.let { Text(it, Modifier.spokenAs(spokenSince), style = small, color = muted) }
                        ClusterCode(badge)
                    } else {
                        ReasonAndSince(reason, listOfNotNull(item.ref.namespace, since), listOfNotNull(item.ref.namespace, spokenSince))
                    }
                    // On a line of its own: at the end of the one above, the age of old news was what got cut.
                    if (asOf != null) {
                        Text(
                            asOf,
                            Modifier.spokenAs(spokenAsOf),
                            style = MaterialTheme.typography.bodySmall,
                            color = muted,
                        )
                    }
                }
                if (!large) ClusterCode(badge)
            }
        }
    }
}

/** The [reason], then the [tail], its namespace and age: the state is cut at its end at most, the age not at all. */
@Composable
private fun ReasonAndSince(reason: String, tail: List<String>, spokenTail: List<String>) {
    val small = MaterialTheme.typography.bodySmall
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        UntrustedText(reason, style = small, modifier = Modifier.weight(1f, fill = false), overflow = TextOverflow.Ellipsis)
        if (tail.isNotEmpty()) {
            UntrustedParts(
                tail,
                prefix = "· ",
                spoken = spokenTail.joinToString(", "),
                style = small,
                color = Pock8sTheme.colors.textMuted,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
private fun ClusterCode(badge: ClusterBadge?, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (badge != null) {
            EnvironmentSwatch(badge.environment, size = 10.dp.scaledLikeText())
            Text(badge.code, style = Pock8sTheme.type.monoSmall)
        }
    }
}

@Composable
private fun TitleRow(onIntent: (ShellIntent) -> Unit) {
    // A flow, not a row: with large text the actions move under the title instead of squeezing it letter by letter.
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(Res.string.home_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        // A flow as well: at twice the font on a narrow phone, Add moves to the next line as a whole button. The gear
        // stays first, on Manage's line, so it is in the same place at every width and font size.
        FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
            SettingsGear(onClick = { onIntent(ShellIntent.Navigate(Route.Settings)) })
            TextAction(
                onClick = { onIntent(ShellIntent.Navigate(Route.Clusters)) },
                modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).focusReturnsHere(HomeTags.MANAGE).testTag(HomeTags.MANAGE),
            ) { Text(stringResource(Res.string.home_manage)) }
            TextAction(
                onClick = { onIntent(ShellIntent.Navigate(Route.ImportCluster)) },
                modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).focusReturnsHere(HomeTags.ADD).testTag(HomeTags.ADD),
            ) {
                Icon(Pock8sIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp.scaledLikeText()))
                Text(stringResource(Res.string.home_add_cluster), modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

/**
 * The app's settings from Home, with clusters and without, at every width; the rail keeps its own button. A 48 dp
 * target named "Settings", in [tint] (the ink of the actions beside it in the title row).
 */
@Composable
private fun SettingsGear(onClick: () -> Unit, tint: Color = Pock8sTheme.colors.text) {
    val label = stringResource(Res.string.home_settings)
    Box(
        Modifier
            .size(Dimensions.MinTouchTarget)
            .clip(CircleShape)
            .focusReturnsHere(HomeTags.SETTINGS)
            .clickable(interactionSource = null, indication = shapedIndication(CircleShape), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag(HomeTags.SETTINGS),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Pock8sIcons.Settings, contentDescription = null, tint = tint, modifier = Modifier.size(iconIn(22.dp)))
    }
}

/** The icon of a button, [size] at the normal font size: it grows with the text as far as the button has room ([IconAction]). */
@Composable
@ReadOnlyComposable
private fun iconIn(size: Dp): Dp = minOf(size.scaledLikeText(), Dimensions.MinTouchTarget - 8.dp)

/** Column weights of the cluster table, shared by the header and the rows so they line up. */
private object Columns {
    const val CLUSTER = 2.1f
    const val HEALTH = 1.9f
    const val ENVIRONMENT = 1f
    const val VERSION = 1f
    const val NODES = 0.6f
    const val LATENCY = 0.6f
    const val CHECKED = 0.7f
    const val ACCESS = 0.9f
    val ACTION = 132.dp
    val EDGE = 20.dp
    val GAP = 12.dp

    /** The weights of all columns; the button's has a width of its own. */
    const val ALL = CLUSTER + HEALTH + ENVIRONMENT + VERSION + NODES + LATENCY + CHECKED + ACCESS
    const val GAPS = 8
}

/**
 * The least width at which every heading and every word the table always has stands whole in its column, at the font size of now.
 * Below it the words broke letter by letter ("Produ/ction"), so there the clusters are stacked rows. A name may still wrap.
 */
@Composable
private fun tableNeeds(): Dp {
    val measurer = rememberTextMeasurer()
    val heading = MaterialTheme.typography.labelMedium
    val fact = Pock8sTheme.type.monoSmall
    val access = MaterialTheme.typography.bodySmall
    val mark = 22.dp.scaledLikeText()
    // The text, its style, its column and what stands before it.
    val words = listOf(
        TableWord(stringResource(Res.string.home_column_environment), heading, Columns.ENVIRONMENT),
        TableWord(stringResource(Res.string.home_column_version), heading, Columns.VERSION),
        TableWord(stringResource(Res.string.home_column_nodes), heading, Columns.NODES),
        TableWord(stringResource(Res.string.home_column_latency), heading, Columns.LATENCY),
        TableWord(stringResource(Res.string.home_column_checked), heading, Columns.CHECKED),
        TableWord(stringResource(Res.string.home_column_access), heading, Columns.ACCESS),
        TableWord(environmentName(Environment.PRODUCTION), heading, Columns.ENVIRONMENT, mark),
        TableWord(stringResource(Res.string.home_writable), access, Columns.ACCESS, mark),
        TableWord("v1.36.1", fact, Columns.VERSION),
        TableWord("10/10", fact, Columns.NODES),
        TableWord(stringResource(Res.string.home_latency, 240), fact, Columns.LATENCY),
        TableWord(stringResource(Res.string.home_checked_ago, "14m"), fact, Columns.CHECKED),
    )
    val density = LocalDensity.current
    return remember(words, density, measurer) {
        val perWeight = words.maxOf { word ->
            val text = with(density) { measurer.measure(word.text, word.style, softWrap = false, maxLines = 1).size.width.toDp() }
            (text + word.before) / word.weight
        }
        perWeight * Columns.ALL + Columns.ACTION + Columns.GAP * Columns.GAPS + Columns.EDGE * 2
    }
}

private data class TableWord(val text: String, val style: TextStyle, val weight: Float, val before: Dp = 0.dp)

/** The column titles of the cluster table of expanded windows. */
@Composable
private fun HeaderRow() {
    val style = MaterialTheme.typography.labelMedium
    val colour = Pock8sTheme.colors.textMuted
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        @Composable
        fun RowScope.Header(text: String, weight: Float) =
            Text(text, style = style, color = colour, maxLines = 1, modifier = Modifier.weight(weight))
        Header(stringResource(Res.string.home_column_cluster), Columns.CLUSTER)
        Header(stringResource(Res.string.home_column_health), Columns.HEALTH)
        Header(stringResource(Res.string.home_column_environment), Columns.ENVIRONMENT)
        Header(stringResource(Res.string.home_column_version), Columns.VERSION)
        Header(stringResource(Res.string.home_column_nodes), Columns.NODES)
        Header(stringResource(Res.string.home_column_latency), Columns.LATENCY)
        Header(stringResource(Res.string.home_column_checked), Columns.CHECKED)
        Header(stringResource(Res.string.home_column_access), Columns.ACCESS)
        Spacer(Modifier.width(Columns.ACTION))
    }
}

/**
 * One cluster. Expanded windows show it as a row of the cluster table; compact and medium windows stack the facts
 * under the name, on two lines where a phone has no room for one.
 */
@Composable
private fun ClusterLine(
    row: ClusterRow,
    health: ClusterHealth,
    pinned: Boolean,
    layout: LayoutClass,
    now: Instant,
    onIntent: (ShellIntent) -> Unit,
    onHomeIntent: (HomeIntent) -> Unit,
) {
    val colors = Pock8sTheme.colors
    val badge = row.badge
    val table = layout == LayoutClass.EXPANDED
    val compact = layout == LayoutClass.COMPACT
    val asked = rememberAskedCheck(health.checking)
    val check = {
        asked.ask()
        onHomeIntent(HomeIntent.Check(badge.id))
    }
    // On a phone with large text the swatch and the code stand above the name, which then has the row's width: beside
    // them, a name and a version at twice the font size had a few characters a line and broke inside words.
    val stacked = compact && LocalDensity.current.fontScale >= STACKED_FONT_SCALE
    val raw = healthWord(health.word)
    // A failure's words may be the server's: a screen reader hears them as they are drawn, escaped and cut.
    val word = remember(raw) { UntrustedString.of(raw).visibleText }
    val heard = keptWhileRead(HomeTags.cluster(badge.code), now, subject = health)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag(HomeTags.cluster(badge.code))
            .focusReturnsHere(HomeTags.cluster(badge.code))
            // Its health is no state description: the row's own text says it already (HealthLine).
            .semantics(mergeDescendants = true) { if (row.active) selected = true }
            .clickable(role = Role.Button, onClickLabel = stringResource(Res.string.home_switch_cluster)) {
                onIntent(ShellIntent.SelectCluster(badge.id))
            }
            .padding(start = 20.dp, end = if (compact) 8.dp else 20.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.weight(if (table) Columns.CLUSTER else 1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // The table has the environment's name in a column of its own.
            if (!stacked) CodeMark(badge, named = !table)
            Column(Modifier.weight(1f)) {
                if (stacked) {
                    // The star and Active go beside the code, so the name has the whole line.
                    CodeMark(badge) { Marks(badge.demo, pinned, row.active) }
                    UntrustedText(badge.name, style = MaterialTheme.typography.titleMedium)
                } else {
                    NameLine(badge, pinned, row.active)
                }
                // The demo has no server, so its row names none.
                if (!badge.demo && (table || health.word == HealthWord.NotChecked)) {
                    UntrustedText(row.server, style = Pock8sTheme.type.monoSmall, color = colors.textMuted)
                }
                if (!table) {
                    val lines = when {
                        stacked -> 4
                        compact || largeFont() -> 3
                        else -> 1
                    }
                    HealthLine(health, now, heard, maxLines = lines, modifier = Modifier.testTag(HomeTags.health(badge.code)))
                    if (stacked) AccessWords(badge)
                    Facts(health, now, heard)?.let { (facts, spoken) ->
                        UntrustedText(
                            facts,
                            spoken = spoken,
                            style = Pock8sTheme.type.monoSmall,
                            color = colors.textMuted,
                            maxLines = when {
                                stacked -> 4
                                compact || largeFont() -> 3
                                else -> 1
                            },
                            breakAtSpacesOnly = true,
                        )
                    }
                    PartialLine(health)
                    Resolve(health, badge.code, badge.id, onIntent)
                }
            }
        }
        if (table) {
            Column(Modifier.weight(Columns.HEALTH)) {
                HealthLine(health, now, heard, maxLines = 2, modifier = Modifier.testTag(HomeTags.health(badge.code)))
                PartialLine(health)
            }
            Row(Modifier.weight(Columns.ENVIRONMENT)) { EnvironmentTag(badge.environment, ownStop = false) }
            Cell(health.numbers?.serverVersion, Columns.VERSION, health.stale)
            Cell(
                health.numbers?.nodes?.let { "${it.ready}/${it.total}" },
                Columns.NODES,
                health.stale,
                spoken = health.numbers?.nodes?.let { stringResource(Res.string.home_nodes_spoken, it.ready, it.total) },
            )
            Cell(
                health.latency?.let { stringResource(Res.string.home_latency, it.inWholeMilliseconds.toInt()) },
                Columns.LATENCY,
                spoken = health.latency?.let { spokenLatency(it.inWholeMilliseconds) },
            )
            Cell(
                health.checkedAt?.let { stringResource(Res.string.home_checked_ago, formatAge(it, now)) },
                Columns.CHECKED,
                spoken = health.checkedAt?.let { stringResource(Res.string.home_checked_spoken, spokenAge(it, heard)) },
            )
            Row(
                Modifier.weight(Columns.ACCESS),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) { AccessMarks(row) }
            Box(Modifier.width(Columns.ACTION), contentAlignment = Alignment.CenterEnd) {
                if (health.resolution != null) {
                    Resolve(health, badge.code, badge.id, onIntent)
                } else {
                    CheckButton(health.checking, badge, check)
                }
                CheckAnnouncement(asked, health.checking, badge.name, word)
            }
        } else {
            if (!stacked) AccessMarks(row, iconsOnly = compact)
            // A failure only the user resolves has its action under the name; asking again would fail the same way.
            Box {
                if (health.resolution == null) {
                    CheckButton(health.checking, badge, check)
                } else {
                    Spacer(Modifier.width(Dimensions.MinTouchTarget))
                }
                CheckAnnouncement(asked, health.checking, badge.name, word)
            }
        }
    }
}

/** The swatch and the code of a cluster's row. A code is never broken over lines; with large text its column grows instead. */
@Composable
private fun CodeMark(badge: ClusterBadge, named: Boolean = true, after: (@Composable () -> Unit)? = null) {
    // A flow, so the marks go under the code when they do not fit beside it.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EnvironmentSwatch(badge.environment, size = 12.dp.scaledLikeText(), named = named)
            Text(badge.code, style = Pock8sTheme.type.code, maxLines = 1, softWrap = false, modifier = Modifier.widthIn(min = 48.dp))
        }
        if (after != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { after() }
        }
    }
}

/** From this font scale on, a phone's row puts the code above the name ([CodeMark]). */
private const val STACKED_FONT_SCALE = 1.5f

/** A flow, so the word Demo, the star and Active go under a name they do not fit beside, instead of leaving it a few letters. */
@Composable
private fun NameLine(badge: ClusterBadge, pinned: Boolean, active: Boolean) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        UntrustedText(badge.name, style = MaterialTheme.typography.titleMedium)
        if (badge.demo || pinned || active) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Marks(badge.demo, pinned, active)
            }
        }
    }
}

/** The word Demo on the demo cluster, the star of a pinned cluster and the word Active. */
@Composable
private fun Marks(demo: Boolean, pinned: Boolean, active: Boolean) {
    if (demo) DemoMark()
    if (pinned) PinMark()
    if (active) {
        Text(stringResource(Res.string.home_active), style = MaterialTheme.typography.labelSmall, color = Pock8sTheme.colors.textMuted)
    }
}

@Composable
private fun RowScope.Cell(text: String?, weight: Float, stale: Boolean = false, spoken: String? = null) {
    if (text == null) {
        Spacer(Modifier.weight(weight))
    } else {
        UntrustedText(
            text,
            style = Pock8sTheme.type.monoSmall,
            color = if (stale) Pock8sTheme.colors.textMuted else Pock8sTheme.colors.text,
            modifier = Modifier.weight(weight),
            spoken = spoken,
        )
    }
}

@Composable
private fun PinMark() {
    val pinned = stringResource(Res.string.home_pinned)
    Icon(
        Pock8sIcons.StarFilled,
        contentDescription = pinned,
        tint = Pock8sTheme.colors.textMuted,
        modifier = Modifier.size(14.dp.scaledLikeText()),
    )
}

/**
 * Glyph and word; for a cluster that did not answer, how old the numbers beside it are. Part of its row for a screen
 * reader, which hears the word here and nowhere else in the row.
 */
@Composable
private fun HealthLine(health: ClusterHealth, now: Instant, heard: Instant, maxLines: Int, modifier: Modifier = Modifier) {
    val word = healthWord(health.word)
    val answeredAt = health.checkedAt?.takeIf { health.stale && (health.resolution != null || health.word.isFailure) }
    val lastAnswer = answeredAt?.let { stringResource(Res.string.home_last_answer, formatAge(it, now)) }
    val spokenAnswer = answeredAt?.let { stringResource(Res.string.home_last_answer, spokenAge(it, heard)) }
    val style = MaterialTheme.typography.bodySmall
    val firstLine = with(LocalDensity.current) { style.lineHeight.toDp() }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        // Beside the first line when large text wraps the words, not in the middle of all of them.
        Box(Modifier.height(firstLine), contentAlignment = Alignment.Center) {
            StatusGlyph(health.state, size = 14.dp)
        }
        UntrustedText(
            listOfNotNull(word, lastAnswer).joinToString(" · "),
            spoken = spokenAnswer?.let { "$word, $it" },
            style = style,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val HealthWord.isFailure: Boolean
    get() = when (this) {
        HealthWord.NotChecked, HealthWord.Checking, HealthWord.Healthy, HealthWord.NothingFound, is HealthWord.Problems -> false
        else -> true
    }

@Composable
private fun healthWord(word: HealthWord): String = when (word) {
    HealthWord.NotChecked -> stringResource(Res.string.home_health_not_checked)
    HealthWord.Checking -> stringResource(Res.string.home_health_checking)
    HealthWord.Healthy -> stringResource(Res.string.home_health_healthy)
    HealthWord.NothingFound -> stringResource(Res.string.home_health_nothing_found)
    is HealthWord.Problems -> listOfNotNull(
        word.failed.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.home_health_failed, it, it) },
        word.warnings.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.home_health_warnings, it, it) },
        word.progressing.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.home_health_progressing, it, it) },
    ).joinToString(" · ")
    HealthWord.Unreachable -> stringResource(Res.string.home_health_unreachable)
    HealthWord.TimedOut -> stringResource(Res.string.home_health_timed_out)
    HealthWord.LoginNeeded -> stringResource(Res.string.home_health_login)
    HealthWord.ConfirmationNeeded -> stringResource(Res.string.home_health_confirm)
    HealthWord.CredentialMissing -> stringResource(Res.string.home_health_credential_missing)
    HealthWord.CertificateChanged -> stringResource(Res.string.home_health_ca_changed)
    HealthWord.CertificateUntrusted -> stringResource(Res.string.home_health_untrusted)
    HealthWord.NotTrustedYet -> stringResource(Res.string.home_health_not_trusted_yet)
    HealthWord.LocalNetwork -> stringResource(Res.string.home_health_local_network)
    HealthWord.NoAccess -> stringResource(Res.string.home_health_no_access)
    HealthWord.ListsNotRead -> stringResource(Res.string.home_health_lists_not_read)
    is HealthWord.Failed -> failureText(word.failure)
}

/** Version, nodes ready, latency and the age of the numbers, on one line of a compact row, as drawn and as spoken. */
@Composable
private fun Facts(health: ClusterHealth, now: Instant, heard: Instant): Pair<String, String>? {
    val numbers = health.numbers ?: return null
    val drawn = listOfNotNull(
        numbers.serverVersion,
        numbers.nodes?.let { stringResource(Res.string.home_nodes, it.ready, it.total) },
        health.latency?.let { stringResource(Res.string.home_latency, it.inWholeMilliseconds.toInt()) },
        stringResource(Res.string.home_checked_ago, formatAge(numbers.checkedAt, now)),
    ).joinToString(" · ")
    val spoken = listOfNotNull(
        numbers.serverVersion,
        numbers.nodes?.let { stringResource(Res.string.home_nodes_spoken, it.ready, it.total) },
        health.latency?.let { spokenLatency(it.inWholeMilliseconds) },
        stringResource(Res.string.home_checked_spoken, spokenAge(numbers.checkedAt, heard)),
    ).joinToString(", ")
    return drawn to spoken
}

/** What a partial summary could not read, so a smaller number is never taken for the whole cluster. */
@Composable
private fun PartialLine(health: ClusterHealth) {
    if (!health.partial) return
    val text = if (health.gaps.isEmpty()) {
        stringResource(Res.string.home_partial_known)
    } else {
        stringResource(Res.string.home_partial, health.gaps.map { gapText(it) }.distinct().joinToString(", "))
    }
    UntrustedText(text, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.textMuted, maxLines = 3)
}

@Composable
private fun gapText(gap: SummaryGap): String {
    // The plural of the API resource, as kubectl names it: nodes, pods, deployments, statefulsets, daemonsets.
    val resource = gap.kind.likelyPlural
    return when (gap) {
        is SummaryGap.Forbidden -> stringResource(Res.string.home_gap_forbidden, gap.failure.missingPermission())
        is SummaryGap.NamespaceOnly -> stringResource(Res.string.home_gap_namespace_only, resource, gap.namespace)
        is SummaryGap.Truncated -> {
            val page = gap.total?.let { stringResource(Res.string.home_gap_truncated, resource, gap.checked, it.toString()) }
                ?: stringResource(Res.string.home_gap_truncated_unknown, resource, gap.checked)
            if (gap.notRunning > 0) stringResource(Res.string.home_gap_not_running, page, gap.notRunning) else page
        }
        is SummaryGap.Failed -> stringResource(Res.string.home_gap_failed, resource)
    }
}

/** The one action that helps a failure only the user resolves. A tap opens its screen; Home never does by itself. */
@Composable
private fun Resolve(
    health: ClusterHealth,
    code: String,
    cluster: ClusterId,
    onIntent: (ShellIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val (label, route) = when (health.resolution) {
        FailureResolution.LOGIN -> stringResource(Res.string.home_log_in) to Route.ClusterLogin(cluster)
        FailureResolution.SERVER_TRUST -> stringResource(Res.string.home_review_server) to Route.ServerTrust(cluster)
        FailureResolution.CONFIRM_IDENTITY -> stringResource(Res.string.home_confirm_identity) to Route.ConfirmIdentity(cluster)
        FailureResolution.ADD_CREDENTIAL -> stringResource(Res.string.home_add_credential) to Route.ClusterCredential(cluster)
        FailureResolution.LOCAL_NETWORK, null -> return
    }
    RowAction(
        onClick = { onIntent(ShellIntent.Navigate(route)) },
        modifier = modifier.testTag(HomeTags.resolve(code)),
    ) { Text(label) }
}

@Composable
private fun CheckButton(checking: Boolean, badge: ClusterBadge, onClick: () -> Unit) {
    val description = stringResource(Res.string.home_check, UntrustedString.of(badge.name).visibleText)
    IconButton(
        onClick = { if (!checking) onClick() },
        modifier = Modifier.testTag(HomeTags.check(badge.code)).semantics { contentDescription = description },
    ) {
        ButtonProgress(busy = checking) {
            Icon(
                Pock8sIcons.Refresh,
                contentDescription = null,
                tint = Pock8sTheme.colors.textMuted,
                modifier = Modifier.size(iconIn(18.dp)),
            )
        }
    }
}

/** A check the user started with a row's own button, from the tap until its result was said. */
private class AskedCheck {
    var asked by mutableStateOf(false)

    /** True once the check ran, so what the row said before the tap is not taken for its result. */
    var ran by mutableStateOf(false)

    fun ask() {
        asked = true
        ran = false
    }
}

@Composable
private fun rememberAskedCheck(checking: Boolean): AskedCheck {
    val check = remember { AskedCheck() }
    LaunchedEffect(check.asked, checking) {
        if (!check.asked) return@LaunchedEffect
        if (checking) {
            check.ran = true
        } else {
            delay(SAID_MILLIS)
            check.asked = false
        }
    }
    return check
}

/**
 * Says the result of a check the user asked for, once: the button has the focus and the result is in the row, where a screen
 * reader does not look by itself. A node of its own, because a live row would also say every tick of its ages.
 */
@Composable
private fun CheckAnnouncement(check: AskedCheck, checking: Boolean, name: String, word: String) {
    if (!check.asked) return
    val said = if (check.ran && !checking) word else stringResource(Res.string.home_health_checking)
    val text = stringResource(Res.string.home_check_result, UntrustedString.of(name).visibleText, said)
    Box(
        Modifier.size(1.dp).semantics(mergeDescendants = true) {
            liveRegion = LiveRegionMode.Polite
            contentDescription = text
        },
    )
}

/** How long the result stays for a screen reader to take it up. */
private const val SAID_MILLIS = 5_000L

/**
 * In place of [AccessMarks] on a phone with large text: marks at the row's end would take its text the width, and a lock says
 * less than its word. A cluster that is writable and whose TLS is verified has no such line.
 */
@Composable
private fun AccessWords(badge: ClusterBadge) {
    val colors = Pock8sTheme.colors
    if (badge.readOnly) AccessWord(Pock8sIcons.Lock, colors.textMuted, stringResource(Res.string.home_read_only))
    if (badge.insecure) AccessWord(Pock8sIcons.Insecure, colors.status(HealthState.WARNING), stringResource(Res.string.home_insecure))
}

@Composable
private fun AccessWord(icon: ImageVector, tint: Color, word: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp.scaledLikeText()))
        Text(word, style = MaterialTheme.typography.bodySmall)
    }
}

/** [iconsOnly], on a phone, without the words: the marks are named for a screen reader. */
@Composable
private fun AccessMarks(row: ClusterRow, iconsOnly: Boolean = false) {
    val colors = Pock8sTheme.colors
    val readOnly = stringResource(Res.string.home_read_only)
    val insecure = stringResource(Res.string.home_insecure)
    val size = 16.dp.scaledLikeText()
    Icon(
        if (row.badge.readOnly) Pock8sIcons.Lock else Pock8sIcons.LockOpen,
        contentDescription = if (iconsOnly && row.badge.readOnly) readOnly else null,
        tint = colors.textMuted,
        modifier = Modifier.size(size),
    )
    if (!iconsOnly) {
        Text(
            if (row.badge.readOnly) readOnly else stringResource(Res.string.home_writable),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    if (row.badge.insecure) {
        Icon(
            Pock8sIcons.Insecure,
            contentDescription = insecure,
            tint = colors.status(HealthState.WARNING),
            modifier = Modifier.size(size),
        )
    }
}

@Composable
private fun EmptyHome(demoFailed: Boolean, onIntent: (ShellIntent) -> Unit, onDemo: () -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxSize()) {
        // Settings before the first cluster: a new user chooses the theme and the lock time here. A strip of its own
        // above the content, so the button never sits beside or over Import, in the text colour of the rail's button
        // rather than the accent, which stays Import's.
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp), horizontalArrangement = Arrangement.End) {
            SettingsGear(onClick = { onIntent(ShellIntent.Navigate(Route.Settings)) }, tint = Pock8sTheme.colors.text)
        }
        EmptyHomeContent(demoFailed, onIntent, onDemo, Modifier.weight(1f))
    }
}

@Composable
private fun EmptyHomeContent(demoFailed: Boolean, onIntent: (ShellIntent) -> Unit, onDemo: () -> Unit, modifier: Modifier) {
    // In the middle, and scrolling where large text or a low window leaves too little room for both buttons.
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp)
                .widthIn(max = Dimensions.ProseMaxWidth),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Pock8sIcons.Cluster,
                contentDescription = null,
                tint = Pock8sTheme.colors.textMuted,
                modifier = Modifier.size(32.dp.scaledLikeText()),
            )
            Text(
                stringResource(Res.string.home_empty_title),
                style = MaterialTheme.typography.headlineSmall,
                // Where the focus goes when the last cluster was removed.
                modifier = Modifier.screenTitle(),
            )
            Text(
                stringResource(Res.string.home_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = Pock8sTheme.colors.textMuted,
            )
            Spacer(Modifier.size(4.dp))
            Button(
                onClick = { onIntent(ShellIntent.Navigate(Route.ImportCluster)) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Pock8sTheme.colors.accent,
                    contentColor = Pock8sTheme.colors.onAccent,
                ),
                modifier = Modifier.heightIn(min = Dimensions.MinTouchTarget).testTag(HomeTags.IMPORT),
            ) {
                Icon(Pock8sIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp.scaledLikeText()))
                Text(stringResource(Res.string.home_import), modifier = Modifier.padding(start = 8.dp))
            }
            TryDemo(demoFailed, onDemo, explained = true)
        }
    }
}
