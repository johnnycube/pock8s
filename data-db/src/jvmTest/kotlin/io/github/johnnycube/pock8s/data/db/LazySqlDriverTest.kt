package io.github.johnnycube.pock8s.data.db

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals

class LazySqlDriverTest {
    @Test
    fun `the database opens on the first statement, not when adapters are built or flows collected`() = runTest {
        var opens = 0
        val driver = LazySqlDriver {
            opens++
            JvmDatabases.inMemory()
        }
        val repository = SqlClusterRepository(Pock8sDatabase(driver), EmptyCoroutineContext)
        val flow = repository.observeAll()
        assertEquals(0, opens)

        flow.test {
            assertEquals(emptyList(), awaitItem())
            assertEquals(1, opens)
            repository.save(Fixtures.cluster())
            assertEquals(listOf(Fixtures.cluster()), awaitItem())
        }
        assertEquals(1, opens)
    }
}
