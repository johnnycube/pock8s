package io.github.johnnycube.pock8s.feature.resources

import io.github.johnnycube.pock8s.domain.usecase.access.CheckAccess
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveListPrefs
import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveListTextChanges
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolveDrill
import io.github.johnnycube.pock8s.domain.usecase.browse.SaveListPrefs
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveDescribedList
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.ui.action.ActionSteps
import io.github.johnnycube.pock8s.ui.metrics.UsageFeed
import io.github.johnnycube.pock8s.ui.time.ageTicker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The use cases of the list as one object, so the app graph provides them the way it provides the shell's, and a list
 * per route is one call. The route's arguments and the shell's navigator are not in the graph; they come per call.
 */
class ResourceListUseCases(
    /** The generic list with its kind's descriptor applied. */
    val observeDescribedList: ObserveDescribedList,
    val observeListPrefs: ObserveListPrefs,
    val saveListPrefs: SaveListPrefs,
    /** The palette's `/text` for the list on screen. */
    val observeListTextChanges: ObserveListTextChanges,
    val resolveDrill: ResolveDrill,
    val switchNamespace: SwitchNamespace,
    val requestLocalNetworkAccess: RequestLocalNetworkAccess,
    val observeClusters: ObserveClusters,
    val checkAccess: CheckAccess,
    /** The standard actions of the sheet (spec, "The standard actions"). */
    val standardActions: ActionSteps,
    /** Node and pod usage from metrics-server on their lists; null where none is wired. */
    val observeUsage: UsageFeed? = null,
) {
    fun viewModel(
        args: ResourceListArgs,
        navigator: Navigator,
        access: ActionAccess = ActionAccess { namespace, query -> checkAccess(args.cluster, namespace, query) },
        clock: Clock = Clock.System,
        ages: Flow<Instant> = ageTicker(clock),
        computation: CoroutineDispatcher = Dispatchers.Default,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): ResourceListViewModel = ResourceListViewModel(
        args, observeDescribedList, observeListPrefs, saveListPrefs, observeListTextChanges, resolveDrill, switchNamespace,
        requestLocalNetworkAccess, navigator, standardActions, access, clock, ages, computation, scope, observeUsage,
        clusterCode = observeClusters.code(args.cluster, args.clusterLabel),
    )
}
