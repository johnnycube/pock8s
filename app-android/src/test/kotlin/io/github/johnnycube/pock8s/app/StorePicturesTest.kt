package io.github.johnnycube.pock8s.app

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Build
import android.os.Looper
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createDynamicGraphFactory
import io.github.johnnycube.pock8s.data.db.DatabaseFiles
import io.github.johnnycube.pock8s.data.db.Pock8sDatabase
import io.github.johnnycube.pock8s.data.db.SqlLocalDatabase
import io.github.johnnycube.pock8s.data.vault.AuthResult
import io.github.johnnycube.pock8s.data.vault.KeySecurityLevel
import io.github.johnnycube.pock8s.data.vault.UserAuthenticator
import io.github.johnnycube.pock8s.data.vault.WrappingKey
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.feature.shell.ShellTags
import io.github.johnnycube.pock8s.ui.context.DemoTags
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.toJavaDuration

/**
 * The pictures of the store listing in `fastlane`: the whole app on its own demo cluster, at a fixed time, in the sizes the
 * stores ask for. Each run compares them with the ones there, as the screenshot tests do with theirs, and leaves a picture that
 * differs in `build/store-pictures`. With `POCK8S_RECORD_STORE_PICTURES=1` it writes them to `fastlane` instead, and a person looks
 * at each before it is committed (branding/README.md, "Screenshots of a store listing").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.BAKLAVA], application = PicturedApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StorePicturesTest {
    init {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val time get() = (compose.activity.application as PicturedApplication).time

    // 432 dp by 768 dp at 2.5 pixels each: 1080 by 1920.
    @Test
    @Config(qualifiers = "w432dp-h768dp-port-notnight-400dpi")
    fun phone() {
        openDemo()
        openDeployment("api")
        scrollDetailTo("Usage")
        watch(WATCHED)
        drawPhone(3)

        openKind("Pod")
        await(hasText("CrashLoopBackOff", substring = true))
        drawPhone(1)
        openPod(HEALTHY_POD)
        openLog()
        drawPhone(4)

        openKind("Deployment.apps")
        openEveryNamespace()
        drawPhone(2)
        openWriteWindow()
        askToScale("api", from = "2", to = "3")
        drawPhone(5)
        back()

        openKind("Pod")
        openPod(HEALTHY_POD)
        openShell()
        drawPhone(6)
        back()
        back()

        tap("context-namespace")
        tap("picker-helm")
        tap("helm-row:shop/shop")
        tap("helm-tab:HISTORY")
        await(hasTestTag("helm-revision:1"))
        drawPhone(7)
    }

    @Test
    @Config(qualifiers = "w432dp-h768dp-port-night-400dpi")
    fun phoneInTheDark() {
        openDemo()
        openKind("Pod")
        openPod(FAILING_POD)
        press(hasText("Overview"))
        scrollDetailTo("Usage")
        watch(WATCHED)
        drawPhone(8)
    }

    // 1280 dp by 720 dp at 2 pixels each: 2560 by 1440.
    @Test
    @Config(qualifiers = "w1280dp-h720dp-land-notnight-320dpi")
    fun tablet() {
        openDemo()
        openKind("Pod")
        openPod(FAILING_POD)
        press(hasText("Overview"))
        scrollDetailTo("Usage")
        watch(WATCHED)
        drawTablet(1)
        back()
        awaitNo(hasTestTag("detail"))

        openPod(HEALTHY_POD)
        openLog()
        drawTablet(2)
        back()
        back()
        awaitNo(hasTestTag("detail"))

        openKind("Deployment.apps")
        openWriteWindow()
        openDeployment("web")
        scrollDetailTo("Usage")
        watch(WATCHED)
        askToScale("web", from = "3", to = "5")
        drawTablet(3)
        back()
        back()
        awaitNo(hasTestTag("detail"))

        tap("context-namespace")
        tap("picker-helm")
        tap("helm-row:shop/shop")
        tap("helm-tab:HISTORY")
        press(hasText("Diff with previous"))
        await(hasContentDescription("CONCURRENCY", substring = true))
        drawTablet(4)
    }

    /** Lets [duration] pass on the detail that is open, which reads the usage again at each step and draws it. */
    private fun watch(duration: Duration) {
        repeat((duration / MetricsLimits.POLL_INTERVAL).toInt()) { before ->
            time.advanceBy(MetricsLimits.POLL_INTERVAL)
            shadowOf(Looper.getMainLooper()).idleFor(MetricsLimits.POLL_INTERVAL.toJavaDuration())
            await(hasContentDescription("last ${before + 2} reads", substring = true))
        }
    }

    private fun openDeployment(name: String) {
        press(hasText(name), SemanticsActions.OnLongClick)
        press(hasText("Details"))
    }

    /** The app starts unlocked and without a cluster; the demo opens with the Deployments of its shop. */
    private fun openDemo() {
        tap(DemoTags.TRY)
        await(hasText("worker"))
        compose.onNodeWithTag(ShellTags.DEMO_BAND).assertIsDisplayed()
    }

    private fun openEveryNamespace() {
        tap("context-namespace")
        press(hasText("All namespaces"))
        await(hasText("cluster-dns"))
    }

    private fun openWriteWindow() {
        tap("context-cluster")
        tap("picker-write-window")
        awaitNo(hasTestTag("picker-write-window"))
        await(hasContentDescription("write window open", substring = true))
    }

    private fun openKind(kind: String) {
        tap("context-kind")
        compose.onNodeWithTag("picker-search").performTextReplacement(kind.substringBefore('.'))
        tap("picker-row-ALL-$kind")
    }

    /** A pod of more than one container opens with them. */
    private fun openPod(name: String) {
        press(hasText(name))
        await(hasTestTag("container:api"))
    }

    /** As far as the container wrote until the fixed time. The follow has the next line 4 seconds after it opened: then it is opened again. */
    private fun openLog() {
        val newest = time.now().toString()
        repeat(ATTEMPTS) {
            tap("container:api")
            await(hasText(newest, substring = true))
            val lines = compose.onNodeWithTag("log-list").onChildren().fetchSemanticsNodes()
            val last = lines.maxBy { it.positionInRoot.y }
            if (hasText(newest, substring = true).matches(last)) return
            back()
        }
        error("The log went on in each of $ATTEMPTS attempts")
    }

    private fun openShell() {
        press(hasContentDescription("Shell in api", substring = true))
        await(hasTestTag("typed-confirmation"))
        compose.onNode(hasSetTextAction()).performTextReplacement("api")
        settle()
        press(hasText("Open shell in $HEALTHY_POD"))
        await(hasTestTag("terminal-input"))
        for (command in listOf("whoami", "ls", "date", "df", "ps", "colors")) {
            compose.onNodeWithTag("terminal-input").performTextReplacement(command)
            compose.onNodeWithTag("terminal-input").performKeyInput { pressKey(Key.Enter) }
            settle()
        }
        await(hasText("red green bold"))
    }

    private fun askToScale(name: String, from: String, to: String) {
        press(hasText(name), SemanticsActions.OnLongClick)
        press(hasText("Scale"))
        compose.onNode(hasSetTextAction() and hasText(from)).performTextReplacement(to)
        settle()
        press(hasText("Next"))
        await(hasText("Runs $to replicas instead of $from."))
        // The button to hold. The name is asked for instead when the cluster's settings could not be read in time.
        await(hasContentDescription("Scale to $to"))
    }

    /** The detail begins with its actions; what the object is stands below them. */
    private fun scrollDetailTo(heading: String) {
        await(hasText("Every action asks first", substring = true))
        val detail = compose.onNodeWithTag("detail-overview").performScrollToNode(hasText(heading))
        settle()
        val from = detail.fetchSemanticsNode().positionInRoot.y
        val to = compose.onAllNodesWithText(heading)[0].fetchSemanticsNode().positionInRoot.y
        detail.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, to - from - ABOVE_A_HEADING) }
        settle()
    }

    private fun settle() {
        // In steps, so that what other threads read arrives before a timeout on this one runs out.
        repeat(20) {
            compose.waitForIdle()
            shadowOf(Looper.getMainLooper()).idleFor(50.milliseconds.toJavaDuration())
            Thread.sleep(10)
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    private fun await(what: SemanticsMatcher) = awaitThat("There is no node: ${what.description}") { isThere(what) }

    private fun awaitNo(what: SemanticsMatcher) = awaitThat("There is still a node: ${what.description}") { !isThere(what) }

    private fun isThere(what: SemanticsMatcher) = compose.onAllNodes(what).fetchSemanticsNodes().isNotEmpty()

    /** The app reads its demo on other threads, as it reads a cluster. */
    private fun awaitThat(problem: String, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis = 20_000) {
                shadowOf(Looper.getMainLooper()).idleFor(100.milliseconds.toJavaDuration())
                condition()
            }
        } catch (e: ComposeTimeoutException) {
            throw AssertionError("$problem\n${compose.onAllNodes(isRoot()).printToString(maxDepth = 100)}", e)
        }
        settle()
    }

    private fun tap(tag: String) = press(hasTestTag(tag))

    private fun press(what: SemanticsMatcher, action: SemanticsPropertyKey<AccessibilityAction<() -> Boolean>> = SemanticsActions.OnClick) {
        // A field with the same text in it takes a click too.
        val button = what and hasClickAction() and !hasSetTextAction()
        await(button)
        compose.onAllNodes(button)[0].performSemanticsAction(action)
        settle()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private fun drawPhone(number: Int) = draw("phoneScreenshots/$number.png", 1080, 1920)

    private fun drawTablet(number: Int) = draw("tenInchScreenshots/$number.png", 2560, 1440)

    private fun draw(name: String, width: Int, height: Int) {
        val view = compose.activity.window.decorView
        assertEquals(width to height, view.width to view.height)
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        // Google Play takes screenshots without transparency only.
        picture.setHasAlpha(false)
        compose.runOnUiThread { view.draw(Canvas(picture)) }
        val listed = File("../fastlane/metadata/android/en-US/images/$name")
        val drawn = File("build/store-pictures/$name")
        if (System.getenv("POCK8S_RECORD_STORE_PICTURES") == "1") return picture.writeTo(listed)
        drawn.delete()
        val before = BitmapFactory.decodeFile(listed.path)
        val problem = when {
            before == null -> "is missing"
            before.width != width || before.height != height -> "is ${before.width} x ${before.height}"
            else -> before.changedPixels(picture).takeIf { it > width * height * CHANGE_THRESHOLD }?.let { "differs in $it pixels" }
        } ?: return
        picture.writeTo(drawn)
        throw AssertionError("$listed $problem, see ${drawn.absolutePath}. Record it if it should (branding/README.md).")
    }

    private fun Bitmap.changedPixels(other: Bitmap): Int {
        val ours = pixels()
        val theirs = other.pixels()
        return ours.indices.count { at -> CHANNELS.any { abs((ours[at] shr it and 0xFF) - (theirs[at] shr it and 0xFF)) > 2 } }
    }

    private fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

    private fun Bitmap.writeTo(file: File) {
        file.parentFile!!.mkdirs()
        file.outputStream().use { assertTrue(compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    // The tags in quotes above are internal to their modules.
    private companion object {
        /**
         * Long enough for a line in the charts of usage, too short for the failing container to start once more. At its end the
         * api logs a line that names the time, which [openLog] looks for.
         */
        val WATCHED = 3.minutes + 20.seconds

        const val HEALTHY_POD = "api-7f6d5c9b84-x2k4q"
        const val FAILING_POD = "api-7f6d5c9b84-9mz7t"
        const val ATTEMPTS = 10
        const val ABOVE_A_HEADING = 40f

        /** As much as a golden of the screenshot tests lets differ. */
        const val CHANGE_THRESHOLD = 0.002

        /** Where red, green and blue stand in a pixel. */
        val CHANNELS = intArrayOf(16, 8, 0)
    }
}

/** The app with a fixed time, and with a JVM's database and key in place of SQLCipher and the Keystore. Everything else is the app's own. */
class PicturedApplication : Pock8sApplication() {
    val time = TestTime()
    override val graph: AppGraph by lazy { createDynamicGraphFactory<AppGraph.Factory>(OnTheJvm(this, time)).create(this) }
}

@BindingContainer
class OnTheJvm(private val application: Application, private val time: TestTime) {
    @Provides
    @SingleIn(AppScope::class)
    fun provideClock(): Clock = time

    @Provides
    @SingleIn(AppScope::class)
    fun provideTimeSource(): TimeSource.WithComparableMarks = time

    @Provides
    @SingleIn(AppScope::class)
    fun provideLocalDatabase(): SqlLocalDatabase = SqlLocalDatabase(PlainFiles(application), Dispatchers.Unconfined)

    @Provides
    @SingleIn(AppScope::class)
    fun provideVaultKey(): WrappingKey = PlainKey()

    @Provides
    @SingleIn(AppScope::class)
    fun provideUserAuthenticator(): UserAuthenticator = UserAuthenticator { _, cipher -> AuthResult.Authenticated(cipher) }

    private class PlainFiles(private val application: Application) : DatabaseFiles {
        override val replacedInThisProcess: Boolean = false

        override fun open(): SqlDriver = AndroidSqliteDriver(Pock8sDatabase.Schema, application, name = null)

        override fun moveAside() = Unit

        override fun listLost(): Boolean = false

        override fun forgetLoss() = Unit

        override fun mayPass(error: Throwable): Boolean = false

        override fun softwareKeysOnly(error: Throwable): Boolean = false
    }

    private class PlainKey : WrappingKey {
        private val key = SecretKeySpec(ByteArray(32) { 1 }, "AES")

        override fun createCipher(): Cipher = encryptCipher()

        override fun encryptCipher(): Cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }

        override fun decryptCipher(iv: ByteArray): Cipher =
            Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv)) }

        override fun securityLevel(): KeySecurityLevel = KeySecurityLevel.STRONGBOX

        override fun delete() = Unit
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
