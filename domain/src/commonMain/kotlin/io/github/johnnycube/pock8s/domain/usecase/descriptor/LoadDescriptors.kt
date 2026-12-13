package io.github.johnnycube.pock8s.domain.usecase.descriptor

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPacks
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorRuntime
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorSource
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTextReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTexts
import io.github.johnnycube.pock8s.domain.descriptor.SourcedTree

/**
 * Loads the built-in packs and the user's descriptors into the app's one catalog (0.5 design, section 2): each text
 * through [DescriptorTexts], then all trees into [DescriptorRuntime.load] at once, so the catalog never shows half a
 * load. A text that cannot be read is kept as one problem of its source; nothing is dropped without a word.
 *
 * CPU-bound: call it off the main thread.
 */
@Inject
class LoadDescriptors(
    private val texts: DescriptorTexts,
    private val packs: DescriptorPacks,
    private val runtime: DescriptorRuntime,
) {
    operator fun invoke(user: List<DescriptorSource> = emptyList()) {
        require(user.all { it.origin == DescriptorOrigin.USER }) { "User descriptors must be loaded as USER" }
        val builtIn = packs.sources()
        require(builtIn.all { it.origin == DescriptorOrigin.BUILT_IN }) { "Packs must be BUILT_IN" }
        runtime.load(builtIn.flatMap(::read), user.flatMap(::read))
    }

    private fun read(source: DescriptorSource): List<SourcedTree> = when (val reading = texts.read(source.text)) {
        is DescriptorTextReading.Read -> reading.trees.mapIndexed { index, tree -> SourcedTree.Read(source.label, index, tree) }
        is DescriptorTextReading.Refused -> listOf(SourcedTree.Unreadable(source.label, reading.problem))
    }
}
