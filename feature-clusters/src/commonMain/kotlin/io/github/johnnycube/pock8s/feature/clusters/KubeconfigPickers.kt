package io.github.johnnycube.pock8s.feature.clusters

import io.github.johnnycube.pock8s.domain.model.SecretValue

/**
 * The two kubeconfig sources that need the platform, implemented by the app: the document picker and the QR scanner.
 * The feature stays common code and its tests feed [PickResult]s directly.
 *
 * Contract for implementations:
 * - [pickFile] opens the system document picker for one file, reads it read-only through the content resolver and keeps
 *   no copy: not in app storage, not in a cache, not in a log. It stops reading after [KubeconfigLimits.MAX_CHARS].
 * - [scanQr] asks for the camera permission only now, when the user chose the QR code, scans on the device without any
 *   network, and returns the first QR code's text.
 * - Neither logs the content or puts it in an intent extra, a saved state or a notification.
 */
interface KubeconfigPickers {
    suspend fun pickFile(): PickResult

    suspend fun scanQr(): PickResult

    /** For previews and tests: every source is unavailable. */
    object Unavailable : KubeconfigPickers {
        override suspend fun pickFile(): PickResult = PickResult.Failed(PickFailure.UNAVAILABLE)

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
    CAMERA_DENIED,
    CAMERA_UNAVAILABLE,
    UNAVAILABLE,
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
