package io.github.johnnycube.pock8s.ui.theme

import androidx.compose.material3.Text
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.ui.failure.failureText
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The strings of `composeResources` are not Android string resources: Compose's resource plugin turns only `\n`, `\t`,
 * `\\` and `\uXXXX` into what they stand for and leaves every other backslash in the text. `Android\'s settings`, written
 * as an Android `strings.xml` wants it, showed on the lock screen with its backslash. An apostrophe needs no escape
 * there, so any other backslash in those files is a mistake. The scan reads the strings of ui-kit and every feature
 * module, the only modules with `composeResources` (the app's own `res` folders are Android resources, where `\'` is
 * right); ui-kit's build file declares those files as inputs of this test.
 */
class ComposeStringEscapesTest {
    private val root: File = File(System.getProperty(ROOT_PROPERTY) ?: error("$ROOT_PROPERTY is not set; run the test through Gradle"))

    @Test
    fun noComposeStringHoldsABackslashThePluginDoesNotRead() {
        val files = root.listFiles { file -> file.isDirectory && (file.name == "ui-kit" || file.name.startsWith("feature-")) }
            .orEmpty()
            .flatMap { module ->
                File(module, "src").walk().filter { it.isFile && it.extension == "xml" && "composeResources" in it.path }.toList()
            }
            .sortedBy { it.path }
        assertTrue(files.size >= MIN_FILES, "found only ${files.size} string files under $root: the scan lost its way")
        val wrong = files.flatMap { file ->
            file.readLines().withIndex().flatMap { (index, line) ->
                UNREAD_ESCAPE.findAll(line).map { "${file.relativeTo(root).invariantSeparatorsPath}:${index + 1}: ${it.value}" }
            }
        }
        assertEquals(emptyList(), wrong, "Compose resources keep these backslashes in the text; write the character itself")
    }

    @Test
    fun theScanFindsTheEscapeThatShowedOnTheLockScreen() {
        assertTrue(UNREAD_ESCAPE.containsMatchIn("""in Android\'s settings"""))
        assertTrue(UNREAD_ESCAPE.containsMatchIn("""say \"yes\""""))
        listOf("""line\nbreak""", """a\ttab""", """a \\ backslash""", """\u00A0""", "Android's").forEach {
            assertFalse(UNREAD_ESCAPE.containsMatchIn(it), it)
        }
    }

    /** The text as the app draws it, through the plugin's conversion: no backslash before the apostrophe. */
    @Test
    fun theScreenLockTextShowsItsApostrophe() = runComposeUiTest(testTimeout = 5.minutes) {
        setContent { Text(failureText(KubeFailure.NoScreenLock)) }
        onNodeWithText("Set a PIN, a pattern or a password in Android's settings", substring = true).assertExists()
    }

    private companion object {
        const val ROOT_PROPERTY = "pock8s.rootDir"
        const val MIN_FILES = 10

        /** A backslash that does not start `\n`, `\t`, `\\` or `\uXXXX`, or a lone one at the end of a line. */
        val UNREAD_ESCAPE = Regex("""(?<!\\)(?:\\\\)*\\(?![nt\\]|u[0-9a-fA-F]{4})""")
    }
}
