package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The packs the app embeds are exactly the `.yaml` files of `descriptors/packs`: the same files, in file name order, byte for byte.
 * After changing a pack, `./gradlew :descriptors:embedPacks` writes the constants again. The packs themselves are loaded
 * through the real YAML reader in the app's `BuiltInPacksLoadTest`, the one module that sees both.
 */
class BuiltInPacksTest {
    @Test
    fun theEmbeddedConstantsAreThePackFiles() {
        val files = File("packs").listFiles { file -> file.extension == "yaml" }.orEmpty().sortedBy { it.name }
        assertTrue(files.isNotEmpty(), "no packs found in ${File("packs").absolutePath}")
        assertEquals(files.map { it.nameWithoutExtension to it.readText(Charsets.UTF_8) }, BuiltInPackTexts.TEXTS)
    }

    @Test
    fun everyPackIsABuiltInSourceNamedAfterItsFile() {
        val sources = BuiltInPacks().sources()
        assertEquals(BuiltInPackTexts.TEXTS.map { "${it.first} pack" }, sources.map { it.label })
        assertTrue(sources.all { it.origin == DescriptorOrigin.BUILT_IN })
    }
}
