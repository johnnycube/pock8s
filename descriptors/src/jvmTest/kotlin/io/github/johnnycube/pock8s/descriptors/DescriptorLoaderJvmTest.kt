package io.github.johnnycube.pock8s.descriptors

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorProblem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** On the JVM, because `StackOverflowError` is a JVM type. */
class DescriptorLoaderJvmTest {
    @Test
    fun aStackOverflowFallsBackToTheGenericView() {
        val overflow = DescriptorLoader.load("{}", DescriptorOrigin.BUILT_IN) { _, _ -> throw StackOverflowError() }
        assertEquals(DescriptorProblem(DescriptorProblem.Code.COULD_NOT_READ), assertIs<DescriptorLoadResult.Failed>(overflow).problem)
    }
}
