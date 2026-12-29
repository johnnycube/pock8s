package io.github.johnnycube.pock8s.app

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Insets
import android.os.Build
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Environment
import io.github.johnnycube.pock8s.feature.shell.CredentialKind
import io.github.johnnycube.pock8s.feature.shell.OpenClusterChoice
import io.github.johnnycube.pock8s.feature.shell.OpenClusterOverlay
import io.github.johnnycube.pock8s.feature.shell.OpenClusterPrompt
import io.github.johnnycube.pock8s.feature.shell.OpenClusterTags
import io.github.johnnycube.pock8s.ui.context.ClusterBadge
import io.github.johnnycube.pock8s.ui.layout.LayoutClass
import io.github.johnnycube.pock8s.ui.theme.Pock8sTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The question of another app on a tablet whose taskbar stays, with the bar in the insets Android gives the window: the
 * question's own padding read those, which a desktop window has none of. A pixel is a dp here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], qualifiers = "w1280dp-h800dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DialogAboveTaskbarTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun question(choices: Int): OpenClusterPrompt = OpenClusterPrompt.Chooser(
        servers = listOf("https://lab.example.com:6443"),
        clusters = (1..choices).map { number ->
            val badge = ClusterBadge(ClusterId("lab-$number"), "L$number", "lab-$number", Environment.LAB, readOnly = false)
            OpenClusterChoice(badge, "https://lab.example.com:6443", CredentialKind.TOKEN)
        },
        closesWork = false,
    )

    private fun ask(choices: Int) = compose.setContent {
        Pock8sTheme { OpenClusterOverlay(question(choices), LayoutClass.EXPANDED, onIntent = {}) }
    }

    /** Android tells the window its insets again and again, so the bar is put into them each time. */
    private fun bar(height: Int) {
        compose.runOnUiThread {
            compose.activity.enableEdgeToEdge()
            compose.activity.window.decorView.run {
                setOnApplyWindowInsetsListener { view, insets ->
                    val bar = Insets.of(0, 0, 0, height)
                    view.onApplyWindowInsets(WindowInsets.Builder(insets).setInsets(WindowInsets.Type.navigationBars(), bar).build())
                }
                requestApplyInsets()
            }
        }
        compose.waitForIdle()
    }

    /** Where the buttons end. */
    private fun buttons(): Int = compose.onNodeWithTag(OpenClusterTags.STAY).assertIsDisplayed().fetchSemanticsNode()
        .run { positionInRoot.y + size.height }.toInt()

    /** How far the question's ground goes on below its buttons. */
    private fun strip(): Int {
        val below = buttons() + 2
        val drawn = Bitmap.createBitmap(1280, 800, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { compose.activity.window.decorView.draw(Canvas(drawn)) }
        val ground = drawn.getPixel(640, below)
        return (below until 800).takeWhile { drawn.getPixel(640, it) == ground }.size
    }

    @Test
    fun `a short question has no blank strip under its buttons`() {
        ask(choices = 1)
        bar(0)
        val without = strip()
        assertTrue(without in 1..20, "the question ends $without below its buttons")
        bar(TASKBAR)
        assertEquals(without, strip())
    }

    /** It is as high as it may be, so this one shows that the bar is in the insets. */
    @Test
    fun `the buttons of a long question stand above the taskbar`() {
        ask(choices = 20)
        bar(0)
        assertTrue(buttons() > 800 - TASKBAR, "without a bar they end at ${buttons()}")
        bar(TASKBAR)
        assertTrue(buttons() <= 800 - TASKBAR, "they end at ${buttons()}")
    }

    private companion object {
        const val TASKBAR = 56
    }
}
