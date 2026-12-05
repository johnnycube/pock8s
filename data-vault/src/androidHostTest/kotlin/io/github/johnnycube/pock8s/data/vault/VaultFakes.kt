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
 * instrumented tests prove that part. [invalidate] plays a new biometric enrolment or a removed screen lock.
 */
class SoftwareWrappingKey : WrappingKey {
    private var key: SecretKey? = null
    private var invalidated = false
    var created: Int = 0
        private set

    fun invalidate() {
        invalidated = true
    }

    override fun encryptCipher(): Cipher {
        if (invalidated) throw WrappingKeyInvalidatedException("invalidated")
        val current = key ?: SecretKeySpec(ByteArray(32).also(SecureRandom()::nextBytes), "AES").also {
            key = it
            created++
        }
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, current) }
    }

    override fun decryptCipher(iv: ByteArray): Cipher {
        val current = key
        if (invalidated || current == null) throw WrappingKeyInvalidatedException("invalidated")
        return Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, current, GCMParameterSpec(128, iv)) }
    }

    override fun securityLevel(): KeySecurityLevel? = key?.let { KeySecurityLevel.TRUSTED_ENVIRONMENT }

    override fun delete() {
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

    override fun privateKey(alias: String): PrivateKey? = keys[alias]?.first

    override fun delete(alias: String) {
        deleted += alias
        keys.remove(alias)
    }
}
