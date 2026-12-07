package io.github.johnnycube.pock8s.feature.shell.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.feature.shell.ClusterRow
import io.github.johnnycube.pock8s.feature.shell.ShellIntent

/**
 * Home with its ViewModel. Coming on screen is the one moment Home asks by itself, and only the pinned clusters and
 * those with a session (`HomeIntent.Opened`); the lock removes the shell, so an unlock brings Home on screen again.
 * Leaving the screen or the app going to the background stops the checks still running (`HomeIntent.Left`): the
 * ViewModel lives as long as the activity, and a check nobody looks at must not go on reading.
 */
@Composable
fun HomeRoute(viewModel: HomeViewModel, clusters: List<ClusterRow>, ready: Boolean, onIntent: (ShellIntent) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleStartEffect(viewModel) {
        viewModel.onIntent(HomeIntent.Opened)
        onStopOrDispose { viewModel.onIntent(HomeIntent.Left) }
    }
    HomeScreen(clusters, ready, onIntent, home = state, onHomeIntent = viewModel::onIntent)
}
