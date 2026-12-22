package io.github.johnnycube.pock8s.domain.usecase.descriptor

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorInspector
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorIssue
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorRuntime
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTexts
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.descriptor.UserDescriptorStore
import io.github.johnnycube.pock8s.domain.guard.Sha256
import kotlin.coroutines.cancellation.CancellationException

/** The trust prompt of a stored file, read again, or why there is none. */
sealed interface StoredReview {
    data class Review(val review: DescriptorReview) : StoredReview

    /** Trusted already: no prompt. */
    data object Trusted : StoredReview

    data object Gone : StoredReview

    /** The stored text no longer passes the parser of this version; it can only be removed. */
    data class Refused(val issues: List<DescriptorIssue>) : StoredReview

    data object Failed : StoredReview
}

/**
 * The trust prompt of a pending file read again from its stored text, as after the process died between the import and
 * the decision: the prompt is never kept in saved state, the file is, and it shows what it would do from its bytes.
 */
@Inject
class ReviewStoredDescriptor(
    texts: DescriptorTexts,
    inspector: DescriptorInspector,
    sha256: Sha256,
    private val store: UserDescriptorStore,
    private val runtime: DescriptorRuntime,
) {
    private val reader = DescriptorFileReader(texts, inspector, sha256)

    suspend operator fun invoke(id: Long): StoredReview = try {
        val all = store.all()
        val stored = all.firstOrNull { it.id == id }
        when {
            stored == null -> StoredReview.Gone
            stored.trust == DescriptorTrust.TRUSTED -> StoredReview.Trusted
            else -> when (val reading = reader.read(stored.text)) {
                is DescriptorFileReader.Reading.Refused -> StoredReview.Refused(reading.issues)
                // A text whose hash is not its key was changed under the store: never offered for trust.
                is DescriptorFileReader.Reading.Read -> if (reading.sha256 != stored.sha256) {
                    StoredReview.Gone
                } else {
                    StoredReview.Review(reviewOf(stored, reading, runtime.catalog.value, all))
                }
            }
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        StoredReview.Failed
    }
}
