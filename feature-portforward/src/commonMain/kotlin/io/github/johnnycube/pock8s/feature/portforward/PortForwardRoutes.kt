package io.github.johnnycube.pock8s.feature.portforward

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText

/** The start screen as the shell shows it. The address is a plain copy: it holds no secret. */
@Composable
fun PortForwardRoute(viewModel: PortForwardViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val opener = rememberAddressOpener()
    val copy = rememberCopyText()
    PortForwardScreen(state, viewModel::onIntent, modifier, onCopy = { copy(it) }, onOpen = opener::open, unopened = opener.unopened)
}

/** The activity tray as the shell shows it; coming back to it reads the notification permission again. */
@Composable
fun ActivityRoute(viewModel: ActivityViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val opener = rememberAddressOpener()
    LifecycleResumeEffect(viewModel) {
        viewModel.onIntent(ActivityIntent.Refresh)
        onPauseOrDispose {}
    }
    val copy = rememberCopyText()
    ActivityScreen(state, viewModel::onIntent, modifier, onCopy = { copy(it) }, onOpen = opener::open, unopened = opener.unopened)
}
