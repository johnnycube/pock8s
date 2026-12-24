package io.github.johnnycube.pock8s.app.descriptor

import io.github.johnnycube.pock8s.domain.descriptor.DescriptorTrust
import io.github.johnnycube.pock8s.domain.descriptor.StoredDescriptor
import io.github.johnnycube.pock8s.domain.descriptor.UserDescriptorStore
import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorPacks
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorTexts
import io.github.johnnycube.pock8s.domain.testing.FakeLocalDatabase
import io.github.johnnycube.pock8s.domain.testing.FakeUserDescriptorStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.usecase.descriptor.LoadDescriptors
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReloadDescriptors
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReloadDescriptors.UserFiles
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * M6-2, M6-4: the packs load at start on the background dispatcher, never in the caller's frame (the main thread at
 * start), and without the database; the user's trusted files follow each open of the database, which is the gate's alone
 * (review finding H1). A file not yet trusted, as a process death before its prompt leaves it, never loads.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DescriptorStartupTest {
    private val runtime = FakeDescriptorRuntime()
    private var files = FakeUserDescriptorStore(
        listOf(
            StoredDescriptor(1, "a".repeat(64), "trusted", 7, Fixtures.Now, DescriptorTrust.TRUSTED, trustedAt = Fixtures.Now),
            StoredDescriptor(2, "b".repeat(64), "pending", 7, Fixtures.Now, DescriptorTrust.PENDING),
        ),
    )
    private var reads = 0

    /** While set, a read of the store has its files and does not return. */
    private var pause: CompletableDeferred<Unit>? = null
    private val store = object : UserDescriptorStore by files {
        override suspend fun all(): List<StoredDescriptor> {
            reads++
            val read = files.all()
            pause?.await()
            return read
        }
    }
    private val database = FakeLocalDatabase()
    private val load = LoadDescriptors(FakeDescriptorTexts(), FakeDescriptorPacks(listOf("pack")), runtime)
    private val reload = ReloadDescriptors(store, load, Dispatchers.Unconfined)
    private lateinit var startup: DescriptorStartup

    private fun descriptorTest(test: suspend TestScope.() -> Unit) = runTest {
        // An unconfined caller would run the load at once; it waits for the background dispatcher.
        val caller = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        startup = DescriptorStartup(reload, database, caller, StandardTestDispatcher(testScheduler))
        startup.start()
        assertEquals(0, runtime.loads.size)
        runCurrent()
        test()
    }

    @Test
    fun `the packs load at start and the trusted files only once the database is open`() = descriptorTest {
        assertEquals(1, runtime.loads.size)
        assertEquals(listOf("pack-0"), runtime.loads.single().packs.map { it.source })
        assertEquals(emptyList(), runtime.loads.single().user)
        assertEquals(0, reads, "no statement before the gate opened the database")

        database.open()
        runCurrent()
        assertEquals(2, runtime.loads.size)
        assertEquals(listOf("sha256:" + "a".repeat(64)), runtime.loads.last().user.map { it.source })
    }

    @Test
    fun `a database that does not open is not read, and the try that opens it brings the files`() = descriptorTest {
        database.opens += true
        database.open()
        runCurrent()
        assertIs<DatabaseState.Failed>(database.state.value)
        assertEquals(0, reads)
        assertEquals(UserFiles.NOT_YET, reload.userFiles.value)

        database.open()
        runCurrent()
        assertEquals(UserFiles.LOADED, reload.userFiles.value)
    }

    @Test
    fun `the files are read again after every later open, as after a reset`() = descriptorTest {
        files.failure = IllegalStateException("the file cannot be read")
        database.open()
        runCurrent()
        assertEquals(UserFiles.NOT_READ, reload.userFiles.value)

        files.failure = null
        database.moveAside()
        runCurrent()
        assertEquals(1, reads)
        database.open()
        runCurrent()
        assertEquals(2, reads)
        assertEquals(UserFiles.LOADED, reload.userFiles.value)
        assertEquals(2, startup.loadedFor.value)
    }

    /** Review finding dbgate-2: a reset's new database opens while the old one's files still load. */
    @Test
    fun `an open that comes while a load runs brings one more, with the new database's files`() = descriptorTest {
        val reading = CompletableDeferred<Unit>().also { pause = it }
        database.open()
        runCurrent()
        assertEquals(1, reads)
        assertEquals(0, startup.loadedFor.value, "not loaded while the store is read")

        pause = null
        database.moveAside()
        files = FakeUserDescriptorStore()
        database.open()
        runCurrent()
        assertEquals(1, reads, "the first load still runs")

        reading.complete(Unit)
        runCurrent()
        assertEquals(2, reads)
        assertEquals(emptyList(), runtime.loads.last().user, "the old database's file is off again")
        assertEquals(2, startup.loadedFor.value)
    }

    /** The gate holds the shell for a store that does not answer no longer than the read takes. */
    @Test
    fun `a store that cannot be read is loaded for its opening too`() = descriptorTest {
        files.failure = IllegalStateException("the file cannot be read")
        database.open()
        runCurrent()
        assertEquals(1, startup.loadedFor.value)
        assertEquals(UserFiles.NOT_READ, reload.userFiles.value)
    }
}
