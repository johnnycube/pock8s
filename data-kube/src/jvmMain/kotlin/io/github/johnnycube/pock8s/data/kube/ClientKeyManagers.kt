package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.auth.http.LoopbackRedirectReceiver
import io.github.johnnycube.kubekmp.transport.JvmClientIdentity
import io.github.johnnycube.kubekmp.transport.OkHttpEngineFactory
import io.github.johnnycube.kubekmp.transport.PlainHttpEngineFactory
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.guard.SecretReveals
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.net.ssl.X509KeyManager
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * A client certificate as JSSE uses it: a key manager that presents one chain and signs with a key that may never leave
 * the Keystore. [id] is stable and not secret (the Keystore alias); engines are keyed by it, so the certificate is only
 * ever presented to its own cluster.
 *
 * [failure] asks the key for a signature and says why it gives none, or null when it does. A handshake that failed is not
 * the server's fault then. It blocks while the Keystore answers; the gateway calls it on an I/O thread.
 */
class ClientKeyManager(val id: String, val keyManager: X509KeyManager, val failure: () -> KubeFailure? = { null })

/**
 * Where client certificates come from. The app adapts the vault's Keystore-backed identities to it; `data-kube` turns
 * them into the library's `JvmClientIdentity`. Both sides only know this interface, because neither may see the other.
 */
fun interface ClientKeyManagers {
    suspend fun keyManager(ref: VaultRef): Outcome<ClientKeyManager>
}

internal class JvmClientIdentitySource(private val keyManagers: ClientKeyManagers) : ClientIdentitySource {
    override suspend fun identity(ref: VaultRef): Outcome<ClientKey> = keyManagers.keyManager(ref).map { key ->
        val identity = object : JvmClientIdentity {
            override val id: String = key.id

            override fun keyManager(): X509KeyManager = key.keyManager
        }
        ClientKey(identity) { withContext(Dispatchers.IO) { key.failure() } }
    }
}

/**
 * The gateway of the JVM and Android: OkHttp for TLS clusters (it obeys Android's network security config, which
 * forbids cleartext), CIO only for clusters opted into plain http, which never carry credentials (decision 0003).
 * Logins redirect to the loopback receiver on port 8000, or 18000 when 8000 is taken, as kubelogin does.
 */
fun KubeGateway.Companion.create(
    ports: GatewayPorts,
    clientKeys: ClientKeyManagers,
    /** The app's one write channel, from its graph, built with its one guard: the sessions' write, exec and forward ports. */
    channels: KubeWriteChannels,
    /** The graph's fingerprint key and nonce source for every session's edit port; see [EditMasking]. */
    masking: EditMasking,
    /** The app's one reveal authority, from its graph: the sessions read a Secret's values only on its grants (M4-12). */
    reveals: SecretReveals,
    clock: Clock = Clock.System,
    context: CoroutineContext = Dispatchers.Default,
    timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
): KubeGateway = KubeGateway(
    // The library's platform default, built here so the gateway can close every engine on lock (GatewayEngines).
    engines = GatewayEngines(tls = OkHttpEngineFactory(), plainHttp = PlainHttpEngineFactory()),
    ports = ports,
    identities = JvmClientIdentitySource(clientKeys),
    receivers = LoopbackRedirectReceiver.factory(timeout = OidcRuntime.LOGIN_TIMEOUT),
    clock = clock,
    context = context,
    channels = channels,
    masking = masking,
    timeSource = timeSource,
    reveals = reveals,
)
