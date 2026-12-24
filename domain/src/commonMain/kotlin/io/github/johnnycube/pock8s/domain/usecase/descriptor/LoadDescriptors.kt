package io.github.johnnycube.pock8s.domain.usecase.descriptor

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPacks
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorRuntime
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorSource
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTextReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTexts
import io.github.johnnycube.pock8s.domain.descriptor.SourcedTree
import kotlin.coroutines.cancellation.CancellationException

/**
 * Loads the built-in packs and the user's descriptors into the app's one catalog (0.5 design, section 2): each text
 * through [DescriptorTexts], then all trees into [DescriptorRuntime.load] at once, so the catalog never shows half a
 * load. A text that cannot be read, also one its reader throws on, is kept as one problem of its source; nothing is
 * dropped without a word.
 *
 * True when the load finished, also with broken descriptors in it. CPU-bound: call it off the main thread.
 */
@Inject
class LoadDescriptors(
    private val texts: DescriptorTexts,
    private val packs: DescriptorPacks,
    private val runtime: DescriptorRuntime,
) {
    operator fun invoke(user: List<DescriptorSource> = emptyList()): Boolean {
        require(user.all { it.origin == DescriptorOrigin.USER }) { "User descriptors must be loaded as USER" }
        // Nothing a pack, a reader or the engine throws may end the app's start or leave every list waiting for a catalog
        // that never comes (A2 re-review, item 3). A StackOverflowError of one deep text is caught as well: anything
        // but a cancellation, as DescriptorLoader contains a parse. The app writes no log; the failure is shown instead,
        // as the broken descriptor of its source or as a load that failed.
        val builtIn = contained { packs.sources() }
        if (builtIn == null) {
            runtime.loadFailed()
            return false
        }
        require(builtIn.all { it.origin == DescriptorOrigin.BUILT_IN }) { "Packs must be BUILT_IN" }
        val loaded = contained { runtime.load(builtIn.flatMap(::read), user.flatMap(::read)) }
        if (loaded == null) runtime.loadFailed()
        return loaded != null
    }

    /** One source's documents; a reader that throws on its text gives the source's one problem, the other sources load. */
    private fun read(source: DescriptorSource): List<SourcedTree> =
        contained { readText(source) } ?: listOf(SourcedTree.Unreadable(source.label, COULD_NOT_READ))

    private inline fun <T : Any> contained(block: () -> T): T? = try {
        block()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        null
    }

    private fun readText(source: DescriptorSource): List<SourcedTree> = when (val reading = texts.read(source.text)) {
        is DescriptorTextReading.Read -> reading.trees.mapIndexed { index, tree -> SourcedTree.Read(source.label, index, tree) }
        is DescriptorTextReading.Refused -> listOf(SourcedTree.Unreadable(source.label, reading.problem))
    }

    private companion object {
        val COULD_NOT_READ = DescriptorProblem(DescriptorProblem.Code.COULD_NOT_READ)
    }
}
