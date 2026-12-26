package io.github.johnnycube.pock8s.ui.clipboard

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

@Suppress("DEPRECATION")
class CopyTextTest {
    private class RecordingClipboard : ClipboardManager {
        var copied: AnnotatedString? = null

        override fun getText(): AnnotatedString? = copied

        override fun setText(annotatedString: AnnotatedString) {
            copied = annotatedString
        }
    }

    /** Takes every text, but refuses one that begins with "too large". */
    private class RecordingCopier : TextCopier {
        val copies = mutableListOf<Pair<String, Boolean>>()

        override fun copy(text: String, sensitive: Boolean): Boolean {
            copies += text to sensitive
            return !text.startsWith("too large")
        }
    }

    @Test
    fun withoutACopierBothKindsGoToThePlatformClipboard() = runComposeUiTest(testTimeout = 5.minutes) {
        val clipboard = RecordingClipboard()
        setContent {
            CompositionLocalProvider(LocalClipboardManager provides clipboard) {
                val copy = rememberCopyText()
                val copySensitive = rememberCopySensitiveText()
                Column {
                    Button(onClick = { copy("kubectl auth can-i list pods -n shop") }) { Text("Copy") }
                    Button(onClick = { copySensitive("password: hunter2") }) { Text("Copy line") }
                }
            }
        }

        onNodeWithText("Copy").performClick()
        assertEquals("kubectl auth can-i list pods -n shop", clipboard.copied?.text)
        onNodeWithText("Copy line").performClick()
        assertEquals("password: hunter2", clipboard.copied?.text)
    }

    @Test
    fun withoutACopierTheCopyStillLosesTheControlCharacters() = runComposeUiTest(testTimeout = 5.minutes) {
        val clipboard = RecordingClipboard()
        setContent {
            CompositionLocalProvider(LocalClipboardManager provides clipboard) {
                val copySensitive = rememberCopySensitiveText()
                Button(onClick = { copySensitive("\u001B[31mERROR\u001B[0m payment declined\r\n") }) { Text("Copy line") }
            }
        }

        onNodeWithText("Copy line").performClick()
        assertEquals("[31mERROR[0m payment declined\n", clipboard.copied?.text)
    }

    /** A Secret's value never falls back to a plain copy; without the app's copier nothing is copied. */
    @Test
    fun withoutACopierASecretsValueIsNotCopiedAtAll() = runComposeUiTest(testTimeout = 5.minutes) {
        val clipboard = RecordingClipboard()
        var copied: Boolean? = null
        setContent {
            CompositionLocalProvider(LocalClipboardManager provides clipboard) {
                val copySecret = rememberCopySecret()
                Button(onClick = { copied = copySecret("FAKE-test-password") }) { Text("Copy") }
            }
        }

        onNodeWithText("Copy").performClick()
        assertEquals(false, copied)
        assertNull(clipboard.copied)
    }

    @Test
    fun theAppsCopierLearnsWhichCopiesMayHoldASecret() = runComposeUiTest(testTimeout = 5.minutes) {
        val clipboard = RecordingClipboard()
        val copier = RecordingCopier()
        setContent {
            CompositionLocalProvider(LocalClipboardManager provides clipboard, LocalTextCopier provides copier) {
                val copy = rememberCopyText()
                val copySensitive = rememberCopySensitiveText()
                Column {
                    Button(onClick = { copy("web-7d4b9") }) { Text("Copy name") }
                    Button(onClick = { copySensitive("password: hunter2") }) { Text("Copy line") }
                }
            }
        }

        onNodeWithText("Copy name").performClick()
        onNodeWithText("Copy line").performClick()

        assertEquals(listOf("web-7d4b9" to false, "password: hunter2" to true), copier.copies)
        assertNull(clipboard.copied, "with a copier nothing bypasses it")
    }

    @Test
    fun aCopyThatWasRefusedIsAnsweredAndToldToTheShell() = runComposeUiTest(testTimeout = 5.minutes) {
        var refused = 0
        val answers = mutableListOf<Boolean>()
        setContent {
            CompositionLocalProvider(LocalTextCopier provides RecordingCopier(), LocalCopyRefused provides { refused++ }) {
                val copy = rememberCopyText()
                val copySensitive = rememberCopySensitiveText()
                Button(
                    onClick = {
                        answers += copy("web-7d4b9")
                        answers += copy("too large: a command")
                        answers += copySensitive("too large: a YAML")
                    },
                ) { Text("Copy") }
            }
        }

        onNodeWithText("Copy").performClick()

        assertEquals(listOf(true, false, false), answers)
        assertEquals(2, refused)
    }
}
