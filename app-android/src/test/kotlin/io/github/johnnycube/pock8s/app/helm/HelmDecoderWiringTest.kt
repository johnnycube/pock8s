package io.github.johnnycube.pock8s.app.helm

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
 * The Helm decoder through the real graph (M7-5, A10 re-review): one for the app, so the release read and the values
 * reveal share it and its gate. A plain `Application`, so no Keystore is needed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class HelmDecoderWiringTest {
    private val graph: AppGraph = createGraphFactory<AppGraph.Factory>().create(ApplicationProvider.getApplicationContext<Application>())

    @Test
    fun `the app has one Helm decoder`() {
        assertSame(graph.helmDecoder, graph.helmDecoder)
    }
}
