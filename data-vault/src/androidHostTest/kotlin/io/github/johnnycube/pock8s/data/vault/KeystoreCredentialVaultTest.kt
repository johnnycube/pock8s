package io.github.johnnycube.pock8s.data.vault

import androidx.biometric.BiometricPrompt
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.VaultState
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.SecureRandom
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class KeystoreCredentialVaultTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val key = SoftwareWrappingKey()
    private val authenticator = FakeAuthenticator()
    private val clientKeys = FakeClientKeyStore()
    private val file get() = folder.root.resolve("vault/credentials.bin")
    private val prompt = AuthPrompt("Unlock pock8s")

    private fun vault() =
        KeystoreCredentialVault(VaultFileStore(file), key, clientKeys, authenticator, prompt, EmptyCoroutineContext, SecureRandom())

    private val token = VaultRef.forCluster(ClusterId("lab"), VaultRef.Purpose.TOKEN)
    private val certificate = VaultRef.forCluster(ClusterId("lab"), VaultRef.Purpose.CLIENT_CERTIFICATE)
    private val oidc = VaultRef.forIdentity(IdentityId("dex"), VaultRef.Purpose.OIDC_TOKENS)

    @Test
    fun `nothing is stored or read while locked`() = runTest {
        val vault = vault()
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), vault.put(token, VaultSecret.BearerToken(SecretValue("t"))))
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), vault.get(token))
        assertTrue(authenticator.prompts.isEmpty())
    }

    @Test
    fun `the first unlock creates the key through the prompt and every later one unwraps it`() = runTest {
        val first = vault()
        assertEquals(Outcome.Success(Unit), first.unlock())
        assertEquals(VaultState.Unlocked, first.state.value)
        assertEquals(KeySecurityLevel.TRUSTED_ENVIRONMENT, first.securityLevel.value)
        first.put(token, VaultSecret.BearerToken(SecretValue("token-1")))
        val expiresAt = Instant.fromEpochSeconds(1_796_000_000)
        first.put(oidc, VaultSecret.OidcTokens(SecretValue("refresh"), null, expiresAt = expiresAt, needsReauthentication = true))

        val second = vault()
        assertEquals(Outcome.Success(Unit), second.unlock())
        assertEquals(1, key.created)
        assertEquals(listOf(prompt, prompt), authenticator.prompts)
        assertEquals(SecretValue("token-1"), (second.get(token).getOrNull() as VaultSecret.BearerToken).token)
        val tokens = second.get(oidc).getOrNull() as VaultSecret.OidcTokens
        assertEquals(SecretValue("refresh"), tokens.refreshToken)
        assertNull(tokens.idToken)
        assertEquals(expiresAt, tokens.expiresAt)
        assertNull(tokens.obtainedAt)
        assertTrue(tokens.needsReauthentication)
        assertEquals(Outcome.Failure(KubeFailure.NotFound(null)), second.get(VaultRef("cluster/other/token")))
    }

    @Test
    fun `lock forgets the content key, so reading needs a new prompt`() = runTest {
        val vault = vault()
        vault.unlock()
        vault.put(token, VaultSecret.ClientSecret(SecretValue("s")))
        vault.lock()
        assertEquals(VaultState.Locked, vault.state.value)
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), vault.get(token))
        vault.unlock()
        assertIs<Outcome.Success<VaultSecret>>(vault.get(token))
        assertEquals(2, authenticator.prompts.size)
    }

    @Test
    fun `a cancelled or failed prompt leaves the vault locked`() = runTest {
        val vault = vault()
        authenticator.answer = { AuthResult.Cancelled }
        assertEquals(Outcome.Failure(KubeFailure.AuthenticationCancelled), vault.unlock())
        authenticator.answer = { AuthResult.Failed("Too many attempts") }
        assertEquals(Outcome.Failure(KubeFailure.Unexpected("Too many attempts")), vault.unlock())
        authenticator.answer = { AuthResult.Unavailable("no hardware") }
        assertEquals(Outcome.Failure(KubeFailure.Unexpected("no hardware")), vault.unlock())
        assertEquals(VaultState.Locked, vault.state.value)
        assertFalse(file.exists())
    }

    /**
     * Wrong fingers until a lockout, a prompt left to time out and a phone without a screen lock are failures of their own.
     * They used to be `Unexpected`, which the lock screen answered with Reset vault: anyone holding the phone could reach it.
     */
    @Test
    fun `a lockout, a closed prompt and no screen lock are told as such`() = runTest {
        val vault = vault()
        mapOf(
            AuthResult.TooManyTries to KubeFailure.TooManyTries,
            AuthResult.Closed to KubeFailure.PromptClosed,
            AuthResult.NoScreenLock to KubeFailure.NoScreenLock,
        ).forEach { (result, failure) ->
            authenticator.answer = { result }
            assertEquals(Outcome.Failure(failure), vault.unlock(), "$result")
        }
        assertEquals(VaultState.Locked, vault.state.value)
    }

    @Test
    fun `the prompt's errors are sorted so that a lockout and a timeout are no unknown failure`() {
        val cases = mapOf(
            BiometricPrompt.ERROR_LOCKOUT to AuthResult.TooManyTries,
            BiometricPrompt.ERROR_LOCKOUT_PERMANENT to AuthResult.TooManyTries,
            BiometricPrompt.ERROR_TIMEOUT to AuthResult.Closed,
            BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL to AuthResult.NoScreenLock,
            BiometricPrompt.ERROR_USER_CANCELED to AuthResult.Cancelled,
            BiometricPrompt.ERROR_CANCELED to AuthResult.Cancelled,
            BiometricPrompt.ERROR_HW_UNAVAILABLE to AuthResult.Unavailable("m"),
            BiometricPrompt.ERROR_VENDOR to AuthResult.Failed("m"),
        )
        cases.forEach { (code, result) -> assertEquals(result, BiometricPromptAuthenticator.errorResult(code, "m"), "$code") }
    }

    @Test
    fun `an invalidated key is reported and a reset starts an empty vault`() = runTest {
        val vault = vault()
        vault.unlock()
        vault.put(token, VaultSecret.BearerToken(SecretValue("t")))
        vault.lock()
        key.invalidate()

        assertEquals(Outcome.Failure(KubeFailure.VaultKeyInvalidated), vault.unlock())
        assertEquals(1, authenticator.prompts.size, "no prompt for a key that cannot work")

        vault.reset()
        assertFalse(file.exists())
        assertEquals(Outcome.Success(Unit), vault.unlock())
        assertEquals(Outcome.Failure(KubeFailure.NotFound(null)), vault.get(token))
    }

    @Test
    fun `an entry copied under another ref does not decrypt`() = runTest {
        val vault = vault()
        vault.unlock()
        vault.put(token, VaultSecret.BearerToken(SecretValue("t")))
        val store = VaultFileStore(file)
        val document = store.read()
        val other = VaultRef.forCluster(ClusterId("evil"), VaultRef.Purpose.TOKEN)
        store.write(document.with(other.value, document.entries.getValue(token.value)))
        assertEquals(Outcome.Failure(KubeFailure.Unexpected("a vault entry failed authentication")), vault.get(other))
    }

    @Test
    fun `delete works while locked and is idempotent`() = runTest {
        val vault = vault()
        vault.unlock()
        vault.put(token, VaultSecret.BearerToken(SecretValue("t")))
        vault.lock()
        vault.delete(token)
        vault.delete(token)
        vault.unlock()
        assertEquals(Outcome.Failure(KubeFailure.NotFound(null)), vault.get(token))
    }

    @Test
    fun `a client certificate's key goes to the key store and never comes back out`() = runTest {
        val vault = vault()
        vault.unlock()
        val secret = VaultSecret.ClientCertificate(TestPems.RSA_CERTIFICATE, SecretValue(TestPems.RSA_PKCS1_KEY))
        assertEquals(Outcome.Success(Unit), vault.put(certificate, secret))

        val alias = ClientKeyAliases.of(certificate)
        assertEquals(setOf(alias), clientKeys.keys.keys)
        val stored = vault.get(certificate).getOrNull() as VaultSecret.ClientCertificate
        assertEquals(TestPems.RSA_CERTIFICATE, stored.certificatePem)
        assertTrue(stored.privateKeyPem.isEmpty)
        assertFalse(file.readBytes().decodeToString(throwOnInvalidSequence = false).contains("PRIVATE KEY"))

        val identity = vault.clientIdentity(certificate).getOrNull()!!
        assertEquals(alias, identity.id)
        val manager = identity.keyManager()
        assertEquals(alias, manager.chooseClientAlias(arrayOf("RSA"), null, null))
        assertNull(manager.chooseClientAlias(arrayOf("EC"), null, null))
        assertEquals(PemKeys.certificates(TestPems.RSA_CERTIFICATE), manager.getCertificateChain(alias)!!.toList())
        assertEquals(clientKeys.keys.getValue(alias).first, manager.getPrivateKey(alias))
        assertNull(manager.getPrivateKey("other"))

        vault.lock()
        vault.delete(certificate)
        assertTrue(alias in clientKeys.deleted)
        assertTrue(clientKeys.keys.isEmpty())
    }

    @Test
    fun `a mismatched or unsupported client key is refused and nothing is stored`() = runTest {
        val vault = vault()
        vault.unlock()
        val mismatched = VaultSecret.ClientCertificate(TestPems.RSA_CERTIFICATE, SecretValue(TestPems.OTHER_RSA_KEY))
        assertIs<KubeFailure.InvalidKubeconfig>(vault.put(certificate, mismatched).failureOrNull())
        val ed25519 = VaultSecret.ClientCertificate(TestPems.RSA_CERTIFICATE, SecretValue(TestPems.ED25519_KEY))
        assertIs<KubeFailure.InvalidKubeconfig>(vault.put(certificate, ed25519).failureOrNull())
        assertTrue(clientKeys.keys.isEmpty())
        assertEquals(Outcome.Failure(KubeFailure.NotFound(null)), vault.get(certificate))
    }

    @Test
    fun `an EC client key from k3s is imported too`() = runTest {
        val vault = vault()
        vault.unlock()
        val secret = VaultSecret.ClientCertificate(TestPems.EC_CERTIFICATE, SecretValue(TestPems.EC_SEC1_KEY))
        assertEquals(Outcome.Success(Unit), vault.put(certificate, secret))
        assertEquals("EC", clientKeys.keys.values.single().first.algorithm)
    }

    @Test
    fun `the entries are listed while locked, and a file that cannot be read has none`() = runTest {
        val vault = vault()
        assertEquals(emptySet(), vault.refs())
        vault.unlock()
        vault.put(token, VaultSecret.BearerToken(SecretValue("t")))
        vault.put(oidc, VaultSecret.OidcTokens(SecretValue("r"), null))
        vault.lock()
        assertEquals(setOf(token, oidc), vault.refs())
        vault.delete(token)
        assertEquals(setOf(oidc), vault.refs())
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertEquals(emptySet(), vault.refs())
    }
}
