package io.github.johnnycube.pock8s.data.vault

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.SystemClock
import android.security.keystore.KeyPermanentlyInvalidatedException
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher

/**
 * Where a Keystore key lives. There is no software level on purpose: a key that the platform reports as software
 * backed is deleted and refused (docs/decisions/0001: StrongBox first, then TEE, never software).
 */
enum class KeySecurityLevel {
    /** A separate secure element (Android's StrongBox). */
    STRONGBOX,

    /** The trusted execution environment of the main processor. */
    TRUSTED_ENVIRONMENT,

    /** Secure hardware the platform cannot name further, for example API 30, which only reports "inside secure hardware". */
    UNKNOWN_SECURE,

    /**
     * Keys in the Keystore daemon's memory, as on the emulator. Refused unless [SoftwareKeyPolicy] allows them, which
     * only a debuggable build can; shown to the user whenever it is in use.
     */
    SOFTWARE,
}

/**
 * Whether software-backed keys are accepted (in a release build: never). Devices that launched with Android 8 or later
 * must have a hardware keystore, so the emulator is the place where this matters: without the allowance a debug build
 * could not unlock there, and the instrumented tests could not run. [allowWhenDebuggable] checks the installed app's
 * own debuggable flag rather than trusting the caller, so a release build refuses whatever the wiring says.
 */
class SoftwareKeyPolicy private constructor(val allowed: Boolean) {
    companion object {
        val REFUSE: SoftwareKeyPolicy = SoftwareKeyPolicy(allowed = false)

        fun allowWhenDebuggable(context: Context): SoftwareKeyPolicy =
            SoftwareKeyPolicy(allowed = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
    }
}

/**
 * A symmetric AES-256-GCM key that wraps other keys: the vault's content key and the database key.
 *
 * An interface so the vault's logic runs on the JVM with a software key in tests; on a device it is always
 * [KeystoreWrappingKey]. Ciphers come out initialised; for a key that needs user authentication per use, the caller must
 * pass the cipher through a BiometricPrompt `CryptoObject` before the first `updateAAD` or `doFinal`.
 *
 * Every call fails in one of two ways. [WrappingKeyInvalidatedException] says that the key is lost for certain, and only
 * that allows its owner to give up what it wrapped. [KeystoreUnavailableException] says that nothing is known: delete
 * nothing, ask again.
 */
interface WrappingKey {
    /**
     * A cipher in encrypt mode of a new key, which replaces the one there is, if any. Only for an owner that holds nothing
     * wrapped by this key: what the old one wrapped can never be opened again.
     */
    fun createCipher(): Cipher

    /**
     * A cipher in encrypt mode of the key there is. Never creates one: a missing key is [WrappingKeyInvalidatedException],
     * so the write window's re-authentication cannot replace the key that the vault file's content key is wrapped by.
     */
    fun encryptCipher(): Cipher

    /** A cipher in decrypt mode of the key there is. */
    fun decryptCipher(iv: ByteArray): Cipher

    /** Null while no key exists. */
    fun securityLevel(): KeySecurityLevel?

    fun delete()
}

/**
 * The key can never be used again: the screen lock was removed, or the key is gone (rare: the Keystore lost it). A
 * new or removed fingerprint does not do this (see [KeystoreWrappingKey]). Whatever it wrapped is lost; the vault
 * reports `VaultKeyInvalidated` and offers a reset.
 */
class WrappingKeyInvalidatedException(message: String, cause: Throwable? = null) : GeneralSecurityException(message, cause)

/**
 * The device offers only software-backed keys, which the vault refuses unless [SoftwareKeyPolicy] allows them. The vault
 * reports `SoftwareKeysOnly`, for which nothing is offered: no try and no reset gives the device secure hardware.
 */
class InsecureKeystoreException(message: String) : GeneralSecurityException(message)

/** A key that needs user authentication cannot exist without a secure screen lock. */
class NoScreenLockException(message: String, cause: Throwable? = null) : GeneralSecurityException(message, cause)

/**
 * The Keystore gave no answer, or one that proves no loss: a service that is down or busy, a locked device, a phone
 * last unlocked in a weak way (Android 12 to 14 then refuses an intact key at `Cipher.init`), an error it did not explain.
 * It says nothing about the key, so nothing is deleted or replaced for it, and the same call can be tried
 * again. The vault reports `KeystoreUnavailable`.
 */
class KeystoreUnavailableException(message: String, cause: Throwable? = null) : GeneralSecurityException(message, cause)

/**
 * Runs one use of a Keystore key and sorts what it throws. Two answers are certain and pass: the platform's own permanent
 * invalidation, and a tag that does not fit ([AEADBadTagException]), which says the text was sealed by another key or
 * changed since. Everything else is [KeystoreUnavailableException], the runtime exceptions included that Android throws
 * when its service is gone (`ProviderException` from `createOperation` and key generation, `IllegalStateException` from
 * `KeyStore2.getService` and `GateKeeper`), which used to escape the unlock and end the process.
 */
internal fun <T> keystoreAnswer(block: () -> T): T = try {
    block()
} catch (e: Exception) {
    throw when (e) {
        is WrappingKeyInvalidatedException, is InsecureKeystoreException, is NoScreenLockException -> e
        is KeystoreUnavailableException, is AEADBadTagException -> e
        is KeyPermanentlyInvalidatedException -> WrappingKeyInvalidatedException("the key was invalidated", e)
        is GeneralSecurityException, is IOException, is RuntimeException -> KeystoreUnavailableException("the keystore did not answer", e)
        else -> e
    }
}

/**
 * Reads a key by its alias. Android throws the same type for an invalidated key and for an error of its service. The error
 * carries the service's exception (a `KeyStoreException`) as its cause; the invalidation has none, only the message of the
 * exception it replaces (`AndroidKeyStoreSpi.engineGetKey`, the same in API 30 and 37). An answer without a cause in other
 * words proves nothing either, so only that message is a loss.
 */
internal fun <T> loadedKey(load: () -> T?): T? = try {
    load()
} catch (e: UnrecoverableKeyException) {
    throw if (e.cause == null && e.message == INVALIDATED) WrappingKeyInvalidatedException("the key was invalidated", e) else e
}

/**
 * What to make of a key that is not there. On API 30 `KeyStore.contains` answers false when its service is gone, so there
 * ([mayBeNoAnswer]) the key is looked for again after a [pause]. Since API 31 null means "no such key".
 */
internal class MissingKeys(
    val mayBeNoAnswer: Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S,
    private val pause: () -> Unit = { SystemClock.sleep(PAUSE_MILLIS) },
) {
    /** The key that [load] finds, at the second look if need be; null when there is none. */
    fun <T> look(load: () -> T?): T? {
        loadedKey(load)?.let { return it }
        if (!mayBeNoAnswer) return null
        pause()
        return loadedKey(load)
    }

    private companion object {
        const val PAUSE_MILLIS = 500L
    }
}

/** The message of Android's own invalidation when `KeyStore.getKey` rethrows it. */
private const val INVALIDATED = "User changed or deleted their auth credentials"
