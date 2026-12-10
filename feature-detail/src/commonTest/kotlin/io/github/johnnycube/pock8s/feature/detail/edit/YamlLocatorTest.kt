package io.github.johnnycube.pock8s.feature.detail.edit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A 422's field, found in the draft, so its message stands at its line (M4-1 design 3.6). */
class YamlLocatorTest {
    private val text = EditCluster.text(7, 2, "nginx:1.25")

    @Test
    fun aFieldIsFoundByItsKeysAndItems() {
        assertEquals(9, YamlLocator.lineOf(text, "spec.replicas"))
        assertEquals(13, YamlLocator.lineOf(text, "spec.template.spec.containers[0].name"))
        assertEquals(14, YamlLocator.lineOf(text, "spec.template.spec.containers[0].image"))
        assertEquals(12, YamlLocator.lineOf(text, "spec.template.spec.containers"))
        assertEquals(4, YamlLocator.lineOf(text, "metadata.name"))
    }

    @Test
    fun theSecondItemIsTheSecond() {
        val two = text + "      - name: log\n        image: fluent:2\n"
        assertEquals(16, YamlLocator.lineOf(two, "spec.template.spec.containers[1].image"))
    }

    /** What cannot be followed stands without a line, or at the nearest parent that was found. */
    @Test
    fun aFieldThatIsNotThereHasNoLineOrItsParents() {
        assertNull(YamlLocator.lineOf(text, null))
        assertNull(YamlLocator.lineOf(text, "status.ready"))
        assertEquals(8, YamlLocator.lineOf(text, "spec.selector"))
        assertNull(YamlLocator.lineOf(text, "spec[x]"))
    }
}
