package io.github.johnnycube.pock8s.app.clusters

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.Result
import com.google.zxing.ResultMetadataType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import io.github.johnnycube.pock8s.feature.clusters.PickFailure
import io.github.johnnycube.pock8s.feature.clusters.PickResult
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Base64
import java.util.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The scanner's decoder on frames rendered here, as poctos's `QrDecodeTest` renders them: ZXing's own encoder draws a
 * kubeconfig-shaped text at level L, as `qrencode` does by default, into a luminance plane of the analysis size, its
 * edges area-sampled and blurred by a pixel as a camera's optics would. The texts have the sizes of kubeconfigs with
 * an embedded CA and a client certificate and key (EC keys; an RSA kubeconfig does not fit one code), with random
 * blobs instead of keys: no key is generated or committed.
 *
 * The phone is the proof (step S7); these frames are synthetic, and which fill reads depends on how the modules fall
 * on the pixel grid. The test shows why the scanner asks for 1920x1080, what it reads there, and holds the decoder's
 * bounds and its zeroing.
 */
class QrDecodeTest {
    @Test
    fun `a kubeconfig with a client certificate needs a code of version 32 to 40`() {
        assertEquals(32, version(kubeconfigOf(1900)))
        assertEquals(35, version(kubeconfigOf(2300)))
        assertEquals(37, version(kubeconfigOf(2500)))
        assertEquals(40, version(kubeconfigOf(QR_MAX_BYTES)))
    }

    @Test
    fun `the analysis size reads kubeconfigs of 2,3 and 2,5 KB`() {
        for (bytes in listOf(2300, 2500)) {
            val text = kubeconfigOf(bytes)
            val decoded = QrFrameDecoder().decode(frame(text, 1920, 1080, fill = 0.8), 1920, 1920, 1080)
            assertEquals(text, assertIs<QrDecoded.Text>(decoded, "$bytes bytes at 1920x1080").text)
        }
    }

    /** The largest code, version 40, has 185 modules with its quiet zone: it reads when it fills 90 % of the short side. */
    @Test
    fun `the largest code reads when it fills most of the frame`() {
        val text = kubeconfigOf(QR_MAX_BYTES)
        val decoded = QrFrameDecoder().decode(frame(text, 1920, 1080, fill = 0.9), 1920, 1920, 1080)
        assertEquals(text, assertIs<QrDecoded.Text>(decoded, "not read at 90 %").text)
    }

    /** CameraX's default analysis size, which pock8s's scanner used before: under 3 pixels a module, too few. */
    @Test
    fun `the default 640x480 reads none of them`() {
        for (bytes in listOf(2300, 2500, QR_MAX_BYTES)) {
            assertNull(QrFrameDecoder().decode(frame(kubeconfigOf(bytes), 640, 480, fill = 0.9), 640, 640, 480), "$bytes bytes")
        }
    }

    @Test
    fun `rows with padding are read without it`() {
        val text = kubeconfigOf(2300)
        val decoded = QrFrameDecoder().decode(frame(text, 1920, 1080, rowStride = 2048, fill = 0.8), 2048, 1920, 1080)
        assertEquals(text, assertIs<QrDecoded.Text>(decoded).text)
    }

    @Test
    fun `the copy of the frame is zeroed after a decode and after a frame without a code`() {
        val decoder = QrFrameDecoder()
        assertIs<QrDecoded.Text>(decoder.decode(frame(kubeconfigOf(2300), 1920, 1080, fill = 0.8), 1920, 1920, 1080))
        assertEquals(1920 * 1080, decoder.luminance.size)
        assertTrue(decoder.luminance.all { it == 0.toByte() }, "the frame stayed in memory")
        val grey = ByteBuffer.wrap(ByteArray(1280 * 720) { 0x7f })
        assertNull(decoder.decode(grey, 1280, 1280, 720))
        assertTrue(decoder.luminance.all { it == 0.toByte() })
    }

    /** ZXing hands back the code's raw codewords and its byte segments: each a copy of the kubeconfig, zeroed. */
    @Test
    fun `the byte copies a result carries are zeroed`() {
        val raw = "kind: Config".encodeToByteArray()
        val segment = "kind: Config".encodeToByteArray()
        val result = Result("kind: Config", raw, null, BarcodeFormat.QR_CODE).apply {
            putMetadata(ResultMetadataType.BYTE_SEGMENTS, listOf(segment))
        }
        QrFrameDecoder.wipe(result)
        assertTrue(raw.all { it == 0.toByte() })
        assertTrue(segment.all { it == 0.toByte() })
    }

    /** The decoder calls the wipe: what ZXing handed back, and its picture of the frame, are zero when decode returns. */
    @Test
    fun `the result's byte copies and the binarised frame are zeroed by the decoder`() {
        val reader = CapturingReader()
        val decoded = QrFrameDecoder(reader).decode(frame(kubeconfigOf(2300), 1920, 1080, fill = 0.8), 1920, 1920, 1080)
        assertIs<QrDecoded.Text>(decoded)
        val result = assertNotNull(reader.result)
        assertTrue(assertNotNull(result.rawBytes).all { it == 0.toByte() }, "the raw codewords stayed")
        val segments = result.resultMetadata[ResultMetadataType.BYTE_SEGMENTS] as List<*>
        assertTrue(segments.isNotEmpty())
        segments.forEach { segment -> assertTrue((segment as ByteArray).all { it == 0.toByte() }, "a byte segment stayed") }
        assertBlank(assertNotNull(reader.bitmap).blackMatrix)
    }

    @Test
    fun `the binarised frame is cleared after a frame without a code too`() {
        val reader = CapturingReader()
        val noise = ByteBuffer.wrap(ByteArray(1280 * 720) { (it * 31 % 256).toByte() })
        assertNull(QrFrameDecoder(reader).decode(noise, 1280, 1280, 720))
        assertBlank(assertNotNull(reader.bitmap).blackMatrix)
    }

    /** The zeroing must not break the next frames (the review's probe): one decoder, different and equal codes. */
    @Test
    fun `one decoder reads a series of frames`() {
        val decoder = QrFrameDecoder()
        val texts = listOf("apiVersion: v1\nkind: Config\n# a", "apiVersion: v1\nkind: Config\n# b", "apiVersion: v1\nkind: Config\n# b")
        for (text in texts) {
            assertEquals(text, assertIs<QrDecoded.Text>(decoder.decode(frame(text, 1920, 1080, fill = 0.6), 1920, 1920, 1080), text).text)
        }
        assertNull(decoder.decode(ByteBuffer.wrap(ByteArray(1920 * 1080) { 0x7f }), 1920, 1920, 1080))
        assertIs<QrDecoded.Text>(decoder.decode(frame(texts[0], 1920, 1080, fill = 0.6), 1920, 1920, 1080))
    }

    /** ZXing's own reader, keeping what it was given and what it returned, for the tests of the zeroing. */
    private class CapturingReader : (BinaryBitmap) -> Result {
        private val zxing = QrFrameDecoder.zxing()
        var bitmap: BinaryBitmap? = null
        var result: Result? = null

        override fun invoke(image: BinaryBitmap): Result {
            bitmap = image
            return zxing(image).also { result = it }
        }
    }

    private fun assertBlank(matrix: BitMatrix) {
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) assertFalse(matrix[x, y], "the binarised frame stayed at $x,$y")
        }
    }

    /**
     * Counted as the encoder counts, without an encoded copy (as poctos counts). A lone surrogate, which no decoded code
     * holds, counts as the three bytes of a replacement character, more than the JVM's encoder writes for it ('?'), so
     * the count never lets a text through that the encoder would refuse.
     */
    @Test
    fun `the size in UTF-8 is counted as an encoder counts it`() {
        listOf("", "apiVersion: v1", "ä", "€", "😀", "aä€😀z".repeat(50)).forEach { text ->
            assertEquals(text.encodeToByteArray().size, QrFrameDecoder.utf8Size(text), text)
        }
        assertEquals(5, QrFrameDecoder.utf8Size("a\uD800b"))
        assertEquals(3, QrFrameDecoder.utf8Size("\uDC00"))
    }

    /** A frame whose rows do not fit is refused with an exception that carries no text. */
    @Test
    fun `a frame of a wrong geometry is refused without a message`() {
        val refused = assertFailsWith<IllegalArgumentException> { QrFrameDecoder().decode(ByteBuffer.wrap(ByteArray(100)), 5, 10, 10) }
        assertNull(refused.message)
    }

    @Test
    fun `a plane shorter than its rows is no frame`() {
        assertNull(QrFrameDecoder().decode(ByteBuffer.wrap(ByteArray(100)), 1280, 1280, 720))
    }

    /** One plain-text code, as in poctos. A code of a series is refused as too large whatever it holds. */
    @Test
    fun `a code of a series is refused as too large`() {
        val part = Result("apiVersion: v1", null, null, BarcodeFormat.QR_CODE).apply {
            putMetadata(ResultMetadataType.STRUCTURED_APPEND_SEQUENCE, 0x03)
            putMetadata(ResultMetadataType.STRUCTURED_APPEND_PARITY, 0x2a)
        }
        assertEquals(QrDecoded.PartOfSeries, QrFrameDecoder.classify(part))
        assertEquals(PickResult.Failed(PickFailure.SCAN_TOO_LARGE), kubeconfigFromScan(QrDecoded.PartOfSeries))
    }

    /** Digits fit 7,089 to a code; a kubeconfig in one code is at most 2,953 bytes, so more is not a kubeconfig. */
    @Test
    fun `more than a single code of a kubeconfig can hold is not a kubeconfig`() {
        val digits = "7".repeat(QR_MAX_BYTES + 1)
        assertEquals(QrDecoded.Oversized, QrFrameDecoder().decode(frame(digits, 1920, 1080, fill = 0.9), 1920, 1920, 1080))
        assertIs<QrDecoded.Text>(QrFrameDecoder.classify(Result("7".repeat(QR_MAX_BYTES), null, null, BarcodeFormat.QR_CODE)))
        // Multi-byte characters count as their UTF-8 bytes.
        val wide = Result("ä".repeat(QR_MAX_BYTES / 2 + 1), null, null, BarcodeFormat.QR_CODE)
        assertEquals(QrDecoded.Oversized, QrFrameDecoder.classify(wide))
        assertEquals(PickResult.Failed(PickFailure.SCAN_NOT_KUBECONFIG), kubeconfigFromScan(QrDecoded.Oversized))
    }

    /** A scanned text follows the rules of a paste; what breaks them is not a kubeconfig, and is never quoted. */
    @Test
    fun `scanned text follows the rules of a paste`() {
        val picked = assertIs<PickResult.Picked>(kubeconfigFromScan(QrDecoded.Text("apiVersion: v1\n")))
        assertEquals("apiVersion: v1\n", picked.content.reveal())
        assertEquals(PickResult.Failed(PickFailure.SCAN_NOT_KUBECONFIG), kubeconfigFromScan(QrDecoded.Text("\u001f\u008b\u0008binary")))
    }

    @Test
    fun `the decoded text never shows in a log line`() {
        assertEquals("Text(14 chars)", QrDecoded.Text("apiVersion: v1").toString())
    }

    /** A kubeconfig is ASCII: one byte segment without an ECI header, as `qrencode` writes it. */
    private fun version(text: String): Int = Encoder.encode(text, ErrorCorrectionLevel.L).version.versionNumber

    /** A frame of [width]x[height] with the code of [text] in its middle, [fill] of the short side, on a light ground. */
    private fun frame(text: String, width: Int, height: Int, rowStride: Int = width, fill: Double): ByteBuffer {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L,
            EncodeHintType.MARGIN to 4,
        )
        val modules = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
        val side = (minOf(width, height) * fill).toInt()
        val scale = side.toDouble() / modules.width
        val left = (width - side) / 2
        val top = (height - side) / 2
        val sharp = FloatArray(width * height) { GROUND }
        for (y in 0 until side) {
            for (x in 0 until side) {
                // Area sampling: a pixel across a module edge is grey, as on a sensor.
                var dark = 0
                for (sy in 0 until SUB) {
                    for (sx in 0 until SUB) {
                        val mx = ((x + (sx + 0.5) / SUB) / scale).toInt().coerceAtMost(modules.width - 1)
                        val my = ((y + (sy + 0.5) / SUB) / scale).toInt().coerceAtMost(modules.height - 1)
                        if (modules[mx, my]) dark++
                    }
                }
                sharp[(top + y) * width + left + x] = WHITE + (BLACK - WHITE) * dark / (SUB * SUB).toFloat()
            }
        }
        val plane = ByteArray(rowStride * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                // A one-pixel box blur for the lens and the focus.
                var sum = 0f
                var count = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val nx = x + dx
                        val ny = y + dy
                        if (nx in 0 until width && ny in 0 until height) {
                            sum += sharp[ny * width + nx]
                            count++
                        }
                    }
                }
                plane[y * rowStride + x] = (sum / count).toInt().toByte()
            }
        }
        return ByteBuffer.wrap(plane, 0, rowStride * (height - 1) + width)
    }

    private companion object {
        const val SUB = 3
        const val GROUND = 200f
        const val WHITE = 225f
        const val BLACK = 35f

        /**
         * A kubeconfig of exactly [bytes] bytes, shaped as `kubectl` writes one with one cluster, context and user, with
         * random blobs for the CA, the client certificate and the key. `java.util.Random`, so the frames are the same
         * as those of the measurements in the step's notes.
         */
        fun kubeconfigOf(bytes: Int): String {
            val random = Random(bytes.toLong())
            fun blob(length: Int): String {
                val raw = ByteArray(length).also(random::nextBytes)
                return Base64.getEncoder().encodeToString(raw).substring(0, length)
            }
            val head = "apiVersion: v1\nkind: Config\nclusters:\n- cluster:\n    certificate-authority-data: "
            val middle = "\n    server: https://192.168.10.10:6443\n  name: lab\ncontexts:\n- context:\n    cluster: lab\n" +
                "    user: admin\n  name: admin@lab\ncurrent-context: admin@lab\nusers:\n- name: admin\n  user:\n" +
                "    client-certificate-data: "
            val keyField = "\n    client-key-data: "
            val tail = "\n"
            val crt = blob(760)
            val key = blob(300)
            val ca = blob(bytes - head.length - middle.length - keyField.length - tail.length - crt.length - key.length)
            return (head + ca + middle + crt + keyField + key + tail).also { check(it.encodeToByteArray().size == bytes) }
        }
    }
}
