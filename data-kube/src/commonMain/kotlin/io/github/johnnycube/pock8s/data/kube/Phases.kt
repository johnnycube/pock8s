package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.informer.InformerOptions
import io.github.johnnycube.kubekmp.client.informer.InformerSnapshot
import io.github.johnnycube.kubekmp.client.informer.InformerState
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Where a live collection stands, in the terms every port state shares: lists, objects and events all have syncing,
 * ready, unreachable with stale data, forbidden and failed. Mapping the informer once keeps their rules equal.
 */
internal sealed interface Phase<out T> {
    /** First load or relist. [previous] is set once the collection was synced before. */
    data class Syncing<T>(val previous: InformerSnapshot<T>?) : Phase<T>

    /** [polledEvery] is set when the collection is listed at that interval instead of watched, by [Polls] or by the informer. */
    data class Ready<T>(val snapshot: InformerSnapshot<T>, val polledEvery: Duration? = null) : Phase<T>

    /** The connection failed and the informer retries. [stale] is the last synced data, [since] the first failure. */
    data class Unreachable<T>(val stale: InformerSnapshot<T>?, val since: Instant, val cause: KubeFailure) : Phase<T>

    data class Forbidden(val failure: KubeFailure.Forbidden) : Phase<Nothing>

    data class Failed(val failure: KubeFailure) : Phase<Nothing>
}

internal object Phases {
    /**
     * Failures that no retry fixes: the user has to act (log in, unlock, confirm a CA, grant access). They replace the data instead
     * of showing it as stale, because the prompt is the point.
     */
    private fun needsUser(failure: KubeFailure): Boolean = when (failure) {
        is KubeFailure.CaChanged, is KubeFailure.TlsUntrusted, KubeFailure.Unauthorized, is KubeFailure.LoginRequired,
        KubeFailure.VaultLocked, KubeFailure.VaultKeyInvalidated, KubeFailure.VaultDamaged, is KubeFailure.CredentialUnsupported,
        is KubeFailure.ConsentRequired, KubeFailure.SessionClosed, KubeFailure.ClientKeyNeedsAuthentication, KubeFailure.CredentialMissing,
        // Of the login's refresh: the session gate has let the cluster's own server through.
        is KubeFailure.LocalNetworkDenied,
        -> true
        else -> false
    }

    /**
     * The phases of [snapshots]. The flow never completes and never throws except for cancellation: after a terminal
     * snapshot (no credentials) it keeps the failure on screen until the collector leaves.
     *
     * A 405 is no lost connection. On the watch it is kube-kmp's [InformerState.Polling]: the rows stay ready, with
     * [Phase.Ready.polledEvery] set to [InformerOptions.parkedRetry] of [options], the options of the informer, which lists
     * again at that interval; a caller with an interval of its own ends the informer there ([Polls]). On the list the
     * informer reports it as reconnecting and asks again after a backoff, for ever: it becomes [KubeFailure.NotAllowed],
     * named with [kind], and the informer is stopped there, so nothing asks again.
     *
     * Without credentials there are three cases:
     * - They cannot be had for now ([isPassingCredential]), such as a login whose provider does not answer (review finding
     *   H4): a lost connection. The data stays as stale, and the informer asks again by itself.
     * - A person has to do something here, or the login cannot be read: [Phase.Failed] takes the place of the data, with the
     *   cause. The informer still asks again by itself, so a locked vault, a blocked local network, a client key that
     *   wants the phone's prompt or a store that failed once recover without a Retry.
     * - The informer itself ends ([InformerState.Unauthenticated]): a login is required, the server rejected the
     *   credentials, or a problem only a person solves (a malformed token, a server or a certificate authority that is not
     *   confirmed, no https). [Phase.Failed] as well, and only a new collection asks again ([isStale]).
     *
     * An answer past a limit is no lost connection either: with rows from before they stay as stale, without any it is a
     * failure in its own words. The informer lists again after [InformerOptions.parkedRetry] in both.
     */
    fun <T> of(
        snapshots: Flow<InformerSnapshot<T>>,
        clock: Clock,
        subject: RequestSubject,
        auth: AuthContext,
        options: InformerOptions,
        kind: String? = null,
    ): Flow<Phase<T>> = flow {
        var since: Instant? = null
        var failed = false
        emitAll(
            snapshots.transformWhile { snapshot ->
                val synced = snapshot.takeIf { it.hasSynced }
                val phase = when (val state = snapshot.state) {
                    InformerState.Loading -> Phase.Syncing(synced)
                    InformerState.Synced -> {
                        since = null
                        Phase.Ready(snapshot)
                    }
                    is InformerState.Reconnecting -> {
                        val failure = named(KubeFailures.of(state.cause, subject, auth), kind)
                        val unreadable = state.cause is KubeException.Unauthenticated && !isPassingCredential(failure)
                        if (needsUser(failure) || unreadable || failure is KubeFailure.NotAllowed) {
                            Phase.Failed(failure)
                        } else {
                            val first = since ?: clock.now().also { since = it }
                            Phase.Unreachable(synced, first, failure)
                        }
                    }
                    is InformerState.OverLimit -> {
                        val failure = KubeFailures.of(state.error, subject, auth)
                        if (synced == null) {
                            Phase.Failed(failure)
                        } else {
                            Phase.Unreachable(synced, since ?: clock.now().also { since = it }, failure)
                        }
                    }
                    is InformerState.Polling -> {
                        since = null
                        if (synced == null) Phase.Syncing(null) else Phase.Ready(snapshot, polledEvery = options.parkedRetry)
                    }
                    is InformerState.Forbidden -> Phase.Forbidden(KubeFailure.Forbidden(subject.query, subject.namespace))
                    is InformerState.NotFound -> Phase.Failed(KubeFailures.of(state.error, subject, auth))
                    is InformerState.Unauthenticated -> Phase.Failed(KubeFailures.of(state.error, subject, auth))
                }
                failed = phase is Phase.Failed
                emit(phase)
                !isNotAllowed(phase)
            }.catch { error ->
                failed = true
                emit(Phase.Failed(named(KubeFailures.of(error, subject, auth), kind)))
            },
        )
        // The informer ends without a word when its client closes, with the last snapshot as it was: data that nothing keeps
        // current any more must not go on as ready.
        if (!failed) emit(Phase.Failed(KubeFailure.SessionClosed))
        awaitCancellation()
    }

    /** A credential that the next attempt may get: its provider was not reached, or the Keystore or the vault's file gave no answer. */
    fun isPassingCredential(failure: KubeFailure): Boolean =
        failure.isConnectivity || failure == KubeFailure.KeystoreUnavailable || failure == KubeFailure.VaultFileUnavailable

    /** True for the phase after which a collection stops asking: the server does not offer the verb. */
    private fun isNotAllowed(phase: Phase<*>): Boolean = phase is Phase.Failed && phase.failure is KubeFailure.NotAllowed

    /**
     * [failure] in the words of the screen: a [KubeFailure.NotAllowed] names [kind] (`PodMetrics`, not `pods.metrics.k8s.io`)
     * when the caller knows it.
     */
    fun named(failure: KubeFailure, kind: String?): KubeFailure = when (failure) {
        is KubeFailure.NotAllowed -> failure.copy(resource = kind ?: failure.resource)
        else -> failure
    }

    /**
     * True when a collection that starts now asks the server instead of taking over [phase] ([SharedFlows.get]): it ended
     * for good, or it never had data and waits up to half a minute for its next attempt. A screen's Retry is such a
     * start. A lost connection with data is taken over as it is, with the data.
     */
    fun isStale(phase: Phase<*>): Boolean = phase is Phase.Failed || (phase is Phase.Unreachable && phase.stale == null)

    /** A flow that reports [failure] and then waits, for ports whose client could not be opened. */
    fun <T> failed(failure: KubeFailure): Flow<Phase<T>> = flow {
        emit(Phase.Failed(failure))
        awaitCancellation()
    }
}
