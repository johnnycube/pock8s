package io.github.johnnycube.pock8s.domain.usecase.descriptor

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.DescribedKind
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorRuntime
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.descriptor.StoredDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.UserDescriptorStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlin.time.Instant

/** The user's descriptor files as Settings › Descriptors lists them. */
sealed interface UserDescriptors {
    data object Loading : UserDescriptors

    /** The database could not be read. */
    data object Unavailable : UserDescriptors

    data class Listed(val files: List<UserDescriptorFile>) : UserDescriptors
}

/** One file: its trust and, per descriptor, what it does now. */
data class UserDescriptorFile(
    val id: Long,
    val label: String,
    val bytes: Int,
    val importedAt: Instant,
    val trust: DescriptorTrust,
    val descriptors: List<UserDescriptorState>,
)

/** One descriptor of a file and its state in the catalog in force. */
data class UserDescriptorState(val described: DescribedKind, val state: State) {
    sealed interface State {
        /** The file is not trusted: the descriptor changes nothing. */
        data object NotTrusted : State

        /** Trusted, and the catalog has not been loaded with it yet. */
        data object Loading : State

        /** Trusted, but the last load could not read the user's files: the kind has the built-in or generic view. */
        data object NotLoaded : State

        /** In force for its kind; [replacesBuiltIn] names the built-in descriptor it turned off. */
        data class InUse(val replacesBuiltIn: String?) : State

        /** Another of the user's descriptors is in force for the kind: this one is not applied. */
        data object Conflict : State

        /** It did not load in this version: its kind shows the generic view with this problem. */
        data class Broken(val problem: DescriptorProblem) : State
    }
}

/** The user's files with the state of each descriptor in the catalog, newest import last. */
@Inject
class ObserveUserDescriptors(
    private val store: UserDescriptorStore,
    private val runtime: DescriptorRuntime,
    private val reload: ReloadDescriptors,
) {
    operator fun invoke(): Flow<UserDescriptors> = combine(store.observe(), runtime.catalog, reload.userFiles) { files, catalog, loaded ->
        UserDescriptors.Listed(files.map { file(it, catalog, loaded) }) as UserDescriptors
    }.catch { emit(UserDescriptors.Unavailable) }

    private fun file(stored: StoredDescriptor, catalog: ComfortCatalog, loaded: ReloadDescriptors.UserFiles) = UserDescriptorFile(
        id = stored.id,
        label = stored.label,
        bytes = stored.bytes,
        importedAt = stored.importedAt,
        trust = stored.trust,
        descriptors = stored.describes.map { UserDescriptorState(it, state(stored, it, catalog, loaded)) },
    )

    private fun state(
        stored: StoredDescriptor,
        described: DescribedKind,
        catalog: ComfortCatalog,
        loaded: ReloadDescriptors.UserFiles,
    ): UserDescriptorState.State {
        if (stored.trust == DescriptorTrust.PENDING) return UserDescriptorState.State.NotTrusted
        // The whole hash: a short label two files may share never decides which of them is in force.
        val source = stored.source
        catalog.entries.firstOrNull { it.origin == DescriptorOrigin.USER && it.source == source && it.kind == described.kind }
            ?.let { return UserDescriptorState.State.InUse(it.replacesBuiltIn) }
        if (catalog.conflicts.any { it.origin == DescriptorOrigin.USER && it.source == source && it.kind == described.kind }) {
            return UserDescriptorState.State.Conflict
        }
        catalog.broken.firstOrNull {
            it.origin == DescriptorOrigin.USER && it.source == source &&
                (it.kind == null || it.kind == described.kind)
        }
            ?.let { return UserDescriptorState.State.Broken(it.problem) }
        return when (loaded) {
            ReloadDescriptors.UserFiles.NOT_READ -> UserDescriptorState.State.NotLoaded
            else -> UserDescriptorState.State.Loading
        }
    }
}
