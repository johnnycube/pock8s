package io.github.johnnycube.pock8s.feature.portforward

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText

/** The start screen as the shell shows it. The address is a plain copy: it holds no secret. */
@Composable
fun PortForwardRoute(viewModel: PortForwardViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val uris = LocalUriHandler.current
    PortForwardScreen(state, viewModel::onIntent, modifier, onCopy = rememberCopyText(), onOpen = { uris.openUri(it) })
}

/** The activity tray as the shell shows it; coming back to it reads the notification permission again. */
@Composable
fun ActivityRoute(viewModel: ActivityViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val uris = LocalUriHandler.current
    LifecycleResumeEffect(viewModel) {
        viewModel.onIntent(ActivityIntent.Refresh)
        onPauseOrDispose {}
    }
    ActivityScreen(state, viewModel::onIntent, modifier, onCopy = rememberCopyText(), onOpen = { uris.openUri(it) })
}
