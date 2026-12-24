package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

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

    /** Review finding H1: Android's driver opens its file at the first statement, so only that one tells whether it opens. */
    @Test
    fun `a driver whose first statement throws is not kept, whoever asks first`() {
        var readable = false
        val made = mutableListOf<UnreadableDriver>()
        val driver = LazySqlDriver { if (readable) JvmDatabases.inMemory() else UnreadableDriver().also(made::add) }
        val descriptors = Pock8sDatabase(driver).userDescriptorQueries

        assertFailsWith<IOException> { descriptors.selectAll().executeAsList() }
        assertFailsWith<IOException> { driver.open() }
        assertFailsWith<IOException> { descriptors.selectAll().executeAsList() }
        assertEquals(3, made.size, "each try opens anew")
        assertTrue(made.all { it.closed }, "and leaves nothing open")

        readable = true
        driver.open()
        assertEquals(emptyList(), descriptors.selectAll().executeAsList())
        assertEquals(3, made.size)
    }

    private class UnreadableDriver(real: SqlDriver = JvmDatabases.inMemory()) : SqlDriver by real {
        var closed = false

        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> = throw IOException("file is not a database")

        override fun close() {
            closed = true
        }
    }
}
