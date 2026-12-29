package io.github.johnnycube.pock8s.feature.access

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.rbac.AccessRow
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.access.generated.Res
import io.github.johnnycube.pock8s.feature.access.generated.column_names
import io.github.johnnycube.pock8s.feature.access.generated.column_resources
import io.github.johnnycube.pock8s.feature.access.generated.column_urls
import io.github.johnnycube.pock8s.feature.access.generated.column_verbs
import io.github.johnnycube.pock8s.feature.access.generated.empty
import io.github.johnnycube.pock8s.feature.access.generated.failed_title
import io.github.johnnycube.pock8s.feature.access.generated.groups
import io.github.johnnycube.pock8s.feature.access.generated.groups_of
import io.github.johnnycube.pock8s.feature.access.generated.identity_unknown
import io.github.johnnycube.pock8s.feature.access.generated.incomplete_body
import io.github.johnnycube.pock8s.feature.access.generated.incomplete_reason
import io.github.johnnycube.pock8s.feature.access.generated.incomplete_reason_of
import io.github.johnnycube.pock8s.feature.access.generated.incomplete_title
import io.github.johnnycube.pock8s.feature.access.generated.loading
import io.github.johnnycube.pock8s.feature.access.generated.refresh
import io.github.johnnycube.pock8s.feature.access.generated.rest_denied
import io.github.johnnycube.pock8s.feature.access.generated.rest_unknown
import io.github.johnnycube.pock8s.feature.access.generated.row_name
import io.github.johnnycube.pock8s.feature.access.generated.row_url
import io.github.johnnycube.pock8s.feature.access.generated.rules
import io.github.johnnycube.pock8s.feature.access.generated.signed_in_as
import io.github.johnnycube.pock8s.feature.access.generated.title
import io.github.johnnycube.pock8s.ui.access.CopyCheckLabel
import io.github.johnnycube.pock8s.ui.activity.ActivityBar
import io.github.johnnycube.pock8s.ui.activity.ButtonProgress
import io.github.johnnycube.pock8s.ui.activity.StaleContent
import io.github.johnnycube.pock8s.ui.activity.keptWhileBusy
import io.github.johnnycube.pock8s.ui.activity.outlineKeptWhileBusy
import io.github.johnnycube.pock8s.ui.activity.rememberActivityShown
import io.github.johnnycube.pock8s.ui.activity.rememberRetryHold
import io.github.johnnycube.pock8s.ui.failure.FailureAction
import io.github.johnnycube.pock8s.ui.failure.failureAdvice
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.layout.listEndRoom
import io.github.johnnycube.pock8s.ui.status.StatusBadge
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.status.stateBeside
import io.github.johnnycube.pock8s.ui.status.statusWord
import io.github.johnnycube.pock8s.ui.text.ExpandableUntrustedText
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

const val ACCESS_LIST_TAG = "access-list"
internal const val ACCESS_INCOMPLETE_TAG = "access-incomplete"
internal const val ACCESS_REFRESH_TAG = "access-refresh"

internal fun accessRowTag(index: Int): String = "access-row:$index"

/** Cap for the server's reason of an incomplete review and for failure texts. */
internal const val MESSAGE_LENGTH: Int = 4096

/** A user or a group name; long enough for a service account or an OIDC subject, short enough for the header. */
private const val NAME_LENGTH: Int = 256

/**
 * Where a name without spaces may wrap: between the labels of an API group, the parts of a path, a service account
 * or an e-mail address, so that no word is cut in its middle while there is a better place.
 */
private const val NAME_BREAKS: String = "./:@"

/**
 * My Access: what the credential may do in one namespace of one cluster, line for line what `kubectl auth can-i --list`
 * prints. Stateless: [state] in, [onIntent] out.
 *
 * Compact and medium windows show two-line rows (the resource or URL, then its verbs); expanded windows kubectl's
 * four columns. Resources, names, URLs, verbs, the user and the groups are the server's text and drawn as untrusted.
 */
@Composable
fun AccessScreen(
    state: AccessScreenState,
    onIntent: (AccessIntent) -> Unit,
    modifier: Modifier = Modifier,
    onCopy: (String) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
) {
    val layout = LocalLayoutClass.current
    val horizontal = if (layout == LayoutClass.COMPACT) 16.dp else 24.dp
    val table = layout == LayoutClass.EXPANDED
    val loading = state.loading
    val shown = rememberActivityShown(loading)
    val description = stringResource(Res.string.loading, state.namespace)
    // A failure keeps its place while its Retry runs, with the button busy, instead of blinking through blank.
    val retryHold = rememberRetryHold<AccessPhase.Failed>(loading = loading)
    val held = retryHold.heldWhile(loading)
    val retry: () -> Unit = {
        (state.phase as? AccessPhase.Failed)?.let(retryHold::hold)
        onIntent(AccessIntent.Retry)
    }
    val resolve: () -> Unit = { onIntent(AccessIntent.Resolve) }
    Column(modifier.fillMaxSize()) {
        Header(state, onIntent, onCopy, horizontal, refreshing = loading && state.reviewed)
        // On the header's hairline, taking no height. Placeholders or dimmed rules below carry the description instead.
        val describedBelow = loading && held == null && shown
        // Nor does the bar say it when they are gone and it stays for the rest of its minimum time.
        ActivityBar(loading, description.takeIf { loading && !describedBelow }, shown = shown)
        HorizontalDivider(color = Pock8sTheme.colors.line)
        // One branch with or without a retry running, so Retry keeps its place and its focus.
        val failure = held?.failure ?: (state.phase as? AccessPhase.Failed)?.failure?.takeIf { state.content == AccessContent.Failed }
        when {
            failure != null -> Failure(failure, retry, resolve, retrying = held != null, horizontal)
            else -> when (state.content) {
                AccessContent.Loading -> if (shown) AccessSkeleton(table, horizontal, description)
                // A refresh dims the rules it is about to replace, after the same delay as the bar.
                AccessContent.Rules -> StaleContent(stale = loading && shown, description = description, Modifier.fillMaxSize()) {
                    Rules(state, listState, table, horizontal)
                }
                AccessContent.Failed -> Unit // drawn above
            }
        }
    }
}

@Composable
private fun Header(
    state: AccessScreenState,
    onIntent: (AccessIntent) -> Unit,
    onCopy: (String) -> Unit,
    horizontal: Dp,
    refreshing: Boolean,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val title = @Composable {
            Text(
                stringResource(Res.string.title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.screenTitle(),
            )
        }
        val place = @Composable { modifier: Modifier ->
            // Two lines before it cuts: which namespace this list is for is the one thing the header must say in full.
            UntrustedText(
                listOfNotNull(state.namespace, state.cluster).joinToString(" · "),
                modifier,
                style = MaterialTheme.typography.bodyMedium,
                color = Pock8sTheme.colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val count = @Composable {
            // The count keeps its line from the start, so the rules that arrive move nothing.
            Text(
                if (state.reviewed) pluralStringResource(Res.plurals.rules, state.rows.size, state.rows.size) else "",
                style = MaterialTheme.typography.bodySmall,
                color = Pock8sTheme.colors.textMuted,
            )
        }
        if (largeFont()) {
            // Beside the title and the count, the namespace had room for one letter.
            title()
            place(Modifier)
            count()
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                title()
                place(Modifier.weight(1f).padding(horizontal = 8.dp))
                count()
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Only over rules already shown: the first load and a Retry have their own indicators.
            // While it refreshes it stays enabled, so a keyboard focus on it is kept; a tap then does nothing.
            val enabled = state.phase == AccessPhase.Ready || refreshing
            OutlinedButton(
                onClick = { if (!refreshing) onIntent(AccessIntent.Refresh) },
                modifier = Modifier.testTag(ACCESS_REFRESH_TAG),
                enabled = enabled,
                colors = ButtonDefaults.outlinedButtonColors().keptWhileBusy(refreshing),
                border = outlineKeptWhileBusy(enabled = enabled || refreshing, busy = refreshing),
            ) { ButtonProgress(refreshing, said = false) { Text(stringResource(Res.string.refresh)) } }
            state.command?.let { command ->
                OutlinedButton(onClick = { onCopy(command) }) { CopyCheckLabel() }
            }
        }
    }
}

@Composable
private fun Rules(state: AccessScreenState, listState: LazyListState, table: Boolean, horizontal: Dp) {
    LazyColumn(
        Modifier.fillMaxSize().testTag(ACCESS_LIST_TAG),
        state = listState,
        contentPadding = PaddingValues(bottom = listEndRoom()),
    ) {
        item(key = "identity", contentType = "identity") { Identity(state, horizontal) }
        if (state.incomplete) item(key = "incomplete", contentType = "incomplete") { Incomplete(state.evaluationError, horizontal) }
        if (table && state.rows.isNotEmpty()) stickyHeader(key = "columns", contentType = "columns") { TableHeader(horizontal) }
        // Positions are the key: kubectl's order is the identity of a line, and two roles can grant equal lines.
        itemsIndexed(state.rows, key = { index, _ -> index }, contentType = { _, _ -> "rule" }) { index, row ->
            val modifier = Modifier.fillMaxWidth().testTag(accessRowTag(index)).semantics(mergeDescendants = true) {}
            if (table) TableRow(row, modifier, horizontal) else TwoLineRow(row, modifier, horizontal)
            HorizontalDivider(Modifier.padding(start = horizontal), color = Pock8sTheme.colors.line)
        }
        item(key = "rest", contentType = "rest") { Rest(state, horizontal) }
    }
}

/** Who the server says the credential is; the first thing to check when a permission is not what one expects. */
@Composable
private fun Identity(state: AccessScreenState, horizontal: Dp) {
    val muted = Pock8sTheme.colors.textMuted
    Column(Modifier.fillMaxWidth().padding(horizontal = horizontal, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val subject = state.subject
        if (subject == null) {
            Text(stringResource(Res.string.identity_unknown), style = MaterialTheme.typography.bodySmall, color = muted)
        } else {
            Text(stringResource(Res.string.signed_in_as), style = MaterialTheme.typography.labelMedium, color = muted)
            UntrustedText(
                subject.username,
                style = Pock8sTheme.type.mono,
                maxLength = NAME_LENGTH,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                softBreakAfter = NAME_BREAKS,
            )
            if (subject.groups.isNotEmpty()) {
                Text(
                    stringResource(Res.string.groups),
                    Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = muted,
                )
                ExpandableUntrustedText(
                    subject.groups.joinToString("  "),
                    collapsedLines = 2,
                    of = stringResource(Res.string.groups_of),
                    style = Pock8sTheme.type.monoSmall,
                    maxLength = MESSAGE_LENGTH,
                )
            }
        }
    }
    HorizontalDivider(color = Pock8sTheme.colors.line)
}

/** Spec, "RBAC-aware UI": an incomplete rules review shows as unknown, never as a shorter list that looks complete. */
@Composable
private fun Incomplete(reason: String?, horizontal: Dp) {
    Surface(color = Pock8sTheme.colors.raised, modifier = Modifier.fillMaxWidth().testTag(ACCESS_INCOMPLETE_TAG)) {
        Column(Modifier.padding(horizontal = horizontal, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Headline(HealthState.UNKNOWN, stringResource(Res.string.incomplete_title))
            Text(stringResource(Res.string.incomplete_body), style = MaterialTheme.typography.bodySmall)
            if (reason != null) {
                Text(
                    stringResource(Res.string.incomplete_reason),
                    style = MaterialTheme.typography.labelMedium,
                    color = Pock8sTheme.colors.textMuted,
                )
                ExpandableUntrustedText(
                    reason,
                    collapsedLines = 3,
                    of = stringResource(Res.string.incomplete_reason_of),
                    style = Pock8sTheme.type.monoSmall,
                    maxLength = MESSAGE_LENGTH,
                )
            }
        }
    }
    HorizontalDivider(color = Pock8sTheme.colors.line)
}

/** What the list says about everything it does not name. */
@Composable
private fun Rest(state: AccessScreenState, horizontal: Dp) {
    val modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = horizontal, vertical = 12.dp)
    when {
        state.incomplete -> Row(
            modifier.semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(Res.string.rest_unknown), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            StatusBadge(HealthState.UNKNOWN)
        }
        state.rows.isEmpty() -> Text(stringResource(Res.string.empty), modifier, color = Pock8sTheme.colors.textMuted)
        else -> Text(
            stringResource(Res.string.rest_denied),
            modifier,
            style = MaterialTheme.typography.bodySmall,
            color = Pock8sTheme.colors.textMuted,
        )
    }
}

@Composable
private fun TwoLineRow(row: AccessRow, modifier: Modifier, horizontal: Dp) {
    Column(
        modifier.heightIn(min = 56.dp).padding(horizontal = horizontal, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        val muted = Pock8sTheme.colors.textMuted
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            // The whole width and three lines: a resource with a long API group is cut in the middle of its name otherwise.
            UntrustedText(
                row.nonResourceUrl ?: row.resource,
                Modifier.weight(1f),
                style = Pock8sTheme.type.mono.copy(fontWeight = FontWeight.Medium),
                maxLength = NAME_LENGTH,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                softBreakAfter = NAME_BREAKS,
            )
            // What kubectl shows in its own column: the line is a URL.
            if (row.isNonResource) Text(stringResource(Res.string.row_url), style = MaterialTheme.typography.labelMedium, color = muted)
        }
        // kubectl's "Resource Names" column: the line holds for these objects only. On its own line, so that neither
        // the resource nor the names are squeezed into half a row.
        row.resourceName?.let { name ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(Res.string.row_name),
                    Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.labelMedium,
                    color = muted,
                )
                UntrustedText(
                    name,
                    Modifier.weight(1f).alignByBaseline(),
                    style = Pock8sTheme.type.monoSmall,
                    maxLength = NAME_LENGTH,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    softBreakAfter = NAME_BREAKS,
                )
            }
        }
        Verbs(row, muted)
    }
}

/** Space-separated like kubectl's `[get list watch]`; the verbs wrap rather than hide one behind an ellipsis. */
@Composable
private fun Verbs(row: AccessRow, color: Color, modifier: Modifier = Modifier) {
    UntrustedText(
        row.verbs.joinToString(" "),
        modifier,
        style = Pock8sTheme.type.monoSmall,
        color = color,
        maxLength = MESSAGE_LENGTH,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun TableHeader(horizontal: Dp) {
    val style = MaterialTheme.typography.labelMedium
    val color = Pock8sTheme.colors.textMuted
    Surface(color = Pock8sTheme.colors.surface) {
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = horizontal),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(Res.string.column_resources), Modifier.weight(RESOURCE_WEIGHT), style = style, color = color)
                Text(stringResource(Res.string.column_urls), Modifier.weight(URL_WEIGHT), style = style, color = color)
                Text(stringResource(Res.string.column_names), Modifier.weight(NAME_WEIGHT), style = style, color = color)
                Text(stringResource(Res.string.column_verbs), Modifier.weight(VERB_WEIGHT), style = style, color = color)
            }
            HorizontalDivider(color = Pock8sTheme.colors.line)
        }
    }
}

@Composable
private fun TableRow(row: AccessRow, modifier: Modifier, horizontal: Dp) {
    Row(
        modifier.heightIn(min = 48.dp).padding(horizontal = horizontal, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cell(row.resource, Modifier.weight(RESOURCE_WEIGHT))
        Cell(row.nonResourceUrl.orEmpty(), Modifier.weight(URL_WEIGHT))
        Cell(row.resourceName.orEmpty(), Modifier.weight(NAME_WEIGHT))
        Verbs(row, Pock8sTheme.colors.text, Modifier.weight(VERB_WEIGHT))
    }
}

/** A cell wraps twice before it cuts, so a long name stays readable in its column. */
@Composable
private fun Cell(text: String, modifier: Modifier) {
    UntrustedText(
        text,
        modifier,
        style = Pock8sTheme.type.mono,
        maxLength = NAME_LENGTH,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        softBreakAfter = NAME_BREAKS,
    )
}

@Composable
private fun Failure(failure: KubeFailure, retry: () -> Unit, resolve: () -> Unit, retrying: Boolean, horizontal: Dp) {
    Column(Modifier.padding(horizontal = horizontal, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Headline(HealthState.FAILED, stringResource(Res.string.failed_title))
        UntrustedText(
            failureAdvice(failure),
            allowLineBreaks = true,
            maxLength = MESSAGE_LENGTH,
            maxLines = Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
        )
        FailureAction(failure, onRetry = retry, onResolve = resolve, retrying = retrying)
    }
}

/**
 * A state headline that wraps: `StatusBadge` keeps its words on one line, which cuts a long title on phones. The
 * glyph is decorative; the status word is the spoken state, so the headline never relies on colour.
 */
@Composable
private fun Headline(state: HealthState, title: String) {
    val word = stateBeside(title, statusWord(state))
    Row(
        Modifier.semantics(mergeDescendants = true) {
            heading()
            word?.let { stateDescription = it }
        },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusGlyph(state, size = 20.dp)
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
}

internal const val RESOURCE_WEIGHT = 2.8f
internal const val URL_WEIGHT = 1.4f
internal const val NAME_WEIGHT = 1.2f
internal const val VERB_WEIGHT = 2f
