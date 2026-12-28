package io.github.johnnycube.pock8s.app

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.GraphExtension
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.R
import io.github.johnnycube.pock8s.app.clipboard.AndroidClipboardPort
import io.github.johnnycube.pock8s.app.clipboard.SensitiveClipboard
import io.github.johnnycube.pock8s.app.clusters.AndroidKubeconfigPickers
import io.github.johnnycube.pock8s.app.clusters.CustomTabsLoginBrowser
import io.github.johnnycube.pock8s.app.database.LocalDataReset
import io.github.johnnycube.pock8s.app.descriptor.DescriptorStartup
import io.github.johnnycube.pock8s.app.lock.AndroidScreenState
import io.github.johnnycube.pock8s.app.lock.AppLock
import io.github.johnnycube.pock8s.app.lock.LockState
import io.github.johnnycube.pock8s.app.lock.screenOnAndDeviceUnlocked
import io.github.johnnycube.pock8s.app.platform.AndroidLocalNetworkAccess
import io.github.johnnycube.pock8s.app.platform.AndroidNotificationAccess
import io.github.johnnycube.pock8s.app.platform.AndroidTextFilePicker
import io.github.johnnycube.pock8s.app.platform.AndroidTimeToAct
import io.github.johnnycube.pock8s.app.platform.AndroidWebBrowser
import io.github.johnnycube.pock8s.app.platform.AssetLicenceTexts
import io.github.johnnycube.pock8s.app.platform.DocumentReader
import io.github.johnnycube.pock8s.app.platform.ElapsedRealtimeTimeSource
import io.github.johnnycube.pock8s.app.platform.FileAppSettingsStore
import io.github.johnnycube.pock8s.app.platform.Storage
import io.github.johnnycube.pock8s.app.security.ReauthPrompts
import io.github.johnnycube.pock8s.app.settings.AndroidActionLogFiles
import io.github.johnnycube.pock8s.data.db.Pock8sDatabase
import io.github.johnnycube.pock8s.data.db.SqlActionLog
import io.github.johnnycube.pock8s.data.db.SqlClusterRepository
import io.github.johnnycube.pock8s.data.db.SqlClusterSettingsStore
import io.github.johnnycube.pock8s.data.db.SqlClusterSummaryStore
import io.github.johnnycube.pock8s.data.db.SqlHttpCache
import io.github.johnnycube.pock8s.data.db.SqlIdentityConsentStore
import io.github.johnnycube.pock8s.data.db.SqlIdentityRepository
import io.github.johnnycube.pock8s.data.db.SqlLocalDatabase
import io.github.johnnycube.pock8s.data.db.SqlNavigationStateStore
import io.github.johnnycube.pock8s.data.db.SqlSecurityLog
import io.github.johnnycube.pock8s.data.db.SqlUserDescriptorStore
import io.github.johnnycube.pock8s.data.demo.DemoActionLog
import io.github.johnnycube.pock8s.data.demo.DemoClusterRow
import io.github.johnnycube.pock8s.data.demo.DemoSessionFactory
import io.github.johnnycube.pock8s.data.demo.SystemLoopbackListeners
import io.github.johnnycube.pock8s.data.helm.HelmDecoders
import io.github.johnnycube.pock8s.data.kube.ApiDocument
import io.github.johnnycube.pock8s.data.kube.ApiDocumentCache
import io.github.johnnycube.pock8s.data.kube.ClientKeyManager
import io.github.johnnycube.pock8s.data.kube.EditMasking
import io.github.johnnycube.pock8s.data.kube.GatewayPorts
import io.github.johnnycube.pock8s.data.kube.KubeDescriptorTexts
import io.github.johnnycube.pock8s.data.kube.KubeGateway
import io.github.johnnycube.pock8s.data.kube.create
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.data.observability.MetricsDecoders
import io.github.johnnycube.pock8s.data.observability.PrometheusDecoders
import io.github.johnnycube.pock8s.data.vault.AndroidClientKeyStore
import io.github.johnnycube.pock8s.data.vault.AuthPrompt
import io.github.johnnycube.pock8s.data.vault.BiometricPromptAuthenticator
import io.github.johnnycube.pock8s.data.vault.ForegroundActivities
import io.github.johnnycube.pock8s.data.vault.KeystoreCredentialVault
import io.github.johnnycube.pock8s.data.vault.KeystoreReauthVerifier
import io.github.johnnycube.pock8s.data.vault.KeystoreWrappingKey
import io.github.johnnycube.pock8s.data.vault.SoftwareKeyPolicy
import io.github.johnnycube.pock8s.data.vault.UserAuthenticator
import io.github.johnnycube.pock8s.data.vault.WrappingKey
import io.github.johnnycube.pock8s.descriptors.BuiltInPacks
import io.github.johnnycube.pock8s.descriptors.DescriptorsInspector
import io.github.johnnycube.pock8s.descriptors.DescriptorsRuntime
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorInspector
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPacks
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorRuntime
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTexts
import io.github.johnnycube.pock8s.domain.descriptor.UserDescriptorStore
import io.github.johnnycube.pock8s.domain.di.ClusterScope
import io.github.johnnycube.pock8s.domain.edit.MaskFingerprints
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ManifestSeals
import io.github.johnnycube.pock8s.domain.guard.ReauthPrompt
import io.github.johnnycube.pock8s.domain.guard.ReauthProofVerifier
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.guard.SecurityAuditLog
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.guard.WriteWindow
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import io.github.johnnycube.pock8s.domain.model.UsageTarget
import io.github.johnnycube.pock8s.domain.model.map
import io.github.johnnycube.pock8s.domain.port.ActionLogStore
import io.github.johnnycube.pock8s.domain.port.AppSettingsStore
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSessionFactory
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ClusterSettingsStore
import io.github.johnnycube.pock8s.domain.port.ClusterSummaryStore
import io.github.johnnycube.pock8s.domain.port.ConnectionPool
import io.github.johnnycube.pock8s.domain.port.ConnectionProbe
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import io.github.johnnycube.pock8s.domain.port.DemoCluster
import io.github.johnnycube.pock8s.domain.port.HelmDecoder
import io.github.johnnycube.pock8s.domain.port.IdGenerator
import io.github.johnnycube.pock8s.domain.port.IdentityConsentStore
import io.github.johnnycube.pock8s.domain.port.IdentityRepository
import io.github.johnnycube.pock8s.domain.port.KubeconfigReader
import io.github.johnnycube.pock8s.domain.port.LicenceTexts
import io.github.johnnycube.pock8s.domain.port.LocalDatabase
import io.github.johnnycube.pock8s.domain.port.LocalNetworkAccess
import io.github.johnnycube.pock8s.domain.port.MetricsDecoder
import io.github.johnnycube.pock8s.domain.port.NavigationStateStore
import io.github.johnnycube.pock8s.domain.port.NotificationAccess
import io.github.johnnycube.pock8s.domain.port.OidcLogin
import io.github.johnnycube.pock8s.domain.port.PrometheusDecoder
import io.github.johnnycube.pock8s.domain.port.SecureRandomBytes
import io.github.johnnycube.pock8s.domain.port.SecurityLog
import io.github.johnnycube.pock8s.domain.port.TimeToAct
import io.github.johnnycube.pock8s.domain.port.TokenRefreshes
import io.github.johnnycube.pock8s.domain.port.WebBrowser
import io.github.johnnycube.pock8s.domain.session.ClusterOpenRequests
import io.github.johnnycube.pock8s.domain.session.DefaultClusterSessions
import io.github.johnnycube.pock8s.domain.session.PendingLogins
import io.github.johnnycube.pock8s.domain.usecase.access.CheckAccess
import io.github.johnnycube.pock8s.domain.usecase.access.InvalidateAccess
import io.github.johnnycube.pock8s.domain.usecase.access.ObserveAccess
import io.github.johnnycube.pock8s.domain.usecase.access.ObserveAccessChanges
import io.github.johnnycube.pock8s.domain.usecase.browse.CheckPaletteVerb
import io.github.johnnycube.pock8s.domain.usecase.browse.ListTextChanges
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveBrowseContext
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveHistory
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveListPrefs
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveListTextChanges
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveNamespaces
import io.github.johnnycube.pock8s.domain.usecase.browse.ObservePaletteSuggestions
import io.github.johnnycube.pock8s.domain.usecase.browse.RecordPaletteCommand
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolveDrill
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolvePaletteCommand
import io.github.johnnycube.pock8s.domain.usecase.browse.SaveListPrefs
import io.github.johnnycube.pock8s.domain.usecase.browse.SaveListText
import io.github.johnnycube.pock8s.domain.usecase.browse.SetFavourite
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchCluster
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchKind
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchToObject
import io.github.johnnycube.pock8s.domain.usecase.cluster.AcceptCaChange
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.AddDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.ChangeClusterSafety
import io.github.johnnycube.pock8s.domain.usecase.cluster.ChangeLoginRedirect
import io.github.johnnycube.pock8s.domain.usecase.cluster.ClusterStore
import io.github.johnnycube.pock8s.domain.usecase.cluster.ConfirmIdentity
import io.github.johnnycube.pock8s.domain.usecase.cluster.GrantServerConsent
import io.github.johnnycube.pock8s.domain.usecase.cluster.ImportKubeconfig
import io.github.johnnycube.pock8s.domain.usecase.cluster.LoginIdentity
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusterIdentity
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusterOpens
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveSessionRenewals
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveVaultState
import io.github.johnnycube.pock8s.domain.usecase.cluster.OpenDemoCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.OpenRequestedCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.PinCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.PinServerCa
import io.github.johnnycube.pock8s.domain.usecase.cluster.PreviewKubeconfig
import io.github.johnnycube.pock8s.domain.usecase.cluster.ProbeServer
import io.github.johnnycube.pock8s.domain.usecase.cluster.Reauthenticate
import io.github.johnnycube.pock8s.domain.usecase.cluster.RemoveCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.RenameCluster
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.cluster.RestoreCredential
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ImportDescriptorFile
import io.github.johnnycube.pock8s.domain.usecase.descriptor.LoadDescriptors
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveDescribedList
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveDescribedObject
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveKindAliases
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveKindComfort
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveUserDescriptors
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PrepareDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.PreviewDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReloadDescriptors
import io.github.johnnycube.pock8s.domain.usecase.descriptor.RemoveDescriptor
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReviewStoredDescriptor
import io.github.johnnycube.pock8s.domain.usecase.descriptor.RunDescriptorAction
import io.github.johnnycube.pock8s.domain.usecase.descriptor.TrustDescriptor
import io.github.johnnycube.pock8s.domain.usecase.edit.ApplyEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.OpenEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.PrepareEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.PreviewEdit
import io.github.johnnycube.pock8s.domain.usecase.edit.ReadEditConflict
import io.github.johnnycube.pock8s.domain.usecase.edit.RebaseEdit
import io.github.johnnycube.pock8s.domain.usecase.exec.OpenExecSession
import io.github.johnnycube.pock8s.domain.usecase.helm.DiffHelmRevisions
import io.github.johnnycube.pock8s.domain.usecase.helm.ListHelmReleases
import io.github.johnnycube.pock8s.domain.usecase.helm.ReadHelmHistory
import io.github.johnnycube.pock8s.domain.usecase.helm.ReadHelmRelease
import io.github.johnnycube.pock8s.domain.usecase.helm.RevealHelmValues
import io.github.johnnycube.pock8s.domain.usecase.home.ObserveLastKnownSummaries
import io.github.johnnycube.pock8s.domain.usecase.home.ObserveLiveClusters
import io.github.johnnycube.pock8s.domain.usecase.home.RefreshClusterSummaries
import io.github.johnnycube.pock8s.domain.usecase.lock.LockApp
import io.github.johnnycube.pock8s.domain.usecase.lock.ResetLocalData
import io.github.johnnycube.pock8s.domain.usecase.lock.ResetVault
import io.github.johnnycube.pock8s.domain.usecase.lock.SweepAfterUnlock
import io.github.johnnycube.pock8s.domain.usecase.lock.UnlockApp
import io.github.johnnycube.pock8s.domain.usecase.logs.FollowLogs
import io.github.johnnycube.pock8s.domain.usecase.manifest.ApplyManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.ForceManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.LeaveFieldsToOwners
import io.github.johnnycube.pock8s.domain.usecase.manifest.PrepareManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.PreviewManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.ReadManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.RemoveServerFields
import io.github.johnnycube.pock8s.domain.usecase.manifest.SealManifest
import io.github.johnnycube.pock8s.domain.usecase.metrics.ObserveUsage
import io.github.johnnycube.pock8s.domain.usecase.portforward.CheckForwardNotifications
import io.github.johnnycube.pock8s.domain.usecase.portforward.DismissPortForward
import io.github.johnnycube.pock8s.domain.usecase.portforward.ObservePortForwards
import io.github.johnnycube.pock8s.domain.usecase.portforward.RequestForwardNotifications
import io.github.johnnycube.pock8s.domain.usecase.portforward.ResolvePortForwardChoices
import io.github.johnnycube.pock8s.domain.usecase.portforward.StartPortForward
import io.github.johnnycube.pock8s.domain.usecase.portforward.StopPortForward
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ChangePrometheusMode
import io.github.johnnycube.pock8s.domain.usecase.prometheus.DetectPrometheus
import io.github.johnnycube.pock8s.domain.usecase.prometheus.DismissPrometheusWarning
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ObserveClusterSettings
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ObservePrometheus
import io.github.johnnycube.pock8s.domain.usecase.prometheus.ObservePrometheusDetection
import io.github.johnnycube.pock8s.domain.usecase.prometheus.SavePrometheusEndpoint
import io.github.johnnycube.pock8s.domain.usecase.resource.DescribeField
import io.github.johnnycube.pock8s.domain.usecase.resource.GetObjectYaml
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveEvents
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveObject
import io.github.johnnycube.pock8s.domain.usecase.reveal.OpenSecretReveal
import io.github.johnnycube.pock8s.domain.usecase.reveal.RequestSealedReveal
import io.github.johnnycube.pock8s.domain.usecase.reveal.RequestSecretReveal
import io.github.johnnycube.pock8s.domain.usecase.reveal.RevealSealedValue
import io.github.johnnycube.pock8s.domain.usecase.reveal.RevealSecretValue
import io.github.johnnycube.pock8s.domain.usecase.search.SearchAcrossClusters
import io.github.johnnycube.pock8s.domain.usecase.settings.ChangeLockTimeout
import io.github.johnnycube.pock8s.domain.usecase.settings.ChangeRowSize
import io.github.johnnycube.pock8s.domain.usecase.settings.ChangeTheme
import io.github.johnnycube.pock8s.domain.usecase.settings.ObserveAppSettings
import io.github.johnnycube.pock8s.domain.usecase.settings.OpenWebLink
import io.github.johnnycube.pock8s.domain.usecase.settings.ReadLicenceFile
import io.github.johnnycube.pock8s.domain.usecase.write.ChangeHoldAnswer
import io.github.johnnycube.pock8s.domain.usecase.write.CloseWriteWindow
import io.github.johnnycube.pock8s.domain.usecase.write.ExportActionLog
import io.github.johnnycube.pock8s.domain.usecase.write.ObserveActionLogSize
import io.github.johnnycube.pock8s.domain.usecase.write.ObserveWriteWindows
import io.github.johnnycube.pock8s.domain.usecase.write.PlanWrite
import io.github.johnnycube.pock8s.domain.usecase.write.PrepareAction
import io.github.johnnycube.pock8s.domain.usecase.write.PreviewWrite
import io.github.johnnycube.pock8s.domain.usecase.write.ReadRolloutHistory
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import io.github.johnnycube.pock8s.domain.usecase.write.WriteGate
import io.github.johnnycube.pock8s.feature.access.AccessUseCases
import io.github.johnnycube.pock8s.feature.clusters.ClustersUseCases
import io.github.johnnycube.pock8s.feature.clusters.ConfirmationSettingUseCases
import io.github.johnnycube.pock8s.feature.clusters.PrometheusSettingUseCases
import io.github.johnnycube.pock8s.feature.detail.DetailUseCases
import io.github.johnnycube.pock8s.feature.detail.edit.EditUseCases
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyUseCases
import io.github.johnnycube.pock8s.feature.helm.HelmUseCases
import io.github.johnnycube.pock8s.feature.logs.LogsUseCases
import io.github.johnnycube.pock8s.feature.palette.PaletteUseCases
import io.github.johnnycube.pock8s.feature.portforward.PortForwardUseCases
import io.github.johnnycube.pock8s.feature.resources.ResourceListUseCases
import io.github.johnnycube.pock8s.feature.settings.SettingsUseCases
import io.github.johnnycube.pock8s.feature.settings.descriptors.DescriptorsUseCases
import io.github.johnnycube.pock8s.feature.settings.licences.LicencesUseCases
import io.github.johnnycube.pock8s.feature.shell.ShellUseCases
import io.github.johnnycube.pock8s.feature.shell.home.HomeUseCases
import io.github.johnnycube.pock8s.feature.terminal.TerminalUseCases
import io.github.johnnycube.pock8s.ui.action.ConfirmedWrites
import io.github.johnnycube.pock8s.ui.action.PackActionUseCases
import io.github.johnnycube.pock8s.ui.action.StandardActionUseCases
import io.github.johnnycube.pock8s.ui.metrics.PrometheusFeed
import io.github.johnnycube.pock8s.ui.metrics.UsageFeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * Singletons of the app: clocks, guard, the persistence, vault and gateway adapters behind the domain's ports, the app
 * lock, and the use cases of the shell, the palette, the browse screens (list, detail, events, logs) and the settings. The session
 * factory is the demo cluster's in front of the gateway's, the same in every build: the demo answers from memory, every other
 * cluster goes to the gateway.
 */
@DependencyGraph(AppScope::class)
interface AppGraph {
    /** The app's one clock, which the screens tell their ages by. */
    val clock: Clock
    val actionGuard: ActionGuard
    val writeWindow: WriteWindow

    /**
     * The one reveal authority: built by Metro from its private `@Inject` constructor on [writeWindow]; the gateway's
     * sessions read a Secret's values only on its grants, which the graph test checks.
     */
    val secretReveals: SecretReveals

    /**
     * The one authority over a manifest's sealed values: built by Metro from its private `@Inject` constructor on
     * [writeWindow], whose lock drops every seal; its watchers run on [appScope] (graph test).
     */
    val manifestSeals: ManifestSeals

    /** The app's main-thread scope, which outlives every screen; the reveal's watchers run there (graph test). */
    val appScope: CoroutineScope

    /** The reveal's use cases, for its screens. */
    val openSecretReveal: OpenSecretReveal
    val revealSecretValue: RevealSecretValue

    /** The app's one Helm decoder, which the release read and the values reveal share. */
    val helmDecoder: HelmDecoder

    /** Helm releases: the release list and one release, read-only. */
    val helmUseCases: HelmUseCases
    val appLock: AppLock

    /** Another app's request to open a cluster, waiting for the shell after the unlock (`OpenClusterActivity`). */
    val clusterOpenRequests: ClusterOpenRequests

    /**
     * For the test that the lock holds itself off for as long as the login has. Only the login itself starts such a wait
     * (`WriteGateArchitectureTest`).
     */
    val pendingLogins: PendingLogins
    val clipboard: SensitiveClipboard
    val credentialVault: KeystoreCredentialVault
    val reauthVerifier: KeystoreReauthVerifier
    val foregroundActivities: ForegroundActivities
    val shellUseCases: ShellUseCases
    val paletteUseCases: PaletteUseCases
    val clustersUseCases: ClustersUseCases
    val kubeconfigPickers: AndroidKubeconfigPickers
    val textFilePicker: AndroidTextFilePicker
    val actionLogFiles: AndroidActionLogFiles
    val localNetworkAccess: AndroidLocalNetworkAccess
    val resourceListUseCases: ResourceListUseCases
    val detailUseCases: DetailUseCases
    val editUseCases: EditUseCases
    val applyUseCases: ApplyUseCases
    val accessUseCases: AccessUseCases
    val logsUseCases: LogsUseCases
    val terminalUseCases: TerminalUseCases
    val portForwardUseCases: PortForwardUseCases
    val portForwards: PortForwards
    val notificationAccess: AndroidNotificationAccess
    val homeUseCases: HomeUseCases
    val settingsUseCases: SettingsUseCases
    val licencesUseCases: LicencesUseCases
    val appSettings: ObserveAppSettings
    val clusterRepository: ClusterRepository
    val identityRepository: IdentityRepository
    val identityConsentStore: IdentityConsentStore

    /** Keeps a new cluster and its credential together; the graph test checks that the import and the sweep share it. */
    val clusterStore: ClusterStore

    /** The sweep after every unlock, through [clusterStore] and on [localDatabase]. */
    val sweepAfterUnlock: SweepAfterUnlock

    /** The encrypted database as a whole, for `DatabaseGate`; the repositories share its driver. */
    val localDatabase: LocalDatabase

    /** Reset local data, from the database screen. */
    val localDataReset: LocalDataReset

    val importKubeconfig: ImportKubeconfig
    val removeCluster: RemoveCluster

    /** Every session of the app comes from here; the graph test checks what the demo cluster's part of it is built on. */
    val clusterSessionFactory: ClusterSessionFactory

    /** What opens every session; the graph test checks that it makes them through the factory above. */
    val clusterSessions: ClusterSessions

    /** The one action log, which the write gate, the dry run and the export share; the graph test checks that it leaves the demo out. */
    val actionLog: ActionLogStore
    val navigationStateStore: NavigationStateStore

    /** For the login link activity, which hands the app link's callback URL to the waiting login. */
    val kubeGateway: KubeGateway

    /** The one write channel; the graph test checks that it and the gateway hold [actionGuard]. */
    val kubeWriteChannels: KubeWriteChannels

    /** The process's fingerprint key of masked values; the graph test checks that the gateway's edit port masks with it. */
    val maskFingerprints: MaskFingerprints

    /**
     * The one way a write reaches a cluster, with its plan and its dry run. The terminal takes its pieces through
     * [terminalUseCases], the standard actions through `StandardActionUseCases`; the YAML edit will take them from
     * here.
     */
    val planWrite: PlanWrite
    val writeGate: WriteGate
    val previewWrite: PreviewWrite

    /**
     * Descriptors: the one runtime holds the catalog of the built-in packs and the user's files. The application loads
     * it at start off the main thread (`DescriptorStartup`); the list reads it through `ObserveDescribedList`.
     */
    val loadDescriptors: LoadDescriptors

    /** Loads the packs and the user's trusted files: at start and after every trust or removal. */
    val reloadDescriptors: ReloadDescriptors

    /** Runs those loads at start and after every open of [localDatabase]; the application starts it, the gate waits for it. */
    val descriptorStartup: DescriptorStartup
    val descriptorsUseCases: DescriptorsUseCases
    val observeKindComfort: ObserveKindComfort
    val descriptorRuntime: DescriptorRuntime

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Provides application: Application): AppGraph
    }

    @Provides
    fun provideShellUseCases(
        observeBrowseContext: ObserveBrowseContext,
        observeClusters: ObserveClusters,
        observeNamespaces: ObserveNamespaces,
        observeKinds: ObserveKinds,
        observeHistory: ObserveHistory,
        switchCluster: SwitchCluster,
        switchNamespace: SwitchNamespace,
        switchKind: SwitchKind,
        setFavourite: SetFavourite,
        switchToObject: SwitchToObject,
        pinCluster: PinCluster,
        observeWriteWindows: ObserveWriteWindows,
        requestWriteWindow: RequestWriteWindow,
        closeWriteWindow: CloseWriteWindow,
        observePortForwards: ObservePortForwards,
        observeClusterOpens: ObserveClusterOpens,
        openRequestedCluster: OpenRequestedCluster,
        writes: ConfirmedWrites,
    ): ShellUseCases = ShellUseCases(
        observeBrowseContext, observeClusters, observeNamespaces, observeKinds, observeHistory,
        switchCluster, switchNamespace, switchKind, setFavourite, switchToObject, pinCluster,
        observeWriteWindows, requestWriteWindow, closeWriteWindow, observePortForwards,
        observeClusterOpens, openRequestedCluster, writes,
    )

    /** One instance for the app: its refresh bounds how many clusters read their lists at the same time. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideHomeUseCases(
        observeClusters: ObserveClusters,
        observeLastKnown: ObserveLastKnownSummaries,
        observeLiveClusters: ObserveLiveClusters,
        refresh: RefreshClusterSummaries,
        addDemoCluster: AddDemoCluster,
        openDemoCluster: OpenDemoCluster,
        timeSource: TimeSource.WithComparableMarks,
    ): HomeUseCases =
        HomeUseCases(observeClusters, observeLastKnown, observeLiveClusters, refresh, addDemoCluster, openDemoCluster, timeSource)

    /**
     * One for the app: what the user confirmed is carried out in the app's scope, so it goes on when its screen is gone,
     * and the shell says how it ended. The guard still stops what was not sent when the app locks or the write window closes.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun provideConfirmedWrites(appScope: CoroutineScope): ConfirmedWrites = ConfirmedWrites(appScope)

    @Provides
    fun providePaletteUseCases(
        resolve: ResolvePaletteCommand,
        checkVerb: CheckPaletteVerb,
        suggest: ObservePaletteSuggestions,
        observeBrowseContext: ObserveBrowseContext,
        observeClusters: ObserveClusters,
        observeKinds: ObserveKinds,
        observeDescribedList: ObserveDescribedList,
        observeHistory: ObserveHistory,
        recordCommand: RecordPaletteCommand,
        setFavourite: SetFavourite,
        switchCluster: SwitchCluster,
        switchNamespace: SwitchNamespace,
        switchKind: SwitchKind,
        saveListText: SaveListText,
        observeKindAliases: ObserveKindAliases,
        searchClusters: SearchAcrossClusters,
    ): PaletteUseCases = PaletteUseCases(
        resolve, checkVerb, suggest, observeBrowseContext, observeClusters, observeKinds, observeDescribedList, observeHistory,
        recordCommand, setFavourite, switchCluster, switchNamespace, switchKind, saveListText, observeKindAliases,
        searchClusters,
    )

    @Provides
    fun provideClustersUseCases(
        observeClusters: ObserveClusters,
        previewKubeconfig: PreviewKubeconfig,
        importKubeconfig: ImportKubeconfig,
        addCluster: AddCluster,
        probeServer: ProbeServer,
        pinServerCa: PinServerCa,
        acceptCaChange: AcceptCaChange,
        observeClusterIdentity: ObserveClusterIdentity,
        grantServerConsent: GrantServerConsent,
        loginIdentity: LoginIdentity,
        renameCluster: RenameCluster,
        changeClusterSafety: ChangeClusterSafety,
        reauthenticate: Reauthenticate,
        removeCluster: RemoveCluster,
        observeVaultState: ObserveVaultState,
        requestLocalNetworkAccess: RequestLocalNetworkAccess,
        changeLoginRedirect: ChangeLoginRedirect,
        confirmIdentity: ConfirmIdentity,
        restoreCredential: RestoreCredential,
        addDemoCluster: AddDemoCluster,
        openDemoCluster: OpenDemoCluster,
        observeClusterSettings: ObserveClusterSettings,
        observePrometheusDetection: ObservePrometheusDetection,
        changePrometheusMode: ChangePrometheusMode,
        savePrometheusEndpoint: SavePrometheusEndpoint,
        dismissPrometheusWarning: DismissPrometheusWarning,
        detectPrometheus: DetectPrometheus,
        changeHoldAnswer: ChangeHoldAnswer,
    ): ClustersUseCases = ClustersUseCases(
        observeClusters, previewKubeconfig, importKubeconfig, addCluster, probeServer, pinServerCa, acceptCaChange,
        observeClusterIdentity, grantServerConsent, loginIdentity, renameCluster, changeClusterSafety, reauthenticate,
        removeCluster, observeVaultState, requestLocalNetworkAccess, changeLoginRedirect,
        confirmIdentity, restoreCredential, addDemoCluster, openDemoCluster,
        prometheus = PrometheusSettingUseCases(
            observeClusterSettings,
            observePrometheusDetection,
            changePrometheusMode,
            savePrometheusEndpoint,
            dismissPrometheusWarning,
            detectPrometheus,
        ),
        confirmation = ConfirmationSettingUseCases(observeClusterSettings, changeHoldAnswer),
    )

    /** Android 17's local network permission; app-scoped so an answer that arrives after a rotation finds its waiter. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideLocalNetworkAccess(application: Application): AndroidLocalNetworkAccess = AndroidLocalNetworkAccess(application)

    @Binds
    val AndroidLocalNetworkAccess.bindLocalNetworkAccess: LocalNetworkAccess

    /** Whether the forwards' notification can show; app-scoped like the local network permission, for the same reason. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideNotificationAccess(application: Application): AndroidNotificationAccess = AndroidNotificationAccess(application)

    @Binds
    val AndroidNotificationAccess.bindNotificationAccess: NotificationAccess

    /**
     * The document picker and the QR scanner of the add flow; app-scoped so a result survives a rotation. A document
     * picked while the app is locked is read after the unlock; a code scanned at or after a lock is dropped.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun provideKubeconfigPickers(application: Application, appLock: AppLock, reader: DocumentReader): AndroidKubeconfigPickers =
        AndroidKubeconfigPickers(application, appLock.state, reader)

    /**
     * The manifest's Open file; app-scoped so a result survives a rotation. A document picked while the app is locked
     * is read after the unlock, never before.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun provideTextFilePicker(appLock: AppLock, reader: DocumentReader): AndroidTextFilePicker =
        AndroidTextFilePicker(reader, appLock.state.map { it == LockState.Unlocked })

    /**
     * The one reader of picked documents, for the kubeconfig import and the manifest's Open file alike: its cap of
     * [DocumentReader.READS_AT_ONCE] reads is the app's, not a screen's.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun provideDocumentReader(application: Application): DocumentReader = DocumentReader(application.contentResolver)

    /** Descriptor YAML through the gateway's reader (kube-kmp), with the descriptor limits; pure, so not scoped. */
    @Provides
    fun provideDescriptorTexts(): DescriptorTexts = KubeDescriptorTexts()

    @Provides
    fun provideDescriptorPacks(): DescriptorPacks = BuiltInPacks()

    /**
     * Helm's stored releases, inflated with java.util.zip within the domain's limits. One for the app: its use cases share
     * it (the decoder's gate is process-wide besides, so the bound on memory holds however it is wired).
     */
    @Provides
    @SingleIn(AppScope::class)
    fun provideHelmDecoder(): HelmDecoder = HelmDecoders.jvm()

    /** metrics-server's answers read within the domain's limits; pure, one for the app like the Helm decoder. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideMetricsDecoder(): MetricsDecoder = MetricsDecoders.json()

    /** Prometheus's answers read strictly within the domain's limits; pure, one for the app. */
    @Provides
    @SingleIn(AppScope::class)
    fun providePrometheusDecoder(): PrometheusDecoder = PrometheusDecoders.json()

    /** One catalog for the app: every screen and every cluster sees the same descriptors. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideDescriptorRuntime(): DescriptorRuntime = DescriptorsRuntime()

    /** The import's check of a user's file, by the runtime's own parser and limits; pure, so not scoped. */
    @Provides
    fun provideDescriptorInspector(): DescriptorInspector = DescriptorsInspector()

    /** The user's descriptor files in the encrypted database. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideUserDescriptorStore(database: Pock8sDatabase): UserDescriptorStore = SqlUserDescriptorStore(database, Dispatchers.IO)

    /** One for the app, so loads after a trust and at start run one at a time. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideReloadDescriptors(store: UserDescriptorStore, load: LoadDescriptors): ReloadDescriptors =
        ReloadDescriptors(store, load, Dispatchers.Default)

    @Provides
    @SingleIn(AppScope::class)
    fun provideDescriptorStartup(reload: ReloadDescriptors, database: LocalDatabase, scope: CoroutineScope): DescriptorStartup =
        DescriptorStartup(reload, database, scope)

    @Provides
    fun provideDescriptorsUseCases(
        observeUserDescriptors: ObserveUserDescriptors,
        importDescriptorFile: ImportDescriptorFile,
        reviewStoredDescriptor: ReviewStoredDescriptor,
        trustDescriptor: TrustDescriptor,
        removeDescriptor: RemoveDescriptor,
        observeVaultState: ObserveVaultState,
    ): DescriptorsUseCases = DescriptorsUseCases(
        observeUserDescriptors,
        importDescriptorFile,
        reviewStoredDescriptor,
        trustDescriptor,
        removeDescriptor,
        observeVaultState,
    )

    /**
     * The save dialog of the action log export; app-scoped so a result survives a rotation. A place picked while the app
     * is locked is written to after the unlock, never before.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun provideActionLogFiles(application: Application, appLock: AppLock): AndroidActionLogFiles =
        AndroidActionLogFiles(application.contentResolver, appLock.state.map { it == LockState.Unlocked })

    @Provides
    fun provideResourceListUseCases(
        observeDescribedList: ObserveDescribedList,
        observeListPrefs: ObserveListPrefs,
        saveListPrefs: SaveListPrefs,
        observeListTextChanges: ObserveListTextChanges,
        resolveDrill: ResolveDrill,
        switchNamespace: SwitchNamespace,
        requestLocalNetworkAccess: RequestLocalNetworkAccess,
        observeClusters: ObserveClusters,
        checkAccess: CheckAccess,
        standardActions: StandardActionUseCases,
        observeUsage: ObserveUsage,
    ): ResourceListUseCases = ResourceListUseCases(
        observeDescribedList, observeListPrefs, saveListPrefs, observeListTextChanges, resolveDrill, switchNamespace,
        requestLocalNetworkAccess, observeClusters, checkAccess, standardActions,
        observeUsage = UsageFeed { cluster, target -> observeUsage(cluster, target) },
    )

    /** The standard actions of the list's sheet and the detail; every write goes through the plan, dry run and gate. */
    @Provides
    fun provideStandardActionUseCases(
        observeObject: ObserveObject,
        readRolloutHistory: ReadRolloutHistory,
        prepareAction: PrepareAction,
        planWrite: PlanWrite,
        previewWrite: PreviewWrite,
        writeGate: WriteGate,
        requestWriteWindow: RequestWriteWindow,
        observeClusters: ObserveClusters,
        writes: ConfirmedWrites,
    ): StandardActionUseCases = StandardActionUseCases(
        observeObject,
        readRolloutHistory,
        prepareAction,
        planWrite,
        previewWrite,
        writeGate,
        requestWriteWindow,
        observeClusters,
        writes,
    )

    /**
     * A built-in pack's actions on the detail: prepared, dry-run and sent through the domain's descriptor use cases,
     * that is `PlanWrite`, `PreviewWrite` and `WriteGate`, like every other write.
     */
    @Provides
    fun providePackActionUseCases(
        prepareDescriptorAction: PrepareDescriptorAction,
        previewDescriptorAction: PreviewDescriptorAction,
        runDescriptorAction: RunDescriptorAction,
        requestWriteWindow: RequestWriteWindow,
        observeClusters: ObserveClusters,
        writes: ConfirmedWrites,
    ): PackActionUseCases = PackActionUseCases(
        prepareDescriptorAction,
        previewDescriptorAction,
        runDescriptorAction,
        requestWriteWindow,
        observeClusters,
        writes,
    )

    /** One for the app: the palette's `/text` reaches the list on screen through it. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideListTextChanges(): ListTextChanges = ListTextChanges()

    @Provides
    fun provideDetailUseCases(
        observeObject: ObserveObject,
        observeEvents: ObserveEvents,
        getObjectYaml: GetObjectYaml,
        observeKinds: ObserveKinds,
        resolveDrill: ResolveDrill,
        switchNamespace: SwitchNamespace,
        requestLocalNetworkAccess: RequestLocalNetworkAccess,
        observeClusters: ObserveClusters,
        checkAccess: CheckAccess,
        observeAccessChanges: ObserveAccessChanges,
        describeField: DescribeField,
        standardActions: StandardActionUseCases,
        requestSecretReveal: RequestSecretReveal,
        revealSecretValue: RevealSecretValue,
        observeDescribedObject: ObserveDescribedObject,
        packActions: PackActionUseCases,
        observeUsage: ObserveUsage,
        observePrometheus: ObservePrometheus,
        dismissPrometheusWarning: DismissPrometheusWarning,
    ): DetailUseCases = DetailUseCases(
        observeObject, observeEvents, getObjectYaml, observeKinds, resolveDrill, switchNamespace, requestLocalNetworkAccess,
        observeClusters, checkAccess, observeAccessChanges, describeField, standardActions, requestSecretReveal, revealSecretValue,
        observeDescribedObject, packActions,
        observeUsage = UsageFeed { cluster, target -> observeUsage(cluster, target) },
        prometheus = object : PrometheusFeed {
            override fun observe(cluster: ClusterId, target: UsageTarget) = observePrometheus(cluster, target)

            override suspend fun dismiss(cluster: ClusterId, warning: PrometheusWarning) = dismissPrometheusWarning(cluster, warning)
        },
    )

    /** The YAML editor's steps: every save through the guard's dry-run receipt and the write gate. */
    @Provides
    fun provideEditUseCases(
        openEdit: OpenEdit,
        prepareEdit: PrepareEdit,
        previewEdit: PreviewEdit,
        applyEdit: ApplyEdit,
        readEditConflict: ReadEditConflict,
        rebaseEdit: RebaseEdit,
        requestWriteWindow: RequestWriteWindow,
        observeClusters: ObserveClusters,
    ): EditUseCases =
        EditUseCases(openEdit, prepareEdit, previewEdit, applyEdit, readEditConflict, rebaseEdit, requestWriteWindow, observeClusters)

    /**
     * The apply screen: it reads and checks a manifest, and applies one object at a time through the dry run, its diff,
     * the confirmation of exactly it and the guard, as the edit screen saves.
     */
    @Provides
    fun provideApplyUseCases(
        readManifest: ReadManifest,
        removeServerFields: RemoveServerFields,
        observeClusters: ObserveClusters,
        observeNamespaces: ObserveNamespaces,
        observeVaultState: ObserveVaultState,
        observeSessionRenewals: ObserveSessionRenewals,
        prepareManifest: PrepareManifest,
        previewManifest: PreviewManifest,
        forceManifest: ForceManifest,
        leaveFieldsToOwners: LeaveFieldsToOwners,
        applyManifest: ApplyManifest,
        requestWriteWindow: RequestWriteWindow,
        sealManifest: SealManifest,
        requestSealedReveal: RequestSealedReveal,
        revealSealedValue: RevealSealedValue,
    ): ApplyUseCases = ApplyUseCases(
        readManifest, removeServerFields, observeClusters, observeNamespaces, observeVaultState, observeSessionRenewals,
        prepareManifest, previewManifest, forceManifest, leaveFieldsToOwners, applyManifest, requestWriteWindow,
        sealManifest, requestSealedReveal, revealSealedValue,
    )

    @Provides
    fun provideHelmUseCases(
        listHelmReleases: ListHelmReleases,
        readHelmHistory: ReadHelmHistory,
        readHelmRelease: ReadHelmRelease,
        diffHelmRevisions: DiffHelmRevisions,
        requestSecretReveal: RequestSecretReveal,
        revealHelmValues: RevealHelmValues,
        requestLocalNetworkAccess: RequestLocalNetworkAccess,
        observeClusters: ObserveClusters,
    ): HelmUseCases = HelmUseCases(
        listHelmReleases,
        readHelmHistory,
        readHelmRelease,
        diffHelmRevisions,
        requestSecretReveal,
        revealHelmValues,
        requestLocalNetworkAccess,
        observeClusters,
    )

    @Provides
    fun provideAccessUseCases(
        observeAccess: ObserveAccess,
        invalidateAccess: InvalidateAccess,
        requestLocalNetworkAccess: RequestLocalNetworkAccess,
        observeClusters: ObserveClusters,
    ): AccessUseCases = AccessUseCases(observeAccess, invalidateAccess, requestLocalNetworkAccess, observeClusters)

    @Provides
    fun provideLogsUseCases(
        followLogs: FollowLogs,
        requestLocalNetworkAccess: RequestLocalNetworkAccess,
        observeClusters: ObserveClusters,
    ): LogsUseCases = LogsUseCases(followLogs, requestLocalNetworkAccess, observeClusters)

    /** The terminal reaches the exec port only through the write gate (`OpenExecSession`), after the guard's plan. */
    @Provides
    fun provideTerminalUseCases(
        planWrite: PlanWrite,
        requestWriteWindow: RequestWriteWindow,
        openExecSession: OpenExecSession,
        observeClusters: ObserveClusters,
    ): TerminalUseCases = TerminalUseCases(planWrite, requestWriteWindow, openExecSession, observeClusters)

    /** The start screen and the tray reach the port-forward port only through the write gate (`StartPortForward`). */
    @Provides
    fun providePortForwardUseCases(
        resolve: ResolvePortForwardChoices,
        planWrite: PlanWrite,
        requestWriteWindow: RequestWriteWindow,
        start: StartPortForward,
        observe: ObservePortForwards,
        stop: StopPortForward,
        dismiss: DismissPortForward,
        checkAccess: CheckAccess,
        observeClusters: ObserveClusters,
        checkNotifications: CheckForwardNotifications,
        requestNotifications: RequestForwardNotifications,
    ): PortForwardUseCases = PortForwardUseCases(
        resolve, planWrite, requestWriteWindow, start, observe, stop, dismiss, checkAccess, observeClusters, checkNotifications,
        requestNotifications,
    )

    /** The browser, for the fixed addresses of [io.github.johnnycube.pock8s.domain.model.WebLink]. */
    @Provides
    fun provideWebBrowser(application: Application): WebBrowser = AndroidWebBrowser(application)

    /** Asks the app lock itself: the vault may lock a moment after the lock screen shows. */
    @Provides
    fun provideOpenWebLink(browser: WebBrowser, appLock: AppLock): OpenWebLink = OpenWebLink(browser) { appLock.unlocked }

    @Provides
    fun provideSettingsUseCases(
        observeAppSettings: ObserveAppSettings,
        changeTheme: ChangeTheme,
        changeRowSize: ChangeRowSize,
        changeLockTimeout: ChangeLockTimeout,
        reauthenticate: Reauthenticate,
        observeActionLogSize: ObserveActionLogSize,
        exportActionLog: ExportActionLog,
        openWebLink: OpenWebLink,
        observeClusters: ObserveClusters,
        actionLogFiles: AndroidActionLogFiles,
        clock: Clock,
    ): SettingsUseCases = SettingsUseCases(
        observeAppSettings,
        changeTheme,
        changeRowSize,
        changeLockTimeout,
        reauthenticate,
        observeActionLogSize,
        exportActionLog,
        openWebLink,
        observeClusters,
        actionLogFiles,
        clock,
    )

    @Provides
    fun provideLicencesUseCases(readLicenceFile: ReadLicenceFile): LicencesUseCases = LicencesUseCases(readLicenceFile)

    @Provides
    @SingleIn(AppScope::class)
    fun provideClock(): Clock = Clock.System

    /** Monotonic time for idle timeouts and TTLs that keeps counting in deep sleep and ignores the user's clock. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideTimeSource(): TimeSource.WithComparableMarks = ElapsedRealtimeTimeSource

    @Provides
    fun provideTimeToAct(application: Application): TimeToAct = AndroidTimeToAct(application)

    /** Main-thread scope for the app lock, whose state must change before the next frame. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideAppScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Every port-forward of the app. Its own scope off the main thread, since the forwards outlive every screen; on the
     * clock that counts deep sleep, so the maximum duration does not pause in a pocket.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun providePortForwards(timeSource: TimeSource.WithComparableMarks): PortForwards = PortForwards(timeSource, Dispatchers.Default)

    @Provides
    fun provideSha256(): Sha256 = Sha256 { input -> MessageDigest.getInstance("SHA-256").digest(input) }

    // The write authority (WriteWindow, ActionGuard, OpenWriteWindow, WriteGate, PreviewWrite) comes from the domain's
    // `@Inject` constructors, which are private: no other code builds a second one. The window and the guard take the
    // time source above, which counts deep sleep, so a window, a permit's delete delay and its lifetime cannot pause in a
    // pocket; the window opens with the re-authentication verifier bound below, fixed for its life.

    @Provides
    fun provideIdGenerator(): IdGenerator = IdGenerator { UUID.randomUUID().toString() }

    /**
     * The platform's secure generator, for keys and nonces that live in memory only: the key of [MaskFingerprints] (a
     * singleton of the domain, built by Metro) and the nonce of every opened edit.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun provideSecureRandomBytes(): SecureRandomBytes {
        val random = SecureRandom()
        return SecureRandomBytes { count -> ByteArray(count).also(random::nextBytes) }
    }

    // Persistence (data-db). Statements run on the IO dispatcher. The database opens after the unlock (`DatabaseGate`), or on
    // the first statement.

    @Provides
    @SingleIn(AppScope::class)
    fun provideLocalDatabase(application: Application): SqlLocalDatabase = Storage.database(application)

    @Provides
    fun bindLocalDatabase(database: SqlLocalDatabase): LocalDatabase = database

    @Provides
    @SingleIn(AppScope::class)
    fun provideDatabase(local: SqlLocalDatabase): Pock8sDatabase = local.database

    @Provides
    @SingleIn(AppScope::class)
    fun provideLocalDataReset(reset: ResetLocalData, scope: CoroutineScope): LocalDataReset = LocalDataReset(reset::invoke, scope)

    @Provides
    @SingleIn(AppScope::class)
    fun provideClusterRepository(database: Pock8sDatabase): ClusterRepository = SqlClusterRepository(database, Dispatchers.IO)

    @Provides
    @SingleIn(AppScope::class)
    fun provideIdentityRepository(database: Pock8sDatabase): IdentityRepository = SqlIdentityRepository(database, Dispatchers.IO)

    @Provides
    @SingleIn(AppScope::class)
    fun provideConsentStore(database: Pock8sDatabase): IdentityConsentStore = SqlIdentityConsentStore(database, Dispatchers.IO)

    @Provides
    @SingleIn(AppScope::class)
    fun provideNavigationStateStore(database: Pock8sDatabase): NavigationStateStore =
        SqlNavigationStateStore(database, Dispatchers.IO)

    /** Home's last summary per cluster: numbers and a time, no object names (spec, "Persistence"). */
    @Provides
    @SingleIn(AppScope::class)
    fun provideClusterSummaryStore(database: Pock8sDatabase): ClusterSummaryStore = SqlClusterSummaryStore(database, Dispatchers.IO)

    /** What the user set per cluster beyond its connection, one document each; configuration only, nothing secret. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideClusterSettingsStore(database: Pock8sDatabase): ClusterSettingsStore = SqlClusterSettingsStore(database, Dispatchers.IO)

    @Provides
    @SingleIn(AppScope::class)
    fun provideSecurityLog(database: Pock8sDatabase, clock: Clock): SqlSecurityLog = SqlSecurityLog(database, Dispatchers.IO, clock)

    @Binds
    val SqlSecurityLog.bindSecurityLog: SecurityLog

    @Binds
    val SqlSecurityLog.bindSecurityAuditLog: SecurityAuditLog

    /**
     * The action log (spec, "Production guard rails"): every confirmed write on a real cluster, local and append-only. What is
     * done on the demo cluster is left out; the store behind is made here, so nothing in the graph can take it without that.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun provideActionLog(database: Pock8sDatabase): ActionLogStore = DemoActionLog(SqlActionLog(database, Dispatchers.IO))

    /** For the gateway adapter's discovery and OpenAPI lookups. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideHttpCache(database: Pock8sDatabase, clock: Clock): SqlHttpCache = SqlHttpCache(database, Dispatchers.IO, clock)

    /** Theme and lock timeout, read once at creation: the lock screen and the lock need them before the database opens. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideAppSettingsStore(application: Application): FileAppSettingsStore =
        FileAppSettingsStore(Storage.appSettingsFile(application), Dispatchers.IO)

    @Binds
    val FileAppSettingsStore.bindAppSettingsStore: AppSettingsStore

    /** The licence texts of the Licences screen: the APK's own assets, no network. */
    @Provides
    fun provideLicenceTexts(application: Application): LicenceTexts = AssetLicenceTexts(application.assets, Dispatchers.IO)

    // Vault and re-authentication (data-vault).

    @Provides
    @SingleIn(AppScope::class)
    fun provideForegroundActivities(): ForegroundActivities = ForegroundActivities()

    @Provides
    @SingleIn(AppScope::class)
    fun provideUserAuthenticator(activities: ForegroundActivities): UserAuthenticator = BiometricPromptAuthenticator(activities)

    /**
     * Software keys only in a debuggable build, which the policy checks itself: the emulator's KeyMint is software, and
     * the lock screen says so whenever it is in use. A release build refuses them.
     */
    @Provides
    fun provideSoftwareKeyPolicy(application: Application): SoftwareKeyPolicy = SoftwareKeyPolicy.allowWhenDebuggable(application)

    @Provides
    @SingleIn(AppScope::class)
    fun provideVaultKey(application: Application, softwareKeys: SoftwareKeyPolicy): WrappingKey =
        KeystoreWrappingKey(application, KeystoreWrappingKey.VAULT_ALIAS, userAuthentication = true, softwareKeys = softwareKeys)

    @Provides
    @SingleIn(AppScope::class)
    fun provideCredentialVault(
        application: Application,
        vaultKey: WrappingKey,
        authenticator: UserAuthenticator,
        softwareKeys: SoftwareKeyPolicy,
    ): KeystoreCredentialVault =
        KeystoreCredentialVault(
            file = Storage.vaultFile(application),
            vaultKey = vaultKey,
            clientKeys = AndroidClientKeyStore(application, softwareKeys),
            authenticator = authenticator,
            unlockPrompt = AuthPrompt(
                title = application.getString(R.string.prompt_unlock_title),
                subtitle = application.getString(R.string.prompt_unlock_subtitle),
            ),
            ioContext = Dispatchers.IO,
        )

    @Binds
    val KeystoreCredentialVault.bindCredentialVault: CredentialVault

    @Provides
    @SingleIn(AppScope::class)
    fun provideReauthVerifier(
        application: Application,
        vaultKey: WrappingKey,
        authenticator: UserAuthenticator,
        timeSource: TimeSource.WithComparableMarks,
        clusters: ClusterRepository,
    ): KeystoreReauthVerifier {
        // Each purpose's prompt names what it confirms; a reveal names the Secret, its namespace and the cluster.
        val prompts = ReauthPrompts(application, clusters)
        return KeystoreReauthVerifier(vaultKey, authenticator, timeSource, Dispatchers.IO, prompts::promptFor)
    }

    @Binds
    val KeystoreReauthVerifier.bindReauthProofVerifier: ReauthProofVerifier

    /** The same verifier issues the proofs the settings screen asks for and redeems them in the guard. */
    @Provides
    fun provideReauthPrompt(verifier: KeystoreReauthVerifier): ReauthPrompt = ReauthPrompt { purpose -> verifier.authenticate(purpose) }

    // Sessions and the lock.

    @Binds
    val DefaultClusterSessions.bindClusterSessions: ClusterSessions

    // Gateway (data-kube): one set of HTTP engines and one OIDC session registry for the process.

    /**
     * The gateway sees the vault's client certificates and the database's document cache through its own small ports,
     * because data-kube may not depend on data-vault or data-db. Logins open in a Custom Tab of the user's browser.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun provideKubeGateway(
        application: Application,
        vault: KeystoreCredentialVault,
        identities: IdentityRepository,
        consent: IdentityConsentStore,
        clusters: ClusterRepository,
        httpCache: SqlHttpCache,
        activities: ForegroundActivities,
        localNetwork: LocalNetworkAccess,
        clock: Clock,
        timeSource: TimeSource.WithComparableMarks,
        channels: KubeWriteChannels,
        fingerprints: MaskFingerprints,
        random: SecureRandomBytes,
        reveals: SecretReveals,
    ): KubeGateway {
        val cache = object : ApiDocumentCache {
            override suspend fun get(cluster: ClusterId, path: String): ApiDocument? =
                httpCache.get(cluster, path)?.let { ApiDocument(it.etag, it.body) }

            override suspend fun put(cluster: ClusterId, path: String, etag: String?, body: ByteArray) {
                httpCache.put(cluster, path, etag, body)
            }
        }
        val browser = CustomTabsLoginBrowser(application, activities)
        return KubeGateway.create(
            GatewayPorts(vault, identities, consent, clusters, browser, cache, localNetwork),
            clientKeys = { ref -> vault.clientIdentity(ref).map { ClientKeyManager(it.id, it.keyManager(), it::failure) } },
            // The graph's one write channel: the sessions' write, exec and port-forward ports, bound to the graph's guard.
            channels = channels,
            // The graph's one fingerprint key: every session's edit port and its write channel's answers mask with it.
            masking = EditMasking(fingerprints, random),
            // The graph's one reveal authority: every session reads a Secret's values only on its grants.
            reveals = reveals,
            clock = clock,
            // Cached permissions age with the time that keeps counting in deep sleep.
            timeSource = timeSource,
        )
    }

    /**
     * The demo cluster stands in front of the gateway: its id alone gets a session that answers from memory, with no way to the
     * gateway, the vault or a name lookup. Its changes need a ticket of the graph's one guard, its Helm values a grant of the
     * graph's one reveal authority, as the gateway's do. One for the app, as it holds what was changed in the demo.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun provideClusterSessionFactory(
        gateway: KubeGateway,
        guard: ActionGuard,
        reveals: SecretReveals,
        clock: Clock,
        timeSource: TimeSource.WithComparableMarks,
    ): ClusterSessionFactory =
        DemoSessionFactory(gateway.sessionFactory, guard, reveals, clock, timeSource, SystemLoopbackListeners)

    /** The row [AddDemoCluster] saves. */
    @Provides
    fun provideDemoCluster(): DemoCluster = DemoClusterRow()

    @Provides
    fun provideConnectionProbe(gateway: KubeGateway): ConnectionProbe = gateway.connectionProbe

    @Provides
    fun provideKubeconfigReader(gateway: KubeGateway): KubeconfigReader = gateway.kubeconfigReader

    @Provides
    fun provideOidcLogin(gateway: KubeGateway): OidcLogin = gateway.oidcLogin

    @Provides
    fun provideConnectionPool(gateway: KubeGateway): ConnectionPool = gateway.connectionPool

    @Provides
    fun provideTokenRefreshes(gateway: KubeGateway): TokenRefreshes = gateway.tokenRefreshes

    @Provides
    @SingleIn(AppScope::class)
    fun provideSensitiveClipboard(
        application: Application,
        scope: CoroutineScope,
        timeSource: TimeSource.WithComparableMarks,
    ): SensitiveClipboard = SensitiveClipboard(
        AndroidClipboardPort(application),
        scope,
        timeSource,
        interactive = AndroidScreenState(application)::isInteractive,
    )

    @Provides
    @SingleIn(AppScope::class)
    fun provideAppLock(
        unlockApp: UnlockApp,
        lockApp: LockApp,
        vault: KeystoreCredentialVault,
        writeWindow: WriteWindow,
        timeSource: TimeSource.WithComparableMarks,
        scope: CoroutineScope,
        clipboard: SensitiveClipboard,
        reauth: KeystoreReauthVerifier,
        pendingLogins: PendingLogins,
        settings: AppSettingsStore,
        application: Application,
        clusterOpens: ClusterOpenRequests,
        sweepAfterUnlock: SweepAfterUnlock,
        resetVault: ResetVault,
        database: LocalDatabase,
    ): AppLock = AppLock(
        unlockApp,
        lockApp,
        vault.state,
        writeWindow,
        timeSource,
        scope,
        onLock = {
            clipboard.onLock()
            reauth.revokeAll()
        },
        pendingLogins = pendingLogins.count,
        lockTimeout = { settings.settings.value.lockTimeout },
        canPrompt = { screenOnAndDeviceUnlocked(application) },
        onLockBegins = clusterOpens::lockBegan,
        onUnlocked = clusterOpens::unlocked,
        onBackgrounded = clusterOpens::wentToBackground,
        onPromptClosed = clipboard::retryDueClear,
        afterUnlock = sweepAfterUnlock::invoke,
        onDeviceLocked = database::deviceLocked,
        resetVaultUseCase = resetVault::invoke,
        loginTimeout = pendingLogins::newestLimit,
    )
}

/**
 * Created per active cluster; nothing is bound in it yet. What lives per cluster today (API client, watch caches,
 * permission cache, streams) is owned by the cluster's `ClusterSession`, which `ClusterSessions` disposes on lock
 * and when the cluster is removed; app-scoped use cases reach it by cluster id.
 */
@GraphExtension(ClusterScope::class)
interface ClusterGraph {
    val clusterId: ClusterId

    @ContributesTo(AppScope::class)
    @GraphExtension.Factory
    interface Factory {
        fun createClusterGraph(@Provides clusterId: ClusterId): ClusterGraph
    }
}
