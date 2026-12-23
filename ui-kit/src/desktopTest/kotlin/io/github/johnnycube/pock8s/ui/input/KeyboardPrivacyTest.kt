package io.github.johnnycube.pock8s.ui.input

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The editor's fields reach the platform's keyboard request through the provided [KeyboardPrivacy], and only there. */
class KeyboardPrivacyTest {
    @Test
    fun withoutAPlatformTheContentIsDrawnAsItIs() = runDesktopComposeUiTest {
        setContent { PrivateKeyboard { Text("field") } }
        onNodeWithText("field").assertExists()
    }

    @Test
    fun theProvidedPrivacyWrapsTheContent() = runDesktopComposeUiTest {
        val asked = mutableListOf<Boolean>()
        val platform = object : KeyboardPrivacy {
            @Composable
            override fun Private(keysOnly: Boolean, content: @Composable () -> Unit) {
                asked += keysOnly
                content()
            }
        }
        setContent {
            CompositionLocalProvider(LocalKeyboardPrivacy provides platform) {
                PrivateKeyboard { Text("field") }
                PrivateKeyboard(keysOnly = true) { Text("command") }
            }
        }
        onNodeWithText("field").assertExists()
        onNodeWithText("command").assertExists()
        assertEquals(listOf(false, true), asked, "a plain field asks for words, a field of keys for keys")
    }
}
