package io.github.johnnycube.pock8s.domain.usecase.descriptor

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorInspector
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorIssue
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorRuntime
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTexts
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.descriptor.StoredDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.UserDescriptorStore
import io.github.johnnycube.pock8s.domain.guard.Sha256
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/** How an import of a descriptor file ended. */
sealed interface ImportOutcome {
    /** Stored as not trusted, changing nothing yet: the trust prompt shows [review]. */
    data class Review(val review: DescriptorReview) : ImportOutcome

    /** Not stored: the file did not read, or a descriptor in it has a problem. Every problem, with its line. */
    data class Refused(val issues: List<DescriptorIssue>) : ImportOutcome

    /** The same bytes are in use already; nothing changed. */
    data class AlreadyTrusted(val label: String) : ImportOutcome

    /** The user has [limit] files already, trusted or not. */
    data class TooMany(val limit: Int) : ImportOutcome

    /** The database or the security log failed; nothing is stored. */
    data object Failed : ImportOutcome
}

/**
 * Imports a descriptor file the user picked (M6-4). The file is checked whole first, by the parser and limits of a load;
 * one that does not read or holds a descriptor with a problem is never stored, and its text is dropped. A file that
 * passes is stored as [DescriptorTrust.PENDING] with a `DESCRIPTOR_IMPORTED` line and changes nothing: only
 * [TrustDescriptor], after the trust prompt, lets it apply. A process that dies between the two leaves a pending file,
 * listed as not trusted, which never loads.
 */
@Inject
class ImportDescriptorFile(
    texts: DescriptorTexts,
    inspector: DescriptorInspector,
    sha256: Sha256,
    private val store: UserDescriptorStore,
    private val runtime: DescriptorRuntime,
    private val clock: Clock,
) {
    private val reader = DescriptorFileReader(texts, inspector, sha256)

    /** CPU-bound for a large file: call it off the main thread. */
    suspend operator fun invoke(text: String): ImportOutcome {
        val reading = when (val read = reader.read(text)) {
            is DescriptorFileReader.Reading.Refused -> return ImportOutcome.Refused(read.issues)
            is DescriptorFileReader.Reading.Read -> read
        }
        return try {
            val all = store.all()
            val known = all.firstOrNull { it.sha256 == reading.sha256 }
            when {
                known?.trust == DescriptorTrust.TRUSTED -> ImportOutcome.AlreadyTrusted(known.label)
                // The same bytes imported again before they were trusted: the same prompt, no second line.
                known != null -> ImportOutcome.Review(reviewOf(known, reading, runtime.catalog.value, all))
                all.size >= MAX_FILES -> ImportOutcome.TooMany(MAX_FILES)
                else -> withContext(NonCancellable) { store(text, reading, all) }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            ImportOutcome.Failed
        }
    }

    /** Stored with its line in one transaction: nothing is stored unlogged. */
    private suspend fun store(text: String, reading: DescriptorFileReader.Reading.Read, all: List<StoredDescriptor>): ImportOutcome {
        val now = clock.now()
        val described = reading.previews.described()
        val stored = store.addPending(reading.sha256, text, reading.bytes, described, now) {
            descriptorEvent(now, SecurityEventKind.DESCRIPTOR_IMPORTED, it.sha256, described, NOT_TRUSTED)
        }
        return ImportOutcome.Review(reviewOf(stored, reading, runtime.catalog.value, all))
    }

    companion object {
        /** Files the user may keep, trusted or not: 32 of at most 256 KiB, 8 MiB at the most in the database. */
        const val MAX_FILES: Int = 32

        internal const val NOT_TRUSTED = "not trusted yet"
    }
}
