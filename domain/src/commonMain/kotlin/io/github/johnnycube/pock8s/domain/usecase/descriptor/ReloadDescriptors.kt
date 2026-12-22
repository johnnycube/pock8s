package io.github.johnnycube.pock8s.domain.usecase.descriptor

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorSource
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.descriptor.UserDescriptorStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * Loads the catalog from the built-in packs and the user's TRUSTED files (M6-4), at start and after every trust and
 * removal. A pending file never reaches the catalog, whatever happened between its import and its prompt. Loads run one
 * at a time, on [computation], the start's packs-only load included, so the last trust or removal is the catalog's last
 * word. When the store cannot be read, the packs load alone, [invoke] says false and [userFiles] says
 * [UserFiles.NOT_READ]: the user's descriptors are off rather than half there, and the screen says why.
 *
 * Provided by the app graph with its computation dispatcher.
 */
class ReloadDescriptors(
    private val store: UserDescriptorStore,
    private val load: LoadDescriptors,
    private val computation: CoroutineContext,
) {
    /** Whether the catalog in force holds the user's trusted files. */
    enum class UserFiles {
        /** Not loaded yet: the start's packs-only load, or nothing. */
        NOT_YET,
        LOADED,

        /** The last load could not read the store: the catalog has the packs alone. */
        NOT_READ,
    }

    private val mutex = Mutex()
    private val state = MutableStateFlow(UserFiles.NOT_YET)

    val userFiles: StateFlow<UserFiles> = state.asStateFlow()

    /** The packs alone, for the start before the database opens; never after a load with the user's files. */
    suspend fun packsOnly() {
        mutex.withLock {
            if (state.value == UserFiles.NOT_YET) withContext(computation) { load() }
        }
    }

    suspend operator fun invoke(): Boolean = mutex.withLock {
        val trusted = try {
            store.all().filter { it.trust == DescriptorTrust.TRUSTED }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
        val sources = trusted.orEmpty().map { DescriptorSource(DescriptorOrigin.USER, it.source, it.text) }
        withContext(computation) { load(sources) }
        state.value = if (trusted == null) UserFiles.NOT_READ else UserFiles.LOADED
        trusted != null
    }
}
