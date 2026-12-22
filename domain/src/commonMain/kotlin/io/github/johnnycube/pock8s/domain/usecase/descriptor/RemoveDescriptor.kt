package io.github.johnnycube.pock8s.domain.usecase.descriptor

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.descriptor.UserDescriptorStore
import io.github.johnnycube.pock8s.domain.model.SecurityEventKind
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/**
 * Removes one of the user's files (M6-4), trusted or not; "Cancel" in a trust prompt removes its pending file the same
 * way. Not a cluster write: a simple confirmation is enough. The `DESCRIPTOR_REMOVED` line is written in the removal's
 * transaction, and a trusted file's removal loads the catalog again, so the built-in descriptor of its kind is back with
 * its own badge.
 */
@Inject
class RemoveDescriptor(
    private val store: UserDescriptorStore,
    private val reload: ReloadDescriptors,
    private val clock: Clock,
) {
    /** False when the removal failed, or the file was gone. */
    suspend operator fun invoke(id: Long): Boolean = withContext(NonCancellable) {
        val removed = try {
            store.remove(id) { stored ->
                val note = if (stored.trust == DescriptorTrust.PENDING) ImportDescriptorFile.NOT_TRUSTED else null
                descriptorEvent(clock.now(), SecurityEventKind.DESCRIPTOR_REMOVED, stored.sha256, stored.describes, note)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        } ?: return@withContext false
        if (removed.trust == DescriptorTrust.TRUSTED) reload()
        true
    }
}
