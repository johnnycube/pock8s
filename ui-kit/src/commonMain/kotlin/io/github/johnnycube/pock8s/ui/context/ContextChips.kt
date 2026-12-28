package io.github.johnnycube.pock8s.ui.context

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.MultiContentMeasurePolicy
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.ui.chips.ContextChip
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.icons.Pock8sIcons
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.context_choose
import io.github.johnnycube.pock8s.ui.resources.context_no_cluster_hint
import io.github.johnnycube.pock8s.ui.resources.context_previous
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.scaledLikeText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration

/** Test tags of the context chips, shared by the dock and the breadcrumb so tests find them at every width. */
object ContextTags {
    const val CLUSTER = "context-cluster"
    const val NAMESPACE = "context-namespace"
    const val KIND = "context-kind"
    const val COMMAND = "context-command"
    const val HOME = "context-home"
    fun railCluster(code: String): String = "rail-cluster-$code"
    fun railKind(shortName: String): String = "rail-kind-$shortName"
}

/**
 * Cluster chip: environment swatch, code, the word Demo on the demo cluster, lock while read-only, warning while TLS is not
 * verified, countdown while a write window is open. The border takes the environment colour; the swatch and the description name it.
 * With [markYields] the word Demo is left out where the chip gets less than its whole width; its description still says it.
 */
@Composable
fun ClusterChip(
    cluster: ClusterBadge?,
    state: ContextBarState,
    actions: ContextBarActions,
    modifier: Modifier = Modifier,
    showName: Boolean = false,
    markYields: Boolean = false,
) {
    val colors = Pock8sTheme.colors
    if (cluster == null) {
        val hint = stringResource(Res.string.context_no_cluster_hint)
        ContextChip(description = hint, onClick = { actions.onPick(ContextSlot.CLUSTER) }, modifier = modifier) {
            Icon(Pock8sIcons.Add, contentDescription = null, modifier = Modifier.size(16.dp.scaledLikeText()), tint = colors.textMuted)
            Text(hint, style = MaterialTheme.typography.labelLarge)
        }
        return
    }
    ContextChip(
        description = clusterDescription(cluster),
        onClick = { actions.onPick(ContextSlot.CLUSTER) },
        clickLabel = stringResource(Res.string.context_choose),
        onLongClick = if (ContextSlot.CLUSTER in state.hasPrevious) ({ actions.onPrevious(ContextSlot.CLUSTER) }) else null,
        longClickLabel = stringResource(Res.string.context_previous),
        border = colors.environment(cluster.environment),
        modifier = modifier,
    ) {
        EnvironmentSwatch(cluster.environment, size = 10.dp.scaledLikeText(), named = false)
        val window = cluster.writeWindowLeft
        val code = @Composable { Text(cluster.code, style = Pock8sTheme.type.code, maxLines = 1) }
        val timeLeft = @Composable { left: Duration ->
            Text(
                countdown(left),
                style = Pock8sTheme.type.monoSmall,
                color = colors.environment(cluster.environment),
                maxLines = 1,
                softWrap = false,
            )
        }
        if (cluster.demo && markYields && !showName) {
            YieldingMark(code, mark = { DemoMark() }, after = { if (window != null) timeLeft(window) }, Modifier.weight(1f, fill = false))
        } else if ((window != null || cluster.demo) && !showName) {
            // Large text on a narrow phone: the mark and the time left go under the code, whole, and are never broken inside.
            FlowRow(
                // The outline of the mark keeps clear of the chip's own.
                modifier = Modifier.weight(1f, fill = false).padding(vertical = if (cluster.demo) 4.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(if (cluster.demo) 4.dp else 6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                code()
                if (cluster.demo) DemoMark()
                if (window != null) timeLeft(window)
            }
        } else {
            code()
            if (cluster.demo) DemoMark()
        }
        if (showName) UntrustedText(cluster.name, style = MaterialTheme.typography.labelLarge, color = colors.textMuted, maxLength = 40)
        when {
            window != null -> if (showName) timeLeft(window)
            cluster.readOnly -> Icon(
                Pock8sIcons.Lock,
                contentDescription = null,
                modifier = Modifier.size(15.dp.scaledLikeText()),
                tint = colors.textMuted,
            )
        }
        if (cluster.insecure) {
            Icon(
                Pock8sIcons.Insecure,
                contentDescription = null,
                modifier = Modifier.size(15.dp.scaledLikeText()),
                tint = colors.status(HealthState.WARNING),
            )
        }
    }
}

/**
 * [code], [mark] and [after] on one line. Its least width is that without the mark, and with any width under the whole one the mark
 * is not drawn: never a part of it.
 */
@Composable
private fun YieldingMark(
    code: @Composable () -> Unit,
    mark: @Composable () -> Unit,
    after: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) = Layout(contents = listOf(code, mark, after), modifier = modifier, measurePolicy = YieldingMarkPolicy)

private object YieldingMarkPolicy : MultiContentMeasurePolicy {
    private val gap = 4.dp

    override fun MeasureScope.measure(measurables: List<List<Measurable>>, constraints: Constraints): MeasureResult {
        val (code, mark, after) = measurables
        val whole = width(measurables.flatten().map { it.maxIntrinsicWidth(Constraints.Infinity) })
        val drawn = (if (whole <= constraints.maxWidth) code + mark + after else code + after).map { it.measure(Constraints()) }
        val height = drawn.maxOf { it.height }
        return layout(constraints.constrainWidth(width(drawn.map { it.width })), constraints.constrainHeight(height)) {
            var x = 0
            drawn.forEach {
                it.placeRelative(x, (height - it.height) / 2)
                x += it.width + gap.roundToPx()
            }
        }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<List<IntrinsicMeasurable>>, height: Int): Int =
        width((measurables.first() + measurables.last()).map { it.maxIntrinsicWidth(height) })

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<List<IntrinsicMeasurable>>, height: Int): Int =
        width(measurables.flatten().map { it.maxIntrinsicWidth(height) })

    private fun Density.width(parts: List<Int>): Int = parts.sum() + gap.roundToPx() * (parts.size - 1)
}

@Composable
fun NamespaceChip(state: ContextBarState, actions: ContextBarActions, modifier: Modifier = Modifier, compact: Boolean = false) {
    val colors = Pock8sTheme.colors
    val namespace = state.namespace
    ContextChip(
        description = namespaceDescription(namespace),
        onClick = { actions.onPick(ContextSlot.NAMESPACE) },
        clickLabel = stringResource(Res.string.context_choose),
        onLongClick = if (ContextSlot.NAMESPACE in state.hasPrevious) ({ actions.onPrevious(ContextSlot.NAMESPACE) }) else null,
        longClickLabel = stringResource(Res.string.context_previous),
        modifier = modifier,
    ) {
        // On a phone every dp of the dock goes to the name; the breadcrumb has room for the icon.
        if (!compact) {
            Icon(
                Pock8sIcons.Namespace,
                contentDescription = null,
                modifier = Modifier.size(15.dp.scaledLikeText()),
                tint = colors.textMuted,
            )
        }
        if (namespace is NamespaceScope.Named) {
            // Weight without fill: a long namespace shrinks with a middle ellipsis instead of pushing the kind chip away.
            UntrustedText(namespace.name, style = Pock8sTheme.type.mono, maxLength = 63, modifier = Modifier.weight(1f, fill = false))
        } else {
            Text(
                namespaceLabel(namespace),
                style = Pock8sTheme.type.mono,
                color = if (namespace == NamespaceScope.All) colors.text else colors.textMuted,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun KindChip(state: ContextBarState, actions: ContextBarActions, modifier: Modifier = Modifier, showPlural: Boolean = false) {
    val kind = state.kind
    ContextChip(
        description = kind?.let { kindDescription(it) } ?: stringResource(Res.string.context_choose),
        onClick = { actions.onPick(ContextSlot.KIND) },
        clickLabel = stringResource(Res.string.context_choose),
        onLongClick = if (ContextSlot.KIND in state.hasPrevious) ({ actions.onPrevious(ContextSlot.KIND) }) else null,
        longClickLabel = stringResource(Res.string.context_previous),
        modifier = modifier,
    ) {
        // Names from discovery: a custom kind's and an aggregated API's are the cluster's text.
        UntrustedText(
            kind?.shortName ?: "–",
            style = Pock8sTheme.type.code,
            maxLength = KIND_NAME_LIMIT,
            // Its start says the most: `certifi…`.
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (showPlural && kind != null && kind.plural != kind.shortName) {
            UntrustedText(
                kind.plural,
                style = MaterialTheme.typography.labelLarge,
                color = Pock8sTheme.colors.textMuted,
                maxLength = KIND_NAME_LIMIT,
            )
        }
    }
}

/** A DNS label, which a custom resource's names are. */
internal const val KIND_NAME_LIMIT = 63
