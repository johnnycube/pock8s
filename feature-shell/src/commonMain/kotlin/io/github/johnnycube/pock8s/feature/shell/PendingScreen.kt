package io.github.johnnycube.pock8s.feature.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.feature.shell.resources.Res
import io.github.johnnycube.pock8s.feature.shell.resources.pending_body
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.context.ContextBarState
import io.github.johnnycube.pock8s.ui.text.UntrustedText
import io.github.johnnycube.pock8s.ui.theme.Dimensions
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.jetbrains.compose.resources.stringResource

/**
 * Stands in for a route whose feature is built by a later task (resource list, detail, events, import, settings). It
 * names the route it shows, so the shell's navigation is visible and testable before those screens exist.
 */
@Composable
fun PendingScreen(route: Route, bar: ContextBarState, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(24.dp).widthIn(max = Dimensions.ProseMaxWidth),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        UntrustedText(
            routeTitle(route, bar),
            style = MaterialTheme.typography.titleLarge.merge(Pock8sTheme.type.mono),
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(Res.string.pending_body), style = MaterialTheme.typography.bodyMedium, color = Pock8sTheme.colors.textMuted)
    }
}
