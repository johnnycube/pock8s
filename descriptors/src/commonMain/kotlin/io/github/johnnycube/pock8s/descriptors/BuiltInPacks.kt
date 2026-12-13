package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorPacks
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorSource

/**
 * The packs of `descriptors/packs`, embedded in the app ([BuiltInPackTexts]), as the domain's [DescriptorPacks]. Each is
 * labelled `<file name> pack`, for example `flux pack`. They pass the same reader, parser and limits as an imported
 * descriptor; only their actions run.
 */
class BuiltInPacks : DescriptorPacks {
    override fun sources(): List<DescriptorSource> =
        BuiltInPackTexts.TEXTS.map { (name, text) -> DescriptorSource(DescriptorOrigin.BUILT_IN, "$name pack", text) }
}
