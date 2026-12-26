package io.github.johnnycube.pock8s.ui.guard

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.descriptor.CallPreview
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.model.ClusterProfile
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.ui.environment.EnvironmentBand
import io.github.johnnycube.pock8s.ui.environment.EnvironmentSwatch
import io.github.johnnycube.pock8s.ui.environment.environmentName
import io.github.johnnycube.pock8s.ui.resources.Res
import io.github.johnnycube.pock8s.ui.resources.guard_target_cluster_wide
import io.github.johnnycube.pock8s.ui.resources.guard_target_namespace
import io.github.johnnycube.pock8s.ui.resources.guard_target_objects
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.text.WholeUntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/** What a write acts on, as every confirmation names it: cluster with colour and code, namespace, kind and objects. */
@Immutable
data class WriteTarget(
    val clusterCode: String,
    val clusterName: String,
    val environment: Environment,
    /** Null for a cluster-scoped object. */
    val namespace: String?,
    /** The kind as the server names it, for example `Deployment`. */
    val kind: String,
    val names: List<String>,
) {
    companion object {
        /** From the stored profile the plan carries, never from what a screen remembers about the cluster. */
        fun of(cluster: ClusterProfile, request: ActionRequest): WriteTarget =
            WriteTarget(cluster.code, cluster.name, cluster.environment, request.namespace, request.target.kind, request.names)

        /** A pack action's one call, from the stored profile and the call made from its request. */
        fun of(cluster: ClusterProfile, call: CallPreview): WriteTarget =
            WriteTarget(cluster.code, cluster.name, cluster.environment, call.namespace, call.target.kind, listOfNotNull(call.name))
    }
}

/**
 * The head of every confirmation: the environment band and code first, so production is the first thing seen, then
 * namespace, kind and the objects. Names come from the cluster and go through [UntrustedText]; a bulk action shows the
 * first names and the count.
 */
@Composable
fun WriteTargetHeader(target: WriteTarget, modifier: Modifier = Modifier) {
    val colors = Pock8sTheme.colors
    val shape = RoundedCornerShape(8.dp)
    // The band takes the height of the text and never sets it. A height asked of the text beforehand (IntrinsicSize) took a
    // name for as wide as one line of it, and the FlowRow left it out where it stood on a line of its own.
    Box(
        modifier
            .fillMaxWidth()
            .border(2.dp, colors.environment(target.environment), shape)
            .semantics(mergeDescendants = true) {},
    ) {
        Box(Modifier.matchParentSize()) { EnvironmentBand(target.environment, Modifier.width(BAND).fillMaxHeight()) }
        Column(Modifier.padding(start = BAND).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                EnvironmentSwatch(target.environment, named = false)
                Text(target.clusterCode, style = Pock8sTheme.type.code)
                Text(environmentName(target.environment), style = MaterialTheme.typography.labelMedium, color = colors.textMuted)
            }
            UntrustedText(target.clusterName, style = MaterialTheme.typography.bodyMedium, maxLength = 63)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(Res.string.guard_target_namespace),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textMuted,
                )
                val namespace = target.namespace
                if (namespace != null) {
                    WholeUntrustedText(namespace, style = Pock8sTheme.type.mono)
                } else {
                    Text(stringResource(Res.string.guard_target_cluster_wide), style = MaterialTheme.typography.bodyMedium)
                }
            }
            // The name is what the user checks before confirming: it wraps below the kind and is never cut.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                UntrustedText(target.kind, style = MaterialTheme.typography.labelLarge, maxLength = 63)
                when (target.names.size) {
                    0 -> Unit
                    1 -> WholeUntrustedText(target.names.single(), style = Pock8sTheme.type.mono)
                    else -> Text(
                        stringResource(Res.string.guard_target_objects, target.names.size),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (target.names.size > 1) {
                target.names.take(SHOWN_NAMES).forEach { WholeUntrustedText(it, style = Pock8sTheme.type.monoSmall) }
            }
        }
    }
}

private const val SHOWN_NAMES = 5
private val BAND = 10.dp
