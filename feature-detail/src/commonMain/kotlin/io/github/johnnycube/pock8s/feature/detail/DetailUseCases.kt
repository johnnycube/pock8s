package io.github.johnnycube.pock8s.feature.detail

import androidx.lifecycle.SavedStateHandle
import io.github.johnnycube.pock8s.domain.usecase.access.CheckAccess
import io.github.johnnycube.pock8s.domain.usecase.access.ObserveAccessChanges
import io.github.johnnycube.pock8s.domain.usecase.browse.ResolveDrill
import io.github.johnnycube.pock8s.domain.usecase.browse.SwitchNamespace
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveDescribedObject
import io.github.johnnycube.pock8s.domain.usecase.resource.DescribeField
import io.github.johnnycube.pock8s.domain.usecase.resource.GetObjectYaml
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveEvents
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveObject
import io.github.johnnycube.pock8s.domain.usecase.reveal.RequestSecretReveal
import io.github.johnnycube.pock8s.domain.usecase.reveal.RevealSecretValue
import io.github.johnnycube.pock8s.feature.detail.reveal.SecretRevealSession
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.ui.action.ActionSteps
import io.github.johnnycube.pock8s.ui.action.PackActionSteps
import io.github.johnnycube.pock8s.ui.metrics.PrometheusFeed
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
 * The use cases of the detail as one object, provided by the app graph like the shell's. The route's arguments, the
 * shell's navigator and the ViewModel's saved state come per call.
 */
class DetailUseCases(
    val observeObject: ObserveObject,
    val observeEvents: ObserveEvents,
    val getObjectYaml: GetObjectYaml,
    val observeKinds: ObserveKinds,
    val resolveDrill: ResolveDrill,
    val switchNamespace: SwitchNamespace,
    val requestLocalNetworkAccess: RequestLocalNetworkAccess,
    val observeClusters: ObserveClusters,
    val checkAccess: CheckAccess,
    val observeAccessChanges: ObserveAccessChanges,
    val describeField: DescribeField,
    /** The standard actions of the detail (spec, "The standard actions"). */
    val standardActions: ActionSteps,
    /** Showing a Secret's values after a fresh verification. */
    val requestSecretReveal: RequestSecretReveal? = null,
    val revealSecretValue: RevealSecretValue? = null,
    /** The kind's descriptor on the overview: banner, sections, relations; null where none is wired. */
    val observeDescribedObject: ObserveDescribedObject? = null,
    /** A built-in pack's actions on the overview; null where none is wired. */
    val packActions: PackActionSteps? = null,
    /** Usage from metrics-server on the overview of a node, a pod or a workload; null where none is wired. */
    val observeUsage: UsageFeed? = null,
    /** The Prometheus charts on the overview of a node, a pod or a workload; null where none is wired. */
    val prometheus: PrometheusFeed? = null,
) {
    fun viewModel(
        args: DetailArgs,
        navigator: Navigator,
        savedState: SavedStateHandle = SavedStateHandle(),
        access: DetailAccess = DetailAccess { namespace, query -> checkAccess(args.cluster, namespace, query) },
        clock: Clock = Clock.System,
        ages: Flow<Instant> = ageTicker(clock),
        computation: CoroutineDispatcher = Dispatchers.Default,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        revealTicks: Flow<Unit> = SecretRevealSession.everySecond(),
    ): DetailViewModel = DetailViewModel(
        args, observeObject, observeEvents, getObjectYaml, observeKinds, resolveDrill, switchNamespace, requestLocalNetworkAccess,
        describeField, navigator, standardActions, access, observeAccessChanges(args.cluster), savedState, clock, ages, computation, scope,
        requestSecretReveal, revealSecretValue, revealTicks, observeDescribedObject, packActions, observeUsage,
        prometheus, observeClusters.code(args.cluster, args.clusterLabel),
    )
}
