package io.github.johnnycube.pock8s.domain.usecase.browse

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.guard.ActionGuard
import io.github.johnnycube.pock8s.domain.guard.ActionRequest
import io.github.johnnycube.pock8s.domain.guard.ActionVerb
import io.github.johnnycube.pock8s.domain.guard.GuardDecision
import io.github.johnnycube.pock8s.domain.model.BrowseContext
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ContextChange
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LabelSelector
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SelectorProblem
import io.github.johnnycube.pock8s.domain.palette.Destination
import io.github.johnnycube.pock8s.domain.palette.KindIndex
import io.github.johnnycube.pock8s.domain.palette.PaletteCommand
import io.github.johnnycube.pock8s.domain.palette.PaletteParser
import io.github.johnnycube.pock8s.domain.palette.PaletteVerb
import io.github.johnnycube.pock8s.domain.palette.SwitchTarget
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.usecase.kindIndex
import io.github.johnnycube.pock8s.domain.usecase.resolveName

/**
 * What the palette sees: the dock's values, the active cluster's kinds and the selected object, if any. [denied] holds
 * the verbs RBAC is known to deny on [selection] (`CheckAccess` with `ActionPermissions`); a verb that is missing is
 * allowed or unknown, and unknown runs.
 */
data class PaletteContext(
    val browse: BrowseContext?,
    val catalog: KindCatalog?,
    val clusters: List<ClusterConfig>,
    val selection: ObjectRef? = null,
    val denied: Map<PaletteVerb, MissingPermission> = emptyMap(),
    /** Descriptor aliases of kinds the cluster serves with their descriptor applied (`ObserveKindAliases`). */
    val aliases: Map<GroupKind, Set<String>> = emptyMap(),
)

enum class Picker { CLUSTER, NAMESPACE, KIND }

enum class Unavailable {
    /**
     * A write verb: the standard actions start from a row's sheet and the detail, which read the object first; none runs
     * from the palette's line yet.
     */
    WRITE_NOT_IN_PALETTE,

    /** A shell or a port-forward with its arguments: they start from a pod's detail (and a forward from a service's). */
    SESSION_NOT_IN_PALETTE,

    /** Reconcile: an action of the Flux pack's kinds, on their detail alone. */
    FLUX_ONLY,

    /** Suspend or resume: a CronJob's row and detail offer them, and the detail of the Flux pack's kinds. */
    CRON_JOBS_AND_FLUX,

    /** The verb reads logs and the object has none: not a pod and not a workload that runs pods. */
    NO_LOGS,

    /** The verb acts on an object and none is selected. */
    NEEDS_SELECTION,

    /** The demo cluster applies no manifests, so the apply screen does not open on it. */
    NOT_IN_DEMO,
}

/** What one palette line does. The shell applies it; nothing here has side effects. */
sealed interface PaletteResolution {
    data object Empty : PaletteResolution

    /**
     * Set dock values (in place, no back stack entry), then show the list with the text [filter] and the label filter
     * [labels], which Back drops first as it drops a tapped label.
     */
    data class ChangeContext(
        val context: ContextChange,
        val filter: ListFilter.Text? = null,
        val labels: LabelSelector? = null,
    ) : PaletteResolution

    /** Filters the list on screen: `/crash`, `/-l app=api`. */
    data class ApplyFilter(val filter: ListFilter.Text? = null, val labels: LabelSelector? = null) : PaletteResolution

    data class OpenPicker(val picker: Picker) : PaletteResolution

    data class Navigate(val target: NavTarget) : PaletteResolution

    data class Search(val text: String) : PaletteResolution

    /** Shown in the palette with the reason; nothing runs. */
    data class NotAvailable(val verb: PaletteVerb, val reason: Unavailable) : PaletteResolution

    /** A place the active cluster has no use for: the word is explained in the palette, and nothing opens. */
    data class NotOffered(val destination: Destination, val reason: Unavailable) : PaletteResolution

    /** RBAC is known to deny the verb on the selected object. Shown with the missing permission; nothing runs. */
    data class Denied(val verb: PaletteVerb, val missing: MissingPermission) : PaletteResolution

    data class Invalid(val input: String, val reason: String) : PaletteResolution

    /** A typed label selector the server would refuse. Shown with [problem]; nothing runs and nothing is sent. */
    data class InvalidSelector(val problem: SelectorProblem) : PaletteResolution

    /** The word names kinds of several non-core groups. The palette offers [choices]; it never guesses. */
    data class ChooseKind(val word: String, val choices: List<String>) : PaletteResolution
}

/**
 * Turns palette input into an intent. The grammar is the parser's; this adds meaning: aliases resolve through
 * discovery, `@context` through cluster names and codes, `-` through the previous values.
 *
 * Reserved words ([PaletteParser.RESERVED_WORDS]) win over kind aliases, as in k9s, so a CRD with the short name `ns`
 * cannot hijack the namespace switch; such a kind stays reachable by its plural or qualified name. Kind words resolve
 * through the palette's [KindIndex], so a clash between non-core groups becomes [PaletteResolution.ChooseKind].
 *
 * `@context` with a kind looks the kind up in the active cluster's catalog, the only one loaded; the target cluster
 * resolves it again when its list opens and shows "unknown kind" if it differs.
 *
 * Verbs that act on the cluster ask [guard] first, reads included, so a typed or pinned command never takes a path the
 * guard does not see (product rule). `logs` is a read: the guard lets it through on every cluster.
 */
@Inject
class ResolvePaletteCommand(private val guard: ActionGuard) {
    operator fun invoke(input: String, context: PaletteContext): PaletteResolution {
        val catalog = context.catalog
        val index = catalog?.kindIndex(context.aliases)
        val parser = PaletteParser { word -> index?.isKind(word) == true }
        return when (val command = parser.parse(input)) {
            PaletteCommand.Empty -> PaletteResolution.Empty
            is PaletteCommand.GoToKind -> goToKind(command, context, index, input)
            is PaletteCommand.FilterCurrent -> PaletteResolution.ApplyFilter(command.filter, command.labels)
            is PaletteCommand.SwitchContext -> switchContext(command.target, context, input)
            is PaletteCommand.SwitchNamespace -> switchNamespace(command, context, input)
            is PaletteCommand.Navigate -> navigate(command.destination, context, input)
            is PaletteCommand.Verb -> verb(command.verb, context)
            is PaletteCommand.Search -> PaletteResolution.Search(command.text)
            // A verb that never runs from the palette says where it starts, whatever its arguments (`scale` alone).
            is PaletteCommand.Invalid ->
                command.verb?.let { verb -> outsidePalette(verb)?.let { PaletteResolution.NotAvailable(verb, it) } }
                    ?: PaletteResolution.Invalid(command.input, command.reason)
            is PaletteCommand.InvalidSelector -> PaletteResolution.InvalidSelector(command.problem)
        }
    }

    private fun goToKind(command: PaletteCommand.GoToKind, context: PaletteContext, index: KindIndex?, input: String): PaletteResolution {
        val catalog = context.catalog ?: return PaletteResolution.Invalid(input, "Unknown kind ${command.kind}")
        val type = when (val resolved = catalog.resolveName(command.kind, index ?: catalog.kindIndex(context.aliases))) {
            is Outcome.Success -> resolved.value
            is Outcome.Failure -> return when (val failure = resolved.failure) {
                is KubeFailure.AmbiguousKind -> PaletteResolution.ChooseKind(command.kind, failure.choices)
                else -> PaletteResolution.Invalid(input, "Unknown kind ${command.kind}")
            }
        }
        val cluster = command.context?.let { name ->
            findCluster(name, context.clusters)?.id ?: return PaletteResolution.Invalid(input, "Unknown context @$name")
        }
        val namespace = command.namespace?.let { scope ->
            if (scope !is NamespaceScope.Named) return@let scope
            NamespaceScope.named(scope.name) ?: return PaletteResolution.Invalid(input, "Invalid namespace ${scope.name}")
        }
        val change = ContextChange(
            cluster = cluster?.takeIf { it != context.browse?.cluster?.id },
            namespace = namespace,
            kind = type.groupKind,
        )
        return PaletteResolution.ChangeContext(change, command.filter, command.labels)
    }

    private fun switchContext(target: SwitchTarget, context: PaletteContext, input: String): PaletteResolution = when (target) {
        SwitchTarget.Pick -> PaletteResolution.OpenPicker(Picker.CLUSTER)
        SwitchTarget.Previous -> context.browse?.previousCluster?.let { PaletteResolution.ChangeContext(ContextChange(cluster = it)) }
            ?: PaletteResolution.Invalid(input, "No previous context")
        is SwitchTarget.Named -> findCluster(target.name, context.clusters)
            ?.let { PaletteResolution.ChangeContext(ContextChange(cluster = it.id)) }
            ?: PaletteResolution.Invalid(input, "Unknown context ${target.name}")
    }

    private fun switchNamespace(command: PaletteCommand.SwitchNamespace, context: PaletteContext, input: String): PaletteResolution {
        if (command.all) return PaletteResolution.ChangeContext(ContextChange(namespace = NamespaceScope.All))
        return when (val target = command.target) {
            null, SwitchTarget.Pick -> PaletteResolution.OpenPicker(Picker.NAMESPACE)
            SwitchTarget.Previous ->
                context.browse?.previousNamespace
                    ?.let { PaletteResolution.ChangeContext(ContextChange(namespace = it)) }
                    ?: PaletteResolution.Invalid(input, "No previous namespace")
            is SwitchTarget.Named -> NamespaceScope.named(target.name)
                ?.let { PaletteResolution.ChangeContext(ContextChange(namespace = it)) }
                ?: PaletteResolution.Invalid(input, "Invalid namespace ${target.name}")
        }
    }

    private fun navigate(destination: Destination, context: PaletteContext, input: String): PaletteResolution = when (destination) {
        Destination.HOME -> PaletteResolution.Navigate(NavTarget.Home)
        Destination.ACTIVITY -> PaletteResolution.Navigate(NavTarget.Activity)
        Destination.SETTINGS -> PaletteResolution.Navigate(NavTarget.Settings)
        Destination.ADD_CLUSTER -> PaletteResolution.Navigate(NavTarget.ImportCluster)
        // The forwards are in the activity tray; `pf` alone opens it. A forward starts from a pod or a service.
        Destination.PORT_FORWARDS -> PaletteResolution.Navigate(NavTarget.Activity)
        Destination.ACCESS -> context.browse?.let { PaletteResolution.Navigate(NavTarget.Access(it.cluster.id, it.accessNamespace)) }
            ?: PaletteResolution.Invalid(input, "No cluster to show access for")
        // Only navigates: the screen reads and checks the manifest, and nothing writes from the palette line.
        Destination.APPLY -> context.browse?.let { browse ->
            if (browse.cluster.id.isDemo) return PaletteResolution.NotOffered(destination, Unavailable.NOT_IN_DEMO)
            PaletteResolution.Navigate(NavTarget.Apply(browse.cluster.id, (browse.namespace as? NamespaceScope.Named)?.name))
        } ?: PaletteResolution.Invalid(input, "No cluster to apply a manifest to")
        // The Helm releases of the namespace browsed, or of all; read-only.
        Destination.HELM -> context.browse?.let { PaletteResolution.Navigate(NavTarget.HelmReleases(it.cluster.id, it.namespace)) }
            ?: PaletteResolution.Invalid(input, "No cluster to list Helm releases of")
    }

    /** Why [verb] does not run from the palette's line, or null for the reads that do. */
    private fun outsidePalette(verb: PaletteVerb): Unavailable? = when (verb) {
        PaletteVerb.YAML, PaletteVerb.DESCRIBE, PaletteVerb.LOGS -> null
        PaletteVerb.SHELL, PaletteVerb.PORT_FORWARD -> Unavailable.SESSION_NOT_IN_PALETTE
        PaletteVerb.RECONCILE -> Unavailable.FLUX_ONLY
        PaletteVerb.SUSPEND, PaletteVerb.RESUME -> Unavailable.CRON_JOBS_AND_FLUX
        PaletteVerb.RESTART, PaletteVerb.SCALE, PaletteVerb.CORDON, PaletteVerb.UNCORDON, PaletteVerb.DELETE,
        -> Unavailable.WRITE_NOT_IN_PALETTE
    }

    private fun verb(verb: PaletteVerb, context: PaletteContext): PaletteResolution {
        outsidePalette(verb)?.let { return PaletteResolution.NotAvailable(verb, it) }
        val tab = when (verb) {
            PaletteVerb.YAML -> DetailTab.YAML
            PaletteVerb.DESCRIBE -> DetailTab.OVERVIEW
            PaletteVerb.LOGS -> return logs(verb, context)
            else -> error("${verb.name} does not run from the palette")
        }
        val selection = context.selection ?: return PaletteResolution.NotAvailable(verb, Unavailable.NEEDS_SELECTION)
        val cluster = context.browse?.cluster?.id ?: return PaletteResolution.NotAvailable(verb, Unavailable.NEEDS_SELECTION)
        return PaletteResolution.Navigate(NavTarget.Detail(cluster, selection, tab))
    }

    /** The log of the object on screen: a pod's containers, or the pods of a workload. */
    private fun logs(verb: PaletteVerb, context: PaletteContext): PaletteResolution {
        val selection = context.selection ?: return PaletteResolution.NotAvailable(verb, Unavailable.NEEDS_SELECTION)
        val cluster = context.browse?.cluster ?: return PaletteResolution.NotAvailable(verb, Unavailable.NEEDS_SELECTION)
        val target = LogTarget.of(selection) ?: return PaletteResolution.NotAvailable(verb, Unavailable.NO_LOGS)
        val request = ActionRequest(ActionVerb.LOGS, selection.kind, selection.namespace, listOf(selection.name), subresource = "log")
        return when (val decision = guard.decide(request, cluster.profile)) {
            // Comfort on top of the guard: a log RBAC is known to deny is named here instead of failing on its screen.
            is GuardDecision.Proceed -> context.denied[verb]?.let { PaletteResolution.Denied(verb, it) }
                ?: PaletteResolution.Navigate(NavTarget.Logs(cluster.id, target))
            GuardDecision.RequiresWriteWindow -> PaletteResolution.NotAvailable(verb, Unavailable.WRITE_NOT_IN_PALETTE)
            is GuardDecision.Refused -> PaletteResolution.Invalid(verb.words.first(), decision.reason)
        }
    }

    private fun findCluster(name: String, clusters: List<ClusterConfig>): ClusterConfig? = clusters.byNameOrCode(name)
}

/** How `@context` and `ctx` find a cluster: by exact name first, then by code, both ignoring case. */
internal fun List<ClusterConfig>.byNameOrCode(name: String): ClusterConfig? =
    firstOrNull { it.name.equals(name, ignoreCase = true) } ?: firstOrNull { it.profile.code.equals(name, ignoreCase = true) }
