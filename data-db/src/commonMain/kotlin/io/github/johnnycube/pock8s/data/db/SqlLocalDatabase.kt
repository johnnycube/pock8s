package io.github.johnnycube.pock8s.data.db

import app.cash.sqldelight.db.SqlDriver
import io.github.johnnycube.pock8s.domain.model.DatabaseState
import io.github.johnnycube.pock8s.domain.port.LocalDatabase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** The files behind the database, its key and the note of a lost list, as the platform keeps them. Blocking. */
interface DatabaseFiles {
    /** Reads or makes the key and returns a driver. Throws, and then has deleted nothing that could still be read. */
    fun open(): SqlDriver

    /** Moves the database aside, in place of the one moved aside before, and forgets its key. Throws when either stays. */
    fun moveAside()

    /** Whether a list was lost with its key and the user not told yet. */
    fun listLost(): Boolean

    fun forgetLoss()

    /** Whether [open] moved a database aside for a lost key in this process. */
    val replacedInThisProcess: Boolean

    /** Whether [error], thrown by [open] or by the first statement, can be gone at the next try. */
    fun mayPass(error: Throwable): Boolean
}

/**
 * [LocalDatabase] on [files]. The adapters share [database], whose statements open it too, but only what follows an open
 * state reads it: a failure of the open becomes [DatabaseState.Failed] here and has the database screen, not the crash of a
 * statement behind a screen that has none (gap item 3d).
 */
class SqlLocalDatabase(private val files: DatabaseFiles, private val context: CoroutineContext) : LocalDatabase {
    private val driver = LazySqlDriver(files::open)
    val database: Pock8sDatabase = Pock8sDatabase(driver)

    private val mutex = Mutex()
    private val mutableState = MutableStateFlow<DatabaseState>(DatabaseState.Closed)
    private val mutableListLost = MutableStateFlow(false)

    override val state: StateFlow<DatabaseState> = mutableState.asStateFlow()
    override val listLost: StateFlow<Boolean> = mutableListLost.asStateFlow()
    override val replacedInThisProcess: Boolean get() = files.replacedInThisProcess

    override suspend fun open() = withContext(NonCancellable) {
        mutex.withLock {
            val before = mutableState.value
            if (before == DatabaseState.Open) return@withLock
            mutableState.value = DatabaseState.Opening
            mutableState.value = withContext(context) {
                // Throwable: a library that does not load is an Error, and ends on the same screen.
                try {
                    driver.open()
                    mutableListLost.value = quietly(false) { files.listLost() }
                    DatabaseState.Open
                } catch (e: Throwable) {
                    // The list may be gone already: after a lost key the new database can fail.
                    mutableListLost.value = quietly(false) { files.listLost() }
                    DatabaseState.Failed(files.mayPass(e), inARow = ((before as? DatabaseState.Failed)?.inARow ?: 0) + 1)
                }
            }
        }
    }

    override suspend fun acknowledgeLoss() = mutex.withLock {
        withContext(context) { quietly(Unit) { files.forgetLoss() } }
        // Should the note stay, the next start tells it once more.
        mutableListLost.value = false
    }

    override suspend fun moveAside() = withContext(NonCancellable) {
        mutex.withLock {
            // Should it throw, the next unlock opens what is there.
            mutableState.value = DatabaseState.Closed
            withContext(context) { driver.discard(files::moveAside) }
            mutableListLost.value = false
        }
    }

    private inline fun <T> quietly(fallback: T, block: () -> T): T = try {
        block()
    } catch (_: Exception) {
        fallback
    }
}
