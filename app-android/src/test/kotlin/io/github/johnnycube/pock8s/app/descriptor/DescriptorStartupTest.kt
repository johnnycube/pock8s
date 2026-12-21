package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorPacks
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorTexts
import io.github.johnnycube.pock8s.domain.usecase.descriptor.LoadDescriptors
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import org.junit.Test
import kotlin.test.assertEquals

/** M6-2: the packs load at start on the background dispatcher, never in the caller's frame (the main thread at start). */
@OptIn(ExperimentalCoroutinesApi::class)
class DescriptorStartupTest {
    @Test
    fun thePacksLoadOnTheBackgroundDispatcherNotInTheCallersFrame() {
        val runtime = FakeDescriptorRuntime()
        val load = LoadDescriptors(FakeDescriptorTexts(), FakeDescriptorPacks(listOf("pack")), runtime)
        val main = TestScope(UnconfinedTestDispatcher())
        val background = StandardTestDispatcher(main.testScheduler)
        DescriptorStartup(load, main, background).start()
        // An unconfined caller would have run it at once; the load waits for the background dispatcher.
        assertEquals(0, runtime.loads.size)
        main.runCurrent()
        assertEquals(1, runtime.loads.size)
        assertEquals(listOf("pack-0"), runtime.loads.single().packs.map { it.source })
    }
}
