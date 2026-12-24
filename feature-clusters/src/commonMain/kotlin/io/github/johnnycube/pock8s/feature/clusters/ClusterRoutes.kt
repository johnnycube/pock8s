package io.github.johnnycube.pock8s.feature.clusters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterScreen
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterViewModel
import io.github.johnnycube.pock8s.feature.clusters.credential.ClusterCredentialScreen
import io.github.johnnycube.pock8s.feature.clusters.credential.ClusterCredentialViewModel
import io.github.johnnycube.pock8s.feature.clusters.credential.ConfirmIdentityScreen
import io.github.johnnycube.pock8s.feature.clusters.credential.ConfirmIdentityViewModel
import io.github.johnnycube.pock8s.feature.clusters.list.ClusterListScreen
import io.github.johnnycube.pock8s.feature.clusters.list.ClusterListViewModel
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginScreen
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginViewModel
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsScreen
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsViewModel
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustScreen
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustViewModel
import io.github.johnnycube.pock8s.navigation.ClusterSettingsSection

/*
 * The live screens: a ViewModel's state collected with the lifecycle and handed to the stateless screen. The composition
 * root creates the ViewModels (activity-scoped, so rotation keeps them) and draws these for the cluster routes.
 */

@Composable
fun AddClusterRoute(viewModel: AddClusterViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AddClusterScreen(state, viewModel::onIntent, modifier)
}

@Composable
fun ServerTrustRoute(viewModel: ServerTrustViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ServerTrustScreen(state, viewModel::onIntent, modifier)
}

@Composable
fun ClusterLoginRoute(viewModel: ClusterLoginViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ClusterLoginScreen(state, viewModel::onIntent, modifier)
}

@Composable
fun ConfirmIdentityRoute(viewModel: ConfirmIdentityViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ConfirmIdentityScreen(state, viewModel::onIntent, modifier)
}

@Composable
fun ClusterCredentialRoute(viewModel: ClusterCredentialViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ClusterCredentialScreen(state, viewModel::onIntent, modifier)
}

@Composable
fun ClusterSettingsRoute(viewModel: ClusterSettingsViewModel, section: ClusterSettingsSection? = null, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ClusterSettingsScreen(state, viewModel::onIntent, modifier, section)
}

@Composable
fun ClusterListRoute(viewModel: ClusterListViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ClusterListScreen(state, viewModel::onIntent, onBack, modifier)
}
