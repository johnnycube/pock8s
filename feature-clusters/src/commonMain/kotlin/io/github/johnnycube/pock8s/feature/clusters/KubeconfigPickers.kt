package io.github.johnnycube.pock8s.feature.clusters

import io.github.johnnycube.pock8s.domain.model.SecretValue

/**
 * The two kubeconfig sources that need the platform, implemented by the app: the document picker and the QR scanner.
 * The feature stays common code and its tests feed [PickResult]s directly.
 *
 * Contract for implementations:
 * - [pickFile] opens the system document picker for one file and reads it read-only through the content resolver,
 *   once, up to [KubeconfigLimits.MAX_CHARS], as strict UTF-8, keeping no copy: not in app storage, not in a cache, not
 *   in a log, no persisted permission. It reads nothing while the app is locked: the picker is another app, behind
 *   which the app may lock (with the lock time "Immediately" 700 ms after the picker comes to the front), so only the
 *   picked document's address waits, and the document is opened after the unlock. If the caller is gone by then (its
 *   coroutine cancelled), nothing is read; if the app locks before the read ends, what was read is dropped and the pick
 *   gives [PickFailure.INTERRUPTED], which the screen tells after the unlock. It calls `reading` when it opens the
 *   document, so the screen can show that a read runs; a provider that does not deliver within a bound gives
 *   [PickFailure.TIMED_OUT], and a pick while earlier reads still hang gives [PickFailure.BUSY].
 * - [scanQr] asks for the camera permission only now, when the user chose the QR code, over the import screen; opens
 *   the scanner only while the app is unlocked; scans on the device without any network; and returns the first QR
 *   code's text only while the app is unlocked. A code decoded at or after a lock is dropped.
 * - [openCameraSettings] opens the app's settings, after Android stopped asking for the camera, and says on the user's
 *   return whether the camera is allowed now.
 * - None logs the content or puts it in an intent extra, a saved state or a notification.
 */
interface KubeconfigPickers {
    suspend fun pickFile(reading: () -> Unit = {}): PickResult

    suspend fun scanQr(): PickResult

    suspend fun openCameraSettings(): Boolean = false

    /** For previews and tests: every source is unavailable. */
    object Unavailable : KubeconfigPickers {
        override suspend fun pickFile(reading: () -> Unit): PickResult = PickResult.Failed(PickFailure.UNAVAILABLE)

        override suspend fun scanQr(): PickResult = PickResult.Failed(PickFailure.UNAVAILABLE)
    }
}

sealed interface PickResult {
    /** The text, untrusted and secret: it may embed tokens and keys. */
    class Picked(val content: SecretValue) : PickResult {
        override fun toString(): String = "Picked(***)"
    }

    data object Cancelled : PickResult

    data class Failed(val reason: PickFailure) : PickResult
}

enum class PickFailure {
    /** Larger than [KubeconfigLimits.MAX_CHARS]. */
    TOO_LARGE,

    /** Not text: binary data or invalid UTF-8. */
    NOT_TEXT,

    UNREADABLE,

    /** The app that holds the file did not deliver it within the bound: what it delivered so far was zeroed. */
    TIMED_OUT,

    /**
     * The file was not opened: earlier picks whose providers never answered still hold every read the app allows, until
     * those providers answer or the app's process ends. Not "unreadable": nothing is wrong with this file.
     */
    BUSY,

    /** The app locked while the file was read: what was read is zeroed, and the user opens it again. */
    INTERRUPTED,

    /** Refused; Android asks again next time. */
    CAMERA_DENIED,

    /** Refused for good: Android no longer asks, only the app's settings can allow the camera. */
    CAMERA_SETTINGS,

    CAMERA_UNAVAILABLE,
    UNAVAILABLE,

    /** A code of a series (QR structured append): a kubeconfig is read from one plain-text code only. */
    SCAN_TOO_LARGE,

    /** A code that holds no kubeconfig: more than one code of a kubeconfig can hold, or text that breaks the paste rules. */
    SCAN_NOT_KUBECONFIG,
}

/** Bounds for untrusted kubeconfig text from a file, a paste or a QR code. */
object KubeconfigLimits {
    /**
     * 512 KiB of text. Real kubeconfigs with dozens of contexts and embedded certificates stay far below; anything larger
     * is refused before the parser sees it, so a hostile file cannot exhaust memory.
     */
    const val MAX_CHARS: Int = 512 * 1024

    /** True when [text] has no NUL and no other C0 control character but tab, line feed and carriage return. */
    fun isText(text: String): Boolean = text.none { it.code < SPACE && it != '\t' && it != '\n' && it != '\r' }

    private const val SPACE = 32
}

/**
 * Secret text a screen shows in a field (a paste, a token, a private key). Held in memory only, never in saved state,
 * and its `toString` is redacted, so a state dump or a log line never carries it.
 */
class SecretText(val value: String = "") {
    val isEmpty: Boolean get() = value.isEmpty()
    val isBlank: Boolean get() = value.isBlank()

    fun toSecret(): SecretValue = SecretValue(value)

    override fun toString(): String = "SecretText(${value.length} chars)"

    override fun equals(other: Any?): Boolean = other is SecretText && other.value == value

    override fun hashCode(): Int = value.length
}
