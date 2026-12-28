package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.PrometheusState
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import io.github.johnnycube.pock8s.domain.model.UsageCapacity
import io.github.johnnycube.pock8s.domain.model.UsageState
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.usecase.descriptor.DescribedObject
import io.github.johnnycube.pock8s.feature.detail.reveal.RevealModel
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDocument
import io.github.johnnycube.pock8s.ui.action.ActionEvent
import io.github.johnnycube.pock8s.ui.action.ActionFlowState
import io.github.johnnycube.pock8s.ui.action.PackActionState
import io.github.johnnycube.pock8s.ui.action.PackEvent
import io.github.johnnycube.pock8s.ui.speech.Connection
import kotlin.time.Instant

/**
 * What the detail view draws. Every part is derived from the generic object model, so a Deployment and an unknown CRD
 * go through the same code; only the Containers tab is specific, to Pods.
 */
@Immutable
data class DetailState(
    val ref: ObjectRef,
    /** Which cluster it is, also when its code changes. The id is never drawn or read out. */
    val clusterId: ClusterId,
    /** The cluster's short code; null while it is not known, as after a restore. */
    val cluster: String?,
    val tab: DetailTab = DetailTab.OVERVIEW,
    val tabs: List<DetailTab> = DetailTabs.of(ref),
    val phase: DetailPhase = DetailPhase.Loading,
    /** Null until the object arrived once. Kept, with a banner, when it is deleted or unreachable. */
    val overview: OverviewModel? = null,
    val containers: List<ContainerModel> = emptyList(),
    val events: EventsTabState = EventsTabState.Loading,
    val yaml: YamlTabState = YamlTabState.NotLoaded,
    val actions: DetailActions = DetailActions(),
    /** The standard action on screen: its input, confirmation, countdown or outcome. */
    val action: ActionFlowState = ActionFlowState(),
    val now: Instant = Instant.DISTANT_PAST,
    val message: DetailMessage? = null,
    /** The description of one field, open over the detail because the user asked for it; null when none is. */
    val field: FieldSheet? = null,
    /** The reveal of a Secret's values: which are shown, the countdown, what ended it. Never saved. */
    val reveal: RevealModel = RevealModel(),
    /**
     * What the kind's descriptor adds to the overview: which descriptor is at work or why none is, its sections and its
     * relations with their states. The generic overview stays under it, whatever it says.
     */
    val described: DescribedObject = DescribedObject(),
    /** A built-in pack's actions on this object: allowed ones to run, the others locked. */
    val packActions: PackActionsModel = PackActionsModel(),
    /** The pack action on screen: its confirmation with the Call block, countdown or outcome. */
    val packAction: PackActionState = PackActionState(),
    /** Why a locked action may not run, after the user tapped it; null when no hint is open. */
    val hint: ActionHint? = null,
    /** The usage of a node, a pod or a workload's pods from metrics-server, while the overview is shown; null for other kinds. */
    val usage: UsageModel? = null,
    /**
     * The Prometheus charts of a node, a pod or a workload, while the overview is shown; null for other kinds and where
     * none is wired. [PrometheusState.Hidden] draws no section.
     */
    val prometheus: PrometheusState? = null,
) {
    /**
     * What the detail does or waits for, for the activity bar: the object's first load, a reconnecting watch, and the
     * open tab's own load (events, the one-shot YAML request). A watch that gave up waits for Retry, not the cluster.
     */
    val activity: DetailActivity?
        get() = when {
            phase == DetailPhase.Loading -> DetailActivity.LOADING
            phase is DetailPhase.Unreachable && phase.reconnecting -> DetailActivity.RECONNECTING
            tab == DetailTab.EVENTS && events == EventsTabState.Loading -> DetailActivity.LOADING_EVENTS
            tab == DetailTab.EVENTS && events is EventsTabState.Unreachable && events.reconnecting -> DetailActivity.RECONNECTING
            tab == DetailTab.YAML && (yaml == YamlTabState.Loading || yaml == YamlTabState.NotLoaded) -> DetailActivity.LOADING_YAML
            else -> null
        }

    /** For a screen reader, with the object on the screen: what the cluster last sent, or what it sends now. */
    val connection: Connection?
        get() = when (phase) {
            DetailPhase.Ready -> Connection.LIVE
            is DetailPhase.Unreachable -> Connection.LOST.takeIf { overview != null }
            else -> null
        }
}

/** See [DetailState.activity]. */
enum class DetailActivity { LOADING, RECONNECTING, LOADING_EVENTS, LOADING_YAML }

object DetailTabs {
    /** Containers exist for Pods only; every kind has Overview, Events and YAML. */
    fun of(ref: ObjectRef): List<DetailTab> =
        if (ref.kind == GroupKind.POD) DetailTab.entries else DetailTab.entries - DetailTab.CONTAINERS
}

sealed interface DetailPhase {
    data object Loading : DetailPhase

    data object Ready : DetailPhase

    /** Gone from the server. The last known state stays on screen when there is one. */
    data object Deleted : DetailPhase

    data class Forbidden(val failure: KubeFailure.Forbidden) : DetailPhase

    data class Unreachable(val since: Instant, val cause: KubeFailure, val reconnecting: Boolean = true) : DetailPhase

    data class Failed(val failure: KubeFailure) : DetailPhase
}

@Immutable
data class OverviewModel(
    /** Null for an object without health, which shows no badge. */
    val health: HealthState?,
    val reason: String?,
    val uid: String,
    val resourceVersion: String?,
    val generation: Long?,
    val createdAt: Instant?,
    val deletionRequestedAt: Instant?,
    val labels: List<Pair<String, String>>,
    /** Masked values arrive as `***` from the domain and are shown as hidden. */
    val annotations: List<Pair<String, String>>,
    /** The annotations of a Secret whose hidden value a reveal shows, by key; empty for every other kind. */
    val revealableAnnotations: Map<String, TreeLine> = emptyMap(),
    /** Root first, this object's direct owner last. Ancestors are resolved one by one and appear as they arrive. */
    val owners: List<ObjectRef>,
    val conditions: List<ConditionModel>,
    val finalizers: List<String>,
    val spec: List<TreeLine>,
    val status: List<TreeLine>,
    /** Top-level fields other than metadata, spec and status, for example `data` of a ConfigMap or Secret. */
    val other: List<TreeLine>,
)

@Immutable
data class ConditionModel(val type: String, val status: String, val reason: String?, val message: String?, val health: HealthState)

enum class ContainerKind { INIT, MAIN, EPHEMERAL }

@Immutable
data class ContainerModel(
    val name: String,
    val kind: ContainerKind,
    val image: String?,
    val health: HealthState,
    val reason: String?,
    val ready: Boolean,
    val restarts: Int,
    val ports: List<String>,
)

/** One line of the generic field tree: a key with a scalar, or a key that opens a map or list. */
@Immutable
data class TreeLine(
    /**
     * Path from the section root, for example `template.spec.containers.[0].image`; a dot, a bracket or a backslash of a
     * name stands behind a backslash, so no two lines share one. Stable across updates.
     */
    val id: String,
    val depth: Int,
    val key: String,
    val value: TreeValue,
)

sealed interface TreeValue {
    data class Scalar(val text: String, val kind: ScalarKind) : TreeValue

    /**
     * Hidden secret value; [length] when known. [reveal] is where it stands in a Secret when it can be shown after a
     * verification (`data.<key>`, `stringData.<key>`, `metadata.annotations.<key>`); null for every other masked value.
     */
    data class Hidden(val length: Int?, val reveal: ObjectPath? = null) : TreeValue

    /** Opens [size] children; foldable. */
    data class Branch(val size: Int, val list: Boolean) : TreeValue
}

enum class ScalarKind { TEXT, NUMBER, BOOLEAN, NULL }

/**
 * What the cluster's schema says about the field at [path], from the object's root. It carries the path and never the
 * field's value, so the description of a hidden value shows nothing of it.
 */
@Immutable
data class FieldSheet(val path: FieldPath, val content: FieldContent)

sealed interface FieldContent {
    /** The schema is being read: a download the first time a kind's group is asked, a lookup after that. */
    data object Loading : FieldContent

    /** Described, not in the schema, or no schema to read: each is an answer the sheet words. */
    data class Answered(val lookup: FieldLookup) : FieldContent

    /** The request did not get through; Retry asks again. */
    data class Failed(val failure: KubeFailure) : FieldContent
}

sealed interface EventsTabState {
    data object Loading : EventsTabState

    data class Ready(val groups: List<EventGroupModel>) : EventsTabState

    data class Forbidden(val failure: KubeFailure.Forbidden) : EventsTabState

    data class Unreachable(val groups: List<EventGroupModel>, val since: Instant, val reconnecting: Boolean = true) : EventsTabState

    data class Failed(val failure: KubeFailure) : EventsTabState
}

@Immutable
data class EventGroupModel(val reason: String, val type: EventType, val count: Int, val lastSeen: Instant?, val message: String)

sealed interface YamlTabState {
    data object NotLoaded : YamlTabState

    data object Loading : YamlTabState

    /** [text] is what Copy copies: already masked by the domain's policy. */
    data class Ready(val document: YamlDocument, val text: String) : YamlTabState

    data class Failed(val failure: KubeFailure) : YamlTabState
}

/** Actions of the detail view: every action of the list's sheet is here too (spec, "Row interaction"). */
@Immutable
data class DetailActions(
    /** Where a drill leads for this kind, or null for leaf kinds. */
    val drill: DrillWord? = null,
    /** The log of a pod's containers or a workload's pods; null for kinds without logs. */
    val logs: LogsActionModel? = null,
    val writes: List<WriteActionModel> = emptyList(),
    /** A shell in one of a pod's containers; null for every other kind. */
    val shell: ShellActionModel? = null,
    /** A port-forward to a pod, or through a service to its ready pod; null for every other kind. */
    val forwarding: PortForwardActionModel? = null,
) {
    /** What is left of them once the object is gone: the way to what belonged to it, which may outlive it. */
    internal fun ofADeletedObject(): DetailActions = DetailActions(drill = drill.takeIf { it != DrillWord.NAMESPACE })
}

/**
 * Port-forward, enabled unless RBAC is known to deny it on the pod; then it stays visible with the missing permission.
 * A service's pod is only known on the start screen, which checks it there. A forward is a write: the start screen asks
 * the guard.
 */
@Immutable
data class PortForwardActionModel(val missing: MissingPermission? = null) {
    val enabled: Boolean get() = missing == null
}

/**
 * A shell, enabled unless RBAC is known to deny it; then it stays visible with the missing permission. The shell is a
 * write and the terminal asks the guard; this is only the permission, comfort as every RBAC check in the app.
 */
@Immutable
data class ShellActionModel(val missing: MissingPermission? = null) {
    val enabled: Boolean get() = missing == null
}

/** A read, enabled unless the log is known to be denied; then it stays visible with the missing permission. */
@Immutable
data class LogsActionModel(val missing: MissingPermission? = null) {
    val enabled: Boolean get() = missing == null
}

enum class DrillWord { PODS, CONTAINERS, JOBS, NAMESPACE }

/**
 * A write of the detail: a standard action, or the YAML edit ([action] null). [missing] is the permission the cluster
 * would deny: the action stays visible and disabled. [checked] is false while the access review is pending: the action
 * is listed and disabled until the cluster answered, so a tap in that time sends nothing the cluster would deny.
 */
@Immutable
data class WriteActionModel(val action: StandardAction?, val missing: MissingPermission? = null, val checked: Boolean = true) {
    /** A null action is Edit YAML, which opens the edit screen instead of a standard action. */
    val enabled: Boolean get() = missing == null && checked
}

sealed interface DetailMessage {
    data class DrillFailed(val failure: KubeFailure) : DetailMessage

    /** The warning about the Prometheus charts is hidden for the cluster from now on, and where it comes back. */
    data object PrometheusWarningHidden : DetailMessage

    data class PrometheusWarningNotHidden(val failure: KubeFailure) : DetailMessage

    data object Copied : DetailMessage

    /** Copied text that may hold a secret, which the app takes off the clipboard again. */
    data object CopiedSensitive : DetailMessage

    /** A Secret's value was copied: marked sensitive, taken off the clipboard after 60 seconds and at the lock. */
    data object CopiedValue : DetailMessage

    /** The platform refused the copy of a Secret's value: the clipboard is as it was. */
    data object ValueNotCopied : DetailMessage
}

/**
 * The actions of a built-in pack offered on this object, under "From the <pack>" after the standard actions, each with
 * its permission asked in the call's namespace. One the cluster denies, or whose permission could not be checked, is
 * locked ([PackActionModel.blocked]): a tap says why and starts nothing. One still asked is not shown yet. [pack]
 * is the app's name of it (`flux pack`); labels are the pack's.
 */
@Immutable
data class PackActionsModel(val pack: String? = null, val actions: List<PackActionModel> = emptyList()) {
    internal fun isOffered(start: PackEvent.Start): Boolean =
        actions.any { it.id == start.id && it.label == start.label && it.enabled }
}

@Immutable
data class PackActionModel(val id: String, val label: String, val blocked: ActionBlock? = null) {
    val enabled: Boolean get() = blocked == null
}

/** Why an action is locked: the permission of its call, and whether the cluster denied it or could not say. */
@Immutable
data class ActionBlock(val permission: MissingPermission, val checked: Boolean = true)

/** A locked action the user tapped. */
@Immutable
sealed interface HintedAction {
    /** A standard action, or Edit YAML when [action] is null. */
    data class Write(val action: StandardAction?) : HintedAction

    data object Logs : HintedAction

    data object Shell : HintedAction

    data object PortForward : HintedAction

    data class Pack(val id: String, val label: String) : HintedAction
}

/** The hint a tap on a locked action opens: which action, and why it may not run. Nothing starts from it. */
@Immutable
data class ActionHint(val action: HintedAction, val block: ActionBlock)

sealed interface DetailIntent {
    data class SelectTab(val tab: DetailTab) : DetailIntent

    data class OpenOwner(val ref: ObjectRef) : DetailIntent

    data object Drill : DetailIntent

    /** Opens the detail of a relation's target; only one that was found opens. */
    data class OpenRelation(val ref: ObjectRef) : DetailIntent

    /** The log of [container], or of every container of a pod or every pod of a workload when null. */
    data class OpenLogs(val container: String? = null) : DetailIntent

    /** A shell in [container]; null opens the pod's only main container, or the Containers tab to pick one. */
    data class OpenShell(val container: String? = null) : DetailIntent

    /** The start screen of a port-forward to this pod or through this service. */
    data object OpenPortForward : DetailIntent

    data object Copied : DetailIntent

    data object CopiedSensitive : DetailIntent

    data object ReloadYaml : DetailIntent

    data object Retry : DetailIntent

    /** Opens the screen that resolves the failure shown: the login or the server trust. */
    data object Resolve : DetailIntent

    data object DismissMessage : DetailIntent

    /** Opens the description of the field at [path], from the object's root; replaces the one that is open. */
    data class DescribeField(val path: FieldPath) : DetailIntent

    /** Opens the object in the YAML editor. */
    data object Edit : DetailIntent

    /** A write: starts the standard action on this object. */
    data class Act(val action: StandardAction) : DetailIntent

    /** A step of a built-in pack's action; a start counts only for an action the detail offers enabled. */
    data class Pack(val event: PackEvent) : DetailIntent

    /** A tap on a locked action: opens the hint that says why it may not run. Starts nothing. */
    data class Explain(val action: HintedAction) : DetailIntent

    data object DismissHint : DetailIntent

    /** A step of the standard action on screen. */
    data class Action(val event: ActionEvent) : DetailIntent

    /** The screen came on the display or left it: while it is away the shell shows its confirmed writes. */
    data class OnScreen(val shown: Boolean) : DetailIntent

    data object RetryField : DetailIntent

    data object CloseField : DetailIntent

    /** Shows one value of the Secret: asks for the verification first when no reveal is open. */
    data class ShowValue(val path: ObjectPath) : DetailIntent

    /** Ends the reveal: every value is masked again, and showing one asks for a new verification. */
    data object HideValues : DetailIntent

    /** Draws a shown `data` value as stored (base64), or decoded again. */
    data class ToggleBase64(val path: ObjectPath) : DetailIntent

    /** A shown value was copied, exactly and as a sensitive copy. */
    data object ValueCopied : DetailIntent

    /** A shown value could not be copied; nothing is on the clipboard. */
    data object ValueNotCopied : DetailIntent

    /**
     * The sensitive copy a "Copied" notice speaks of left the clipboard: cleared, replaced, or the app locked. The
     * notice goes; any other message stays.
     */
    data object CopyCleared : DetailIntent

    /**
     * Opens the list of this object's kind, in its namespace, filtered by the label `key=value`: labels are tappable
     * everywhere and filter (spec, "Lists and drill-down").
     */
    data class FilterByLabel(val key: String, val value: String) : DetailIntent

    /** Hides the warning about the Prometheus charts with this cause, for the whole cluster. */
    data class DismissPrometheusWarning(val warning: PrometheusWarning) : DetailIntent

    /** Opens the cluster's settings at the source of the Prometheus charts. */
    data object OpenPrometheusSettings : DetailIntent
}

/** What the usage section shows: the read's state and what the object may use, from its own fields. */
@Immutable
data class UsageModel(val state: UsageState, val capacity: UsageCapacity = UsageCapacity.Unknown)
