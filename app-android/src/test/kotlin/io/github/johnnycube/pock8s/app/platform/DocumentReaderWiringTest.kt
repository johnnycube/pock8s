package io.github.johnnycube.pock8s.app.platform

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import io.github.johnnycube.pock8s.app.AppGraph
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertSame

/**
 * Through the real graph: the import's file picker and the manifest's Open file read through one [DocumentReader], so
 * its cap of reads at once is the app's (U1 review: a reader per picker let four hanging reads hold IO threads).
 * `TextFilePickerTest` shows the shared cap itself. A plain `Application`, so no Keystore is needed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class DocumentReaderWiringTest {
    private val graph: AppGraph = createGraphFactory<AppGraph.Factory>().create(ApplicationProvider.getApplicationContext<Application>())

    @Test
    fun `both pickers share the app's one reader`() {
        assertSame(graph.kubeconfigPickers.reader, graph.textFilePicker.reader)
    }
}
