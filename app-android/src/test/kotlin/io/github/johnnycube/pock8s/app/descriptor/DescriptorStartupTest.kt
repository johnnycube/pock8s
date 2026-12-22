package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.descriptor.StoredDescriptor
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorPacks
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorTexts
import io.github.johnnycube.pock8s.domain.testing.FakeUserDescriptorStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.usecase.descriptor.LoadDescriptors
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReloadDescriptors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import org.junit.Test
import kotlin.test.assertEquals

/**
 * M6-2, M6-4: the packs load at start on the background dispatcher, never in the caller's frame (the main thread at
 * start), then again with the user's trusted files; a file not yet trusted, as a process death before its prompt leaves
 * it, never loads.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DescriptorStartupTest {
    @Test
    fun thePacksLoadOnTheBackgroundDispatcherThenWithTheTrustedFilesOnly() {
        val runtime = FakeDescriptorRuntime()
        val load = LoadDescriptors(FakeDescriptorTexts(), FakeDescriptorPacks(listOf("pack")), runtime)
        val store = FakeUserDescriptorStore(
            listOf(
                StoredDescriptor(1, "a".repeat(64), "trusted", 7, Fixtures.Now, DescriptorTrust.TRUSTED, trustedAt = Fixtures.Now),
                StoredDescriptor(2, "b".repeat(64), "pending", 7, Fixtures.Now, DescriptorTrust.PENDING),
            ),
        )
        val main = TestScope(UnconfinedTestDispatcher())
        val background = StandardTestDispatcher(main.testScheduler)
        DescriptorStartup(ReloadDescriptors(store, load, Dispatchers.Unconfined), main, background).start()
        // An unconfined caller would have run it at once; the load waits for the background dispatcher.
        assertEquals(0, runtime.loads.size)
        main.runCurrent()
        assertEquals(2, runtime.loads.size)
        assertEquals(listOf("pack-0"), runtime.loads.first().packs.map { it.source })
        assertEquals(emptyList(), runtime.loads.first().user)
        assertEquals(listOf("sha256:" + "a".repeat(64)), runtime.loads.last().user.map { it.source })
    }
}
