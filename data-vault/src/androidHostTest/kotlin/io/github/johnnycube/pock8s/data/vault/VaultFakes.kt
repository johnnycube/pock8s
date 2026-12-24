package io.github.johnnycube.pock8s.data.vault

import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A software stand-in for the Keystore key. It cannot enforce user authentication, which only a device can; the
 * instrumented tests prove that part. [invalidate] plays a removed screen lock. [failures] are thrown by the next calls,
 * one each, as a Keystore whose service is gone or busy throws them.
 */
class SoftwareWrappingKey : WrappingKey {
    private var key: SecretKey? = null
    private var invalidated = false
    var created: Int = 0
        private set
    val failures: ArrayDeque<Exception> = ArrayDeque()

    fun invalidate() {
        invalidated = true
    }

    override fun createCipher(): Cipher {
        failures.removeFirstOrNull()?.let { throw it }
        val fresh = SecretKeySpec(ByteArray(32).also(SecureRandom()::nextBytes), "AES")
        key = fresh
        invalidated = false
        created++
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, fresh) }
    }

    override fun encryptCipher(): Cipher {
        failures.removeFirstOrNull()?.let { throw it }
        val current = key
        if (invalidated || current == null) throw WrappingKeyInvalidatedException("invalidated")
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, current) }
    }

    override fun decryptCipher(iv: ByteArray): Cipher {
        failures.removeFirstOrNull()?.let { throw it }
        val current = key
        if (invalidated || current == null) throw WrappingKeyInvalidatedException("invalidated")
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, current, GCMParameterSpec(128, iv)) }
    }

    /** Throws only what [levelFailures] holds: the level is read apart from the ciphers. */
    val levelFailures: ArrayDeque<Exception> = ArrayDeque()

    override fun securityLevel(): KeySecurityLevel? {
        levelFailures.removeFirstOrNull()?.let { throw it }
        return key?.let { KeySecurityLevel.TRUSTED_ENVIRONMENT }
    }

    var deleteFailures: Int = 0

    override fun delete() {
        if (deleteFailures > 0) {
            deleteFailures--
            throw KeystoreUnavailableException("the keystore did not answer")
        }
        key = null
        invalidated = false
    }
}

/** Scripted prompt: authenticates by default, records what it was asked. */
class FakeAuthenticator : UserAuthenticator {
    var answer: (Cipher) -> AuthResult = { AuthResult.Authenticated(it) }
    val prompts: MutableList<AuthPrompt> = mutableListOf()

    override suspend fun authenticate(prompt: AuthPrompt, cipher: Cipher): AuthResult {
        prompts += prompt
        return answer(cipher)
    }
}

class FakeClientKeyStore : ClientKeyStore {
    val keys: MutableMap<String, Pair<PrivateKey, List<X509Certificate>>> = mutableMapOf()
    val deleted: MutableList<String> = mutableListOf()

    override fun import(alias: String, key: PrivateKey, chain: List<X509Certificate>) {
        keys[alias] = key to chain
    }

    /** Thrown by the next reads of a key. */
    var keyFailure: Exception? = null

    /** Thrown by [existingKey] alone. */
    var existingFailure: Exception? = null

    override fun existingKey(alias: String): PrivateKey? {
        existingFailure?.let { throw it }
        return privateKey(alias)
    }

    /** What [state] says for a key, in place of a real signature. */
    val states: MutableMap<String, ClientKeyState> = mutableMapOf()

    override fun privateKey(alias: String): PrivateKey? {
        keyFailure?.let { throw it }
        return keys[alias]?.first
    }

    override fun state(alias: String): ClientKeyState = states[alias] ?: super.state(alias)

    override fun delete(alias: String) {
        deleted += alias
        keys.remove(alias)
    }

    var deletedAll: Int = 0
        private set

    override fun deleteAll() {
        deletedAll++
        keys.clear()
    }
}
