package io.github.johnnycube.pock8s.domain.usecase.descriptor

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.descriptor.StoredDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.TrustWrite
import io.github.johnnycube.pock8s.domain.descriptor.UserDescriptorStore
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/** How a trust ended. */
sealed interface TrustOutcome {
    /** The file applies now; the catalog was loaded with it. */
    data object Trusted : TrustOutcome

    /**
     * What the file would do is not what the user saw ([review] is what it does now: another file was trusted or removed
     * meanwhile, or the built-in packs changed). Nothing changed; the prompt shows [review] to decide again.
     */
    data class Changed(val review: DescriptorReview) : TrustOutcome

    /** The file was removed, trusted already, or no longer passes; nothing changed. */
    data object Gone : TrustOutcome

    /** The database or the security log failed; nothing changed. */
    data object Failed : TrustOutcome
}

/**
 * The "Use descriptor" of the trust prompt (M6-4). Trusts exactly the file and the review the user saw: the stored
 * bytes are read again and their review must equal [seen], so a changed file or a changed effect never rides on an
 * earlier decision. The store checks once more inside its transaction that the files it replaces are the ones the user
 * saw, so two trusts for one kind at once leave one trusted file and ask again for the other. The `DESCRIPTOR_TRUSTED`
 * line, and a `DESCRIPTOR_REMOVED` line for each file replaced, are written in that same transaction. Then the catalog is
 * loaded again.
 */
@Inject
class TrustDescriptor(
    private val review: ReviewStoredDescriptor,
    private val store: UserDescriptorStore,
    private val reload: ReloadDescriptors,
    private val clock: Clock,
) {
    suspend operator fun invoke(seen: DescriptorReview): TrustOutcome {
        val current = when (val now = current(seen.id)) {
            null -> return TrustOutcome.Gone
            else -> now.getOrElse { return TrustOutcome.Failed }
        }
        if (current != seen) return TrustOutcome.Changed(current)
        return when (withContext(NonCancellable) { trust(current) }) {
            null -> TrustOutcome.Failed
            TrustWrite.NotPending -> TrustOutcome.Gone
            is TrustWrite.Done -> {
                withContext(NonCancellable) { reload() }
                TrustOutcome.Trusted
            }
            TrustWrite.Changed -> current(seen.id)?.getOrNull()?.let { TrustOutcome.Changed(it) } ?: TrustOutcome.Gone
        }
    }

    /** The review of the file now; null when there is none to trust, a failure when it could not be read. */
    private suspend fun current(id: Long): Result<DescriptorReview>? = when (val now = review(id)) {
        is StoredReview.Review -> Result.success(now.review)
        StoredReview.Failed -> Result.failure(IllegalStateException("review failed"))
        StoredReview.Gone, StoredReview.Trusted, is StoredReview.Refused -> null
    }

    private suspend fun trust(review: DescriptorReview): TrustWrite? {
        val now = clock.now()
        val described = review.descriptors.map { it.preview }.described()
        val builtIns = review.descriptors.mapNotNull { it.replacesBuiltIn }
        val note = if (builtIns.isEmpty()) null else "replaces built-in ${builtIns.joinToString(", ")}"
        val replacedBy = "replaced by ${StoredDescriptor.sourceOf(review.sha256)}"
        return try {
            store.trust(review.id, review.sha256, now, review.replaces.mapTo(HashSet()) { it.id }) { replaced ->
                listOf(descriptorEvent(now, SecurityEventKind.DESCRIPTOR_TRUSTED, review.sha256, described, note)) +
                    replaced.map {
                        descriptorEvent(now, SecurityEventKind.DESCRIPTOR_REMOVED, it.sha256, it.describes, replacedBy)
                    }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
    }
}
