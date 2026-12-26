package io.github.johnnycube.pock8s.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.johnnycube.pock8s.app.clipboard.ProvideClipboard
import io.github.johnnycube.pock8s.app.database.DatabaseGate
import io.github.johnnycube.pock8s.app.lock.LockGate
import io.github.johnnycube.pock8s.app.navigation.KeepRoutes
import io.github.johnnycube.pock8s.app.navigation.PaneScope
import io.github.johnnycube.pock8s.app.navigation.RouteScope
import io.github.johnnycube.pock8s.app.navigation.RouteViewModels
import io.github.johnnycube.pock8s.app.navigation.rememberRouteViewModels
import io.github.johnnycube.pock8s.app.platform.ProvideKeyboardPrivacy
import io.github.johnnycube.pock8s.app.platform.ProvideScreenReader
import io.github.johnnycube.pock8s.app.platform.ProvideTextFilePicker
import io.github.johnnycube.pock8s.data.vault.KeySecurityLevel
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.RowSize
import io.github.johnnycube.pock8s.feature.access.AccessArgs
import io.github.johnnycube.pock8s.feature.access.AccessRoute
import io.github.johnnycube.pock8s.feature.clusters.AddClusterRoute
import io.github.johnnycube.pock8s.feature.clusters.ClusterCredentialRoute
import io.github.johnnycube.pock8s.feature.clusters.ClusterListRoute
import io.github.johnnycube.pock8s.feature.clusters.ClusterLoginRoute
import io.github.johnnycube.pock8s.feature.clusters.ClusterSettingsRoute
import io.github.johnnycube.pock8s.feature.clusters.ConfirmIdentityRoute
import io.github.johnnycube.pock8s.feature.clusters.ServerTrustRoute
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterIntent
import io.github.johnnycube.pock8s.feature.clusters.add.AddClusterViewModel
import io.github.johnnycube.pock8s.feature.clusters.credential.ClusterCredentialViewModel
import io.github.johnnycube.pock8s.feature.clusters.credential.ConfirmIdentityViewModel
import io.github.johnnycube.pock8s.feature.clusters.list.ClusterListViewModel
import io.github.johnnycube.pock8s.feature.clusters.login.ClusterLoginViewModel
import io.github.johnnycube.pock8s.feature.clusters.settings.ClusterSettingsViewModel
import io.github.johnnycube.pock8s.feature.clusters.trust.ServerTrustViewModel
import io.github.johnnycube.pock8s.feature.detail.DetailArgs
import io.github.johnnycube.pock8s.feature.detail.DetailIntent
import io.github.johnnycube.pock8s.feature.detail.DetailRoute
import io.github.johnnycube.pock8s.feature.detail.DetailViewModel
import io.github.johnnycube.pock8s.feature.detail.edit.EditArgs
import io.github.johnnycube.pock8s.feature.detail.edit.EditIntent
import io.github.johnnycube.pock8s.feature.detail.edit.EditRoute
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyArgs
import io.github.johnnycube.pock8s.feature.events.EventsArgs
import io.github.johnnycube.pock8s.feature.events.EventsRoute
import io.github.johnnycube.pock8s.feature.helm.HelmListArgs
import io.github.johnnycube.pock8s.feature.helm.HelmListRoute
import io.github.johnnycube.pock8s.feature.helm.HelmReleaseArgs
import io.github.johnnycube.pock8s.feature.helm.HelmReleaseRoute
import io.github.johnnycube.pock8s.feature.logs.LogsArgs
import io.github.johnnycube.pock8s.feature.logs.LogsRoute
import io.github.johnnycube.pock8s.feature.palette.PaletteEffect
import io.github.johnnycube.pock8s.feature.palette.PaletteIntent
import io.github.johnnycube.pock8s.feature.palette.PaletteScreen
import io.github.johnnycube.pock8s.feature.palette.PaletteViewModel
import io.github.johnnycube.pock8s.feature.portforward.ActivityRoute
import io.github.johnnycube.pock8s.feature.portforward.PortForwardRoute
import io.github.johnnycube.pock8s.feature.resources.ResourceListArgs
import io.github.johnnycube.pock8s.feature.resources.ResourceListRoute
import io.github.johnnycube.pock8s.feature.settings.SettingsRoute
import io.github.johnnycube.pock8s.feature.settings.descriptors.DescriptorsRoute
import io.github.johnnycube.pock8s.feature.settings.licences.LicenceTextRoute
import io.github.johnnycube.pock8s.feature.settings.licences.LicencesRoute
import io.github.johnnycube.pock8s.feature.shell.PaletteRequest
import io.github.johnnycube.pock8s.feature.shell.ShellIntent
import io.github.johnnycube.pock8s.feature.shell.ShellRouteContent
import io.github.johnnycube.pock8s.feature.shell.ShellScreen
import io.github.johnnycube.pock8s.feature.shell.ShellState
import io.github.johnnycube.pock8s.feature.shell.ShellViewModel
import io.github.johnnycube.pock8s.feature.shell.home.HomeRoute
import io.github.johnnycube.pock8s.feature.terminal.TerminalArgs
import io.github.johnnycube.pock8s.feature.terminal.TerminalRoute
import io.github.johnnycube.pock8s.navigation.ClusterRoute
import io.github.johnnycube.pock8s.navigation.Route
import io.github.johnnycube.pock8s.ui.action.LeftWrites
import io.github.johnnycube.pock8s.ui.clipboard.rememberCopyText
import io.github.johnnycube.pock8s.ui.layout.AdaptiveLayout
import io.github.johnnycube.pock8s.ui.layout.LocalLargeRows
import io.github.johnnycube.pock8s.ui.layout.LocalLayoutClass
import io.github.johnnycube.pock8s.ui.overlay.LocalSystemBack
import io.github.johnnycube.pock8s.ui.theme.Pock8sColors
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import io.github.johnnycube.pock8s.ui.theme.themeVariantOf

/**
 * The composition root of the UI. It owns what no feature may know: which ViewModels exist, that the palette drives the
 * shell's navigator, and that the app lock hides everything behind the lock screen.
 *
 * [LockGate] composes the shell only while [AppLock][io.github.johnnycube.pock8s.app.lock.AppLock] says unlocked, so the
 * shell's ViewModels are created after the first unlock and nothing of a cluster is drawn before it. [DatabaseGate] then
 * composes the shell only once the encrypted database is open and the user's descriptors are loaded, and shows its own
 * screen when it does not open. The ViewModels belong to the activity's store, so rotation, resizing and split screen
 * keep them; what must outlive the process is in their `SavedStateHandle`. [AdaptiveLayout] measures the window, not the
 * screen, so a split-screen half gets the layout of its own width.
 *
 * The theme is the stored choice, read before the first frame and followed as it changes, so the lock screen and
 * everything behind it switch at once, without a restart; so does the size of rows and keys. [onWindowColors] hands the
 * palette to the activity for what Compose does not draw: the window background and the system bar icons.
 */
@Composable
fun Pock8sApp(graph: AppGraph, onWindowColors: (Pock8sColors) -> Unit = {}) {
    val settings by graph.appSettings().collectAsStateWithLifecycle()
    val variant = themeVariantOf(settings.theme, isSystemInDarkTheme())
    LaunchedEffect(variant) { onWindowColors(Pock8sColors.of(variant)) }
    Appearance(variant, settings.rowSize) {
        ProvideTextFilePicker(graph.textFilePicker) {
            ProvideClipboard(graph.clipboard) {
                ProvideKeyboardPrivacy {
                    AdaptiveLayout {
                        val lock = graph.appLock
                        val state by lock.state.collectAsStateWithLifecycle()
                        val keyLevel by graph.credentialVault.securityLevel.collectAsStateWithLifecycle()
                        // Outside the lock, so a state saved while the app is locked still holds every route's.
                        val routes = rememberRouteViewModels()
                        // The lock screen has it too.
                        ProvideScreenReader {
                            // The canvas and the content colour every screen expects at the root (`Themed` in ui-testing does the same).
                            // Test tags double as resource ids so the instrumented tests can tell the lock screen from the shell.
                            Surface(
                                modifier = Modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
                                color = Pock8sTheme.colors.canvas,
                                contentColor = Pock8sTheme.colors.text,
                            ) {
                                LockGate(
                                    state = state,
                                    softwareKeys = keyLevel == KeySecurityLevel.SOFTWARE,
                                    onUnlock = lock::unlock,
                                    onFocused = lock::unlockOnResume,
                                    onResetVault = lock::resetVault,
                                ) {
                                    Box(Modifier.fillMaxSize().testTag(APP_CONTENT_TAG)) {
                                        DatabaseGate(graph.localDatabase, graph.localDataReset, graph.descriptorStartup.loadedFor) {
                                            Unlocked(graph, routes)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** What the user chose for the look of the whole app: the theme and the size of rows and keys. */
@Composable
private fun Appearance(variant: ThemeVariant, rows: RowSize, content: @Composable () -> Unit) = Pock8sTheme(variant) {
    CompositionLocalProvider(LocalLargeRows provides (rows == RowSize.LARGE), content = content)
}

@Composable
private fun Unlocked(graph: AppGraph, routes: RouteViewModels) {
    val shell = viewModel { ShellViewModel(createSavedStateHandle(), graph.shellUseCases) }
    val palette = viewModel { PaletteViewModel(createSavedStateHandle(), graph.paletteUseCases, shell.navigator) }
    val state by shell.state.collectAsStateWithLifecycle()
    val writes by shell.writes.collectAsStateWithLifecycle()
    BackHandler(enabled = state.consumesBack) { shell.back() }
    ShellHost(
        state = state,
        onIntent = shell::onIntent,
        routes = routes,
        writes = writes,
        palette = { state.palette?.let { PaletteHost(palette, it, shell::onIntent) } },
        routeContent = { route -> RouteScreen(route, graph, shell, state, routes) },
    )
}

/**
 * The shell with the route ViewModels wired in: the stack's kept routes decide which ViewModels live ([KeepRoutes]), and
 * every route in [ownsViewModels] draws in a store of its own ([RouteStore]). Separate from [Unlocked] so a test can
 * compose it without the app graph.
 */
@Composable
internal fun ShellHost(
    state: ShellState,
    onIntent: (ShellIntent) -> Unit,
    routes: RouteViewModels,
    writes: List<LeftWrites> = emptyList(),
    palette: @Composable () -> Unit,
    routeContent: @Composable (Route) -> Unit,
) {
    KeepRoutes(routes, state.stack.kept.mapTo(HashSet()) { it.toString() })
    // An open sheet closes on Back before the screen below it moves: composed after the handlers of both, it wins.
    CompositionLocalProvider(LocalSystemBack provides { onBack -> BackHandler(onBack = onBack) }) {
        ShellScreen(
            state = state,
            onIntent = onIntent,
            writes = writes,
            palette = palette,
            routeContent = { route -> RouteStore(route, routes) { routeContent(route) } },
        )
    }
}

/**
 * The browse screens behind the shell's routes. Each route gets its own ViewModels in its own store ([RouteScope]), so
 * two lists of different kinds on the stack keep their own state, Back returns to a list as it was left, and a route
 * that left the stack for good takes its ViewModels with it: opened again, an edit starts from the object, not from a
 * discarded draft. The screens of which there is one keep the activity's store ([ownsViewModels]).
 *
 * Tablets show a detail beside its list in one of two ways, never both: when the list is the top route, its own pane
 * follows the selected row (the info zone selects); when a detail was drilled onto the stack above the list, the shell
 * splits the content area and the list gets no pane of its own.
 *
 * The add flow's ViewModel is not keyed, so a picked file or a half-filled form survives a step out to the trust or login
 * screen and back; it drops its secrets itself when the route leaves the stack. The per-cluster screens are keyed by
 * route, one ViewModel per cluster.
 */
@Composable
internal fun RouteStore(route: Route, routes: RouteViewModels, content: @Composable () -> Unit) {
    if (route.ownsViewModels) RouteScope(routes, route.toString(), content = content) else content()
}

/**
 * Whether a route's ViewModels live and go with it. Home, the app's settings, its licences, the cluster list and the
 * forwards' tray are one of a kind; the add flow's survives a step out to the trust or login screen and back.
 */
internal val Route.ownsViewModels: Boolean
    get() = when (this) {
        Route.Home, Route.Settings, Route.Licences, Route.Clusters, Route.Activity, Route.ImportCluster -> false
        else -> true
    }

/** The screen of [route]. Internal so a test can compose it with other use cases. */
@Composable
internal fun RouteScreen(route: Route, graph: AppGraph, shell: ShellViewModel, state: ShellState, routes: RouteViewModels) {
    // Null until the cluster list has loaded, as after a restore: the ViewModels follow the list and name the cluster then.
    val label = state.clusters.firstOrNull { it.badge.id == (route as? ClusterRoute)?.cluster }?.badge?.code
    when (route) {
        is Route.ResourceList -> {
            val list = viewModel(key = "list:$route") {
                graph.resourceListUseCases.viewModel(ResourceListArgs.of(route, label), shell.navigator)
            }
            val ownsPane = state.stack.top == route
            val overlay = state.hasOverlay
            ResourceListRoute(
                viewModel = list,
                detailPane = if (ownsPane) { ref, close -> PaneDetail(route, ref, label, graph, shell, routes, overlay, close) } else null,
            )
        }
        is Route.Detail -> {
            val detail = viewModel(key = "detail:$route") {
                val args = DetailArgs.of(route, label)
                graph.detailUseCases.viewModel(args, shell.navigator, createSavedStateHandle())
            }
            val routes = state.stack.routes
            val besideList = LocalLayoutClass.current.showsListAndDetail && routes.getOrNull(routes.lastIndex - 1) is Route.ResourceList
            FieldDescriptionBack(detail, overlay = state.hasOverlay)
            DetailRoute(
                viewModel = detail,
                onBack = if (besideList) null else ({ shell.back() }),
                onClose = if (besideList) ({ shell.back() }) else null,
            )
        }
        is Route.Events -> {
            val events = viewModel(key = "events:$route") {
                val args = EventsArgs(route.cluster, route.scope, label)
                graph.eventsUseCases.viewModel(args, shell.navigator, createSavedStateHandle())
            }
            EventsRoute(events)
        }
        is Route.Access -> AccessRoute(
            viewModel(key = "access:$route") {
                graph.accessUseCases.viewModel(AccessArgs.of(route, label), shell.navigator)
            },
        )
        is Route.HelmReleases -> HelmListRoute(
            viewModel(key = "helm-releases:$route") {
                graph.helmUseCases.listViewModel(HelmListArgs.of(route, label), shell.navigator)
            },
        )
        is Route.HelmRelease -> HelmReleaseRoute(
            viewModel(key = "helm-release:$route") {
                val args = HelmReleaseArgs.of(route, label)
                graph.helmUseCases.releaseViewModel(args, shell.navigator, createSavedStateHandle())
            },
        )
        is Route.Logs -> {
            val logs = viewModel(key = "logs:$route") {
                val args = LogsArgs.of(route, label)
                graph.logsUseCases.viewModel(args, shell.navigator, createSavedStateHandle())
            }
            LogsRoute(logs)
        }
        is Route.Terminal -> {
            // Keyed by route like the others; the ViewModel ends its shell when the route leaves the top of the stack.
            val terminal = viewModel(key = "terminal:$route") {
                val args = TerminalArgs.of(route, label)
                graph.terminalUseCases.viewModel(args, shell.navigator, createSavedStateHandle())
            }
            TerminalRoute(terminal)
        }
        is Route.Edit -> {
            val edit = viewModel(key = "edit:$route") {
                graph.editUseCases.viewModel(EditArgs(route.cluster, route.ref), shell.navigator, createSavedStateHandle())
            }
            val editState by edit.state.collectAsStateWithLifecycle()
            // A changed draft is asked about before Back drops it; an open palette, picker or request closes first.
            val overlay = state.hasOverlay
            BackHandler(enabled = editState.dirty && !overlay) { edit.onIntent(EditIntent.Leave) }
            EditRoute(edit)
        }
        is Route.Apply -> {
            val apply = viewModel(key = "apply:$route") {
                graph.applyUseCases.viewModel(ApplyArgs(route.cluster, route.namespace), shell.navigator, createSavedStateHandle())
            }
            ApplyBranch(apply, overlay = state.hasOverlay)
        }
        is Route.PortForward -> PortForwardRoute(
            viewModel(key = "portforward:$route") { graph.portForwardUseCases.viewModel(route, shell.navigator, createSavedStateHandle()) },
        )
        // Every forward of the app, on every cluster: one tray, however it was reached.
        Route.Activity -> ActivityRoute(viewModel(key = "activity") { graph.portForwardUseCases.activityViewModel() })
        Route.ImportCluster -> {
            val add = viewModel {
                AddClusterViewModel(createSavedStateHandle(), graph.clustersUseCases, shell.navigator, graph.kubeconfigPickers)
            }
            val addState by add.state.collectAsStateWithLifecycle()
            // Composed after the shell's handler, so it wins while enabled: Back steps through the flow, and on the
            // first step and the result the shell's handler leaves it. An open palette or picker closes first.
            val overlay = state.hasOverlay
            BackHandler(enabled = addState.backStaysInFlow && !overlay) { add.onIntent(AddClusterIntent.Back) }
            AddClusterRoute(add)
        }
        Route.Clusters -> ClusterListRoute(
            viewModel { ClusterListViewModel(graph.clustersUseCases, shell.navigator) },
            onBack = { shell.back() },
        )
        is Route.ServerTrust -> ServerTrustRoute(
            viewModel(key = "trust:$route") { ServerTrustViewModel(route.cluster, graph.clustersUseCases, shell.navigator) },
        )
        is Route.ClusterLogin -> ClusterLoginRoute(
            viewModel(key = "login:$route") {
                ClusterLoginViewModel(route.cluster, createSavedStateHandle(), graph.clustersUseCases, shell.navigator)
            },
        )
        is Route.ConfirmIdentity -> ConfirmIdentityRoute(
            viewModel(key = "confirm:$route") {
                ConfirmIdentityViewModel(route.cluster, createSavedStateHandle(), graph.clustersUseCases, shell.navigator)
            },
        )
        is Route.ClusterCredential -> ClusterCredentialRoute(
            viewModel(key = "credential:$route") {
                ClusterCredentialViewModel(route.cluster, graph.clustersUseCases, shell.navigator, graph.kubeconfigPickers)
            },
        )
        is Route.ClusterSettings -> ClusterSettingsRoute(
            viewModel(key = "settings:$route") {
                ClusterSettingsViewModel(route.cluster, createSavedStateHandle(), graph.clustersUseCases, shell.navigator)
            },
            route.section,
        )
        Route.Home -> HomeRoute(
            viewModel { graph.homeUseCases.viewModel(createSavedStateHandle()) },
            state.clusters,
            state.ready,
            shell::onIntent,
        )
        Route.Settings -> SettingsRoute(viewModel { graph.settingsUseCases.viewModel(shell.navigator) })
        Route.Licences -> LicencesRoute(viewModel { graph.licencesUseCases.viewModel(shell.navigator) })
        Route.Descriptors -> DescriptorsRoute(viewModel { graph.descriptorsUseCases.viewModel(shell.navigator) })
        is Route.LicenceText -> LicenceTextRoute(
            viewModel(key = "licence:${route.entry}") { graph.licencesUseCases.textViewModel(route.entry, shell.navigator) },
        )
        else -> ShellRouteContent(route, state, shell::onIntent)
    }
}

/**
 * The detail in a list's own pane: closing it clears the selection instead of popping the stack. The pane's ViewModels
 * are the list's and live inside its store, one object at a time: selecting another clears the one before.
 */
@Composable
private fun PaneDetail(
    list: Route.ResourceList,
    ref: ObjectRef,
    label: String?,
    graph: AppGraph,
    shell: ShellViewModel,
    routes: RouteViewModels,
    overlay: Boolean,
    onClose: () -> Unit,
) {
    val route = Route.Detail(list.cluster, ref)
    val pane = "pane:$route"
    PaneScope(routes, list.toString(), pane, onClose) { close ->
        val detail = viewModel(key = pane) {
            graph.detailUseCases.viewModel(DetailArgs.of(route, label), shell.navigator, createSavedStateHandle())
        }
        FieldDescriptionBack(detail, overlay)
        DetailRoute(viewModel = detail, onClose = close)
    }
}

/**
 * System back closes an open field description before it leaves the detail. Composed after the shell's handler, so it
 * wins while enabled; an open palette or picker closes first, as in the add flow. Esc is the detail's own
 * (`DetailScreen`), because keys reach it before the shell.
 */
@Composable
private fun FieldDescriptionBack(detail: DetailViewModel, overlay: Boolean) {
    val state by detail.state.collectAsStateWithLifecycle()
    BackHandler(enabled = state.field != null && !overlay) { detail.onIntent(DetailIntent.CloseField) }
}

/** Connects the palette to the shell: the shell says when it opens, the palette says when it is done. */
@Composable
private fun PaletteHost(palette: PaletteViewModel, request: PaletteRequest, onShellIntent: (ShellIntent) -> Unit) {
    LaunchedEffect(request.id) { palette.onIntent(PaletteIntent.Open(request.id, request.prefill)) }
    LaunchedEffect(palette) {
        palette.effects.collect { effect ->
            when (effect) {
                PaletteEffect.Close -> onShellIntent(ShellIntent.ClosePalette)
                is PaletteEffect.OpenPicker -> onShellIntent(ShellIntent.OpenPicker(effect.slot))
                is PaletteEffect.OpenObject -> onShellIntent(ShellIntent.OpenObject(effect.cluster, effect.ref))
            }
        }
    }
    val state by palette.state.collectAsStateWithLifecycle()
    // The palette copies `kubectl auth can-i` commands only: names, no secret.
    val copy = rememberCopyText()
    PaletteScreen(state, palette::onIntent, onCopy = { copy(it) })
}

/** The root of everything the lock hides. */
const val APP_CONTENT_TAG: String = "app-content"
