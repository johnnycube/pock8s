package io.github.johnnycube.pock8s.data.vault

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SecretValue
import io.github.johnnycube.pock8s.domain.model.VaultRef
import io.github.johnnycube.pock8s.domain.model.VaultSecret
import io.github.johnnycube.pock8s.domain.model.VaultState
import io.github.johnnycube.pock8s.domain.port.CredentialVault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant

/**
 * The [CredentialVault] of Android (backlog M2-1, security review "Requirements for v0.1.0", Vault 1 to 7).
 *
 * Two keys:
 * - the vault key, AES-256-GCM in the AndroidKeyStore ([KeystoreWrappingKey]): StrongBox or TEE, never software,
 *   `setUnlockedDeviceRequired`, invalidated by removing the screen lock (not by biometric enrolment), and usable only
 *   for one operation after a strong biometric or device credential prompt (`AUTH_BIOMETRIC_STRONG |
 *   AUTH_DEVICE_CREDENTIAL`, timeout 0);
 * - a random 256-bit content key, stored only wrapped by the vault key, held in memory while unlocked.
 *
 * [unlock] passes the vault key's cipher through BiometricPrompt as a `CryptoObject` and unwraps the content key with
 * it, so "unlocked" means the Keystore itself saw the authentication: an authenticator that only claims success gets a
 * cipher the Keystore refuses. Per-use authentication on the vault key with one wrapped content key is what lets one
 * prompt unlock many entries: GCM allows one operation per cipher, and a prompt per credential would make every
 * reconnect ask the user.
 *
 * Every entry is sealed with the content key and associated data binding format version, owner and entry name
 * ([VaultAad]). [lock] overwrites the content key; nothing decrypted is cached here, so after a lock no entry can be
 * read without a new prompt. Decrypted values handed out live in the cluster sessions, which `LockApp` closes first.
 *
 * Client certificate keys are imported into the Keystore as non-exportable keys ([ClientKeyStore]); the entry keeps the
 * certificate and the alias. [get] returns such an entry with an empty `privateKeyPem`, and [clientIdentity] gives the
 * connection layer an `X509KeyManager` over the Keystore key.
 */
class KeystoreCredentialVault internal constructor(
    private val store: VaultFileStore,
    private val vaultKey: WrappingKey,
    private val clientKeys: ClientKeyStore,
    private val authenticator: UserAuthenticator,
    private val unlockPrompt: AuthPrompt,
    private val ioContext: CoroutineContext,
    private val random: SecureRandom,
) : CredentialVault {
    constructor(
        file: File,
        vaultKey: WrappingKey,
        clientKeys: ClientKeyStore,
        authenticator: UserAuthenticator,
        unlockPrompt: AuthPrompt,
        ioContext: CoroutineContext,
    ) : this(VaultFileStore(file), vaultKey, clientKeys, authenticator, unlockPrompt, ioContext, SecureRandom())

    private val mutex = Mutex()
    private val mutableState = MutableStateFlow<VaultState>(VaultState.Locked)
    private val mutableSecurityLevel = MutableStateFlow<KeySecurityLevel?>(null)

    /** Wiped by [lock]. Only touched under [mutex]. */
    private var contentKey: ByteArray? = null

    override val state: StateFlow<VaultState> = mutableState.asStateFlow()

    /** Where the vault key lives, for the settings screen (security review, Vault 1). Null until the key exists. */
    val securityLevel: StateFlow<KeySecurityLevel?> = mutableSecurityLevel.asStateFlow()

    override suspend fun unlock(): Outcome<Unit> = mutex.withLock {
        if (contentKey != null) return@withLock Outcome.Success(Unit)
        try {
            val document = withContext(ioContext) { store.read() }
            val wrapped = document.wrappedKey
            // A key is made only here, and only while the file holds nothing that an old one wrapped. Sorted again here, so
            // no WrappingKey can end the process with a runtime error of its Keystore.
            val cipher = withContext(ioContext) {
                keystoreAnswer { if (wrapped == null) vaultKey.createCipher() else vaultKey.decryptCipher(wrapped.iv) }
            }
            mutableSecurityLevel.value = withContext(ioContext) { levelOrNull() }
            val cipherAfterPrompt = when (val result = authenticator.authenticate(unlockPrompt, cipher)) {
                is AuthResult.Authenticated -> result.cipher
                AuthResult.Cancelled -> return@withLock Outcome.Failure(KubeFailure.AuthenticationCancelled)
                AuthResult.NoScreenLock -> return@withLock Outcome.Failure(KubeFailure.NoScreenLock)
                AuthResult.TooManyTries -> return@withLock Outcome.Failure(KubeFailure.TooManyTries)
                AuthResult.Closed -> return@withLock Outcome.Failure(KubeFailure.PromptClosed)
                is AuthResult.Unavailable -> return@withLock Outcome.Failure(KubeFailure.Unexpected(result.reason))
                is AuthResult.Failed -> return@withLock Outcome.Failure(KubeFailure.Unexpected(result.reason))
            }
            // The Keystore refuses here when the prompt did not authenticate this cipher, or when the key was invalidated
            // between init and use. Either way nothing was decrypted.
            val key = if (wrapped == null) {
                val fresh = Aead.newKey(random)
                val sealed = keystoreAnswer {
                    cipherAfterPrompt.updateAAD(VaultAad.contentKey())
                    Sealed(cipherAfterPrompt.iv, cipherAfterPrompt.doFinal(fresh))
                }
                withContext(ioContext) { store.write(VaultDocument(sealed, document.entries)) }
                fresh
            } else {
                keystoreAnswer {
                    cipherAfterPrompt.updateAAD(VaultAad.contentKey())
                    cipherAfterPrompt.doFinal(wrapped.ciphertext)
                }
            }
            if (key.size != Aead.KEY_BYTES) {
                key.fill(0)
                return@withLock Outcome.Failure(KubeFailure.VaultDamaged)
            }
            contentKey = key
            mutableState.value = VaultState.Unlocked
            Outcome.Success(Unit)
        } catch (e: GeneralSecurityException) {
            Outcome.Failure(keyFailure(e))
        } catch (e: IOException) {
            Outcome.Failure(fileFailure(e))
        }
    }

    /** Only shown, so no answer is no reason to stop an unlock. */
    private fun levelOrNull(): KeySecurityLevel? = try {
        keystoreAnswer { vaultKey.securityLevel() }
    } catch (_: GeneralSecurityException) {
        null
    }

    override suspend fun lock(): Unit = mutex.withLock {
        contentKey?.fill(0)
        contentKey = null
        mutableState.value = VaultState.Locked
    }

    override suspend fun put(ref: VaultRef, secret: VaultSecret): Outcome<Unit> = mutex.withLock {
        val key = contentKey ?: return@withLock Outcome.Failure(KubeFailure.VaultLocked)
        withContext(ioContext) {
            val stored = try {
                stored(ref, secret)
            } catch (e: UnsupportedClientKeyException) {
                return@withContext Outcome.Failure(KubeFailure.InvalidKubeconfig(e.message ?: "unsupported client key"))
            } catch (@Suppress("SwallowedException") e: GeneralSecurityException) {
                // detekt: the text of the provider may say something of the key.
                return@withContext Outcome.Failure(KubeFailure.Unexpected("the client key cannot be stored in the keystore"))
            }
            val plaintext = SecretCodec.encode(stored)
            try {
                val document = store.read()
                store.write(document.with(ref.value, Aead.seal(key, plaintext, VaultAad.entry(ref))))
                if (stored !is StoredSecret.ClientCertificate) clientKeys.delete(ClientKeyAliases.of(ref))
                Outcome.Success(Unit)
            } catch (e: IOException) {
                if (stored is StoredSecret.ClientCertificate) clientKeys.delete(stored.keyAlias)
                Outcome.Failure(fileFailure(e))
            } finally {
                plaintext.fill(0)
            }
        }
    }

    override suspend fun get(ref: VaultRef): Outcome<VaultSecret> = mutex.withLock {
        val key = contentKey ?: return@withLock Outcome.Failure(KubeFailure.VaultLocked)
        withContext(ioContext) {
            val document = try {
                store.read()
            } catch (e: IOException) {
                return@withContext Outcome.Failure(fileFailure(e))
            }
            val sealed = document.entries[ref.value] ?: return@withContext Outcome.Failure(KubeFailure.NotFound(null))
            val plaintext = try {
                Aead.open(key, sealed, VaultAad.entry(ref))
            } catch (@Suppress("SwallowedException") e: GeneralSecurityException) {
                // detekt: the entry does not open, and how it failed is for nobody to read.
                return@withContext Outcome.Failure(KubeFailure.Unexpected("a vault entry failed authentication"))
            }
            try {
                Outcome.Success(secret(SecretCodec.decode(plaintext)))
            } catch (@Suppress("SwallowedException") e: IllegalArgumentException) {
                // detekt: the text of the decoder may quote the secret.
                Outcome.Failure(KubeFailure.Unexpected("a vault entry cannot be read"))
            } finally {
                plaintext.fill(0)
            }
        }
    }

    override suspend fun holds(ref: VaultRef): Outcome<Boolean> = when (val entry = get(ref)) {
        is Outcome.Failure -> when (entry.failure) {
            // An entry that does not open or decode is as good as none.
            is KubeFailure.NotFound, is KubeFailure.Unexpected -> Outcome.Success(false)
            else -> entry
        }
        is Outcome.Success -> if (entry.value is VaultSecret.ClientCertificate) {
            when (withContext(ioContext) { clientKeys.state(ClientKeyAliases.of(ref)) }) {
                ClientKeyState.GONE -> Outcome.Success(false)
                ClientKeyState.SIGNS, ClientKeyState.NEEDS_AUTHENTICATION -> Outcome.Success(true)
                ClientKeyState.NO_ANSWER, ClientKeyState.UNKNOWN -> Outcome.Failure(KubeFailure.KeystoreUnavailable)
            }
        } else {
            Outcome.Success(true)
        }
    }

    override suspend fun delete(ref: VaultRef): Unit = mutex.withLock {
        withContext(ioContext) {
            try {
                val document = store.read()
                if (ref.value in document.entries) store.write(document.without(ref.value))
            } catch (_: IOException) {
                // The entry stays sealed in a file that cannot be read or written now; the sweep after a later unlock
                // takes it once no cluster names it, and a reset takes everything.
            }
            clientKeys.delete(ClientKeyAliases.of(ref))
        }
    }

    override suspend fun refs(): Set<VaultRef> = mutex.withLock {
        withContext(ioContext) {
            try {
                store.read().entries.keys.mapTo(mutableSetOf(), ::VaultRef)
            } catch (_: IOException) {
                emptySet()
            }
        }
    }

    /** The mTLS identity of a client certificate entry. Needs the vault unlocked, like reading the entry. */
    suspend fun clientIdentity(ref: VaultRef): Outcome<KeystoreClientIdentity> {
        val certificate = when (val entry = get(ref)) {
            is Outcome.Failure -> return Outcome.Failure(entry.failure)
            is Outcome.Success ->
                entry.value as? VaultSecret.ClientCertificate
                    ?: return Outcome.Failure(KubeFailure.Unexpected("not a client certificate"))
        }
        val alias = ClientKeyAliases.of(ref)
        val chain = try {
            PemKeys.certificates(certificate.certificatePem)
        } catch (@Suppress("SwallowedException") e: GeneralSecurityException) {
            // detekt: the text of the parser may quote the certificate.
            return Outcome.Failure(KubeFailure.InvalidKubeconfig("the client certificate cannot be read"))
        }
        val key = try {
            withContext(ioContext) { keystoreAnswer { clientKeys.existingKey(alias) } }
        } catch (_: WrappingKeyInvalidatedException) {
            null
        } catch (_: GeneralSecurityException) {
            return Outcome.Failure(KubeFailure.KeystoreUnavailable)
        }
        // The entry without its key is no credential: it is added again, as an entry that is not there.
        if (key == null) return Outcome.Failure(KubeFailure.CredentialMissing)
        return Outcome.Success(
            object : KeystoreClientIdentity {
                override val id: String = alias

                override fun keyManager() = KeystoreKeyManager(alias, chain, clientKeys)

                override fun failure(): KubeFailure? = when (clientKeys.state(alias)) {
                    // UNKNOWN proves nothing about the key, so the handshake's own failure stands.
                    ClientKeyState.SIGNS, ClientKeyState.UNKNOWN -> null
                    ClientKeyState.NO_ANSWER -> KubeFailure.KeystoreUnavailable
                    ClientKeyState.NEEDS_AUTHENTICATION -> KubeFailure.ClientKeyNeedsAuthentication
                    ClientKeyState.GONE -> KubeFailure.CredentialMissing
                }
            },
        )
    }

    /**
     * Starts over (`ResetVault`, after `VaultKeyInvalidated`, `VaultDamaged` or a Keystore that keeps failing): deletes
     * the file, every client key of the app and the vault key, and reads none of them, so a damaged file or a lost key
     * cannot stop it. Stored credentials are lost; clusters stay and ask for their credential again. The file goes first:
     * without it the key opens nothing, and the next unlock makes a new key in its place.
     */
    override suspend fun reset(): Unit = mutex.withLock {
        contentKey?.fill(0)
        contentKey = null
        mutableState.value = VaultState.Locked
        mutableSecurityLevel.value = null
        withContext(ioContext) {
            store.delete()
            try {
                keystoreAnswer { vaultKey.delete() }
            } catch (_: GeneralSecurityException) {
                // It wraps nothing any more, and the next unlock replaces it.
            }
            // Last: a Keystore that throws here fails the reset, `ResetVault` says so, and the next reset tries again.
            clientKeys.deleteAll()
        }
    }

    private fun fileFailure(e: IOException): KubeFailure =
        if (e is VaultFileCorruptedException) KubeFailure.VaultDamaged else KubeFailure.VaultFileUnavailable

    private fun stored(ref: VaultRef, secret: VaultSecret): StoredSecret = when (secret) {
        is VaultSecret.BearerToken -> StoredSecret.Token(secret.token.reveal())
        is VaultSecret.ClientSecret -> StoredSecret.ClientSecret(secret.value.reveal())
        is VaultSecret.OidcTokens -> StoredSecret.OidcTokens(
            refreshToken = secret.refreshToken?.reveal(),
            idToken = secret.idToken?.reveal(),
            accessToken = secret.accessToken?.reveal(),
            expiresAt = secret.expiresAt?.epochSeconds?.toString(),
            obtainedAt = secret.obtainedAt?.epochSeconds?.toString(),
            needsReauthentication = secret.needsReauthentication,
            account = secret.account,
        )
        is VaultSecret.ClientCertificate -> {
            val chain = PemKeys.certificates(secret.certificatePem)
            val key = PemKeys.privateKey(secret.privateKeyPem.reveal())
            if (!PemKeys.matches(key, chain.first())) throw UnsupportedClientKeyException("the client key does not match the certificate")
            val alias = ClientKeyAliases.of(ref)
            clientKeys.import(alias, key, chain)
            StoredSecret.ClientCertificate(secret.certificatePem, alias)
        }
    }

    private fun secret(stored: StoredSecret): VaultSecret = when (stored) {
        is StoredSecret.Token -> VaultSecret.BearerToken(SecretValue(stored.token))
        is StoredSecret.ClientSecret -> VaultSecret.ClientSecret(SecretValue(stored.value))
        is StoredSecret.OidcTokens -> VaultSecret.OidcTokens(
            refreshToken = stored.refreshToken?.let(::SecretValue),
            idToken = stored.idToken?.let(::SecretValue),
            accessToken = stored.accessToken?.let(::SecretValue),
            expiresAt = stored.expiresAt?.toLongOrNull()?.let(Instant::fromEpochSeconds),
            obtainedAt = stored.obtainedAt?.toLongOrNull()?.let(Instant::fromEpochSeconds),
            needsReauthentication = stored.needsReauthentication,
            account = stored.account,
        )
        // The private key never leaves the Keystore; clientIdentity() is the way to use it.
        is StoredSecret.ClientCertificate -> VaultSecret.ClientCertificate(stored.certificatePem, SecretValue(""))
    }

    private fun keyFailure(e: GeneralSecurityException): KubeFailure = when (e) {
        is WrappingKeyInvalidatedException -> KubeFailure.VaultKeyInvalidated
        // The wrapped content key was sealed by another key, or changed since.
        is AEADBadTagException -> KubeFailure.VaultDamaged
        is NoScreenLockException -> KubeFailure.NoScreenLock
        is InsecureKeystoreException -> KubeFailure.Unexpected("this device has no hardware-backed keystore")
        else -> KubeFailure.KeystoreUnavailable
    }
}
