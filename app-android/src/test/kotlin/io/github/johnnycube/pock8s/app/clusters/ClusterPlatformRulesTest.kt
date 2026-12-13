package io.github.johnnycube.pock8s.app.clusters

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import io.github.johnnycube.pock8s.feature.clusters.KubeconfigLimits
import io.github.johnnycube.pock8s.feature.clusters.PickFailure
import io.github.johnnycube.pock8s.feature.clusters.PickResult
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.nio.CharBuffer
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The platform halves of the add flow: what the login tab may open, when the login may go on after the tab, what a
 * picked file may contain, and what a refused camera means.
 */
class ClusterPlatformRulesTest {
    @Test
    fun `the login tab opens https pages and loopback http only`() {
        assertTrue(isAllowedLoginPage("https", "login.example.com"))
        assertTrue(isAllowedLoginPage("HTTPS", "login.example.com"))
        assertTrue(isAllowedLoginPage("http", "127.0.0.1"))
        assertTrue(isAllowedLoginPage("http", "localhost"))
        assertFalse(isAllowedLoginPage("http", "login.example.com"))
        assertFalse(isAllowedLoginPage("https", null))
        assertFalse(isAllowedLoginPage("javascript", null))
        assertFalse(isAllowedLoginPage("intent", "login.example.com"))
        assertFalse(isAllowedLoginPage("file", ""))
        assertFalse(isAllowedLoginPage(null, "login.example.com"))
    }

    @Test
    fun `the login waits until the app is started again`() = runTest {
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.currentState = Lifecycle.State.CREATED
        val back = async { awaitStarted(owner.lifecycle) }
        runCurrent()
        assertFalse(back.isCompleted, "Behind the Custom Tab the app is only created")
        owner.registry.currentState = Lifecycle.State.STARTED
        runCurrent()
        assertTrue(back.isCompleted)
    }

    @Test
    fun `a UTF-8 kubeconfig file is picked as a secret`() {
        val text = "apiVersion: v1\nkind: Config\n# Grüße\n"
        val picked = assertIs<PickResult.Picked>(kubeconfigFromBytes(text.toByteArray()))
        assertEquals(text, picked.content.reveal())
        assertFalse(picked.toString().contains("apiVersion"))
    }

    @Test
    fun `binary data and malformed UTF-8 are not a kubeconfig`() {
        assertEquals(PickResult.Failed(PickFailure.NOT_TEXT), kubeconfigFromBytes(byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0x00)))
        assertEquals(PickResult.Failed(PickFailure.NOT_TEXT), kubeconfigFromBytes(byteArrayOf(0x61, 0xc3.toByte(), 0x28)))
    }

    @Test
    fun `files and scans over the limit are refused`() {
        assertEquals(PickResult.Failed(PickFailure.TOO_LARGE), kubeconfigFromBytes(ByteArray(MAX_BYTES + 1) { 'a'.code.toByte() }))
        assertEquals(PickResult.Failed(PickFailure.TOO_LARGE), kubeconfigFromText("a".repeat(KubeconfigLimits.MAX_CHARS + 1)))
        assertIs<PickResult.Picked>(kubeconfigFromText("a".repeat(KubeconfigLimits.MAX_CHARS)))
    }

    /** Whatever the decoding gives, the bytes it was handed are zeroed: a kubeconfig, a refusal, an oversized file. */
    @Test
    fun `the bytes of a file are zeroed once decoded`() {
        val text = "apiVersion: v1\nkind: Config\nusers:\n- user:\n    token: c2VjcmV0LXRva2Vu\n".toByteArray()
        val binary = byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0x00)
        val malformed = byteArrayOf(0x61, 0xc3.toByte(), 0x28)
        val control = "token: c2VjcmV0\u0000".toByteArray()
        val oversized = ByteArray(MAX_BYTES + 1) { 'a'.code.toByte() }
        listOf(text, binary, malformed, control, oversized).forEach { bytes ->
            kubeconfigFromBytes(bytes)
            assertTrue(bytes.all { it == 0.toByte() }, "bytes of ${bytes.size} left after decoding")
        }
    }

    /**
     * The characters decoded are zeroed whatever the decoding gave, held here as the very buffer. A malformed byte after
     * the token leaves the token in the characters decoded so far (the reviews of S5b and P1: `strictUtf8` decoded with a
     * decoder that threw, and zeroed nothing).
     */
    @Test
    fun `the characters decoded from a file are zeroed`() {
        val token = "token: c2VjcmV0LXRva2VuLWZvci1hLWNsdXN0ZXI=\n"
        val cases = listOf(
            token.toByteArray() to true,
            token.toByteArray() + byteArrayOf(0xc3.toByte(), 0x28) to false,
            token.toByteArray() + byteArrayOf(0x00) to false,
        )
        cases.forEach { (bytes, text) ->
            val chars = CharBuffer.allocate(bytes.size)
            val result = kubeconfigFromBytes(bytes, chars)
            assertEquals(text, result is PickResult.Picked, "result of ${bytes.size} bytes")
            assertTrue(chars.array().all { it == Char(0) }, "the characters of ${bytes.size} bytes kept the token")
        }
    }

    /** Android reports no "don't ask again": the rationale seen once, then gone, means it no longer asks. */
    @Test
    fun `the camera answer tells a refusal for good from one Android asks again`() {
        assertEquals(CameraAnswer.GRANTED, cameraAnswer(granted = true, rationale = false, deniedBefore = true))
        assertEquals(CameraAnswer.DENIED, cameraAnswer(granted = false, rationale = true, deniedBefore = false))
        assertEquals(CameraAnswer.DENIED, cameraAnswer(granted = false, rationale = true, deniedBefore = true))
        assertEquals(CameraAnswer.DENIED_FOR_GOOD, cameraAnswer(granted = false, rationale = false, deniedBefore = true))
        assertEquals(CameraAnswer.DISMISSED, cameraAnswer(granted = false, rationale = false, deniedBefore = false))
    }
}
