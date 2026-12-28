package io.github.johnnycube.pock8s.app.database

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.cash.sqldelight.Query
import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createDynamicGraphFactory
import io.github.johnnycube.pock8s.app.AppGraph
import io.github.johnnycube.pock8s.data.db.DatabaseFiles
import io.github.johnnycube.pock8s.data.db.SqlLocalDatabase
import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReloadDescriptors.UserFiles
import io.github.johnnycube.pock8s.feature.shell.database.DatabaseTags
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import io.github.johnnycube.pock8s.ui.theme.ThemeVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

/**
 * Regression, through the real graph: the drivers open their file at the first statement, and the descriptor load at
 * the start of the process ran one before the unlock, so a database that cannot be read passed the gate as open and the
 * shell crashed after every unlock. Whatever comes first, the gate shows its screen and no shell.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class DatabaseOrderTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()

    init {
        // The app hides other apps' overlays over every activity of its process, this test's too.
        shadowOf(application).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createComposeRule()

    private val files = LazyFiles()
    private val graph: AppGraph = createDynamicGraphFactory<AppGraph.Factory>(TestDatabase(files)).create(application)

    @After
    fun stop() = graph.appScope.cancel()

    private fun startDescriptors() {
        graph.descriptorStartup.start()
        compose.waitUntil(WAIT) { graph.descriptorRuntime.catalog.value.entries.isNotEmpty() }
    }

    private fun gate() = compose.setContent {
        Pock8sTheme(ThemeVariant.DARK) {
            DatabaseGate(graph.localDatabase, graph.localDataReset, graph.descriptorStartup.loadedFor) {
                BasicText("shell", Modifier.testTag(SHELL))
            }
        }
    }

    private fun awaitTag(tag: String) = compose.waitUntil(WAIT) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun assertFailedWithoutShell() {
        assertIs<DatabaseState.Failed>(graph.localDatabase.state.value)
        compose.onNodeWithTag(DatabaseTags.RESET).assertExists()
        compose.onNodeWithTag(SHELL).assertDoesNotExist()
    }

    @Test
    fun `the descriptor load at start leaves the database to the gate, and follows its open`() {
        startDescriptors()
        gate()
        awaitTag(DatabaseTags.RESET)
        assertFailedWithoutShell()
        assertEquals(1, files.opens.get(), "the gate's try is the only one")
        assertEquals(UserFiles.NOT_YET, graph.reloadDescriptors.userFiles.value)

        files.readable = true
        compose.onNodeWithTag(DatabaseTags.TRY_AGAIN).performClick()
        awaitTag(SHELL)
        assertEquals(UserFiles.LOADED, graph.reloadDescriptors.userFiles.value, "the shell comes after the user's files")
        assertEquals(2, files.opens.get())
    }

    /** Through the graph: the catalog has the packs alone while the store is read. */
    @Test
    fun `no shell while the user's descriptors are read from the open database`() {
        files.readable = true
        val reading = CountDownLatch(1)
        val answer = CountDownLatch(1)
        files.onStatement = { sql ->
            if ("user_descriptor" in sql) {
                reading.countDown()
                answer.await(WAIT, TimeUnit.MILLISECONDS)
            }
        }
        try {
            startDescriptors()
            gate()
            compose.waitUntil(WAIT) { reading.count == 0L }
            compose.waitForIdle()
            assertEquals(DatabaseState.Open, graph.localDatabase.state.value)
            assertEquals(UserFiles.NOT_YET, graph.reloadDescriptors.userFiles.value)
            compose.onNodeWithTag(SHELL).assertDoesNotExist()
        } finally {
            answer.countDown()
        }
        awaitTag(SHELL)
        assertEquals(UserFiles.LOADED, graph.reloadDescriptors.userFiles.value)
    }

    @Test
    fun `a statement that runs before the gate does not make a database that cannot be read an open one`() {
        assertFalse(runBlocking { graph.reloadDescriptors() }, "the statement fails")
        gate()
        awaitTag(DatabaseTags.RESET)
        assertFailedWithoutShell()
    }

    @Test
    fun `a statement that runs after the gate failed does not make the next try succeed`() {
        gate()
        awaitTag(DatabaseTags.RESET)
        assertFalse(runBlocking { graph.reloadDescriptors() }, "the statement fails")

        val before = files.opens.get()
        compose.onNodeWithTag(DatabaseTags.TRY_AGAIN).performClick()
        compose.waitUntil(WAIT) { (graph.localDatabase.state.value as? DatabaseState.Failed)?.inARow == 2 || shellShown() }
        compose.waitForIdle()
        assertFailedWithoutShell()
        assertEquals(before + 1, files.opens.get())
    }

    private fun shellShown() = compose.onAllNodesWithTag(SHELL).fetchSemanticsNodes().isNotEmpty()

    /** The graph's database on [files] instead of SQLCipher and the Keystore, which a JVM does not have. */
    @BindingContainer
    class TestDatabase(private val files: DatabaseFiles) {
        @Provides
        @SingleIn(AppScope::class)
        fun provideLocalDatabase(): SqlLocalDatabase = SqlLocalDatabase(files, Dispatchers.IO)
    }

    /** Opens as Android's driver does: without touching the file, whose damage shows at the first statement. */
    private class LazyFiles : DatabaseFiles {
        val opens = AtomicInteger()

        @Volatile
        var readable = false

        @Volatile
        var onStatement: (String) -> Unit = {}

        override val replacedInThisProcess: Boolean = false

        override fun open(): SqlDriver {
            opens.incrementAndGet()
            return EmptyDriver { sql ->
                check(readable) { "file is not a database" }
                onStatement(sql)
            }
        }

        override fun moveAside() = Unit

        override fun listLost(): Boolean = false

        override fun forgetLoss() = Unit

        override fun mayPass(error: Throwable): Boolean = false

        override fun softwareKeysOnly(error: Throwable): Boolean = false
    }

    /** A database without a row; [read] runs before every statement. */
    private class EmptyDriver(private val read: (String) -> Unit) : SqlDriver {
        override fun <R> executeQuery(
            identifier: Int?,
            sql: String,
            mapper: (SqlCursor) -> QueryResult<R>,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<R> {
            read(sql)
            return mapper(NoRows)
        }

        override fun execute(
            identifier: Int?,
            sql: String,
            parameters: Int,
            binders: (SqlPreparedStatement.() -> Unit)?,
        ): QueryResult<Long> {
            read(sql)
            return QueryResult.Value(0L)
        }

        override fun newTransaction(): QueryResult<Transacter.Transaction> = error("no transaction in this test")

        override fun currentTransaction(): Transacter.Transaction? = null

        override fun addListener(vararg queryKeys: String, listener: Query.Listener) = Unit

        override fun removeListener(vararg queryKeys: String, listener: Query.Listener) = Unit

        override fun notifyListeners(vararg queryKeys: String) = Unit

        override fun close() = Unit
    }

    private object NoRows : SqlCursor {
        override fun next(): QueryResult<Boolean> = QueryResult.Value(false)

        override fun getString(index: Int): String? = null

        override fun getLong(index: Int): Long? = null

        override fun getBytes(index: Int): ByteArray? = null

        override fun getDouble(index: Int): Double? = null

        override fun getBoolean(index: Int): Boolean? = null
    }

    private companion object {
        const val SHELL = "shell"
        const val WAIT = 20_000L
    }
}
