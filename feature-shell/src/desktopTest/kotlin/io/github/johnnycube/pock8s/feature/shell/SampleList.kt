package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.chips.IconAction
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.chips.ToggleChip
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.keys.screenTitle
import io.github.johnnycube.pock8s.ui.layout.ActionBesideOrBelow
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.status.StatusBadge
import io.github.johnnycube.pock8s.ui.status.StatusGlyph
import io.github.johnnycube.pock8s.ui.text.largeFont
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme

private const val SAMPLE_LIST_TAG = "sample-list"

/** The shell in [state] with [SampleList] in its pane: for the pictures the guide shows, which look like the app. */
@Composable
internal fun OverSampleList(state: ShellState) = ShellScreen(state, onIntent = {}, routeContent = { SampleList() })

/** A golden lets a few words differ, so what stands in the pane is asked for as nodes too. */
internal fun DesktopComposeUiTest.assertListBehind() {
    onAllNodes(hasText("not built yet", substring = true), useUnmergedTree = true).assertCountEquals(0)
    onNodeWithTag(SAMPLE_LIST_TAG, useUnmergedTree = true).assertExists()
}

private class SampleRow(val name: String, val ready: Int, val age: String, val health: HealthState, val reason: String)

private val sampleRows = listOf(
    SampleRow("cart", 2, "3d", HealthState.HEALTHY, "Ready"),
    SampleRow("checkout-api", 2, "4d", HealthState.HEALTHY, "Ready"),
    SampleRow("checkout-worker", 2, "4d", HealthState.HEALTHY, "Ready"),
    SampleRow("ledger", 0, "6d", HealthState.FAILED, "ProgressDeadlineExceeded"),
    SampleRow("mailer", 2, "12d", HealthState.HEALTHY, "Ready"),
    SampleRow("payments-api", 1, "21d", HealthState.PROGRESSING, "1/2 ready"),
    SampleRow("payments-worker", 2, "21d", HealthState.HEALTHY, "Ready"),
)

/**
 * The deployments of `payments` as the resource list draws them: two-line rows on a phone and with large text, else its
 * table. A stand-in with made-up names, as the list is another feature, which this module must not know. Its own pictures
 * are `list-*` in feature-resources; when the list's look changes, this follows by hand.
 */
@Composable
private fun SampleList() = Column(Modifier.fillMaxSize().testTag(SAMPLE_LIST_TAG)) {
    val table = LocalLayoutClass.current != LayoutClass.COMPACT && !largeFont()
    Header(sorts = !table)
    HorizontalDivider(Modifier.padding(top = 4.dp), color = Pock8sTheme.colors.line)
    if (table) {
        TableRow(header = true) { column -> HeaderCell(column) }
        HorizontalDivider(color = Pock8sTheme.colors.line)
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        sampleRows.forEach { row -> if (table) TableRow { column -> Cell(row, column) } else TwoLineRow(row) }
    }
}

@Composable
private fun Header(sorts: Boolean) {
    ActionBesideOrBelow(
        action = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (sorts) {
                    TextAction(onClick = {}) {
                        Text("Sort: Name")
                        val arrow = Modifier.padding(start = 4.dp).size(16.dp.scaledLikeText())
                        Icon(Pock8sIcons.ChevronUp, contentDescription = "ascending", arrow)
                    }
                }
                IconAction(Pock8sIcons.Add, "Apply YAML", onClick = {})
            }
        },
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
        gap = 0.dp,
    ) {
        Column {
            val kind = @Composable { Text("deployments", Modifier.screenTitle(), style = MaterialTheme.typography.titleLarge) }
            val scope = @Composable { Muted("payments", large = true) }
            if (largeFont()) {
                kind()
                scope()
            } else {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    kind()
                    scope()
                }
            }
            Muted("${sampleRows.size} shown")
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        OutlinedTextField(
            value = "",
            onValueChange = {},
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("Filter: text, !inverse, -l label=value") },
            textStyle = MaterialTheme.typography.bodyMedium,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToggleChip(selected = false, onClick = {}, label = { Text("Failing 1") })
            ToggleChip(selected = false, onClick = {}, label = { Text("Warnings 0") })
        }
    }
}

@Composable
private fun Muted(text: String, large: Boolean = false) = Text(
    text,
    style = if (large) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
    color = Pock8sTheme.colors.textMuted,
)

@Composable
private fun TwoLineRow(row: SampleRow) = InfoRow(56) {
    StatusGlyph(row.health, Modifier.padding(start = 12.dp, end = 8.dp))
    Column(Modifier.weight(1f).padding(end = 8.dp, top = 4.dp, bottom = 4.dp)) {
        val columns = "2 up-to-date · ${row.ready} available · ${row.age}"
        val reason = @Composable {
            Text(row.reason, style = MaterialTheme.typography.bodySmall, color = Pock8sTheme.colors.status(row.health))
        }
        if (largeFont()) {
            Text(row.name, style = Pock8sTheme.type.mono)
            reason()
            Muted("${row.ready}/2 · $columns")
        } else {
            Row {
                Text(row.name, Modifier.weight(1f), style = Pock8sTheme.type.mono)
                Text("${row.ready}/2", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
            }
            Row {
                reason()
                Text(
                    " · $columns",
                    style = MaterialTheme.typography.bodySmall,
                    color = Pock8sTheme.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The server's columns; the [wide] ones only where the window is expanded. */
private enum class SampleColumn(val title: String, val weight: Float, val numeric: Boolean = false, val wide: Boolean = false) {
    HEALTH("Health", 1.6f),
    NAME("Name", 2.4f),
    READY("Ready", 1f),
    UP_TO_DATE("Up-to-date", 1.3f, numeric = true),
    AVAILABLE("Available", 1.2f, numeric = true),
    AGE("Age", 0.9f),
    CONTAINERS("Containers", 1.5f, wide = true),
    SELECTOR("Selector", 1.9f, wide = true),
}

@Composable
private fun TableRow(header: Boolean = false, cell: @Composable (SampleColumn) -> Unit) = InfoRow(48, info = !header) {
    val wide = LocalLayoutClass.current == LayoutClass.EXPANDED
    Row(Modifier.weight(1f).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        SampleColumn.entries.filter { wide || !it.wide }.forEach { column ->
            Box(
                Modifier.weight(column.weight).padding(horizontal = 6.dp),
                contentAlignment = if (column.numeric) Alignment.CenterEnd else Alignment.CenterStart,
            ) { cell(column) }
        }
    }
}

@Composable
private fun HeaderCell(column: SampleColumn) = Row(verticalAlignment = Alignment.CenterVertically) {
    val sorted = column == SampleColumn.NAME
    val color = if (sorted) Pock8sTheme.colors.text else Pock8sTheme.colors.textMuted
    Text(column.title, style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1)
    if (sorted) Icon(Pock8sIcons.ChevronUp, contentDescription = null, Modifier.padding(start = 2.dp).size(16.dp.scaledLikeText()), color)
}

@Composable
private fun Cell(row: SampleRow, column: SampleColumn) {
    val text = when (column) {
        SampleColumn.HEALTH -> return StatusBadge(row.health, reason = row.reason, style = MaterialTheme.typography.bodySmall)
        SampleColumn.NAME -> row.name
        SampleColumn.READY -> "${row.ready}/2"
        SampleColumn.UP_TO_DATE -> "2"
        SampleColumn.AVAILABLE -> "${row.ready}"
        SampleColumn.AGE -> row.age
        SampleColumn.CONTAINERS -> "app"
        SampleColumn.SELECTOR -> "app=${row.name}"
    }
    val style = if (column == SampleColumn.NAME) Pock8sTheme.type.mono else MaterialTheme.typography.bodyMedium
    Text(text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** A row of the list with the zone at its end that opens the detail; [info] false leaves the zone empty, as in the header. */
@Composable
private fun InfoRow(minHeight: Int, info: Boolean = true, content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = minHeight.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    content()
    if (info) {
        Box(Modifier.width(1.dp).heightIn(min = 32.dp).background(Pock8sTheme.colors.line))
    }
    Box(Modifier.width(if (info) 48.dp else 49.dp), contentAlignment = Alignment.Center) {
        if (info) Icon(Pock8sIcons.Info, contentDescription = null, Modifier.size(24.dp), Pock8sTheme.colors.textMuted)
    }
}
