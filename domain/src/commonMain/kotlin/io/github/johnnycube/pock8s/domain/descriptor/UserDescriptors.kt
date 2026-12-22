package io.github.johnnycube.pock8s.domain.descriptor

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant

// The user's own descriptor files (M6-4). A file is stored as it was read, keyed by the SHA-256 of its text, first as
// PENDING and only after the trust prompt as TRUSTED; only a trusted file is ever loaded into the catalog. A file that
// does not read, or holds a descriptor with a problem, is never stored.

/** Whether the user confirmed an imported descriptor file in its trust prompt. Only [TRUSTED] files are loaded. */
enum class DescriptorTrust { PENDING, TRUSTED }

/**
 * One imported descriptor file as stored. [sha256] is the lower case hex of the SHA-256 of [text] in UTF-8; the text
 * never changes under it, so a trust holds for exactly these bytes. [bytes] is the text's size in UTF-8.
 */
data class StoredDescriptor(
    val id: Long,
    val sha256: String,
    val text: String,
    val bytes: Int,
    val importedAt: Instant,
    val trust: DescriptorTrust,
    /** The descriptors the file holds, in its order, as read at the import. */
    val describes: List<DescribedKind> = emptyList(),
    val trustedAt: Instant? = null,
) {
    /**
     * The file's name for people: `sha256:` and the hash's first [LABEL_DIGITS] digits. Only shown, never matched: two
     * files can share it, so the prompt says when they do.
     */
    val label: String get() = labelOf(sha256)

    /** The file as a source in the catalog, and what everything matches on: `sha256:` and the whole hash. */
    val source: String get() = sourceOf(sha256)

    /** The text stays out of logs and test output. */
    override fun toString(): String = "StoredDescriptor($id, $label, $trust, $bytes bytes)"

    companion object {
        const val LABEL_PREFIX: String = "sha256:"
        const val LABEL_DIGITS: Int = 16

        fun labelOf(sha256: String): String = LABEL_PREFIX + sha256.take(LABEL_DIGITS)

        fun sourceOf(sha256: String): String = LABEL_PREFIX + sha256
    }
}

/** One descriptor of a stored file: its name and the kind it matches, both checked by the parser at the import. */
data class DescribedKind(val name: String, val kind: GroupKind)

/**
 * The user's descriptor files, app-scoped, in the app's encrypted database. Rows are added as [DescriptorTrust.PENDING],
 * turned [DescriptorTrust.TRUSTED] once, and removed; a stored text is never changed. Every change writes its
 * security-log lines in the same transaction (the log lives in the same database): a change that fails or is cancelled
 * logs nothing, and a line the log cannot take changes nothing.
 */
interface UserDescriptorStore {
    /** Every stored file, oldest import first. */
    fun observe(): Flow<List<StoredDescriptor>>

    suspend fun all(): List<StoredDescriptor>

    suspend fun find(id: Long): StoredDescriptor?

    /**
     * Stores [text] as a pending file with the line [logged] gives for it, and returns it. A file of the same [sha256]
     * that is stored already is returned as it is, trusted or not, and nothing is logged: the same bytes are one file.
     */
    suspend fun addPending(
        sha256: String,
        text: String,
        bytes: Int,
        describes: List<DescribedKind>,
        at: Instant,
        logged: (StoredDescriptor) -> SecurityEvent,
    ): StoredDescriptor

    /**
     * Turns the pending file [id] of exactly [sha256] trusted, in one transaction with the removal of the user's other
     * trusted files that describe one of its kinds, and the lines [logged] gives for those. [expected] are the ids the
     * user was shown as replaced: when the files to replace are others now, nothing changes ([TrustWrite.Changed]).
     */
    suspend fun trust(
        id: Long,
        sha256: String,
        at: Instant,
        expected: Set<Long>,
        logged: (replaced: List<StoredDescriptor>) -> List<SecurityEvent>,
    ): TrustWrite

    /** Removes the file [id] with the line [logged] gives for it; null, with nothing logged, when it was gone. */
    suspend fun remove(id: Long, logged: (StoredDescriptor) -> SecurityEvent): StoredDescriptor?
}

/** How a [UserDescriptorStore.trust] ended. */
sealed interface TrustWrite {
    /** Trusted; [replaced] were removed with it. */
    data class Done(val replaced: List<StoredDescriptor>) : TrustWrite

    /** Another file of a kind of this one was trusted or removed meanwhile: nothing changed. */
    data object Changed : TrustWrite

    /** Gone, other bytes, or trusted already: nothing changed. */
    data object NotPending : TrustWrite
}

/** The other trusted files [file] replaces: those that describe one of its kinds. */
fun replacedBy(file: StoredDescriptor, all: List<StoredDescriptor>): List<StoredDescriptor> {
    val kinds = file.describes.mapTo(HashSet()) { it.kind }
    return all.filter { other -> other.id != file.id && other.trust == DescriptorTrust.TRUSTED && other.describes.any { it.kind in kinds } }
}

/**
 * What one descriptor of an imported file would do, for the trust prompt: plain data, names and labels as the file
 * wrote them (untrusted text). [document] counts from 0 in the file.
 */
data class DescriptorPreview(
    val document: Int,
    val name: String,
    val kind: GroupKind,
    /** `match.versions`; empty for any version. */
    val versions: Set<String> = emptySet(),
    val aliases: List<String> = emptyList(),
    val columns: List<String> = emptyList(),
    /** How many health rules it has: any rule decides the health the lists and the detail show. */
    val healthRules: Int = 0,
    val relations: List<String> = emptyList(),
    val sections: List<String> = emptyList(),
    /** Where a tap on a row leads, when the descriptor says. */
    val drills: Boolean = false,
    /** Never run: shown with their exact call. */
    val inertActions: List<InertActionView> = emptyList(),
)

/** A problem of one document of an imported file; [document], [name] and [kind] are set when it got that far. */
data class DescriptorIssue(
    val problem: DescriptorProblem,
    val document: Int? = null,
    val name: String? = null,
    val kind: GroupKind? = null,
)

/** An imported file's documents checked as user descriptors, without loading them. */
sealed interface DescriptorInspection {
    data class Read(val previews: List<DescriptorPreview>) : DescriptorInspection

    /** At least one document did not load; every problem, each with its line where one is known. */
    data class Refused(val issues: List<DescriptorIssue>) : DescriptorInspection
}

/**
 * Checks the trees of an imported file by the same parser and limits the runtime loads them with, as user
 * descriptors, and says what each would do. Pure: it loads nothing and changes no catalog.
 */
fun interface DescriptorInspector {
    fun inspect(trees: List<DescriptorTree>): DescriptorInspection
}
