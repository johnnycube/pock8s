package io.github.johnnycube.pock8s.app.settings

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import io.github.johnnycube.pock8s.app.AppGraph
import io.github.johnnycube.pock8s.app.platform.Storage
import io.github.johnnycube.pock8s.domain.model.LockTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Review L3: the stored timeout reaches the app lock through the real graph, from the file of a previous process. A
 * plain `Application`, so the graph is created after the file is written. (A change in this process goes through the
 * security log, whose database needs the AndroidKeyStore that Robolectric lacks; `AppLockTimeoutTest` covers a change
 * between two trips to the background.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class LockTimeoutWiringTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()

    private fun graph(): AppGraph = createGraphFactory<AppGraph.Factory>().create(application)

    @Test
    fun `every stored timeout reaches the lock of the next process`() {
        for (timeout in LockTimeout.entries) {
            Storage.appSettingsFile(application).apply {
                parentFile!!.mkdirs()
                writeText("theme=SYSTEM\nlockTimeout=${timeout.name}\n")
            }
            assertEquals(timeout.duration, graph().appLock.backgroundTimeout, timeout.name)
        }
    }

    @Test
    fun `without a stored choice the lock waits 60 seconds`() {
        Storage.appSettingsFile(application).delete()
        assertEquals(60.seconds, graph().appLock.backgroundTimeout)
    }
}
