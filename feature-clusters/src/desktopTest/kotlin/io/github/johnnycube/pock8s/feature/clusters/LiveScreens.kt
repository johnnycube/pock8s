package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterScreen
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterViewModel
import io.github.johnnycube.pock8s.feature.clusters.credential.ClusterCredentialScreen
import io.github.johnnycube.pock8s.feature.clusters.credential.ClusterCredentialViewModel
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginScreen
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginViewModel
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsScreen
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsViewModel
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustScreen
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustViewModel

/*
 * The screens over live ViewModels for desktop tests. The app's hosts in ClusterRoutes collect with the lifecycle, which
 * needs a main dispatcher the desktop test JVM does not have; these collect plainly, like the shell's LiveShell.
 */

@Composable
internal fun LiveAdd(viewModel: AddClusterViewModel) {
    val state by viewModel.state.collectAsState()
    AddClusterScreen(state, viewModel::onIntent)
}

@Composable
internal fun LiveTrust(viewModel: ServerTrustViewModel) {
    val state by viewModel.state.collectAsState()
    ServerTrustScreen(state, viewModel::onIntent)
}

@Composable
internal fun LiveLogin(viewModel: ClusterLoginViewModel) {
    val state by viewModel.state.collectAsState()
    ClusterLoginScreen(state, viewModel::onIntent)
}

@Composable
internal fun LiveSettings(viewModel: ClusterSettingsViewModel) {
    val state by viewModel.state.collectAsState()
    ClusterSettingsScreen(state, viewModel::onIntent)
}

@Composable
internal fun LiveCredential(viewModel: ClusterCredentialViewModel) {
    val state by viewModel.state.collectAsState()
    ClusterCredentialScreen(state, viewModel::onIntent)
}
