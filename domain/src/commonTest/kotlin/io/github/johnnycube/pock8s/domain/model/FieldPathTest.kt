package io.github.johnnycube.pock8s.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FieldPathTest {
    private val image = FieldPath("spec", "template", "spec", "containers") + FieldStep.Item + FieldStep.Key("image")

    @Test
    fun aPathReadsAsKubectlWritesIt() {
        assertEquals("spec.template.spec.containers[].image", image.text)
        assertEquals("image", image.name)
        assertEquals("containers[]", image.take(5).name)
        assertEquals("spec.template.spec.containers", image.take(4).text)
        assertEquals("", FieldPath().text)
    }

    /** Label and annotation keys hold dots and slashes; a key is one step whatever it holds. */
    @Test
    fun aKeyIsOneStepWhateverItHolds() {
        val annotation = FieldPath("metadata", "annotations", "kubectl.kubernetes.io/restartedAt")
        assertEquals(3, annotation.steps.size)
        assertEquals("kubectl.kubernetes.io/restartedAt", annotation.name)
        assertEquals(annotation, FieldPath.decode(annotation.encode()))
    }

    @Test
    fun aPathSurvivesSavedState() {
        assertEquals(image, FieldPath.decode(image.encode()))
        // A key that looks like the marker of an item is still a key.
        val odd = FieldPath("i", "k", "")
        assertEquals(odd, FieldPath.decode(odd.encode()))
        assertNull(FieldPath.decode(listOf("kspec", "x")))
    }
}
