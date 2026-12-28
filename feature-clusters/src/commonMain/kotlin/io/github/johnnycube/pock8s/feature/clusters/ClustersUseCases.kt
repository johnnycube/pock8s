package io.github.johnnycube.pock8s.feature.clusters

import io.github.johnnycube.pock8s.domain.usecase.cluster.AcceptCaChange
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.ChangeClusterSafety
import io.github.johnnycube.pock8s.domain.usecase.cluster.ChangeLoginRedirect
import io.github.johnnycube.pock8s.domain.usecase.cluster.ConfirmIdentity
import io.github.johnnycube.pock8s.domain.usecase.cluster.GrantServerConsent
import io.github.johnnycube.pock8s.domain.usecase.cluster.ImportKubeconfig
import io.github.johnnycube.pock8s.domain.usecase.cluster.LoginIdentity
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusterIdentity
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveVaultState
import io.github.johnnycube.pock8s.domain.usecase.cluster.OpenDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.PinServerCa
import io.github.johnnycube.pock8s.domain.usecase.cluster.PreviewKubeconfig
import io.github.johnnycube.pock8s.domain.usecase.cluster.ProbeServer
import io.github.johnnycube.pock8s.domain.usecase.cluster.Reauthenticate
import io.github.johnnycube.pock8s.domain.usecase.cluster.RemoveCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.RenameCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.cluster.RestoreCredential
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ChangePrometheusMode
import io.github.johnnycube.pock8s.domain.usecase.prometheus.DetectPrometheus
import io.github.johnnycube.pock8s.domain.usecase.prometheus.DismissPrometheusWarning
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ObserveClusterSettings
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ObservePrometheusDetection
import io.github.johnnycube.pock8s.domain.usecase.prometheus.SavePrometheusEndpoint
import io.github.johnnycube.pock8s.domain.usecase.write.ChangeHoldAnswer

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
    val addDemoCluster: AddDemoCluster,
    val openDemoCluster: OpenDemoCluster,
    /** Where the Prometheus charts come from; null where none is wired, and then no section shows. */
    val prometheus: PrometheusSettingUseCases? = null,
    /** How a hold is answered on a cluster; null where nothing confirms writes, and then no section shows. */
    val confirmation: ConfirmationSettingUseCases? = null,
)

/** The cluster settings' section on the Prometheus charts. Only [detect] sends requests. */
class PrometheusSettingUseCases(
    val observeSettings: ObserveClusterSettings,
    val observeDetection: ObservePrometheusDetection,
    val changeMode: ChangePrometheusMode,
    val saveEndpoint: SavePrometheusEndpoint,
    val dismissWarning: DismissPrometheusWarning,
    val detect: DetectPrometheus,
)

/** The cluster settings' section on confirming a write. */
class ConfirmationSettingUseCases(
    val observeSettings: ObserveClusterSettings,
    val changeHoldAnswer: ChangeHoldAnswer,
)
