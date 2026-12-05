package io.github.johnnycube.pock8s.descriptors

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** On the JVM, because `StackOverflowError` is a JVM type. */
class DescriptorLoaderJvmTest {
    @Test
    fun aStackOverflowFallsBackToTheGenericView() {
        val overflow = DescriptorLoader.load("{}", DescriptorOrigin.BUILT_IN) { _, _ -> throw StackOverflowError() }
        assertEquals("could not be read (StackOverflowError)", assertIs<DescriptorLoadResult.Failed>(overflow).problem.reason)
    }
}
