package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_chooser_body
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_chooser_title
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_closes_work
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_credential_certificate
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_credential_none
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_credential_oidc
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_credential_token
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_credential_unsupported
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_none_body
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_none_title
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_ok
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_open
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_open_named
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_question_body
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_question_title
import io.github.johnnycube.pock8s.feature.shell.resources.open_cluster_stay
import io.github.johnnycube.pock8s.ui.chips.TextAction
import io.github.johnnycube.pock8s.ui.context.DemoMark
import io.github.johnnycube.pock8s.ui.environment.EnvironmentTag
import io.github.johnnycube.pock8s.ui.guard.ObscuredTouchGuard
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.overlay.Overlay
import io.github.johnnycube.pock8s.ui.overlay.OverlayPlacement
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds

/** How long a prompt is on the screen before a tap on its buttons or rows counts. */
internal val TAP_GUARD = 500.milliseconds

object OpenClusterTags {
    const val OVERLAY = "open-cluster"
    const val OPEN = "open-cluster-open"
    const val STAY = "open-cluster-stay"
    const val OPENED = "open-cluster-opened"

    fun choice(code: String): String = "open-cluster-choice-$code"
}

/**
 * What another app's request to open a cluster asks or says, over everything else (spec, "Open from another app"): the
 * question before one cluster opens, the chooser of several, or that none uses the address. Placed as the palette is: a
 * sheet on compact and medium windows, a dialog on expanded ones. The addresses and names are untrusted text, drawn
 * whole: a long one wraps, it is never cut. Dismissing, by the button, Back, Esc or a tap outside, opens nothing.
 */
@Composable
fun OpenClusterOverlay(prompt: OpenClusterPrompt, layoutClass: LayoutClass, onIntent: (ShellIntent) -> Unit) {
    val dismiss = { onIntent(ShellIntent.DismissOpenCluster) }
    // A newer request swaps the prompt under the finger: a tap on its buttons or rows counts only once it has been on the
    // screen for TAP_GUARD. Back, Esc and a tap outside open nothing and stay as they are.
    var armed by remember(prompt) { mutableStateOf(false) }
    LaunchedEffect(prompt) {
        delay(TAP_GUARD)
        armed = true
    }
    val act: (ShellIntent) -> Unit = { if (armed) onIntent(it) }
    val title = stringResource(
        when (prompt) {
            is OpenClusterPrompt.Question -> Res.string.open_cluster_question_title
            is OpenClusterPrompt.Chooser -> Res.string.open_cluster_chooser_title
            is OpenClusterPrompt.NotFound -> Res.string.open_cluster_none_title
        },
    )
    Overlay(
        title = title,
        placement = OverlayPlacement.forPalette(layoutClass),
        onDismiss = dismiss,
        modifier = Modifier.testTag(OpenClusterTags.OVERLAY),
        heightFraction = 0.85f,
    ) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (prompt) {
                is OpenClusterPrompt.Question -> {
                    Body(stringResource(Res.string.open_cluster_question_body))
                    ClusterCard(prompt.cluster)
                    if (prompt.closesWork) Body(stringResource(Res.string.open_cluster_closes_work))
                }
                is OpenClusterPrompt.Chooser -> {
                    Body(stringResource(Res.string.open_cluster_chooser_body))
                    Servers(prompt.servers)
                    if (prompt.closesWork) Body(stringResource(Res.string.open_cluster_closes_work))
                    prompt.clusters.forEach { choice ->
                        val open = stringResource(Res.string.open_cluster_open_named, choice.badge.name)
                        ObscuredTouchGuard {
                            ClusterCard(
                                choice,
                                Modifier
                                    .clickable(role = Role.Button, onClickLabel = open) {
                                        act(ShellIntent.OpenRequestedCluster(choice.badge.id))
                                    }
                                    .testTag(OpenClusterTags.choice(choice.badge.code)),
                            )
                        }
                    }
                }
                is OpenClusterPrompt.NotFound -> {
                    Body(stringResource(Res.string.open_cluster_none_body))
                    Servers(prompt.servers)
                }
            }
        }
        Actions(prompt, act)
    }
}

@Composable
private fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

/** Each address on its own lines, whole. */
@Composable
private fun Servers(servers: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        servers.forEach { server ->
            UntrustedText(server, style = Pock8sTheme.type.code, maxLines = Int.MAX_VALUE, softBreakAfter = ".:")
        }
    }
}

/** A cluster as the request found it: environment and code, its name, its server and how it signs in. */
@Composable
private fun ClusterCard(choice: OpenClusterChoice, modifier: Modifier = Modifier) {
    val colors = Pock8sTheme.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.canvas,
        border = BorderStroke(1.dp, colors.line),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp).semantics(mergeDescendants = true) {},
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                EnvironmentTag(choice.badge.environment, ownStop = false)
                UntrustedText(choice.badge.code, style = Pock8sTheme.type.monoSmall)
                if (choice.badge.demo) DemoMark()
            }
            UntrustedText(choice.badge.name, style = MaterialTheme.typography.titleMedium, maxLines = Int.MAX_VALUE)
            UntrustedText(
                choice.server,
                style = Pock8sTheme.type.monoSmall,
                color = colors.textMuted,
                maxLines = Int.MAX_VALUE,
                softBreakAfter = "./:",
            )
            Text(credentialName(choice.credential), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
        }
    }
}

@Composable
private fun credentialName(kind: CredentialKind): String = stringResource(
    when (kind) {
        CredentialKind.TOKEN -> Res.string.open_cluster_credential_token
        CredentialKind.CERTIFICATE -> Res.string.open_cluster_credential_certificate
        CredentialKind.OIDC -> Res.string.open_cluster_credential_oidc
        CredentialKind.NONE -> Res.string.open_cluster_credential_none
        CredentialKind.UNSUPPORTED -> Res.string.open_cluster_credential_unsupported
    },
)

/** At the bottom of the panel, outside the scrolling part, so the way out is always on the screen. */
@Composable
private fun Actions(prompt: OpenClusterPrompt, act: (ShellIntent) -> Unit) {
    val dismiss = { act(ShellIntent.DismissOpenCluster) }
    Row(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), itemVerticalAlignment = Alignment.CenterVertically) {
            when (prompt) {
                is OpenClusterPrompt.Question -> {
                    Dismiss(stringResource(Res.string.open_cluster_stay), dismiss)
                    // The question is another app's: its answer is not taken under that app's own window.
                    ObscuredTouchGuard(horizontalAlignment = Alignment.End) {
                        Button(
                            onClick = { act(ShellIntent.OpenRequestedCluster(prompt.cluster.badge.id)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag(OpenClusterTags.OPEN),
                        ) {
                            Text(stringResource(Res.string.open_cluster_open))
                        }
                    }
                }
                is OpenClusterPrompt.Chooser -> Dismiss(stringResource(Res.string.open_cluster_stay), dismiss)
                is OpenClusterPrompt.NotFound -> Dismiss(stringResource(Res.string.open_cluster_ok), dismiss)
            }
        }
    }
}

@Composable
private fun Dismiss(label: String, onClick: () -> Unit) {
    TextAction(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp).testTag(OpenClusterTags.STAY)) { Text(label) }
}
