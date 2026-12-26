package io.github.johnnycube.pock8s.domain.usecase.cluster

import io.github.johnnycube.pock8s.domain.model.ClusterConfig
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The code a screen names its cluster by follows the list, and is never the id. */
@OptIn(ExperimentalCoroutinesApi::class)
class ClusterCodeTest {
    private val id = ClusterId("e4379f9b-bc79-4fdc-b690-8314a68583d8")
    private val lists = MutableSharedFlow<List<ClusterConfig>>()
    private val observe = ObserveClusters(
        object : ClusterRepository by FakeClusterRepository() {
            override fun observeAll(): Flow<List<ClusterConfig>> = lists
        },
    )

    private fun named(code: String) = listOf(Fixtures.cluster("other"), Fixtures.cluster(id.value, "update", code))

    @Test
    fun nothingUntilTheListIsThereThenTheCodeAndEachChange() = runTest(UnconfinedTestDispatcher()) {
        val seen = mutableListOf<String?>()
        backgroundScope.launch { observe.code(id).collect { seen += it } }
        assertEquals(listOf<String?>(null), seen)
        lists.emit(named("UPC"))
        lists.emit(named("UPC"))
        lists.emit(named("NEW"))
        lists.emit(emptyList())
        assertEquals(listOf(null, "UPC", "NEW", null), seen)
    }

    @Test
    fun aKnownCodeIsThereAtOnce() = runTest(UnconfinedTestDispatcher()) {
        val seen = mutableListOf<String?>()
        backgroundScope.launch { observe.code(id, known = "UPC").collect { seen += it } }
        lists.emit(named("UPC"))
        assertEquals(listOf<String?>("UPC"), seen)
    }

    /** The app came back to the front: the code does not go away while the list is read again. */
    @Test
    fun collectedAgainItBeginsWithTheLastCode() = runTest(UnconfinedTestDispatcher()) {
        val code = observe.code(id)
        val first = backgroundScope.launch { code.collect {} }
        lists.emit(named("UPC"))
        first.cancel()
        val seen = mutableListOf<String?>()
        backgroundScope.launch { code.collect { seen += it } }
        assertEquals(listOf<String?>("UPC"), seen)
    }
}
