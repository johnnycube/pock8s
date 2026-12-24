package io.github.johnnycube.pock8s.data.vault

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.security.InvalidKeyException
import java.security.KeyStoreException
import java.security.PrivateKey
import java.security.ProviderException
import java.security.SecureRandom
import java.security.UnrecoverableKeyException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** H2 of the 1.0 review: a client key whose 15 minutes are over is told apart from a server nobody should trust. */
class ClientKeyStateTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val ref = VaultRef.forCluster(ClusterId("lab"), VaultRef.Purpose.CLIENT_CERTIFICATE)
    private val clientKeys = FakeClientKeyStore()

    private fun stateAfter(failure: Exception) = clientKeyState { throw failure }

    @Test
    fun `a key that signs is told by a signature`() {
        listOf(TestPems.RSA_PKCS1_KEY, TestPems.EC_SEC1_KEY).forEach { pem ->
            assertEquals(ClientKeyState.SIGNS, clientKeyState { PemKeys.privateKey(pem) })
        }
        assertEquals(ClientKeyState.GONE, clientKeyState { null })
    }

    @Test
    fun `the Keystore's refusals are sorted, also when they are only the cause`() {
        assertEquals(ClientKeyState.NEEDS_AUTHENTICATION, stateAfter(UserNotAuthenticatedException()))
        val wrapped = InvalidKeyException("Keystore operation failed", ProviderException(UserNotAuthenticatedException()))
        assertEquals(ClientKeyState.NEEDS_AUTHENTICATION, stateAfter(wrapped))
        assertEquals(ClientKeyState.GONE, stateAfter(KeyPermanentlyInvalidatedException()))
    }

    /** A Keystore that is gone says so by these types; an error in signing that nobody explains proves nothing. */
    @Test
    fun `no answer of the Keystore is told apart from an error nobody explains`() {
        val busy = UnrecoverableKeyException("Failed to obtain information about key").apply { initCause(KeyStoreException("busy")) }
        val gone = listOf(KeystoreUnavailableException("busy"), ProviderException("gone"), IllegalStateException("gone"), busy)
        gone.forEach { assertEquals(ClientKeyState.NO_ANSWER, stateAfter(it), "$it") }
        // Not a key any provider can sign with: the signature fails, not the look for the key.
        val unusable = object : PrivateKey {
            override fun getAlgorithm() = "RSA"
            override fun getFormat(): String? = null
            override fun getEncoded(): ByteArray? = null
        }
        assertEquals(ClientKeyState.UNKNOWN, clientKeyState { unusable })
    }

    /** Android 11 says "no such key" when its service is gone. A cluster must not lose its credential to that. */
    @Test
    fun `on Android 11 a client key is missing only when the Keystore still knows the vault's`() {
        val key = PemKeys.privateKey(TestPems.EC_SEC1_KEY)
        var pauses = 0
        fun missing(api30: Boolean) = MissingKeys(mayBeNoAnswer = api30) { pauses++ }

        // Gone for a moment: the second look finds it.
        assertEquals(key, existingClientKey(missing(api30 = true), { true }) { key.takeIf { pauses == 1 } })
        assertFailsWith<KeystoreUnavailableException> { existingClientKey(missing(api30 = true), { false }) { null } }
        assertEquals(ClientKeyState.NO_ANSWER, clientKeyState { existingClientKey(missing(api30 = true), { false }) { null } })
        assertNull(existingClientKey(missing(api30 = true), { true }) { null })
        assertEquals(4, pauses)
        assertNull(existingClientKey(missing(api30 = false), { error("not asked") }) { null })
        assertEquals(4, pauses, "Android 12 and newer tell a missing key from no answer")
    }

    /** `KeyStore.getKey` rethrows the invalidation under another type, without a cause. */
    @Test
    fun `an invalidated client key is gone, an error of the service is not`() {
        fun state(error: Exception) = clientKeyState { existingClientKey(MissingKeys(false) {}, { true }) { throw error } }
        assertEquals(ClientKeyState.GONE, state(UnrecoverableKeyException("User changed or deleted their auth credentials")))
        val busy = UnrecoverableKeyException("Failed to obtain information about key").apply { initCause(KeyStoreException("busy")) }
        assertEquals(ClientKeyState.NO_ANSWER, state(busy))
    }

    private suspend fun stored(): KeystoreCredentialVault {
        val file = VaultFileStore(folder.root.resolve("vault/credentials.bin"))
        val prompt = AuthPrompt("Unlock pock8s")
        val key = SoftwareWrappingKey()
        val vault =
            KeystoreCredentialVault(file, key, clientKeys, FakeAuthenticator(), prompt, EmptyCoroutineContext, SecureRandom())
        assertEquals(Outcome.Success(Unit), vault.unlock())
        val secret = VaultSecret.ClientCertificate(TestPems.RSA_CERTIFICATE, SecretValue(TestPems.RSA_PKCS1_KEY))
        assertEquals(Outcome.Success(Unit), vault.put(ref, secret))
        return vault
    }

    @Test
    fun `an identity says why its key does not sign`() = runTest {
        val identity = stored().clientIdentity(ref).getOrNull()!!
        assertNull(identity.failure())
        clientKeys.states[identity.id] = ClientKeyState.NEEDS_AUTHENTICATION
        assertEquals(KubeFailure.ClientKeyNeedsAuthentication, identity.failure())
        clientKeys.states[identity.id] = ClientKeyState.UNKNOWN
        assertNull(identity.failure())
        clientKeys.keys.clear()
        clientKeys.states.clear()
        assertEquals(KubeFailure.CredentialMissing, identity.failure())
    }

    /** M1: the entry without its key is no credential. The vault itself is fine, so nothing speaks of its reset. */
    @Test
    fun `an entry whose key is gone is a missing credential`() = runTest {
        val vault = stored()
        clientKeys.keys.clear()
        assertEquals(Outcome.Failure(KubeFailure.CredentialMissing), vault.clientIdentity(ref))
    }

    @Test
    fun `a Keystore that does not answer for the client key loses nothing`() = runTest {
        val vault = stored()
        val identity = vault.clientIdentity(ref).getOrNull()!!
        clientKeys.keyFailure = ProviderException("the service is busy")
        assertEquals(Outcome.Failure(KubeFailure.KeystoreUnavailable), vault.clientIdentity(ref))
        // An open session's handshake fails too then, and must not blame the server for it.
        assertEquals(KubeFailure.KeystoreUnavailable, identity.failure())
        // Not even when the handshake would only see "no such key".
        clientKeys.keyFailure = null
        clientKeys.existingFailure = KeystoreUnavailableException("the keystore knows no key at all")
        assertEquals(Outcome.Failure(KubeFailure.KeystoreUnavailable), vault.clientIdentity(ref))
        assertEquals(KubeFailure.KeystoreUnavailable, identity.failure())
        assertEquals(Outcome.Failure(KubeFailure.KeystoreUnavailable), vault.holds(ref))
    }

    @Test
    fun `the vault holds a certificate only with its key`() = runTest {
        val vault = stored()
        val token = VaultRef.forCluster(ClusterId("lab"), VaultRef.Purpose.TOKEN)
        assertEquals(Outcome.Success(false), vault.holds(token))
        vault.put(token, VaultSecret.BearerToken(SecretValue("t")))
        assertEquals(Outcome.Success(true), vault.holds(token))
        assertEquals(Outcome.Success(true), vault.holds(ref))
        clientKeys.states[ClientKeyAliases.of(ref)] = ClientKeyState.NEEDS_AUTHENTICATION
        assertEquals(Outcome.Success(true), vault.holds(ref))
        clientKeys.states.clear()
        clientKeys.keys.clear()
        assertEquals(Outcome.Success(false), vault.holds(ref))
        vault.lock()
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), vault.holds(ref))
    }
}
