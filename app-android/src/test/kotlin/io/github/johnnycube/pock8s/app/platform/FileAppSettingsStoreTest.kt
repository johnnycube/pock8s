package io.github.johnnycube.pock8s.app.platform

import io.github.johnnycube.pock8s.domain.model.AppSettings
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RowSize
import io.github.johnnycube.pock8s.domain.model.ThemeChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

class FileAppSettingsStoreTest {
    private val dir = createTempDirectory("app-settings").toFile()
    private val file = File(dir, "settings/app.properties")

    private fun store() = FileAppSettingsStore(file, Dispatchers.Unconfined)

    @Test
    fun `a new install has the defaults and writes nothing`() {
        assertEquals(AppSettings(ThemeChoice.SYSTEM, LockTimeout.SECONDS_60), store().settings.value)
        assertFalse(file.exists())
    }

    @Test
    fun `the settings survive the process`() = runTest {
        val first = store()
        first.setTheme(ThemeChoice.TRUE_BLACK)
        first.setLockTimeout(LockTimeout.IMMEDIATELY)
        assertEquals(AppSettings(ThemeChoice.TRUE_BLACK, LockTimeout.IMMEDIATELY), first.settings.value, "applied at once")

        // A new process reads the file again, before anything else runs.
        val restarted = store()
        assertEquals(AppSettings(ThemeChoice.TRUE_BLACK, LockTimeout.IMMEDIATELY), restarted.settings.value)
        restarted.setTheme(ThemeChoice.LIGHT)
        assertEquals(AppSettings(ThemeChoice.LIGHT, LockTimeout.IMMEDIATELY), store().settings.value, "one setting keeps the other")
    }

    @Test
    fun `large rows survive a restart and the other settings keep them`() = runTest {
        store().setRowSize(RowSize.LARGE)
        assertEquals(RowSize.LARGE, store().settings.value.rowSize)
        store().setTheme(ThemeChoice.LIGHT)
        assertEquals(AppSettings(theme = ThemeChoice.LIGHT, rowSize = RowSize.LARGE), store().settings.value)
    }

    /** As the versions before this setting wrote it, or a damaged one: the size of a row protects nothing. */
    @Test
    fun `a file without a known row size reads as compact and keeps its lock`() {
        file.parentFile.mkdirs()
        for (line in listOf("", "rowSize=HUGE\n")) {
            file.writeText("theme=LIGHT\nlockTimeout=MINUTES_5\n$line")
            assertEquals(AppSettings(ThemeChoice.LIGHT, LockTimeout.MINUTES_5, RowSize.COMPACT), store().settings.value)
        }
    }

    @Test
    fun `every choice round-trips`() = runTest {
        for (theme in ThemeChoice.entries) {
            for (timeout in LockTimeout.entries) {
                store().apply {
                    setTheme(theme)
                    setLockTimeout(timeout)
                }
                assertEquals(AppSettings(theme, timeout), store().settings.value)
            }
        }
    }

    /**
     * A file that exists but names no timeout the app knows, from damage or a later version, fails closed to
     * Immediately. Only a missing file, a new install, means the default 60 seconds. An unknown theme is harmless and
     * reads as System.
     */
    @Test
    fun `an unknown timeout locks immediately`() {
        file.parentFile.mkdirs()
        file.writeText("theme=SEPIA\nlockTimeout=NEVER\n")
        assertEquals(AppSettings(ThemeChoice.SYSTEM, LockTimeout.IMMEDIATELY), store().settings.value)
    }

    @Test
    fun `a file without a timeout locks immediately`() {
        file.parentFile.mkdirs()
        file.writeText("theme=LIGHT\n")
        assertEquals(AppSettings(ThemeChoice.LIGHT, LockTimeout.IMMEDIATELY), store().settings.value)
        file.writeText("")
        assertEquals(AppSettings(ThemeChoice.SYSTEM, LockTimeout.IMMEDIATELY), store().settings.value, "an empty file")
        file.writeText("\u0000garbage")
        assertEquals(AppSettings(ThemeChoice.SYSTEM, LockTimeout.IMMEDIATELY), store().settings.value, "garbage")
    }

    @Test
    fun `a file that cannot be read locks immediately`() {
        file.parentFile.mkdirs()
        file.writeText("theme=LIGHT\nlockTimeout=MINUTES_5\n")
        file.setReadable(false)
        try {
            assertEquals(AppSettings(ThemeChoice.SYSTEM, LockTimeout.IMMEDIATELY), store().settings.value)
        } finally {
            file.setReadable(true)
        }
    }

    @Test
    fun `a write replaces the file in one step and leaves no temporary file`() = runTest {
        store().setLockTimeout(LockTimeout.MINUTES_5)
        assertEquals(listOf("app.properties"), file.parentFile.list()!!.toList())
    }

    /** A write that fails changes nothing and says so instead of throwing into the screen's scope. */
    @Test
    fun `a write that fails leaves the settings and the file as they were`() = runTest {
        val store = store()
        assertEquals(Outcome.Success(Unit), store.setLockTimeout(LockTimeout.SECONDS_30))
        val before = file.readText()
        file.parentFile.setWritable(false)
        try {
            assertIs<Outcome.Failure>(store.setLockTimeout(LockTimeout.MINUTES_5))
            assertIs<Outcome.Failure>(store.setTheme(ThemeChoice.LIGHT))
            assertEquals(AppSettings(ThemeChoice.SYSTEM, LockTimeout.SECONDS_30), store.settings.value, "nothing published")
            assertEquals(before, file.readText())
        } finally {
            file.parentFile.setWritable(true)
        }
        assertEquals(AppSettings(ThemeChoice.SYSTEM, LockTimeout.SECONDS_30), store().settings.value)
    }
}
