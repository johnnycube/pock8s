package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeEngines
import io.github.johnnycube.kubekmp.client.platformDefault
import io.github.johnnycube.kubekmp.transport.ClientIdentity
import io.github.johnnycube.kubekmp.transport.JvmClientIdentity
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.map
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import kotlinx.coroutines.Dispatchers
import javax.net.ssl.X509KeyManager
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/**
 * A client certificate as JSSE uses it: a key manager that presents one chain and signs with a key that may never leave
 * the Keystore. [id] is stable and not secret (the Keystore alias); engines are keyed by it, so the certificate is only
 * ever presented to its own cluster.
 */
class ClientKeyManager(val id: String, val keyManager: X509KeyManager)

/**
 * Where client certificates come from. The app adapts the vault's Keystore-backed identities to it; `data-kube` turns
 * them into the library's `JvmClientIdentity`. Both sides only know this interface, because neither may see the other.
 */
fun interface ClientKeyManagers {
    suspend fun keyManager(ref: VaultRef): Outcome<ClientKeyManager>
}

internal class JvmClientIdentitySource(private val keyManagers: ClientKeyManagers) : ClientIdentitySource {
    override suspend fun identity(ref: VaultRef): Outcome<ClientIdentity> = keyManagers.keyManager(ref).map { key ->
        object : JvmClientIdentity {
            override val id: String = key.id

            override fun keyManager(): X509KeyManager = key.keyManager
        }
    }
}

/**
 * The gateway of the JVM and Android: OkHttp for TLS clusters (it obeys Android's network security config, which
 * forbids cleartext), CIO only for clusters opted into plain http, which never carry credentials (decision 0003).
 */
fun KubeGateway.Companion.create(
    vault: CredentialVault,
    clientKeys: ClientKeyManagers,
    cache: ApiDocumentCache,
    clock: Clock = Clock.System,
    context: CoroutineContext = Dispatchers.Default,
): KubeGateway = KubeGateway(KubeEngines.platformDefault(), vault, JvmClientIdentitySource(clientKeys), cache, clock, context)
