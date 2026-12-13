package io.github.johnnycube.pock8s.domain.guard

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.model.SealFactory
import io.github.johnnycube.pock8s.domain.model.SealedValues
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The one authority over a manifest's sealed values (M4-8 design 6.1, step A6): it holds the [SealFactory] the gateway
 * seals a text with (`SealManifest` hands it over in the call), and drops every seal at the lock.
 *
 * A seal remembers the window's lock generation, which moves only when the app locks ([WriteWindow.locked], the first
 * thing `LockApp` does), not on a trip to the background: the values survive the background (whose return voids the
 * receipt and every reveal) and never a lock. After a lock nothing reads a value ([SealedValues.holds] is false), and a
 * watcher on [scope] overwrites the values' characters without waiting for a screen to ask.
 *
 * The app has one, built by its graph; a seal another authority made ([forTests]) puts nothing into a body
 * ([SealedValues.sealedBy]). The private constructor is defence in depth, as for [WriteWindow].
 */
@SingleIn(AppScope::class)
@Inject
class ManifestSeals private constructor(
    /** The app's one window: its lock generation drops every seal. */
    private val window: WriteWindow,
    /** Where the watchers that drop seals at the lock run: the app's scope. */
    private val scope: CoroutineScope,
) {
    private val factory = SealFactory.create(this)

    /** The factory `SealManifest` hands the gateway. */
    internal val sealFactory: SealFactory get() = factory

    internal fun seal(nonce: String, values: List<SealFactory.Value>): SealedValues {
        val generation = window.lockGeneration
        val sealed = SealedValues.of(nonce, values, this, generation)
        // A lock between the read of the generation and here: holds() is already false, and the watcher drops at once.
        sealed.watcher = scope.launch {
            window.lockGenerations.first { it != generation }
            sealed.drop()
        }
        return sealed
    }

    /** Whether the app has not locked since [generation] was read. */
    internal fun generationHolds(generation: Long): Boolean = window.lockGeneration == generation

    /** Whether this authority follows the lock of [window]; for the app's graph test. */
    fun checksWindow(window: WriteWindow): Boolean = this.window === window

    /** Whether the watchers that drop seals at the lock run on [scope]; for the app's graph test. */
    fun watchesOn(scope: CoroutineScope): Boolean = this.scope === scope

    /** This authority's factory, for a test's gateway. */
    @SecondWriteAuthority
    fun factoryForTests(): SealFactory = factory

    override fun toString(): String = "ManifestSeals"

    companion object {
        /**
         * An authority of its own, for `domain-testing`'s `TestWriteAuthority` only. Its watchers run on [scope]; with none,
         * no watcher runs, and a seal is only checked ([SealedValues.holds]) and dropped when asked.
         */
        @SecondWriteAuthority
        fun forTests(window: WriteWindow, scope: CoroutineScope? = null): ManifestSeals =
            ManifestSeals(window, scope ?: CoroutineScope(Job().apply { cancel() }))
    }
}
