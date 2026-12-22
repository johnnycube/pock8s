package io.github.johnnycube.pock8s.data.vault

import io.github.johnnycube.pock8s.domain.model.VaultRef
import java.net.Socket
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.X509KeyManager

/**
 * Where client certificate keys live: non-exportable keys that need an unlocked device and recent user
 * authentication. An interface so the vault's logic is tested on the JVM; on a device it is [AndroidClientKeyStore].
 */
interface ClientKeyStore {
    /** Imports [key] under [alias], replacing an older key. The key cannot be read back afterwards. */
    fun import(alias: String, key: PrivateKey, chain: List<X509Certificate>)

    /** A handle to the key for signing; the key material stays inside the Keystore. Null when the alias is unknown. */
    fun privateKey(alias: String): PrivateKey?

    fun delete(alias: String)

    /** Deletes every client key of the app, whichever entry named it: for a reset, which cannot read a damaged vault file. */
    fun deleteAll()
}

/**
 * A client certificate for mTLS as the connection layer sees it: an id and a JSSE key manager. The library defines the
 * same shape as `JvmClientIdentity { fun keyManager(): X509KeyManager }` on its `feat/ktor-client` branch, which is not
 * on main yet; `data-kube` adapts this interface to it, because only `data-kube` may know the library.
 */
interface KeystoreClientIdentity {
    /** The Keystore alias. Stable and not secret, so it can key engine caches and appear in logs. */
    val id: String

    fun keyManager(): X509KeyManager
}

internal object ClientKeyAliases {
    private const val PREFIX = "pock8s.client."

    /**
     * Derived from the vault ref, so deleting an entry can delete its key without decrypting anything: removing a
     * cluster works while the vault is locked (security review, Vault 6).
     */
    fun of(ref: VaultRef): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(ref.value.encodeToByteArray())
        return PREFIX + digest.take(20).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    fun isClientKey(alias: String): Boolean = alias.startsWith(PREFIX)
}

/**
 * Presents one Keystore key and its chain, whatever the server asks for: an identity is only ever attached to the
 * connection of the cluster it was imported for (engines are created per identity), so there is no choice to make.
 */
internal class KeystoreKeyManager(
    private val alias: String,
    private val chain: List<X509Certificate>,
    private val keys: ClientKeyStore,
) : X509KeyManager {
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? =
        alias.takeIf { keyType == null || keyType.any { it.equals(chain.first().publicKey.algorithm, ignoreCase = true) } }

    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> =
        if (keyType == null || keyType.equals(chain.first().publicKey.algorithm, ignoreCase = true)) arrayOf(alias) else emptyArray()

    override fun getCertificateChain(alias: String?): Array<X509Certificate>? = chain.toTypedArray().takeIf { alias == this.alias }

    override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == this.alias) keys.privateKey(alias) else null

    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null

    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
}
