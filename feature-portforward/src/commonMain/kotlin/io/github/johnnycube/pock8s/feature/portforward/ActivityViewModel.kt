package io.github.johnnycube.pock8s.feature.portforward

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.johnnycube.pock8s.domain.forward.PortForwardEntry
import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The activity tray (`Route.Activity`): every forward on every cluster, newest first, with Stop while it runs and
 * Dismiss once it ended. The times count on, once a second while anything runs.
 *
 * It also says when notifications are off: on Android a forward then cannot outlive the screen, because the
 * foreground service that keeps it needs its notification. Allow asks while Android still shows its dialog and opens
 * the app's settings after that; the permission is read again whenever the screen comes back.
 */
class ActivityViewModel(
    private val useCases: PortForwardUseCases,
    private val tick: Duration = TICK,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(scope) {
    private val mutableState = MutableStateFlow(ActivityScreenState(notifications = useCases.checkNotifications()))
    private val ticks = MutableStateFlow(0L)

    val state: StateFlow<ActivityScreenState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(useCases.observe(), useCases.observeClusters().onStart { emit(emptyList()) }, ticks) { entries, clusters, _ ->
                val byId = clusters.associateBy { it.profile.id }
                entries.reversed().map { row(it, byId[it.cluster]) }
            }.collect { rows -> mutableState.update { it.copy(rows = rows) } }
        }
        viewModelScope.launch {
            while (true) {
                delay(tick)
                if (mutableState.value.rows.any { it.running }) ticks.update { it + 1 }
            }
        }
    }

    fun onIntent(intent: ActivityIntent) {
        when (intent) {
            is ActivityIntent.Stop -> useCases.stop(intent.id)
            is ActivityIntent.Dismiss -> useCases.dismiss(intent.id)
            ActivityIntent.AllowNotifications -> viewModelScope.launch {
                val now = useCases.requestNotifications()
                mutableState.update { it.copy(notifications = now) }
            }
            ActivityIntent.Refresh -> mutableState.update { it.copy(notifications = useCases.checkNotifications()) }
        }
    }

    private fun row(entry: PortForwardEntry, cluster: ClusterConfig?): ForwardRow {
        val running = entry.running
        return ForwardRow(
            id = entry.id,
            clusterCode = cluster?.profile?.code ?: entry.cluster.value,
            environment = cluster?.profile?.environment,
            namespace = entry.target.pod.namespace.orEmpty(),
            pod = entry.target.pod.name,
            via = entry.via?.name,
            podPort = entry.target.podPort,
            requestedLocalPort = entry.target.localPort,
            url = entry.url,
            state = entry.state,
            elapsed = if (running) entry.since.elapsedNow().wholeSeconds() else Duration.ZERO,
            remaining = if (running) (-entry.endsBy.elapsedNow()).coerceAtLeast(Duration.ZERO).wholeSeconds() else Duration.ZERO,
        )
    }

    private fun Duration.wholeSeconds(): Duration = inWholeSeconds.seconds

    companion object {
        val TICK: Duration = 1.seconds
    }
}
