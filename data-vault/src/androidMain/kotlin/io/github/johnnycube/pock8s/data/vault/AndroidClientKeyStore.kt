package io.github.johnnycube.pock8s.data.vault

import android.content.Context
import android.content.pm.PackageManager
import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.PrivateKey
import java.security.ProviderException
import java.security.cert.X509Certificate
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Client certificate keys as non-exportable AndroidKeyStore keys (security review, Vault 5; decision 0001).
 *
 * Unlike the vault key, these keys are used inside TLS handshakes, where no prompt can be shown, so they cannot need
 * authentication per use. They need an unlocked device and an authentication within the last [AUTH_VALIDITY]
 * (any BiometricPrompt of this app counts, and so does unlocking the device); the app lock asks for one at every
 * unlock. Nothing renews it while the app stays in front, so in a longer session the Keystore refuses to sign and the
 * handshake fails like one with an untrusted server. The connection layer then asks the key itself ([state]) and reports
 * `ClientKeyNeedsAuthentication`, whose screen shows the prompt again (`ConfirmIdentity`).
 * StrongBox first, TEE otherwise, software refused unless [softwareKeys] allows it, as for every key of the vault.
 */
class AndroidClientKeyStore(
    context: Context,
    private val softwareKeys: SoftwareKeyPolicy = SoftwareKeyPolicy.REFUSE,
    /** Shorter only in a device test, which cannot wait for the end of [AUTH_VALIDITY]. */
    private val authValidity: Duration = AUTH_VALIDITY,
    /** The key that is there whenever a client key is asked for; see [existingClientKey]. */
    private val vaultAlias: String = KeystoreWrappingKey.VAULT_ALIAS,
) : ClientKeyStore {
    private val strongBoxAvailable = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)

    private fun keyStore(): KeyStore = KeyStore.getInstance(KeystoreWrappingKey.ANDROID_KEYSTORE).apply { load(null) }

    override fun import(alias: String, key: PrivateKey, chain: List<X509Certificate>) {
        val entry = KeyStore.PrivateKeyEntry(key, chain.toTypedArray())
        val store = keyStore()
        val imported = if (strongBoxAvailable) {
            try {
                store.setEntry(alias, entry, protection(key, strongBox = true))
                true
            } catch (_: KeyStoreException) {
                false
            } catch (_: ProviderException) {
                // StrongBoxUnavailableException, or a StrongBox that does not support this key type or size.
                false
            }
        } else {
            false
        }
        if (!imported) store.setEntry(alias, entry, protection(key, strongBox = false))
        val stored = privateKey(alias)
        if (stored == null || !KeystoreWrappingKey.isAcceptable(KeystoreWrappingKey.levelOf(stored), softwareKeys)) {
            delete(alias)
            throw InsecureKeystoreException("the keystore offers only software keys")
        }
    }

    override fun privateKey(alias: String): PrivateKey? = keyStore().getKey(alias, null) as? PrivateKey

    override fun existingKey(alias: String): PrivateKey? =
        existingClientKey(MissingKeys(), { keyStore().containsAlias(vaultAlias) }) { privateKey(alias) }

    override fun delete(alias: String) {
        val store = keyStore()
        if (store.containsAlias(alias)) store.deleteEntry(alias)
    }

    override fun deleteAll() {
        val store = keyStore()
        store.aliases().toList().filter(ClientKeyAliases::isClientKey).forEach(store::deleteEntry)
    }

    private fun protection(key: PrivateKey, strongBox: Boolean): KeyProtection =
        KeyProtection.Builder(KeyProperties.PURPOSE_SIGN)
            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
            .apply {
                if (key.algorithm == KeyProperties.KEY_ALGORITHM_RSA) {
                    setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                }
            }
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(authValidity.inWholeSeconds.toInt(), KeystoreWrappingKey.AUTHENTICATORS)
            .setUnlockedDeviceRequired(true)
            .setIsStrongBoxBacked(strongBox)
            .build()

    companion object {
        /** Long enough for a browsing session between two app unlocks, short enough to end with it. */
        val AUTH_VALIDITY = 15.minutes
    }
}
