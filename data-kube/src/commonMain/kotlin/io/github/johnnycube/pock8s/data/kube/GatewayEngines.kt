package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeEngines
import io.github.johnnycube.kubekmp.transport.EngineFactory
import io.github.johnnycube.kubekmp.transport.EngineKey
import io.github.johnnycube.kubekmp.transport.EnginePool
import io.github.johnnycube.kubekmp.transport.EngineSpec
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlin.coroutines.cancellation.CancellationException

/**
 * The process-wide engines of the gateway, and the one thing the library's pool cannot do: close every engine and stay
 * open (the domain's `ConnectionPool`). Each engine holds a connection pool that keeps idle connections for minutes after
 * the last call, with the TLS sessions and, for a client certificate, the key manager behind them. [closeAll] evicts
 * every engine the pools created, so their connections close, and the next request gets a new engine.
 *
 * The pool only evicts one configuration at a time and does not list them, so the factories note every configuration
 * they build. An evicted engine closes its connections once its last call has ended (Ktor's close): the calls of closed
 * sessions are already cancelled, but a call no session owns, an OIDC refresh or a connection probe, keeps its engine's
 * connections open until it ends, at most for its timeout. The engine's TLS context and key manager are dropped with
 * it, not wiped.
 *
 * A probe or an OIDC exchange that took its engine just before [closeAll] evicted it uses a closed engine and fails
 * once; the next attempt gets a new engine.
 */
internal class GatewayEngines(tls: EngineFactory<HttpClientEngine>, plainHttp: EngineFactory<HttpClientEngine>?) {
    private val tlsSpecs = Specs()
    private val plainHttpSpecs = Specs()

    val engines: KubeEngines = KubeEngines(
        tls = EnginePool(tlsSpecs.noting(tls)),
        plainHttp = plainHttp?.let { EnginePool(plainHttpSpecs.noting(it)) },
    )

    /** Best effort: an engine that fails to close is forgotten all the same and does not keep the others open. */
    suspend fun closeAll() {
        tlsSpecs.takeAll().forEach { spec -> evicting { engines.tls.evict(spec) } }
        plainHttpSpecs.takeAll().forEach { spec -> evicting { engines.plainHttp?.evict(spec) } }
    }

    private suspend fun evicting(evict: suspend () -> Unit) {
        try {
            evict()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // The pool removed the engine before closing it; nothing is left to retry.
        }
    }

    /** At process end; the pools refuse new engines afterwards. */
    suspend fun close() = engines.close()

    /** Thread-safe: the pool creates under its own lock, [takeAll] runs from the app lock's coroutine. */
    private class Specs {
        private val specs = MutableStateFlow<Map<EngineKey, EngineSpec>>(emptyMap())

        fun noting(factory: EngineFactory<HttpClientEngine>): EngineFactory<HttpClientEngine> = EngineFactory { spec ->
            factory.create(spec).also { specs.update { it + (spec.key to spec) } }
        }

        /** A configuration created after this call is noted for the next [closeAll]. */
        fun takeAll(): Collection<EngineSpec> = specs.getAndUpdate { emptyMap() }.values
    }
}
