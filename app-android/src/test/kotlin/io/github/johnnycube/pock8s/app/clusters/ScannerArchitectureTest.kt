package io.github.johnnycube.pock8s.app.clusters

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The camera frame is never stored, and nothing scanned or picked leaves memory. No source of the scanner's package
 * (the scanner, its decoder and the import's pickers, beside the login link and the open-cluster entry) and no line of
 * the shared document reader may name a way to keep a picture or a text: no capture or video use case, no media
 * store, no file, stream or cache, no intent data, extra or clip data, no saved instance state, no bundle value, no
 * bitmap, no clipboard, no network, no print or log, no toast or notification, and no exception that carries a value.
 * A change that needs one of them needs its own spec section first.
 *
 * The list is poctos's `ScannerArchitectureTest`'s, with the forms its review found missing: `appendBytes` and
 * `appendText`, and the Kotlin property forms of an intent's data and clip data (`.data =`, `clipData`).
 */
class ScannerArchitectureTest {
    @Test
    fun `the scanner's package names no way to keep a frame or a text`() {
        val sources = SOURCE_DIR.listFiles { file -> file.extension == "kt" }.orEmpty().toList() + READER
        val names = sources.map { it.name }
        assertTrue(
            names.containsAll(listOf("QrScanActivity.kt", "QrDecoding.kt", "AndroidKubeconfigPickers.kt", "DocumentReader.kt")),
            "scanned $names",
        )
        val found = sources.flatMap { file ->
            val code = file.readLines().filterNot { line -> line.trimStart().let { it.startsWith("*") || it.startsWith("/") } }
            code.flatMap { line -> forbiddenIn(line) }.distinct().map { "${file.name}: $it" }
        }
        assertEquals(emptyList(), found)
    }

    /** An exception that carries a value: an exception's message reaches logs and crash reports. */
    @Test
    fun `an exception without a value is allowed`() {
        val refusal = "override fun loadClass(name: String?, resolve: Boolean): Class<*> = throw ClassNotFoundException()"
        assertEquals(emptyList(), forbiddenIn(refusal))
        assertEquals(emptyList(), forbiddenIn("} catch (_: SecurityException) {"))
        assertEquals(emptyList(), forbiddenIn("fun onError(code: Int) = Unit"))
    }

    @Test
    fun `the scan sees the plants of the reviews`() {
        listOf(
            "java.io.File(cacheDir, \"frame\").writeBytes(data)",
            "File(filesDir, \"scan\").appendBytes(data)",
            "file.appendText(text)",
            "startActivity(Intent().setData(uri))",
            "val intent = Intent(this, Other::class.java).apply { data = uri }",
            "intent.data = Uri.parse(text)",
            "intent.clipData = ClipData.newPlainText(\"k\", text)",
            "intent.setClipData(clip)",
            "intent.putExtra(\"k\", text)",
            "intent.replaceExtras(bundle)",
            "bundle.putCharSequence(\"t\", text)",
            "outState.putByteArray(\"f\", frame)",
            "clipboard.setPrimaryClip(clip)",
            "getSystemService(ClipboardManager::class.java)",
            "java.net.Socket(host, 443)",
            "URL(\"https://example.com\").openConnection()",
            "print(text)",
            "System.err.println(text)",
            "Log.d(\"scan\", text)",
            "java.nio.file.Files.write(path, data)",
            "image.toBitmap().compress(format, 100, out)",
            "contentResolver.openOutputStream(uri)?.write(bytes)",
            "val out: OutputStream = stream",
            "Toast.makeText(this, text, Toast.LENGTH_LONG).show()",
            "NotificationCompat.Builder(this, channel).setContentText(text)",
            "notificationManager.notify(1, Notification.Builder(this, channel).build())",
            "contentResolver.openFileDescriptor(uri, \"w\")",
            "contentResolver.insert(uri, ContentValues().apply { put(\"t\", text) })",
            "throw IllegalStateException(text)",
            "throw IllegalArgumentException(\"bad: \$text\")",
            "throw Throwable(decoded.text)",
            "error(text)",
            "throw AssertionError(text)",
        ).forEach { plant -> assertTrue(forbiddenIn(plant).isNotEmpty(), plant) }
    }

    private fun forbiddenIn(line: String): List<String> =
        FORBIDDEN.filter { it in line } +
            FORBIDDEN_ANY_CASE.filter { line.contains(it, ignoreCase = true) } +
            FORBIDDEN_PATTERNS.filter { it.containsMatchIn(line) }.map { it.pattern }

    private companion object {
        /** The module directory is the working directory of its unit tests. */
        val SOURCE_DIR = File("src/main/kotlin/io/github/johnnycube/pock8s/app/clusters")

        /** The one read of a picked document, shared with the manifest's Open file. */
        val READER = File("src/main/kotlin/io/github/johnnycube/pock8s/app/platform/DocumentReader.kt")

        val FORBIDDEN = listOf(
            // Pictures and media.
            "ImageCapture", "VideoCapture", "Recorder", "MediaStore", "android.graphics", "Bitmap.", "toBitmap", "compress(",
            // Files and streams out.
            "FileOutputStream", "openFileOutput", "writeBytes", "writeText", "appendBytes", "appendText",
            "Files.", "cacheDir", "filesDir", "RandomAccessFile",
            // Intents: data, extras and clip data, in the Java and the Kotlin property forms.
            "putExtra", "replaceExtras", "setData", ".data =", "data = ", "clipData", "ClipData",
            // Saved state and bundles.
            "onSaveInstanceState", "putString", "putCharSequence", "putSerializable", "putParcelable", "putByteArray", "putCharArray",
            // The clipboard.
            "ClipboardManager", "setPrimaryClip",
            // The network.
            "java.net", "okhttp", "Socket(", "URL(", "HttpURLConnection",
            // Print and log.
            "android.util.Log", "Log.", "print(", "println", "System.", "printStackTrace",
            // Shown or kept outside the app's window: toasts, notifications, the media store's and providers' writes.
            "Toast", "Notification", "openFileDescriptor", "ContentValues",
        )

        /** Any spelling: `OutputStream`, `openOutputStream`, `outputStream`. */
        val FORBIDDEN_ANY_CASE = listOf("outputstream")

        /** An exception or error built with a value, which would carry it into a log or a crash report. */
        val FORBIDDEN_PATTERNS = listOf(
            Regex("""\b[A-Z]\w*(Exception|Error)\(\s*[^)\s]"""),
            Regex("""\bThrowable\(\s*[^)\s]"""),
            Regex("""(?<![\w.])error\("""),
        )
    }
}
