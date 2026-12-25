package io.github.johnnycube.pock8s.app.platform

import android.content.Context
import android.content.Intent
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.johnnycube.pock8s.domain.forward.PortForwards
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.NotificationPermission
import io.github.johnnycube.pock8s.domain.model.PortForwardStopReason
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.NotificationAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Ties the forwards to the platform. Registered once from `Application.onCreate`.
 *
 * - When a forward starts connecting, it starts [PortForwardService], which keeps the process alive in the background
 *   and shows the notification. Forwards start from a tap, so the app is in the foreground then, as Android requires
 *   for starting a foreground service; if Android refuses anyway, no forward may run unseen, so all of them stop.
 * - No forward runs unseen ([PortForwardStopReason.NOT_VISIBLE]): off the screen, every forward stops when the
 *   notification cannot show. That is checked when the app leaves the screen, and again while it is away
 *   ([checkVisible]): when the service shows a change and when Android says the app's notifications or the channel were
 *   blocked. A notification the user swipes away while the app is off the screen stops them too
 *   ([notificationDismissed]); on the screen the tray shows them, and the service shows the notification again.
 *
 * The lock and its deadline, the maximum duration and the cluster's removal stop forwards in the domain (a write window
 * guards only the start); this class adds only what needs the platform. [codes] keeps the clusters' codes at hand, so
 * the service's first notification names them as the dock does. They are read from the first forward on, when the app
 * is unlocked and its database open, not when the service starts; a read that fails leaves them empty until the next
 * forward.
 */
class PortForwardHost(
    private val context: Context,
    private val forwards: PortForwards,
    private val notifications: NotificationAccess,
    private val clusterCodes: Flow<Map<ClusterId, String>> = emptyFlow(),
    private val scope: CoroutineScope = MainScope(),
    /** The user has just allowed the notification ([AndroidNotificationAccess.granted]): the service posts it again. */
    val granted: Flow<Unit> = emptyFlow(),
    private val startService: (Context) -> Unit = { it.startForegroundService(Intent(it, PortForwardService::class.java)) },
) : DefaultLifecycleObserver {
    private val latestCodes = MutableStateFlow<Map<ClusterId, String>>(emptyMap())
    private var lifecycle: Lifecycle? = null
    private var reading: Job? = null

    /** The code of each cluster, as the dock shows it; empty until the clusters were read, or when they cannot be. */
    val codes: StateFlow<Map<ClusterId, String>> = latestCodes.asStateFlow()

    fun register(lifecycleOwner: LifecycleOwner = ProcessLifecycleOwner.get()) {
        lifecycle = lifecycleOwner.lifecycle
        lifecycleOwner.lifecycle.addObserver(this)
        scope.launch {
            forwards.entries.map { it.isNotEmpty() }.distinctUntilChanged().filter { it }.collect {
                if (reading?.isActive != true) reading = scope.launch { clusterCodes.catch { }.collect { latestCodes.value = it } }
            }
        }
        scope.launch {
            forwards.entries.map { entries -> entries.any { it.running } }.distinctUntilChanged().filter { it }.collect {
                try {
                    startService(context)
                } catch (_: IllegalStateException) {
                    // ForegroundServiceStartNotAllowedException (Android 12+) is one: the app was not in the foreground.
                    forwards.stopAll(PortForwardStopReason.NOT_VISIBLE)
                }
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        checkVisible()
    }

    /** Off the screen, stops every forward when the notification cannot show: denied, or blocked for the app or channel. */
    fun checkVisible() {
        if (!onScreen() && notifications.permission() != NotificationPermission.GRANTED) {
            forwards.stopAll(PortForwardStopReason.NOT_VISIBLE)
        }
    }

    /** The user swiped the notification away (Android 14+ allows it): off the screen, nothing shows the forwards any more. */
    fun notificationDismissed() {
        if (!onScreen()) forwards.stopAll(PortForwardStopReason.NOT_VISIBLE)
    }

    private fun onScreen(): Boolean = lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true
}

/** Each cluster's code, as the dock shows it. [repository] is asked only when the flow is collected, not before. */
fun clusterCodes(repository: () -> ClusterRepository): Flow<Map<ClusterId, String>> = flow {
    emitAll(repository().observeAll().map { clusters -> clusters.associate { it.profile.id to it.profile.code } })
}
