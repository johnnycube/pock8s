package io.github.johnnycube.pock8s.data.vault

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.VaultRef
import java.net.Socket
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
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

    /**
     * [privateKey] for whoever draws conclusions from a key that is not there: null, or [WrappingKeyInvalidatedException],
     * only when that is certain. No answer is an exception, [KeystoreUnavailableException] among them.
     */
    fun existingKey(alias: String): PrivateKey? = privateKey(alias)

    /** Whether the key of [alias] signs now: it is asked for a signature nobody uses. Blocks while the Keystore answers. */
    fun state(alias: String): ClientKeyState = clientKeyState { existingKey(alias) }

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

    /** Why the key does not sign now, or null when it does. A failed handshake asks it before it blames the server. */
    fun failure(): KubeFailure?
}

/** What a client key said when it was asked to sign. */
enum class ClientKeyState {
    SIGNS,

    /**
     * The last authentication is too long ago. Android 12 to 14 says the same of a phone that was last unlocked in a weak
     * way (face unlock on many phones).
     */
    NEEDS_AUTHENTICATION,

    /** There is no such key, or Android invalidated it with the screen lock. */
    GONE,

    /** The Keystore did not answer, as [KeystoreUnavailableException] says. The key may be fine, but it does not sign now. */
    NO_ANSWER,

    /** The signature failed in a way nobody explains, which proves nothing about the key. */
    UNKNOWN,
}

/**
 * Asks the key of [load] to sign 32 zero bytes, the size of a SHA-256 digest: some versions of Android refuse only the
 * signature, not its start. The refusal may be the cause of what is thrown, so the chain is searched. [keystoreAnswer] sorts
 * what the look for the key throws; of the signature's errors only the runtime exceptions of a service that is gone say so.
 */
internal fun clientKeyState(load: () -> PrivateKey?): ClientKeyState = try {
    val key = keystoreAnswer(load)
    if (key == null) {
        ClientKeyState.GONE
    } else {
        Signature.getInstance(if (key.algorithm == "RSA") "NONEwithRSA" else "NONEwithECDSA").run {
            initSign(key)
            update(ByteArray(PROBE_BYTES))
            sign()
        }
        ClientKeyState.SIGNS
    }
} catch (e: Exception) {
    val chain = generateSequence<Throwable>(e) { it.cause }.take(MAX_CAUSES).toList()
    when {
        chain.any { it is UserNotAuthenticatedException } -> ClientKeyState.NEEDS_AUTHENTICATION
        chain.any { it is KeyPermanentlyInvalidatedException || it is WrappingKeyInvalidatedException } -> ClientKeyState.GONE
        chain.any { it is KeystoreUnavailableException || it is ProviderException || it is IllegalStateException } ->
            ClientKeyState.NO_ANSWER
        else -> ClientKeyState.UNKNOWN
    }
}

/**
 * The key that [load] finds, or null when it is certain that there is none. On Android 11 a Keystore whose service is gone
 * says "no such key" of every key. The vault's own key is there as long as anybody asks for a client's, so when
 * [vaultKeyIsThere] says no to that too, nothing was answered.
 */
internal fun existingClientKey(missing: MissingKeys, vaultKeyIsThere: () -> Boolean, load: () -> PrivateKey?): PrivateKey? {
    missing.look(load)?.let { return it }
    if (missing.mayBeNoAnswer && !vaultKeyIsThere()) throw KeystoreUnavailableException("the keystore knows no key at all")
    return null
}

private const val PROBE_BYTES = 32
private const val MAX_CAUSES = 8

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
