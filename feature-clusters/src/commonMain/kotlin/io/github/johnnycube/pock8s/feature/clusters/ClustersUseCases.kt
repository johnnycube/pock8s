package io.github.johnnycube.pock8s.feature.clusters

import io.github.johnnycube.pock8s.domain.usecase.cluster.AcceptCaChange
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.ChangeClusterSafety
import io.github.johnnycube.pock8s.domain.usecase.cluster.ChangeLoginRedirect
import io.github.johnnycube.pock8s.domain.usecase.cluster.ConfirmIdentity
import io.github.johnnycube.pock8s.domain.usecase.cluster.GrantServerConsent
import io.github.johnnycube.pock8s.domain.usecase.cluster.ImportKubeconfig
import io.github.johnnycube.pock8s.domain.usecase.cluster.LoginIdentity
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusterIdentity
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveVaultState
import io.github.johnnycube.pock8s.domain.usecase.cluster.PinServerCa
import io.github.johnnycube.pock8s.domain.usecase.cluster.PreviewKubeconfig
import io.github.johnnycube.pock8s.domain.usecase.cluster.ProbeServer
import io.github.johnnycube.pock8s.domain.usecase.cluster.Reauthenticate
import io.github.johnnycube.pock8s.domain.usecase.cluster.RemoveCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.RenameCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.cluster.RestoreCredential
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ChangePrometheusEnabled
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ChoosePrometheusSource
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ObservePrometheusSetting

/**
 * The use cases behind adding, trusting, signing in to and configuring clusters (contracts, "Screens of v0.1": import
 * review, cluster settings, gate prompts). One holder so the composition root passes them in one go; the screens see use
 * cases only, never a port.
 */
class ClustersUseCases(
    val observeClusters: ObserveClusters,
    val previewKubeconfig: PreviewKubeconfig,
    val importKubeconfig: ImportKubeconfig,
    val addCluster: AddCluster,
    val probeServer: ProbeServer,
    val pinServerCa: PinServerCa,
    val acceptCaChange: AcceptCaChange,
    val observeClusterIdentity: ObserveClusterIdentity,
    val grantServerConsent: GrantServerConsent,
    val loginIdentity: LoginIdentity,
    val renameCluster: RenameCluster,
    val changeClusterSafety: ChangeClusterSafety,
    val reauthenticate: Reauthenticate,
    val removeCluster: RemoveCluster,
    val observeVaultState: ObserveVaultState,
    val requestLocalNetworkAccess: RequestLocalNetworkAccess,
    val changeLoginRedirect: ChangeLoginRedirect,
    val confirmIdentity: ConfirmIdentity,
    val restoreCredential: RestoreCredential,
    /** The Prometheus charts' opt-in and the Service chosen (M7-4); null where none is wired, and then no section shows. */
    val prometheus: PrometheusSettingUseCases? = null,
)

/** The cluster settings' Prometheus section (M7-4): the opt-in and the Service chosen. */
class PrometheusSettingUseCases(
    val observe: ObservePrometheusSetting,
    val changeEnabled: ChangePrometheusEnabled,
    val choose: ChoosePrometheusSource,
)
