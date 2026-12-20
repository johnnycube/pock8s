package io.github.johnnycube.pock8s.app.clusters

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The camera frame is never stored, and nothing scanned or picked leaves memory. No source of the scanner's package
 * (the scanner, its decoder and the import's pickers, beside the login link and the open-cluster entry), the shared
 * document reader and the manifest's file picker may name a way to keep a picture or a text: no capture or video use
 * case, no media store, no file, writer, stream or cache, no app directory, no intent data, type, component, extra or
 * clip data, no saved instance state, no bundle value, no bitmap, no clipboard, no network, no print or log, no toast or
 * notification, and no exception or check that carries a value. A change that needs one of them needs its own spec
 * section first.
 *
 * poctos's `ScannerArchitectureTest` (its step P1), with its wider patterns and narrowed words: a lazy message of `check`,
 * `require`, `checkNotNull`, `requireNotNull` or `assert`, after the call or inside it; `TODO`; `kotlin.error(`; a bare
 * `Exception(` or `Error(`; a space before the parenthesis; writers and print streams; every app directory; an intent with
 * an action, a URI or another intent; `bundleOf`; a provider's `call`; the log by reflection or by `java.util.logging`.
 * Each file is read whole, without its comments, so a call split over lines is seen as one, and so is code after a block
 * comment. Unlike poctos's first copy, a line that starts with `*` is code unless a comment is open: a spread argument
 * (`*arrayOf(Log.d(...))`) hid the rest of its line from that copy (P1 re-review). And an intent's type, component and
 * selector, in the Kotlin property form and the Java setter, count as its data (P1 re-review).
 *
 * The stripper knows no string literal. A plain string ends on its line, and a line that starts with one is no comment,
 * but a raw string spans lines, and one of its lines that starts with a comment's opening hid the code after it (U1
 * review). So raw strings are refused in these files outright: none of them needs one. The U1 review also added the
 * platform's own file calls (`android.system.Os`), an intent parsed from text (`Intent.parseUri`), a constructor reference
 * to an exception (`::IllegalStateException`, which takes its message where it is called), a cancellation with a cause
 * or message, loading a class or a method by name, and SQLite.
 *
 * Level with poctos's copy since the P2 review: a component by name (`ComponentName`, `setClass`, `setClassName`; the one
 * allowed is the open-cluster entry's `Intent.makeMainActivity(ComponentName(this, MainActivity::class.java))` exactly,
 * with any whitespace inside its parentheses, and its import without an alias; every other `ComponentName`, the same
 * call held in a value included, is refused; `setClassLoader` is the bundle's), a field by name (`getField(`) and the
 * lists of a class's methods and fields (`getMethods`, `getFields`, `.methods`, `.fields`, `.declaredMethods`,
 * `.declaredFields`). And the gaps the P2 review named: the event log (`EventLog`), a process (`exec(`,
 * `ProcessBuilder`), lines written to a path (`writeLines`, `appendLines`), an intent's category or chooser
 * (`addCategory`, `createChooser`), an exception's message by override (`override val message`, `localizedMessage`,
 * `getMessage`), a stack trace built by hand (`StackTraceElement`), and every call word (`forName`, `getMethod`,
 * `getField`, `Socket`, `URL`, `exec`, `getDir` in any case) with any whitespace before its parenthesis, a line break
 * included.
 *
 * The F1 review closed what still slipped through: an import under another name (`import … as`, any import), a
 * backtick anywhere (a name in backticks is a word the scan does not know), a block comment that does not start its line
 * (it could stand between a word and its parenthesis; only the pickers' MIME type string for any type is allowed to
 * hold a comment's opening), a constructor by reflection (`getConstructor`, `getDeclaredConstructor`, `newInstance(`,
 * `.constructors`, `.declaredConstructors`) and TLS sockets (`javax.net`). From poctos's review of the same round: an
 * anonymous exception (`object : …Exception`, `Error`, `Throwable`), a message override with more modifiers (`override
 * final val message`), a trace section or heap dump (`Trace.`, `dumpHprof`), `MethodHandles`, a web view or a download
 * (`WebView`, `loadUrl`, `DownloadManager`), the recent apps' description (`TaskDescription`), a provider's insert
 * (`.insert(`, `bulkInsert`, `contentValuesOf`) and a thread's name (`Thread(`, `setName`, `currentThread`).
 * From the re-review: a `toString` of its own, except the two exact overrides that print a size (`ALLOWED_SPANS`), a
 * thread's name by property (`.name =`) or by `thread(name = …)`, and a provider's `.update(`.
 *
 * Examples of what is left to review: an exception class of the code's own (`throw Oops(text)`), an alias of a
 * forbidden name by `typealias` (`typealias L = Log`), a lazy message held in a value before the check (`val m = { text
 * }; check(ok, m)`), a member reference to a call word (`Class::forName`, `Runtime::exec`), and Kotlin's own reflection
 * (`::class.members`), which the app does not ship.
 */
class ScannerArchitectureTest {
    @Test
    fun `the scanner's package names no way to keep a frame or a text`() {
        val sources = SOURCE_DIR.listFiles { file -> file.extension == "kt" }.orEmpty().toList() + READER + TEXT_PICKER
        val names = sources.map { it.name }
        assertTrue(
            names.containsAll(
                listOf(
                    "QrScanActivity.kt",
                    "QrDecoding.kt",
                    "AndroidKubeconfigPickers.kt",
                    "DocumentReader.kt",
                    "AndroidTextFilePicker.kt",
                ),
            ),
            "scanned $names",
        )
        val found = sources.flatMap { file -> forbiddenIn(codeOf(file.readText())).map { "${file.name}: $it" } }
        assertEquals(emptyList(), found)
    }

    /**
     * An exception that carries no value is allowed, and so is a lambda after a call that is no check, and the false hits
     * poctos's P1 review named that could be narrowed without opening a way out. A constant message
     * (`IOException("closed")`) stays forbidden: the scan is the only guard, a constant becomes a template in one edit, and
     * the code needs none.
     */
    @Test
    fun `an exception without a value is allowed`() {
        listOf(
            "override fun loadClass(name: String?, resolve: Boolean): Class<*> = throw ClassNotFoundException()",
            "} catch (_: SecurityException) {",
            "fun onError(code: Int) = Unit",
            "if (width <= 0) throw IllegalArgumentException()",
            "check(ready)\nif (done) {\n    finish()\n}",
            "requireNotNull(host)\nlaunch {\n}",
            // The false hits poctos's review named, narrowed where that opens nothing.
            "val f = fingerprint(cert)",
            "val t = decompress(bytes)",
            "val data = plane.buffer",
            "val action = intent.action",
            "if (data == null) return",
            "intent?.takeIf { it.action == Intent.ACTION_VIEW }",
            "val selector = analysisResolution()",
            "val t = System.nanoTime()",
            "val now = System.currentTimeMillis()",
            "ActionLog.record()",
            // The scanner's own intent and the login link's way back: a component and nothing else.
            "launcher.launch(Intent(application, QrScanActivity::class.java))",
            "startActivity(\n    Intent(this, MainActivity::class.java)\n        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),\n)",
            "/** A KDoc line that names Log.d(text). */",
            "/**\n * A KDoc block that names Toast.makeText(text)\n * and System.out.\n */",
            "    // A comment that names Toast and System.out.",
            // A product of two numbers at the start of a line is code, and harmless.
            "val size = width\n    * height",
            // The open-cluster entry's class loader declares the one loadClass, which loads nothing; a plain cancel.
            "override fun loadClass(name: String?, resolve: Boolean): Class<*> = throw ClassNotFoundException()",
            "pendingScan?.cancel()",
            // The pickers' MIME type, the one string with a comment's opening in it.
            "launcher.launch(arrayOf(\"*/*\"))",
            // The two overrides of toString that print a size and hide what the value holds.
            "override fun toString(): String = \"Text(\${text.length} chars)\"",
            "override fun toString(): String = \"Bytes(\${bytes.size})\"",
            // The open-cluster entry's way back, the launcher's own intent for MainActivity and its import, and the one
            // class loader set on a bundle: no component by name, no class by name.
            "import android.content.ComponentName",
            "startActivity(Intent.makeMainActivity(ComponentName(this, MainActivity::class.java)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))",
            "Intent.makeMainActivity(ComponentName( this , MainActivity::class.java ))",
            "internal fun Bundle.refusingEveryClass(): Bundle = apply { classLoader = NoClasses }",
            "bundle.setClassLoader(NoClasses)",
            "val message = notice.text",
        ).forEach { allowed -> assertEquals(emptyList(), forbiddenIn(codeOf(allowed)), allowed) }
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
            // An exception built with a value, the breach the reviews planted, in every form named since.
            "throw IllegalStateException(text)",
            "throw IllegalArgumentException(\"bad: \$text\")",
            "throw Throwable(decoded.text)",
            "throw IllegalStateException(\n    decoded.text,\n)",
            "throw IOException(\n\"closed\")",
            "error(text)",
            "kotlin.error(text)",
            "throw AssertionError(text)",
            "check(decoded != null) { \"no code in \$frame\" }",
            "require(width > 0 && rowStride >= width) { \"bad frame geometry\" }",
            "checkNotNull(scanned) { text }",
            "requireNotNull(host) {\n    text\n}",
            "assert(ready) { text }",
            "check(\n    a(b(c)),\n) { text }",
            "TODO(\"read \$text\")",
            "TODO()",
            // poctos's P1 review's gaps.
            "/* x */ android.util.Log.d(\"scan\", text)",
            "/* x\n   y */ Log.d(\"scan\", text)",
            " * end of a KDoc */ Log.d(\"scan\", text)",
            "throw Exception(text)",
            "throw Error(text)",
            "e.addSuppressed(Exception(text))",
            "check(ok, lazyMessage = { text })",
            "require(ok, { text })",
            "checkNotNull(x, lazyMessage = {\n    text\n})",
            "throw IllegalStateException (text)",
            "throw Throwable (text)",
            "error (text)",
            "TODO (\"x \$text\")",
            "java.io.FileWriter(f).use { it.write(text) }",
            "f.bufferedWriter().use { it.write(text) }",
            "f.printWriter().use { it.write(text) }",
            "java.io.PrintStream(f).append(text)",
            "File(getExternalFilesDir(null), \"x\")",
            "File(externalCacheDir, \"x\")",
            "File(noBackupFilesDir, \"x\")",
            "File(codeCacheDir, \"x\")",
            "File(dataDir, \"x\")",
            "getDir(\"scan\", 0)",
            "setResult(RESULT_OK, Intent(text))",
            "Intent(Intent.ACTION_VIEW, Uri.parse(text))",
            "Intent(intent)",
            "Intent(this, Other::class.java).putExtra(\"k\", text)",
            "intent.action = text",
            "intent.setAction(text)",
            "intent.setIdentifier(text)",
            "setIntent(Intent())",
            "outState.putAll(bundleOf(\"k\" to text))",
            "persistableBundleOf(\"k\" to text)",
            "val b = Bundle(1)",
            "contentResolver.call(uri, \"m\", text, null)",
            "resolver . call(uri, \"m\", text, null)",
            "java.util.logging.Logger.getLogger(\"s\").info(text)",
            "Class.forName(\"android.util.L\" + \"og\").getMethod(\"d\")",
            "java.nio.channels.FileChannel.open(path)",
            "val p = ::println",
            "listOf(text).forEach(::print)",
            "out.print(text)",
            "bitmap.compress(format, 100, out)",
            "val log = Log::d",
            "System.out.write(bytes)",
            "java.lang.System.err.print(text)",
            "System.setProperty(\"k\", text)",
            // poctos's P1 re-review: a spread argument at the start of a line hid the rest of it, and an intent's type,
            // component and selector carry text as its data does.
            "listOf(\n    *arrayOf(Log.d(\"scan\", text)),\n)",
            "  * arrayOf(android.util.Log.d(\"scan\", text))",
            "intent.type = text",
            "intent.setType(text)",
            "intent.setTypeAndNormalize(text)",
            "intent.component = ComponentName(text, text)",
            "intent.setComponent(name)",
            "intent.setPackage(text)",
            "intent.selector = other",
            "intent.setSelector(other)",
            "intent.identifier = text",
            // The U1 review: a raw string whose line starts a comment hid the code after it, and the ways out it named.
            "val s = \"\"\"\n/* x\n\"\"\"\nLog.d(\"scan\", text)",
            "val s = \"\"\"\n/*\n\"\"\"\nprintln(text)",
            "val q = \"\"\"plain\"\"\"",
            "android.system.Os.write(fd, bytes, 0, bytes.size)",
            "Os.open(path, OsConstants.O_WRONLY, 0)",
            "Os . open(path, 0, 0)",
            "Intent.parseUri(text, 0)",
            "Intent.parseIntent(resources, parser, attrs)",
            "text.let(::IllegalStateException)",
            "val fail = :: IllegalArgumentException",
            "listOf(text).map(::Throwable)",
            "scope.cancel(text)",
            "job.cancel(\"scan \$text\")",
            "currentCoroutineContext().cancel (cause)",
            "classLoader.loadClass(text)",
            "Other::class.java.getDeclaredMethod(\"d\")",
            "Other::class.java.getDeclaredField(\"f\")",
            "db.execSQL(\"insert into t values ('\$text')\")",
            "SQLiteDatabase.openOrCreateDatabase(file, null)",
            // poctos's U1 re-review: a component by name, and reflection through a class's lists of members.
            "ComponentName(packageName, text)",
            "ComponentName.unflattenFromString(text)",
            "ComponentName(this, Other::class.java)",
            "Intent.makeMainActivity(ComponentName(this, Other::class.java))",
            "Intent.makeMainActivity(ComponentName(packageName, text))",
            "intent.setClassName(packageName, text)",
            "intent.setClass(this, Other::class.java)",
            "Other::class.java.methods.first { it.name == \"d\" }",
            "Other::class.java . declaredMethods",
            "Other::class.java.declaredFields",
            "Other::class.java.getMethods()",
            "Other::class.java.fields",
            "Other::class.java.getFields()",
            "Other::class.java.getField(\"f\")",
            // The P2 review: the event log, a process, lines written to a path, an intent's category or chooser, an
            // exception's message by override, a stack trace built by hand, and the call words with a space before `(`.
            "android.util.EventLog.writeEvent(1, text)",
            "EventLog.writeEvent(1, text)",
            "Runtime.getRuntime().exec(text)",
            "Runtime.getRuntime().exec (arrayOf(text))",
            "ProcessBuilder(text).start()",
            "path.writeLines(listOf(text))",
            "path.appendLines(listOf(text))",
            "intent.addCategory(text)",
            "Intent.createChooser(intent, text)",
            "class Oops : Exception() { override val message: String = text }",
            "object : Throwable() {\n    override val message get() = text\n}",
            "StackTraceElement(text, \"m\", null, 1)",
            "Class.forName (\"android.util.Log\")",
            "Class.forName\n    (\"android.util.Log\")",
            "Other::class.java.getMethod (\"d\")",
            "Other::class.java.getField (\"f\")",
            "java.net . Socket (host, 443)",
            "Socket (host, 443)",
            "URL (text).openStream()",
            "getDir (\"scan\", 0)",
            "GETDIR (\"scan\", 0)",
            // The F1 review: an import under another name, a backtick around a call word, a comment between a word and
            // its parenthesis, a constructor by reflection, a component that is not the launcher's intent, TLS sockets.
            "import android.content.ComponentName as CN\nCN(packageName, text)",
            "import android.util.Log as L",
            "Class.`forName`(\"android.util.\" + \"Log\").`getMethod`(\"d\", String::class.java).invoke(null, \"t\", text)",
            "Runtime.getRuntime().`exec`(text)",
            "Class.forName/* x */(\"android.util.\" + \"Log\").getMethod/**/(\"d\")",
            "val ok = true /* a comment after code */",
            "/* a comment */ val c = 1 /* and another */",
            "\"/* not a comment\"",
            "Other::class.java.getDeclaredConstructor(String::class.java).newInstance(text)",
            "Other::class.java.getConstructor(String::class.java)",
            "Other::class.java.newInstance ()",
            "Other::class.java.declaredConstructors",
            "Other::class.java.constructors",
            "val c = ComponentName(this, MainActivity::class.java)",
            "startActivity(Intent().setComponent(ComponentName(this, MainActivity::class.java)))",
            "Intent.makeMainActivity(ComponentName(packageName, MainActivity::class.java.name))",
            "import android.content.ComponentName\nval c = ComponentName(this, MainActivity::class.java)",
            "javax.net.ssl.SSLSocketFactory.getDefault()",
            // The poctos review of the same round: an anonymous exception, a message override with more modifiers, a
            // trace or heap dump, method handles, a web view or a download, the recent apps' description, a provider's
            // insert, a thread's name.
            "throw object : IllegalStateException() {}",
            "throw object : java.lang.Error() {}",
            "val t = object : Throwable() {}",
            "class Oops : Exception() { override final val message: String = text }",
            "android.os.Trace.beginSection(text)",
            "Trace .beginSection(text)",
            "Debug.dumpHprofData(path)",
            "java.lang.invoke.MethodHandles.lookup()",
            "WebView(this).loadUrl(text)",
            "view.loadUrl(text)",
            "getSystemService(DownloadManager::class.java)",
            "setTaskDescription(ActivityManager.TaskDescription(text))",
            "contentResolver.insert(uri, contentValuesOf(\"t\" to text))",
            "contentResolver.bulkInsert(uri, values)",
            "Thread.currentThread().name = text",
            "thread.setName(text)",
            "Thread(text).start()",
            // The re-review: a value in toString beyond the two overrides that print a size, a thread named by
            // property or by kotlin.concurrent.thread, a provider's update.
            "override fun toString() = text",
            "override final fun toString(): String = text",
            "override fun toString(): String = \"Text(\${text.length} chars)\"\n    .plus(text)",
            "override fun toString(): String = \"Bytes(\${bytes.size})\"\n\n    ?.plus(text)",
            "override fun toString(): String = \"Bytes(\${bytes.size})\"\n    ?: text",
            "override fun toString(): String = \"Text(\$text)\"",
            "override fun toString(): String = \"Bytes(\${bytes.size}) \$text\"",
            "Thread.currentThread().also { it.name = text }",
            "worker .name = text",
            "thread(start = true, name = text) { }",
            "contentResolver.update(uri, values, null, null)",
            // Level with poctos's copy (its F2 re-review's probes, pock8s step X2): a coroutine's name, androidx's trace,
            // a shortcut, the screen reader, the platform's HTTP stack, method tracing, the thread builders, a message's
            // object.
            "launch(CoroutineName(text)) { }",
            "trace(text) { decode() }",
            "androidx.tracing.trace (text) { }",
            "ShortcutInfo.Builder(this, text)",
            "view.announceForAccessibility(text)",
            "HttpEngine.Builder(this).build()",
            "android.os.Debug.startMethodTracing(text)",
            "Thread.ofPlatform().name(text).start { }",
            "Thread.ofVirtual().start { }",
            "Message.obtain(handler, 1).obj = text",
            "message . obj = text",
        ).filter { plant -> forbiddenIn(codeOf(plant)).isEmpty() }.let { missed -> assertEquals(emptyList(), missed, "plants not caught") }
    }

    /**
     * The file without its comments, joined: a call may span lines. A line that starts a comment is dropped up to the end
     * of that comment, and what follows the comment on its last line is kept, so code after `/* x */` is scanned too. A
     * comment at the end of a line of code stays: it can add a false hit, never hide code. poctos's stripper without its
     * branch for a line that starts with `*`: outside a comment such a line is code (a spread argument), and inside one
     * the open comment drops it anyway.
     */
    private fun codeOf(text: String): String {
        val kept = mutableListOf<String>()
        var inComment = false
        for (line in text.lines()) {
            val trimmed = line.trimStart()
            when {
                inComment || trimmed.startsWith("/*") -> {
                    val from = if (inComment) 0 else line.indexOf("/*") + 2
                    val end = line.indexOf("*/", from)
                    inComment = end < 0
                    if (end >= 0) kept += line.substring(end + 2)
                }
                trimmed.startsWith("//") -> Unit
                else -> kept += line
            }
        }
        return kept.joinToString("\n")
    }

    private fun forbiddenIn(text: String): List<String> {
        val code = ALLOWED_SPANS.fold(text) { kept, span -> span.replace(kept, " ") }
        return FORBIDDEN.filter { it in code } +
            FORBIDDEN_ANY_CASE.filter { code.contains(it, ignoreCase = true) } +
            FORBIDDEN_PATTERNS.filter { it.containsMatchIn(code) }.map { it.pattern }
    }

    private companion object {
        /** The module directory is the working directory of its unit tests. */
        val SOURCE_DIR = File("src/main/kotlin/io/github/johnnycube/pock8s/app/clusters")

        /** The one read of a picked document, shared with the manifest's Open file. */
        val READER = File("src/main/kotlin/io/github/johnnycube/pock8s/app/platform/DocumentReader.kt")

        /** The manifest's Open file, the reader's other caller. */
        val TEXT_PICKER = File("src/main/kotlin/io/github/johnnycube/pock8s/app/platform/AndroidTextFilePicker.kt")

        /**
         * The end of an allowed line whose expression the next line does not continue: Kotlin carries a call on to a
         * line that starts with `.`, `?.`, `?:`, `&&`, `||` or `as`, so the toString spans are not blanked before one.
         */
        private const val LINE_ENDS = """$(?!\s*(?:\.|\?\.|\?:|&&|\|\||as\b))"""

        /**
         * The only spans a forbidden word may stand in, blanked before the scan: the open-cluster entry's way back, the
         * launcher's intent for MainActivity, and its import exactly (no alias); and the pickers' MIME type for any type,
         * the one string that holds a comment's opening. Everything else that names `ComponentName` or holds a comment's
         * opening after code is refused.
         */
        val ALLOWED_SPANS = listOf(
            Regex("""(?m)^import android\.content\.ComponentName$"""),
            Regex("""\bIntent\s*\.\s*makeMainActivity\s*\(\s*ComponentName\s*\(\s*this\s*,\s*MainActivity::class\.java\s*\)\s*\)"""),
            Regex(Regex.escape("\"*/*\"")),
            Regex(Regex.escape("override fun toString(): String = \"Text(\${text.length} chars)\"") + LINE_ENDS, RegexOption.MULTILINE),
            Regex(Regex.escape("override fun toString(): String = \"Bytes(\${bytes.size})\"") + LINE_ENDS, RegexOption.MULTILINE),
        )

        val FORBIDDEN = listOf(
            // Pictures and media.
            "ImageCapture", "VideoCapture", "Recorder", "MediaStore", "android.graphics", "Bitmap.", "toBitmap",
            // Files and streams out.
            "FileOutputStream", "openFileOutput", "writeBytes", "writeText", "appendBytes", "appendText", "writeLines", "appendLines",
            "Files.", "RandomAccessFile", "FileChannel",
            // Intents: data, extras, clip data, action, type, component, package, selector and the identifier, in the
            // Java and the Kotlin property forms.
            "putExtra", "replaceExtras", "setData", "clipData", "ClipData", "setAction", "setIdentifier", "setIntent",
            "setType", "setComponent", "setPackage", "setSelector", "addCategory", "createChooser", "ComponentName",
            // Saved state and bundles.
            "onSaveInstanceState", "putString", "putCharSequence", "putSerializable", "putParcelable", "putByteArray", "putCharArray",
            // The clipboard.
            "ClipboardManager", "setPrimaryClip",
            // The network (its constructors are patterns below).
            "java.net", "javax.net", "okhttp", "HttpURLConnection",
            // Print and log, also by reflection (the calls by name are patterns below), the event log and a stack trace.
            "android.util.Log", "println", "::print", "printStackTrace", "java.util.logging", "Logger.", "EventLog",
            "StackTraceElement", "getMethods", "getDeclaredMethod", "getFields", "getDeclaredField", "getConstructor",
            "getDeclaredConstructor",
            // A process of its own, a thread's name, a trace or heap dump, method handles.
            "ProcessBuilder", "setName", "currentThread", "dumpHprof", "MethodHandles",
            // A web view or a download, the recent apps' description, a provider's bulk insert.
            "WebView", "loadUrl", "DownloadManager", "TaskDescription", "bulkInsert", "contentValuesOf",
            // The platform's own file calls, an intent parsed from text, and a database.
            "android.system", "parseUri", "parseIntent", "execSQL", "SQLite",
            // A raw string, which the comment stripper cannot read (see the class's KDoc); a backtick, which turns any
            // word into a name the scan does not know (`forName`); a comment that does not start its line, which may stand
            // between a word and its parenthesis (only a line that starts with one is stripped).
            "\"\"\"", "`", "/*",
            // Shown or kept outside the app's window: toasts, notifications, the media store's and providers' writes.
            "Toast", "Notification", "openFileDescriptor", "ContentValues",
            // Level with poctos's copy: a shortcut, a text spoken by the screen reader, the platform's HTTP stack, a
            // coroutine's name, method tracing and a thread built by the platform's builders, which a trace or a crash
            // report shows (androidx's trace( and a message's object are patterns below).
            "ShortcutInfo", "announceForAccessibility", "HttpEngine", "CoroutineName", "startMethodTracing", "ofPlatform", "ofVirtual",
        )

        /**
         * Any spelling: `OutputStream`, `openOutputStream`, `outputStream`; every writer and print stream (`FileWriter`,
         * `bufferedWriter`, `printWriter`, `PrintStream`); every app directory (`filesDir`, `getExternalFilesDir`,
         * `noBackupFilesDir`, `cacheDir`, `externalCacheDir`, `codeCacheDir`, `dataDir`, and `getDir` among the patterns);
         * `bundleOf` and its kin.
         */
        val FORBIDDEN_ANY_CASE = listOf(
            "outputstream",
            "writer",
            "printstream",
            "filesdir",
            "cachedir",
            "datadir",
            "bundleof",
        )

        /** Calls with at most two levels of parentheses inside, the forms a condition takes. */
        private const val ARGUMENTS = """\((?:[^()]|\((?:[^()]|\([^()]*\))*\))*\)"""

        /** What may stand inside an argument list before a lambda in it: no brace, parentheses two levels deep. */
        private const val BEFORE_LAMBDA = """\((?:[^(){}]|\((?:[^()]|\([^()]*\))*\))*\{"""

        private const val CHECKS = """\b(check|require|checkNotNull|requireNotNull|assert)\s*"""

        /** Not a declaration of a local of that name (`val data = plane`): an assignment to a property, as in `apply { }`. */
        private const val ASSIGNED = """(?<!\w)(?<!val )(?<!var )"""

        val FORBIDDEN_PATTERNS = listOf(
            // An exception or error built with a value, which would carry it into a log or a crash report: also a bare
            // Exception( or Error(, and with a space before the parenthesis.
            Regex("""\b(?:[A-Z]\w*)?(?:Exception|Error)\s*\(\s*[^)\s]"""),
            Regex("""\bThrowable\s*\(\s*[^)\s]"""),
            // error() and kotlin.error(), but not onError( or a name that ends in error.
            Regex("""(?<!\w)error\s*\("""),
            // Kotlin's TODO throws with the message it was given; none ships.
            Regex("""\bTODO\s*\("""),
            // A lazy message, whose text becomes the exception's message: after the call, or inside it, named or not.
            Regex(CHECKS + ARGUMENTS + """\s*\{"""),
            Regex(CHECKS + BEFORE_LAMBDA),
            // An intent that carries anything but its own component: an action, a URI, a copy of another intent.
            Regex("""\bIntent\s*\((?!\s*(?:application|this|context)\s*,\s*\w+::class\.java\s*\))\s*[^)\s]"""),
            Regex(ASSIGNED + """(?:data|action|type|component|selector|identifier)\s*=(?!=)"""),
            Regex("""\bBundle\s*\("""),
            // A provider's own method, which takes any text as its argument.
            Regex("""\.\s*call\s*\("""),
            // Print, a bitmap's compress and the log, but not fingerprint(, decompress( or ActionLog.
            Regex("""(?<!\w)print\s*\("""),
            Regex("""(?<!\w)compress\s*\("""),
            Regex("""(?<!\w)Log\s*(?:\.|::)"""),
            // android.system.Os by its short name.
            Regex("""(?<!\w)Os\s*\."""),
            // A constructor reference to an exception or error: it takes its message where it is called.
            Regex("""::\s*(?:[A-Z]\w*)?(?:Exception|Error|Throwable)\b"""),
            // A cancellation with a cause or a message, which becomes the exception's.
            Regex("""(?<!\w)cancel\s*\(\s*[^)\s]"""),
            // Loading a class by name; the declaration of the class loader that loads nothing is no call.
            Regex("""(?<!fun )(?<!\w)loadClass\s*\("""),
            // The call words, with any whitespace before the parenthesis, a line break included: a class or a member by
            // name, a socket, a URL, a process, an app directory in any case.
            Regex("""(?:forName|getMethod|getField|Socket|URL)\s*\("""),
            Regex("""(?<!\w)(?:exec|newInstance)\s*\("""),
            Regex("""(?i)getdir\s*\("""),
            // A class's lists of methods, fields and constructors, the reflection that names no member.
            Regex("""\.\s*(?:declared)?(?:methods|fields|constructors|Methods|Fields|Constructors)\b"""),
            // An intent's class set by name or by class (`ComponentName` is a word above, outside ALLOWED_SPANS).
            // `setClassLoader` is the bundle's, which `RefuseEveryClass.kt` sets.
            Regex("""\bsetClass(?!Loader\b)"""),
            // An import under another name: the alias is a word the scan does not know.
            Regex("""(?m)^\s*import\s+\S+\s+as\b"""),
            // An exception's message by override, which a log or a crash report prints as a constructor's would.
            Regex("""\boverride\s+(?:\w+\s+)*(?:val|var|fun)\s+(?:message|localizedMessage|getMessage|getLocalizedMessage)\b"""),
            // An anonymous exception, which can override its message or carry a value in a property of its own.
            Regex("""\bobject\s*:\s*(?:[\w.]*\.)?\w*(?:Exception|Error|Throwable)\b"""),
            // A trace section, a provider's insert, a thread built with a name.
            Regex("""(?<!\w)Trace\s*\."""),
            Regex("""\.\s*insert\s*\("""),
            Regex("""\bThread\s*\("""),
            // A toString of its own (only the two in ALLOWED_SPANS), a thread's name by property or by `thread(name =`,
            // and a provider's update.
            Regex("""\boverride\s+(?:\w+\s+)*fun\s+toString\b"""),
            Regex("""\.\s*name\s*=(?!=)"""),
            Regex("""\bthread\s*\((?:[^()]|\([^()]*\))*\bname\s*="""),
            Regex("""\.\s*update\s*\("""),
            // Level with poctos's copy: androidx's trace, which a trace file keeps, and a message's object.
            Regex("""(?<!\w)trace\s*\("""),
            Regex("""\.\s*obj\b"""),
            // System.out, System.err and the rest of System, but not its clocks.
            Regex("""\bSystem\s*\.(?!\s*(?:nanoTime|currentTimeMillis)\s*\(\s*\))"""),
        )
    }
}
