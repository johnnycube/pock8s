package io.github.johnnycube.pock8s.app.platform

import io.github.johnnycube.pock8s.domain.model.AppSettings
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RowSize
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import io.github.johnnycube.pock8s.domain.port.AppSettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import kotlin.coroutines.CoroutineContext

/**
 * The app's settings in a small properties file in `noBackupFilesDir` (never backed up, see `Storage`).
 *
 * Not in the database: the lock screen is the first frame of every process and is drawn in the chosen theme, and the
 * lock reads its timeout when the app leaves the screen. Both need the value at once, before the SQLCipher database,
 * whose key the Keystore unwraps first, has been opened. The file is read once, when the store is created. A write
 * replaces the file in one step (written beside it, then moved over it), so a process that dies mid-write leaves the
 * old file or the new one, and only then changes [settings]: the app never runs on a value the next process would not
 * see. A write that fails changes nothing and is reported, not thrown. No value is a secret.
 *
 * No file means a new install and the defaults. A file that exists but cannot be read or names no timeout the app
 * knows fails closed to Immediately: a damaged file can never switch the lock off or lengthen it. An unknown theme
 * reads as System, and an unknown or missing size of rows as Compact.
 */
class FileAppSettingsStore(private val file: File, private val ioContext: CoroutineContext) : AppSettingsStore {
    private val state = MutableStateFlow(read())
    private val writes = Mutex()

    override val settings: StateFlow<AppSettings> = state.asStateFlow()

    override suspend fun setTheme(theme: ThemeChoice): Outcome<Unit> = write { it.copy(theme = theme) }

    override suspend fun setLockTimeout(timeout: LockTimeout): Outcome<Unit> = write { it.copy(lockTimeout = timeout) }

    override suspend fun setRowSize(size: RowSize): Outcome<Unit> = write { it.copy(rowSize = size) }

    private suspend fun write(change: (AppSettings) -> AppSettings): Outcome<Unit> =
        // One write at a time, so an older value never lands after a newer one.
        writes.withLock {
            val next = change(state.value)
            try {
                withContext(ioContext) { store(next) }
            } catch (_: IOException) {
                return@withLock Outcome.Failure(KubeFailure.Unexpected(NOT_WRITTEN))
            } catch (_: SecurityException) {
                return@withLock Outcome.Failure(KubeFailure.Unexpected(NOT_WRITTEN))
            }
            state.value = next
            Outcome.Success(Unit)
        }

    /**
     * Read on the thread that creates the store, the main thread at process start: the file is a few dozen bytes, and
     * the lock screen's first frame and the lock need the values before anything else, so waiting for them elsewhere
     * would only delay that frame.
     */
    private fun read(): AppSettings {
        if (!file.exists()) return AppSettings()
        val properties = Properties()
        try {
            file.inputStream().use { properties.load(it) }
        } catch (_: IOException) {
            return AppSettings(lockTimeout = LockTimeout.IMMEDIATELY)
        } catch (_: IllegalArgumentException) {
            return AppSettings(lockTimeout = LockTimeout.IMMEDIATELY)
        }
        return AppSettings(
            theme = properties.getProperty(KEY_THEME).let { name -> ThemeChoice.entries.firstOrNull { it.name == name } }
                ?: ThemeChoice.DEFAULT,
            // A file that names no timeout the app knows fails closed: it was damaged or written by something else.
            lockTimeout = properties.getProperty(KEY_LOCK_TIMEOUT).let { name -> LockTimeout.entries.firstOrNull { it.name == name } }
                ?: LockTimeout.IMMEDIATELY,
            rowSize = properties.getProperty(KEY_ROW_SIZE).let { name -> RowSize.entries.firstOrNull { it.name == name } }
                ?: RowSize.DEFAULT,
        )
    }

    private fun store(settings: AppSettings) {
        val dir = file.parentFile
        dir.mkdirs()
        val temporary = File(dir, "${file.name}.new")
        try {
            FileOutputStream(temporary).use { out ->
                val lines = listOf(
                    KEY_THEME to settings.theme.name,
                    KEY_LOCK_TIMEOUT to settings.lockTimeout.name,
                    KEY_ROW_SIZE to settings.rowSize.name,
                )
                out.write(lines.joinToString("") { (key, value) -> "$key=$value\n" }.toByteArray())
                // On disk before the rename, so a crash right after it cannot leave an empty file under the real name.
                out.fd.sync()
            }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            temporary.delete()
            throw e
        }
    }

    private companion object {
        const val KEY_THEME = "theme"
        const val KEY_LOCK_TIMEOUT = "lockTimeout"
        const val KEY_ROW_SIZE = "rowSize"

        /** No path and no exception text: neither helps the user, and paths stay out of the screen. */
        const val NOT_WRITTEN = "The settings could not be saved on this device"
    }
}
