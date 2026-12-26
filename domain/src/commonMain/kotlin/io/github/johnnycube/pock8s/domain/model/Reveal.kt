package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.guard.RevealGrant
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import io.github.johnnycube.pock8s.domain.model.ObjectPath.Step
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.io.encoding.Base64

/**
 * The values a reveal covers: each value of a Secret's `data` (base64, as the API keeps it), of its `stringData` and of
 * its annotations (text), one per tap. Nothing else is read through a reveal: every other field is shown without one.
 *
 * Not the `last-applied-configuration` annotation, which [SecretMasking] masks too: on a Secret it repeats every value,
 * so one tap would show them all. It stays masked; a later version may show it with its values masked again.
 */
object RevealPaths {
    /** How the value at [path] of an object of [kind] is kept, or null when a reveal does not cover it. */
    fun encodingAt(kind: GroupKind, path: ObjectPath): RevealedValue.Encoding? {
        if (kind != GroupKind.SECRET) return null
        val keys = path.steps.map { (it as? Step.Key)?.name ?: return null }
        return when {
            keys.size == 2 && keys[0] == DATA -> RevealedValue.Encoding.BASE64
            keys.size == 2 && keys[0] == STRING_DATA -> RevealedValue.Encoding.TEXT
            keys.size == 3 && keys[0] == METADATA && keys[1] == ANNOTATIONS && keys[2] != SecretMasking.LAST_APPLIED ->
                RevealedValue.Encoding.TEXT
            else -> null
        }
    }

    private const val DATA = "data"
    private const val STRING_DATA = "stringData"
    private const val METADATA = "metadata"
    private const val ANNOTATIONS = "annotations"
}

/**
 * One value of a Secret, read from the cluster for a reveal. Only a [RevealFactory] makes one, and only the domain has
 * a factory: it hands it to the gateway in the call (`SecretValuePort.read`), as it hands `EditFactory` to the edit
 * port.
 *
 * What is true of its life: [text], [bytes] and [utf8] return null once the grant it was read under stopped holding (two
 * minutes, the lock, the background, Hide, leaving the screen), so a value kept past the reveal shows nothing; and its
 * own copy of the characters is overwritten when the grant ends. Not overwritten: the response body the gateway read, the
 * object parsed from it, and each `String` that [text] and [utf8] return (and the bytes of [bytes]). They stay in memory
 * until the garbage collector frees it, and that it does is not proven. It is never in [toString], equal only to itself,
 * and no serialisable type: no log line, exception text, saved state or copy of a screen's state can carry it.
 */
class RevealedValue private constructor(
    private val grant: RevealGrant,
    /** Where the value stands in the Secret: `data.<key>`, `stringData.<key>` or `metadata.annotations.<key>`. */
    val path: ObjectPath,
    val encoding: Encoding,
    stored: String,
    /** The value's fingerprint under the process's key, as the masks of the detail and the editor carry it. */
    private val fingerprint: String,
) {
    /** How the cluster keeps the value: a `data` value as base64, the others as text. */
    enum class Encoding { BASE64, TEXT }

    private val held = MutableStateFlow<CharArray?>(stored.toCharArray())

    private val size = SecretMasking.sizeOf((path.steps.firstOrNull() as? Step.Key)?.name.orEmpty(), stored)

    /** How many bytes the value is, a `data` value decoded, as a mask says; 0 once it is gone. */
    val length: Int get() = if (held.value == null) 0 else size

    /** The value as the cluster keeps it (base64 for `data`), or null once the reveal ended. */
    fun text(): String? {
        if (!grant.holds()) {
            wipe()
            return null
        }
        return held.value?.concatToString()
    }

    /** The value's bytes: a `data` value decoded from base64, text as UTF-8; null once the reveal ended or for bad base64. */
    fun bytes(): ByteArray? {
        val text = text() ?: return null
        return when (encoding) {
            Encoding.BASE64 -> try {
                Base64.Default.decode(text)
            } catch (_: IllegalArgumentException) {
                null
            }
            Encoding.TEXT -> text.encodeToByteArray()
        }
    }

    /**
     * The value as text when its bytes are UTF-8 without a NUL, else null (show it as binary, with its [text] in base64).
     * Text from the cluster: draw it as untrusted text.
     */
    fun utf8(): String? = bytes()?.let(::revealedUtf8)

    /**
     * Whether this value is not the one [mask] stands for: the mask's fingerprint differs, or, without one, its length. A
     * screen says "changed since the page was read" then.
     */
    fun differsFrom(mask: FieldNode.Masked): Boolean = when {
        mask.fingerprint != null -> mask.fingerprint != fingerprint
        mask.length != null -> mask.length != length
        else -> false
    }

    /** Whether this value was read under [grant]. */
    fun readUnder(grant: RevealGrant): Boolean = this.grant === grant

    /** Overwrites the characters and drops them. Called when the grant ends. */
    internal fun wipe() {
        val chars = held.value ?: return
        held.value = null
        chars.fill(NUL)
    }

    override fun toString(): String = "RevealedValue(hidden)"

    internal companion object {
        private const val NUL = '\u0000'

        fun of(grant: RevealGrant, path: ObjectPath, encoding: Encoding, stored: String, fingerprint: String): RevealedValue =
            RevealedValue(grant, path, encoding, stored, fingerprint)
    }
}

/**
 * What the gateway makes a [RevealedValue] with: the domain's, handed to `SecretValuePort.read` in the call. No other
 * code can make one (private constructor, internal factory), so a value on a screen came from the gateway's read under a
 * grant.
 */
class RevealFactory private constructor() {
    /**
     * The value [stored] at [path], read under [grant], with its [fingerprint] under the process's key. Null when a
     * reveal does not cover [path] ([RevealPaths]). Held by the grant, which wipes it when it ends.
     */
    fun value(grant: RevealGrant, path: ObjectPath, stored: String, fingerprint: String): RevealedValue? {
        val encoding = RevealPaths.encodingAt(grant.ref.kind, path) ?: return null
        return RevealedValue.of(grant, path, encoding, stored, fingerprint).also(grant::hold)
    }

    override fun toString(): String = "RevealFactory"

    companion object {
        /** The domain's factory, which `RevealSecretValue` hands to the gateway. */
        internal fun create(): RevealFactory = RevealFactory()

        /** A factory for a test's fake gateway. */
        @SecondWriteAuthority
        fun forTests(): RevealFactory = RevealFactory()
    }
}

/** What reading one value of a Secret for a reveal gave (`SecretValuePort.read`, `RevealSecretValue`). */
sealed interface SecretValueRead {
    class Shown(val value: RevealedValue) : SecretValueRead {
        override fun toString(): String = "Shown($value)"
    }

    /** The reveal ended (two minutes, the lock, the background, Hide, the screen left). Showing again needs a new verification. */
    data object Ended : SecretValueRead

    /**
     * The grant is not one the app's reveal authority issued, or is for another cluster, object or server. Nothing was
     * read.
     */
    data object Refused : SecretValueRead

    /** The path is no value a reveal covers. Nothing was read. */
    data object NotCovered : SecretValueRead

    /** The Secret under this name is another object now (another uid). Its values are not shown. */
    data object Replaced : SecretValueRead

    /** The Secret holds no value at this path now. */
    data object Missing : SecretValueRead

    /** The security log could not record the reveal, so the value is not shown. */
    data object NotRecorded : SecretValueRead

    data class Failed(val failure: KubeFailure) : SecretValueRead
}

/**
 * [bytes] as text when they are UTF-8 without a NUL, else null: the one rule of when a revealed value is drawn as text,
 * for [RevealedValue.utf8] and for a screen that decoded the value's [RevealedValue.bytes] once for its size as well.
 */
fun revealedUtf8(bytes: ByteArray): String? {
    val text = try {
        bytes.decodeToString(throwOnInvalidSequence = true)
    } catch (_: CharacterCodingException) {
        return null
    }
    return text.takeIf { '\u0000' !in it }
}
