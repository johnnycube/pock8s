package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.Sha256Fingerprint
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.transport.NoCredentialSource
import io.github.johnnycube.pock8s.domain.model.CaFingerprint
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ProbeResult
import io.github.johnnycube.pock8s.domain.model.TlsMode
import io.github.johnnycube.pock8s.domain.model.map
import io.github.johnnycube.pock8s.domain.port.ConnectionProbe
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * The unauthenticated probe behind trust on first use. It never has a credential source or a client certificate, so
 * nothing secret can reach a server before its CA is pinned.
 *
 * The CA is learned through the library's own pinning, not with a second TLS stack: a first handshake runs normal
 * verification against the cluster's roots plus a pin that cannot match, and the library reports the CAs of the
 * verified chain in its `CaChanged` failure. A second call with the learned pin then reads `/version`, which proves
 * that the pin, the host name and the chain all hold together. A `/version` that refuses anonymous callers still
 * proves the handshake, so 401 and 403 leave the version empty instead of failing the probe.
 */
internal class KubeConnectionProbe(private val connections: Connections) : ConnectionProbe {
    override suspend fun probe(endpoint: Endpoint): Outcome<ProbeResult> = try {
        when (val tls = endpoint.tls) {
            is TlsMode.Verified -> {
                val pin = tls.pin ?: when (val learned = learnCa(endpoint)) {
                    is Outcome.Failure -> return learned
                    is Outcome.Success -> learned.value
                }
                val pinned = setOf(Connections.fingerprint(pin))
                version(endpoint, pinned, pin).map { ProbeResult(pin, it) }
            }
            is TlsMode.InsecureSkipVerify, is TlsMode.PlainHttp -> version(endpoint, null, null).map { ProbeResult(null, it) }
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        Outcome.Failure(KubeFailures.of(error))
    }

    private suspend fun learnCa(endpoint: Endpoint): Outcome<CaFingerprint> {
        val impossible = setOf(IMPOSSIBLE_PIN)
        val client = connections.client(endpoint, NoCredentialSource, pin = impossible)
        try {
            client.serverVersion()
            // Only a server whose CA hashes to the impossible pin gets here. Refuse rather than pin nothing.
            return Outcome.Failure(KubeFailure.TlsUntrusted())
        } catch (error: KubeException.Transport) {
            val failure = error.failure
            if (failure !is TransportFailure.CaChanged) return Outcome.Failure(KubeFailures.of(error))
            val presented = KubeFailures.presentedCa(failure.presentedSpkiSha256) ?: return Outcome.Failure(KubeFailure.TlsUntrusted())
            return Outcome.Success(presented)
        } catch (error: KubeException) {
            return Outcome.Failure(KubeFailures.of(error))
        } finally {
            client.close()
            // Even when the probe was cancelled: the engine would otherwise stay in the pool until the next lock.
            withContext(NonCancellable) { connections.evict(endpoint, impossible) }
        }
    }

    private suspend fun version(endpoint: Endpoint, pinned: Set<Sha256Fingerprint>?, pin: CaFingerprint?): Outcome<String?> {
        val client: KubeClient = connections.client(endpoint, NoCredentialSource, pin = pinned)
        return try {
            Outcome.Success(client.serverVersion().gitVersion)
        } catch (error: KubeException.Api) {
            if (error.isUnauthorized || error.isForbidden) Outcome.Success(null) else Outcome.Failure(KubeFailures.of(error))
        } catch (_: KubeException.Unauthenticated) {
            // The library reports a 401 to a caller without credentials as Unauthenticated, not as an Api error.
            // The response came over the verified, pinned connection, which is all the probe has to prove.
            Outcome.Success(null)
        } catch (error: KubeException) {
            Outcome.Failure(KubeFailures.of(error, auth = AuthContext(pin = pin)))
        } finally {
            client.close()
        }
    }

    private companion object {
        /** All zero: SHA-256 of no real public key. */
        val IMPOSSIBLE_PIN: Sha256Fingerprint = Sha256Fingerprint.fromBytes(ByteArray(32))
    }
}
