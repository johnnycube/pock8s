package io.github.johnnycube.pock8s.domain.model

import io.github.johnnycube.pock8s.domain.guard.ManifestSeals
import io.github.johnnycube.pock8s.domain.guard.SecondWriteAuthority
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The values of the Secrets of one manifest, sealed the moment its text entered the app (M4-8 design 6.1, step A6):
 * the read gateway took each value of a Secret's `data` and `stringData` out of the text, before the text
 * reached the editor, and put a token in its place, `⟪masked:<nonce>:<n>⟫`, the n-th value of this import under [nonce].
 * The editor shows the tokens as locked chips; the values go back into the body the dry run and the apply send, in the
 * gateway's prepare, and nowhere else.
 *
 * Only a [SealFactory] makes one, and only the graph's [ManifestSeals] has the factory whose seals count; the values are
 * read only through the domain's `EditFactory` ([EditFactory.unseal]), which the domain hands the gateway in the call,
 * and through `RevealSealedValue` after a fresh verification. A screen holds a [SealedValues] as an opaque handle: it can
 * learn where each value stood ([pathOf]) and how long it is ([lengthOf]), as a mask says, and drop it ([drop]), never a
 * value.
 *
 * The values are dropped at the lock ([holds] turns false the moment the lock generation moves, and the authority wipes
 * them without a caller) and when the screen drops the text ([drop]). A trip to the background keeps them (it voids the
 * receipt and every reveal). Never in [toString], saved state, a log or an exception; equal only to itself.
 */
class SealedValues private constructor(
    /** The nonce of this import's tokens. No secret: it stands in the editor's text. */
    val nonce: String,
    values: List<SealFactory.Value>,
    private val seals: ManifestSeals,
    private val generation: Long,
) {
    private class Held(val path: ObjectPath, chars: CharArray, val quoted: Boolean, val owner: SealedOwner?) {
        /** In bytes, as every mask says it. The first step of a path is the Secret's field, `data` or `stringData`. */
        val length: Int = SecretMasking.sizeOf((path.steps.firstOrNull() as? ObjectPath.Step.Key)?.name.orEmpty(), chars.asIterable())
        var chars: CharArray? = chars
    }

    private val held: List<Held> = values.map { Held(it.path, it.text.toCharArray(), it.quoted, it.owner) }
    private val dropped = MutableStateFlow(false)

    /** The authority's watcher, which drops the values at the lock; cancelled when they are dropped first. */
    internal var watcher: Job? = null

    /** How many values were sealed: the tokens `0` to `size - 1` of [nonce]. */
    val size: Int get() = held.size

    /** Where the value of token [number] stood in its Secret when the text entered (`data.password`), or null. */
    fun pathOf(number: Int): ObjectPath? = held.getOrNull(number)?.path

    /** How many bytes the value of token [number] is, a `data` value decoded, as a mask says; or null. */
    fun lengthOf(number: Int): Int? = held.getOrNull(number)?.length

    /** The Secret the value of token [number] was sealed in, or null: a token goes back only into that object. */
    fun ownerOf(number: Int): SealedOwner? = held.getOrNull(number)?.owner

    /** Whether the values are still there: neither dropped nor past a lock since they were sealed. */
    fun holds(): Boolean = !dropped.value && seals.generationHolds(generation)

    /** Whether [seals] made these values, by identity: a seal of another authority puts nothing into a body. */
    fun sealedBy(seals: ManifestSeals): Boolean = this.seals === seals

    /**
     * Drops the values: the screen replaced or left the text, or the app locked. Each value's characters are overwritten.
     * Always safe, also twice; afterwards nothing reads a value ([holds] is false).
     */
    fun drop() {
        dropped.value = true
        watcher?.cancel()
        watcher = null
        for (one in held) {
            one.chars?.fill(NUL)
            one.chars = null
        }
    }

    /**
     * The value of token [number], or null once the values were dropped, after a lock, or for a number this seal does not
     * hold. Only [EditFactory.unseal] and `RevealSealedValue` ask.
     */
    internal fun value(number: Int): UnsealedValue? {
        if (!holds()) {
            drop()
            return null
        }
        val one = held.getOrNull(number) ?: return null
        val chars = one.chars ?: return null
        return UnsealedValue(chars.concatToString(), one.quoted)
    }

    /**
     * Every value as it was sealed, in token order, for a seal that extends this one ([SealFactory.extended]); null once
     * the values are gone.
     */
    internal fun values(): List<SealFactory.Value>? {
        if (!holds()) return null
        return held.map { one -> SealFactory.Value(one.path, (one.chars ?: return null).concatToString(), one.quoted, one.owner) }
    }

    override fun toString(): String = "SealedValues($size values)"

    internal companion object {
        private const val NUL = '\u0000'

        fun of(nonce: String, values: List<SealFactory.Value>, seals: ManifestSeals, generation: Long): SealedValues =
            SealedValues(nonce, values, seals, generation)
    }
}

/**
 * One sealed value as the gateway puts it back into a body ([EditFactory.unseal]): [text] the value as the manifest's
 * YAML decoded it, [quoted] whether it was a string (else a number, `true`, `false`, written back as the literal it was).
 * Never in [toString].
 */
class UnsealedValue internal constructor(val text: String, val quoted: Boolean) {
    override fun toString(): String = "UnsealedValue(hidden)"
}

/**
 * How the read gateway makes [SealedValues] of the values it took out of a text (`ManifestPort.seal`). The domain hands it
 * the factory of the graph's [ManifestSeals] in the call; a seal another factory made puts nothing into a body.
 */
class SealFactory private constructor(private val seals: ManifestSeals) {
    /**
     * One value taken out of the text: [path] where it stood in its Secret (`data.password`, or the
     * `last-applied-configuration` annotation of `metadata.annotations`), [text] the value as decoded, [quoted] whether it
     * was a string. Never in [toString].
     */
    class Value(val path: ObjectPath, val text: String, val quoted: Boolean, val owner: SealedOwner? = null) {
        override fun toString(): String = "Value($path, hidden)"
    }

    /** The values of one import under [nonce], the n-th of [values] being token n; dropped at the next lock. */
    fun sealed(nonce: String, values: List<Value>): SealedValues = seals.seal(nonce, values)

    /**
     * [base] with [values] after its own, under its nonce, the first of [values] being token `base.size`: a paste into the
     * editor of a text that holds [base]'s tokens (M4-8 A6 review, item 5). Null when [base] is not this factory's seal or
     * no longer holds. [base] itself stays as it is; the screen drops it once it takes the new text.
     */
    fun extended(base: SealedValues, values: List<Value>): SealedValues? {
        if (!base.sealedBy(seals)) return null
        val kept = base.values() ?: return null
        return seals.seal(base.nonce, kept + values)
    }

    /** Whether this factory's seals are [seals]'s. */
    fun of(seals: ManifestSeals): Boolean = this.seals === seals

    override fun toString(): String = "SealFactory"

    companion object {
        /** The factory of [seals], which it makes once. */
        internal fun create(seals: ManifestSeals): SealFactory = SealFactory(seals)

        /** A factory of a test's own authority. */
        @SecondWriteAuthority
        fun forTests(seals: ManifestSeals): SealFactory = SealFactory(seals)
    }
}

/**
 * What sealing a manifest's text gave (`SealManifest`, M4-8 design 6.1): the text for the editor with a token for each
 * sealed value, or why the text was not taken. A text the app cannot seal never reaches the editor: the values would stand
 * in it.
 */
sealed interface ManifestSealing {
    /** [text] for the editor; [sealed] its values, or null when it held none. */
    class Sealed(val text: String, val sealed: SealedValues?) : ManifestSealing {
        override fun toString(): String = "Sealed(${text.length} chars, ${sealed?.size ?: 0} values)"
    }

    /**
     * The text was not taken: [problem] is either [ManifestProblem.Kind.SECRET_NOT_SEALABLE] at the value that cannot be
     * sealed, or why the text cannot be read at all (not YAML, too large, too complex) when it may hold a Secret.
     */
    data class Refused(val problem: ManifestProblem) : ManifestSealing
}

/**
 * One sealed value of a manifest's document, as the screen lists it with its Show: [number] its token, [path] where it
 * stands in the Secret (`data.password`; the manifest's own keys, drawn as untrusted text). No value, no length: the
 * document's [ManifestDocument.sealed] says the length.
 */
data class SealedEntry(val number: Int, val path: ObjectPath)

/**
 * The Secret a sealed value was taken from (M4-8 A6 review, item 7): its `kind` as written, folded to lower case, and its
 * `metadata.namespace` and `metadata.name` as written (null where it writes none), and [occurrence], how many objects of
 * the text with the same three stood before it. A token goes back only into the same Secret, so two Secrets with the same
 * key cannot swap their values. No value: a Secret's name is no secret.
 */
data class SealedOwner(val kind: String, val namespace: String?, val name: String?, val occurrence: Int = 0)

/**
 * Whether a manifest's text may hold a Secret, by one rule for the gateway and the editor (A6 review, items 4 and 5; narrowed
 * in the re-review, item 3): it holds the word `secret`, or a backslash, whose escapes could spell it in a double-quoted
 * scalar. The word counts in any case as the gateway folds a kind (upper-cased, then lower-cased: `ſ` is `s`), and only
 * where neither character beside it is a letter, a digit, `-`, `_`, `.` or `/`: `secretKeyRef`, `secretName`,
 * `imagePullSecrets` and `db-secret` do not hold it.
 *
 * A kind the gateway takes as a Secret is `Secret` in that case with only space around it, inside the scalar, so the word
 * stands beside a space, a line break, a quote, a flow mapping's or sequence's punctuation (`{`, `}`, `[`, `]`, `,`, `:`
 * after a quoted key) or the start or end of the text, never beside one of those six: YAML puts a tag, an anchor, a block
 * scalar's header and a comment apart from the scalar with a space or a line break, and joins the lines of a scalar with
 * a space, never without one, unless a backslash escapes the line break. The gateway refuses a text it cannot read when
 * this holds; the editor sends an insertion of more than one character through sealing when it does.
 */
object SecretTexts {
    private const val WORD = "secret"

    fun mayHold(text: CharSequence): Boolean {
        val last = text.length - WORD.length
        for (at in text.indices) {
            val c = text[at]
            if (c == '\\') return true
            if (at <= last && fold(c) == WORD[0] && (1 until WORD.length).all { fold(text[at + it]) == WORD[it] } &&
                !joins(text, at - 1) && !joins(text, at + WORD.length)
            ) {
                return true
            }
        }
        return false
    }

    /** Whether the character of [text] at [at] makes `secret` beside it part of a longer word: a letter, a digit, `-`, `_`, `.` or `/`. */
    private fun joins(text: CharSequence, at: Int): Boolean {
        val c = text.getOrNull(at) ?: return false
        return c.isLetterOrDigit() || c == '-' || c == '_' || c == '.' || c == '/'
    }

    /** [c] as a kind is compared: upper-cased, then lower-cased. */
    fun fold(c: Char): Char = c.uppercaseChar().lowercaseChar()
}
