package io.github.johnnycube.pock8s.domain.usecase.settings

import io.github.johnnycube.pock8s.domain.testing.FakeLicenceTexts
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReadLicenceFileTest {
    private val texts = FakeLicenceTexts(mutableMapOf("Mono-OFL.txt" to "Copyright (c) Mono\n"))

    @Test
    fun `a file of the package is handed out whole`() = runTest {
        assertEquals("Copyright (c) Mono\n", ReadLicenceFile(texts)("Mono-OFL.txt"))
        assertEquals(listOf("Mono-OFL.txt"), texts.reads)
    }

    @Test
    fun `a file the package lacks is null`() = runTest {
        assertNull(ReadLicenceFile(texts)("Gone.txt"))
    }
}
