package io.github.johnnycube.pock8s.app.palette

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import io.github.johnnycube.pock8s.app.AppGraph
import io.github.johnnycube.pock8s.domain.usecase.browse.ListTextChanges
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/**
 * The palette's `/text` reaches the list on screen only if both hold the same [ListTextChanges]: the graph must keep one
 * for the app. Saving through the palette would open the database, which needs the AndroidKeyStore that Robolectric
 * lacks, so the test reads the instance each use case holds. A plain `Application`, so nothing else starts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = Application::class)
class ListTextWiringTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()

    private fun Any.changes(): ListTextChanges =
        javaClass.getDeclaredField("changes").apply { isAccessible = true }.get(this) as ListTextChanges

    @Test
    fun `the palette and the list share one ListTextChanges`() {
        val graph = createGraphFactory<AppGraph.Factory>().create(application)

        val palette = graph.paletteUseCases.saveListText.changes()
        val list = graph.resourceListUseCases.observeListTextChanges.changes()

        assertSame(palette, list)
        assertSame(palette, graph.paletteUseCases.saveListText.changes(), "and the same for every palette")
        assertNotSame(palette, createGraphFactory<AppGraph.Factory>().create(application).paletteUseCases.saveListText.changes())
    }
}
