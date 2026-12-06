package io.github.johnnycube.pock8s.feature.detail

import androidx.compose.runtime.Immutable
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.feature.detail.yaml.YamlDocument
import kotlin.time.Instant

/**
 * What the detail view draws (backlog M3-5). Every part is derived from the generic object model, so a Deployment and
 * an unknown CRD go through the same code; only the Containers tab is specific, to Pods.
 */
@Immutable
data class DetailState(
    val ref: ObjectRef,
    val cluster: String,
    val tab: DetailTab = DetailTab.OVERVIEW,
    val tabs: List<DetailTab> = DetailTabs.of(ref),
    val phase: DetailPhase = DetailPhase.Loading,
    /** Null until the object arrived once. Kept, with a banner, when it is deleted or unreachable. */
    val overview: OverviewModel? = null,
    val containers: List<ContainerModel> = emptyList(),
    val events: EventsTabState = EventsTabState.Loading,
    val yaml: YamlTabState = YamlTabState.NotLoaded,
    val actions: DetailActions = DetailActions(),
    val now: Instant = Instant.DISTANT_PAST,
    val message: DetailMessage? = null,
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
    val health: HealthState,
    val reason: String?,
    val uid: String,
    val resourceVersion: String?,
    val generation: Long?,
    val createdAt: Instant?,
    val deletionRequestedAt: Instant?,
    val labels: List<Pair<String, String>>,
    /** Masked values arrive as `***` from the domain and are shown as hidden. */
    val annotations: List<Pair<String, String>>,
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
    /** Path from the section root, for example `template.spec.containers.0.image`. Stable across updates. */
    val id: String,
    val depth: Int,
    val key: String,
    val value: TreeValue,
)

sealed interface TreeValue {
    data class Scalar(val text: String, val kind: ScalarKind) : TreeValue

    /** Hidden secret value; [length] when known. */
    data class Hidden(val length: Int?) : TreeValue

    /** Opens [size] children; foldable. */
    data class Branch(val size: Int, val list: Boolean) : TreeValue
}

enum class ScalarKind { TEXT, NUMBER, BOOLEAN, NULL }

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
)

/** A read, enabled unless RBAC is known to deny `get pods/log`; then it stays visible with the missing permission. */
@Immutable
data class LogsActionModel(val missingPermission: String? = null, val kubectl: String? = null) {
    val enabled: Boolean get() = missingPermission == null
}

enum class DrillWord { PODS, CONTAINERS, JOBS, NAMESPACE }

@Immutable
data class WriteActionModel(val verb: WriteVerb, val missingPermission: String? = null, val kubectl: String? = null)

enum class WriteVerb { RESTART, SCALE, EDIT, DELETE }

sealed interface DetailMessage {
    data class DrillFailed(val failure: KubeFailure) : DetailMessage

    data object Copied : DetailMessage
}

sealed interface DetailIntent {
    data class SelectTab(val tab: DetailTab) : DetailIntent

    data class OpenOwner(val ref: ObjectRef) : DetailIntent

    data object Drill : DetailIntent

    /** The log of [container], or of every container of a pod or every pod of a workload when null. */
    data class OpenLogs(val container: String? = null) : DetailIntent

    data object Copied : DetailIntent

    data object ReloadYaml : DetailIntent

    data object Retry : DetailIntent

    /** Opens the screen that resolves the failure shown: the login or the server trust. */
    data object Resolve : DetailIntent

    data object DismissMessage : DetailIntent
}
