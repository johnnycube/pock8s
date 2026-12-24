package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.ListOptions
import io.github.johnnycube.kubekmp.client.informer.InformerPage
import io.github.johnnycube.kubekmp.client.informer.InformerSnapshot
import io.github.johnnycube.kubekmp.client.informer.InformerState
import io.github.johnnycube.kubekmp.core.TableColumn
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * A collection that the server lists but does not watch (discovery without the `watch` verb: metrics.k8s.io's PodMetrics
 * and NodeMetrics, ComponentStatus), kept current by listing it again. kube-kmp's informer would ask for a watch first, be
 * refused with 405, and then list every minute by itself (`InformerState.Polling`): it knows no refresh by the user and no
 * shorter interval for one collection. So it is not started for such a kind, and it is ended for one whose watch the server
 * refuses although discovery offers it: one of the two lists a collection, never both.
 *
 * One list, all pages, then one every [INTERVAL] for as long as the flow is collected: the session's shared flows stop it
 * five seconds after the last screen left, and a list leaves its screen when the app goes to the background or locks. A
 * refresh lists at once. A connection that fails is unreachable with the last rows, and the next list is the retry, as
 * the next list after a denial is. So does an answer past a limit once there are rows, as a watched kind keeps them. A
 * failure no list cures (a 405, a login) waits for a refresh instead, so nothing asks again by itself.
 */
internal object Polls {
    /** As long as metrics-server's own window, so a refresh mostly brings new numbers. */
    val INTERVAL: Duration = 30.seconds

    /**
     * The phases of a collection listed by [list] (a page per call). [refreshes] lists again at once. [previous] is data an
     * earlier source of the same collection held, kept on screen until the first list answers.
     */
    fun <T> phases(
        list: suspend (ListOptions) -> InformerPage<T>,
        options: ListOptions,
        refreshes: Flow<Unit>,
        clock: Clock,
        subject: RequestSubject,
        auth: AuthContext,
        kind: String?,
        interval: Duration = INTERVAL,
        previous: InformerSnapshot<T>? = null,
    ): Flow<Phase<T>> = channelFlow {
        val wake = Channel<Unit>(Channel.CONFLATED)
        launch { refreshes.collect { wake.trySend(Unit) } }
        var last: InformerSnapshot<T>? = previous
        var since: Instant? = null
        var asked = true
        while (true) {
            // Only the first list and one the user asked for show that they run; a list at the interval is quiet.
            if (asked) send(Phase.Syncing(last))
            val phase: Phase<T> = try {
                val snapshot = all(list, options)
                last = snapshot
                since = null
                Phase.Ready(snapshot, polledEvery = interval)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                when (val failure = Phases.named(KubeFailures.of(error, subject, auth), kind)) {
                    is KubeFailure.Forbidden -> Phase.Forbidden(failure)
                    else -> if (passing(failure) || (last != null && KubeFailures.isPastLimit(failure))) {
                        Phase.Unreachable(last, since ?: clock.now().also { since = it }, failure)
                    } else {
                        Phase.Failed(failure)
                    }
                }
            }
            send(phase)
            // A denial is asked again at the interval, as the informer asks again after one: permissions change.
            asked = if (phase !is Phase.Failed) {
                withTimeoutOrNull(interval) { wake.receive() } != null
            } else {
                wake.receive()
                true
            }
        }
    }

    /**
     * Trouble that the next list may not meet: the connection, a server that is busy or failing for now, a Keystore that did
     * not answer for the client's key (as [Phases] keeps the rows of a watched kind for it).
     */
    private fun passing(failure: KubeFailure): Boolean =
        failure.isConnectivity || failure is KubeFailure.TooManyRequests || failure == KubeFailure.KeystoreUnavailable ||
            (failure is KubeFailure.Server && failure.code >= SERVER_ERROR)

    private const val SERVER_ERROR = 500

    private suspend fun <T> all(list: suspend (ListOptions) -> InformerPage<T>, options: ListOptions): InformerSnapshot<T> {
        val items = ArrayList<T>()
        var columns: List<TableColumn> = emptyList()
        var version: String? = null
        var token: String? = null
        var first = true
        do {
            val page = list(
                ListOptions(
                    labelSelector = options.labelSelector,
                    fieldSelector = options.fieldSelector,
                    limit = options.limit,
                    continueToken = token,
                ),
            )
            if (first) {
                columns = page.columns
                version = page.resourceVersion
                first = false
            }
            items += page.items
            token = page.continueToken?.takeIf { it.isNotEmpty() }
        } while (token != null)
        return InformerSnapshot(items, InformerState.Synced, version, columns, hasSynced = true)
    }
}
