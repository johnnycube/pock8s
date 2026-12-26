package io.github.johnnycube.pock8s.feature.helm

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.FailureResolution
import io.github.johnnycube.pock8s.domain.model.HelmChart
import io.github.johnnycube.pock8s.domain.model.HelmChartRead
import io.github.johnnycube.pock8s.domain.model.HelmReleaseSummary
import io.github.johnnycube.pock8s.domain.model.HelmStatus
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.usecase.cluster.RequestLocalNetworkAccess
import io.github.johnnycube.pock8s.domain.usecase.helm.ListHelmReleases
import io.github.johnnycube.pock8s.domain.usecase.helm.ReadHelmRelease
import io.github.johnnycube.pock8s.navigation.FailurePrompt
import io.github.johnnycube.pock8s.navigation.Navigator
import io.github.johnnycube.pock8s.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Instant

data class HelmListArgs(val cluster: ClusterId, val scope: NamespaceScope, val clusterLabel: String? = null) {
    companion object {
        fun of(route: Route.HelmReleases, clusterLabel: String? = null): HelmListArgs =
            HelmListArgs(route.cluster, route.scope, clusterLabel)
    }
}

/** One release's newest revision: the key of its row's chart. */
data class HelmRowKey(val namespace: String, val release: String, val revision: Int) {
    companion object {
        fun of(summary: HelmReleaseSummary): HelmRowKey = HelmRowKey(summary.namespace, summary.name, summary.latest.revision)
    }
}

/** The chart of a row's revision: read once the user asked for the charts and the row is drawn, one GET at a time. */
sealed interface HelmChartCell {
    data object Reading : HelmChartCell

    data class Read(val chart: HelmChart) : HelmChartCell

    /** Denied, refused or failed; the release's own page says why. */
    data object NotRead : HelmChartCell
}

/**
 * What the release list draws: the newest revision of each release from labels and, once the user asked for them, the
 * chart of each row drawn, read from that revision's storage Secret.
 */
@Immutable
data class HelmListState(
    /** Null while it is not known, as after a restore. */
    val clusterLabel: String?,
    val scope: NamespaceScope,
    val phase: HelmListPhase = HelmListPhase.Loading,
    /** Kept while a refresh runs, so the list does not go blank. */
    val releases: List<HelmReleaseSummary> = emptyList(),
    /** Storage Secrets whose name and labels make no revision: counted, not hidden. */
    val unreadable: Int = 0,
    /** The server holds more than the one page read. */
    val more: Boolean = false,
    /** True once a list answered, so no releases means none and not "not loaded yet". */
    val listed: Boolean = false,
    /** When the server gave the releases shown; null while there are none of an answer. */
    val answeredAt: Instant? = null,
    val now: Instant = Instant.fromEpochSeconds(0),
    /**
     * The user asked for the charts (Show charts). Until then the list reads no storage Secret (list and history come
     * from the labels alone); a new screen starts without.
     */
    val chartsAsked: Boolean = false,
    /** The chart, chart version and app version of the rows drawn so far, by their newest revision. */
    val charts: Map<HelmRowKey, HelmChartCell> = emptyMap(),
) {
    val loading: Boolean get() = phase == HelmListPhase.Loading

    fun chart(summary: HelmReleaseSummary): HelmChartCell? = charts[HelmRowKey.of(summary)]

    /** The namespace in the header, or null for all namespaces. */
    val namespace: String? get() = (scope as? NamespaceScope.Named)?.name
}

sealed interface HelmListPhase {
    data object Loading : HelmListPhase

    data object Ready : HelmListPhase

    data class Failed(val failure: KubeFailure) : HelmListPhase
}

sealed interface HelmListIntent {
    data object Refresh : HelmListIntent

    /** Opens the screen that resolves the failure shown: the login, the server trust or local network access. */
    data object Resolve : HelmListIntent

    data class Open(val namespace: String, val release: String) : HelmListIntent

    /** The user asks for the charts: from now on each row drawn reads the storage Secret of its newest revision. */
    data object ShowCharts : HelmListIntent

    /** A row is drawn: its chart is read unless it was, once the charts are asked for. */
    data class RowShown(val row: HelmRowKey) : HelmListIntent

    /** A row scrolled away: its chart is not read if it was not yet. */
    data class RowHidden(val row: HelmRowKey) : HelmListIntent
}

/** A release's status as one of the six states (status never by colour alone); its own word stays the label. */
fun HelmStatus.health(): HealthState = when (this) {
    HelmStatus.DEPLOYED -> HealthState.HEALTHY
    HelmStatus.FAILED -> HealthState.FAILED
    HelmStatus.PENDING_INSTALL, HelmStatus.PENDING_UPGRADE, HelmStatus.PENDING_ROLLBACK, HelmStatus.UNINSTALLING -> HealthState.PROGRESSING
    HelmStatus.SUPERSEDED, HelmStatus.UNINSTALLED -> HealthState.SUSPENDED
    HelmStatus.UNKNOWN, HelmStatus.OTHER -> HealthState.UNKNOWN
}

/**
 * The Helm releases of a namespace or of all: one metadata list of Helm's storage Secrets, their labels only, for the
 * status, revision and update time. Read once when the screen opens and on Refresh: a release list is no live table.
 *
 * The chart and its versions are in the value, not the labels, so the list reads none until the user asks (Show charts). From
 * then on each row drawn reads the storage Secret of its newest revision ([ReadHelmRelease.chart]), one GET and one decoding
 * at a time and once per revision, and keeps only the chart's name, version and app version. Rows scrolled away before their
 * turn are not read.
 */
class HelmListViewModel(
    private val args: HelmListArgs,
    private val listHelmReleases: ListHelmReleases,
    private val readHelmRelease: ReadHelmRelease,
    private val requestLocalNetworkAccess: RequestLocalNetworkAccess,
    private val navigator: Navigator,
    private val clock: Clock = Clock.System,
    ages: Flow<Instant>,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    /** The cluster's short code, followed as the cluster list loads and changes; null while it is not known. */
    clusterCode: Flow<String?> = flowOf(args.clusterLabel),
) : ViewModel(scope) {
    private val prompt = FailurePrompt(navigator)
    private val mutable = MutableStateFlow(HelmListState(args.clusterLabel, args.scope, now = clock.now()))
    val state: StateFlow<HelmListState> = mutable.asStateFlow()
    private var load: Job? = null
    private var charting: Job? = null

    /** The rows drawn now, in the order they came into view. */
    private val drawn = LinkedHashSet<HelmRowKey>()

    init {
        viewModelScope.launch { ages.collect { now -> mutable.update { it.copy(now = now) } } }
        viewModelScope.launch { clusterCode.collect { code -> mutable.update { it.copy(clusterLabel = code) } } }
        refresh()
    }

    fun onIntent(intent: HelmListIntent) {
        when (intent) {
            HelmListIntent.Refresh -> refresh()
            HelmListIntent.Resolve -> (state.value.phase as? HelmListPhase.Failed)?.let { resolve(it.failure) }
            is HelmListIntent.Open -> navigator.drill(Route.HelmRelease(args.cluster, intent.namespace, intent.release))
            HelmListIntent.ShowCharts -> {
                mutable.update { it.copy(chartsAsked = true) }
                readCharts()
            }
            is HelmListIntent.RowShown -> {
                drawn += intent.row
                readCharts()
            }
            is HelmListIntent.RowHidden -> drawn -= intent.row
        }
    }

    /** The charts of the rows drawn and not read yet, one after the other. */
    private fun readCharts() {
        if (!state.value.chartsAsked || charting?.isActive == true) return
        charting = viewModelScope.launch {
            while (true) {
                val listed = state.value.releases.mapTo(HashSet(), HelmRowKey::of)
                val row = drawn.firstOrNull { it in listed && it !in state.value.charts } ?: break
                mutable.update { it.copy(charts = it.charts + (row to HelmChartCell.Reading)) }
                val cell = when (val read = readHelmRelease.chart(args.cluster, row.namespace, row.release, row.revision)) {
                    is HelmChartRead.Read -> HelmChartCell.Read(read.chart)
                    is HelmChartRead.Refused, is HelmChartRead.Failed -> HelmChartCell.NotRead
                }
                mutable.update { it.copy(charts = it.charts + (row to cell)) }
            }
        }
    }

    private fun refresh() {
        load?.cancel()
        mutable.update { it.copy(phase = HelmListPhase.Loading) }
        load = viewModelScope.launch {
            when (val listed = listHelmReleases(args.cluster, state.value.namespace)) {
                is Outcome.Success -> {
                    prompt.recovered()
                    val rows = listed.value.releases.mapTo(HashSet(), HelmRowKey::of)
                    mutable.update {
                        it.copy(
                            phase = HelmListPhase.Ready,
                            releases = listed.value.releases,
                            // A chart read stays while its revision is the newest; a new revision, or one not read, is read again.
                            charts = it.charts.filter { (row, cell) -> row in rows && cell != HelmChartCell.NotRead },
                            unreadable = listed.value.unreadable,
                            more = listed.value.more,
                            listed = true,
                            answeredAt = clock.now(),
                        )
                    }
                    readCharts()
                }
                is Outcome.Failure -> {
                    // A failure only the user can resolve opens the login or the server trust once (FailurePrompt).
                    prompt.failed(args.cluster, listed.failure)
                    mutable.update {
                        it.copy(phase = HelmListPhase.Failed(listed.failure), releases = emptyList(), listed = false, answeredAt = null)
                    }
                }
            }
        }
    }

    private fun resolve(failure: KubeFailure) {
        if (failure.resolution == FailureResolution.LOCAL_NETWORK) {
            viewModelScope.launch {
                requestLocalNetworkAccess(args.cluster)
                refresh()
            }
        } else {
            Route.resolving(args.cluster, failure)?.let(navigator::drill)
        }
    }
}
