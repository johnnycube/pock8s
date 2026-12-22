package io.github.johnnycube.pock8s.domain.usecase.descriptor

import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.DescribedKind
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorInspection
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorInspector
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorIssue
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPreview
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTextReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTexts
import io.github.johnnycube.pock8s.domain.descriptor.StoredDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.replacedBy
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.SecurityEvent
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Instant

/**
 * The trust prompt of one stored, not yet trusted file (M6-4): everything the file would change, so the user decides on
 * what it does and not on its name. [replaces] are the user's other trusted files that describe one of the same kinds:
 * trusting this one removes them, so a kind never has two of the user's descriptors in force. Pending files are left.
 */
data class DescriptorReview(
    val id: Long,
    val sha256: String,
    val bytes: Int,
    val descriptors: List<ReviewedDescriptor>,
    val replaces: List<ReplacedImport> = emptyList(),
    /** Another of the user's files shows the same [label]: the prompt says so, and the whole hash tells them apart. */
    val labelShared: Boolean = false,
) {
    val label: String get() = StoredDescriptor.labelOf(sha256)

    override fun toString(): String = "DescriptorReview($id, $label, ${descriptors.size} descriptors, replaces ${replaces.map {
        it.label
    }})"
}

/** One descriptor of a reviewed file. [replacesBuiltIn] names the built-in descriptor of its kind it would turn off. */
data class ReviewedDescriptor(val preview: DescriptorPreview, val replacesBuiltIn: String? = null)

/** Another of the user's files that a trust removes. */
data class ReplacedImport(val id: Long, val label: String, val describes: List<DescribedKind>)

/**
 * Reads an imported file into what the trust prompt shows, by the rules every import shares: the gateway's YAML reader
 * and its limits (256 KiB, the descriptor's YAML limits), at most [MAX_DOCUMENTS] documents, the descriptor parser as
 * for a load, one descriptor per kind. Pure, no I/O.
 */
internal class DescriptorFileReader(
    private val texts: DescriptorTexts,
    private val inspector: DescriptorInspector,
    private val sha256: Sha256,
) {
    sealed interface Reading {
        data class Read(val sha256: String, val bytes: Int, val previews: List<DescriptorPreview>) : Reading

        data class Refused(val issues: List<DescriptorIssue>) : Reading
    }

    fun read(text: String): Reading {
        val utf8 = text.encodeToByteArray()
        // The reader refuses a larger text as well; this keeps it from hashing or holding one.
        if (utf8.size >
            MAX_BYTES
        ) {
            return refused(DescriptorProblem(DescriptorProblem.Code.TEXT_TOO_LARGE, args = listOf("${MAX_BYTES / KIB}")))
        }
        val trees = when (val reading = contained { texts.read(text) }) {
            null -> return refused(DescriptorProblem(DescriptorProblem.Code.COULD_NOT_READ))
            is DescriptorTextReading.Refused -> return refused(reading.problem)
            is DescriptorTextReading.Read -> reading.trees
        }
        if (trees.isEmpty()) return refused(DescriptorProblem(DescriptorProblem.Code.AT_LEAST_ONE))
        if (trees.size > MAX_DOCUMENTS) return refused(DescriptorProblem(DescriptorProblem.Code.TOO_MANY, args = listOf("$MAX_DOCUMENTS")))
        val previews = when (val inspection = contained { inspector.inspect(trees) }) {
            null -> return refused(DescriptorProblem(DescriptorProblem.Code.COULD_NOT_READ))
            is DescriptorInspection.Refused -> return Reading.Refused(inspection.issues)
            is DescriptorInspection.Read -> inspection.previews
        }
        // Two descriptors of one file for one kind: neither would be clear, so the file is refused, naming the second.
        val seen = HashSet<GroupKind>()
        val duplicates = previews.filterNot { seen.add(it.kind) }.map { preview ->
            DescriptorIssue(
                DescriptorProblem(DescriptorProblem.Code.DUPLICATE, field = "spec.match"),
                preview.document,
                preview.name,
                preview.kind,
            )
        }
        if (duplicates.isNotEmpty()) return Reading.Refused(duplicates)
        return Reading.Read(hex(sha256.digest(utf8)), utf8.size, previews)
    }

    private fun refused(problem: DescriptorProblem) = Reading.Refused(listOf(DescriptorIssue(problem)))

    /** Nothing a file holds may end the app: anything but a cancellation is the file's problem. */
    private inline fun <T : Any> contained(block: () -> T): T? = try {
        block()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        null
    }

    companion object {
        /** The spec's limit of one descriptor file, as the gateway's reader has it. */
        const val MAX_BYTES: Int = 256 * 1024

        /** The 0.5 design's limit of documents in one imported file. */
        const val MAX_DOCUMENTS: Int = 16

        private const val KIB = 1024

        fun hex(bytes: ByteArray): String = bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }
}

/** The review of [stored], read as [reading], against the catalog in force and the user's other files. */
internal fun reviewOf(
    stored: StoredDescriptor,
    reading: DescriptorFileReader.Reading.Read,
    catalog: ComfortCatalog,
    others: List<StoredDescriptor>,
): DescriptorReview = DescriptorReview(
    id = stored.id,
    sha256 = stored.sha256,
    bytes = stored.bytes,
    descriptors = reading.previews.map { ReviewedDescriptor(it, builtInOf(catalog, it.kind)) },
    replaces = replacedBy(stored, others).map { ReplacedImport(it.id, it.label, it.describes) },
    labelShared = others.any { it.id != stored.id && it.label == stored.label },
)

/** The built-in descriptor of [kind], loaded or broken, whatever of the user's is in force on it now. */
private fun builtInOf(catalog: ComfortCatalog, kind: GroupKind): String? {
    val entry = catalog.entries.firstOrNull { it.kind == kind }
    return when {
        entry?.origin == DescriptorOrigin.BUILT_IN -> entry.name
        entry?.replacesBuiltIn != null -> entry.replacesBuiltIn
        else -> catalog.broken.firstOrNull { it.kind == kind && it.origin == DescriptorOrigin.BUILT_IN }?.let { it.name ?: it.source }
    }
}

/** A security log line of a file: its full SHA-256 and what it describes, never its text. */
internal fun descriptorEvent(at: Instant, kind: SecurityEventKind, sha256: String, describes: List<DescribedKind>, note: String? = null) =
    SecurityEvent(
        at = at,
        kind = kind,
        detail = buildString {
            append(sha256)
            append(": ")
            append(describes.joinToString(", ") { "${it.name} (${it.kind.group.ifEmpty { "core" }}/${it.kind.kind})" })
            note?.let { append("; ").append(it) }
        },
    )

internal fun List<DescriptorPreview>.described(): List<DescribedKind> = map { DescribedKind(it.name, it.kind) }
