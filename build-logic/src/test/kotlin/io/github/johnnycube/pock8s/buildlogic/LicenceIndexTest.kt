package io.github.johnnycube.pock8s.buildlogic

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LicenceIndexTest {
    private val json = """
        {"version": 1, "entries": [
          {"id": "pock8s", "group": "app", "name": "pock8s", "texts": ["Apache-2.0.txt", "pock8s-NOTICE.txt"]},
          {"id": "kube-kmp", "group": "libraries", "name": "kube-kmp", "texts": ["Apache-2.0.txt", "kube-kmp-NOTICE.txt"], "modules": ["io.github.johnnycube:kube-kmp-core", "io.github.johnnycube:kube-kmp-client"]},
          {"id": "sqlcipher", "group": "libraries", "name": "SQLCipher", "texts": ["SQLCipher.txt"], "modules": ["net.zetetic:*"]},
          {"id": "okhttp", "group": "libraries", "name": "OkHttp", "texts": ["Apache-2.0.txt", "MPL-2.0.txt"], "modules": ["com.squareup.okhttp3:*", "com.squareup.okio:*"]},
          {"id": "androidx", "group": "libraries", "name": "AndroidX", "texts": ["Apache-2.0.txt"], "modules": ["androidx.*:*"]}
        ]}
    """.trimIndent()
    private val entries = LicenceIndex.parse(json)
    private val modules = setOf(
        "io.github.johnnycube:kube-kmp-core",
        "io.github.johnnycube:kube-kmp-client",
        "net.zetetic:sqlcipher-android",
        "com.squareup.okhttp3:okhttp",
        "com.squareup.okio:okio",
        "androidx.core:core",
    )
    private val app = "pock8s\nCopyright\n".toByteArray()
    private val kube = "kube-kmp\nCopyright\n".toByteArray()
    private val texts = mapOf(
        "Apache-2.0.txt" to "a".toByteArray(),
        "MPL-2.0.txt" to "m".toByteArray(),
        "SQLCipher.txt" to "s".toByteArray(),
        "pock8s-NOTICE.txt" to app,
        "kube-kmp-NOTICE.txt" to kube,
        "index.json" to json.toByteArray(),
    )
    private val notices = mapOf("pock8s-NOTICE.txt" to app, "kube-kmp-NOTICE.txt" to kube)

    private fun problems(
        entries: List<LicenceIndex.Entry> = this.entries,
        modules: Set<String> = this.modules,
        texts: Map<String, ByteArray> = this.texts,
        notices: Map<String, ByteArray?> = this.notices,
    ) = LicenceIndex.problems(entries, modules, texts, notices)

    @Test
    fun `an index that covers the classpath and names every text passes`() {
        assertEquals(5, entries.size)
        assertEquals(emptyList<String>(), problems())
    }

    @Test
    fun `a pattern covers its own group and the groups below it, not a neighbour`() {
        assertTrue(LicenceIndex.matches("androidx.*:*", "androidx:annotation"))
        assertTrue(LicenceIndex.matches("androidx.*:*", "androidx.compose.ui:ui"))
        assertFalse(LicenceIndex.matches("androidx.*:*", "androidxfake:ui"))
        assertTrue(LicenceIndex.matches("org.jetbrains:*", "org.jetbrains:annotations"))
        assertFalse(LicenceIndex.matches("org.jetbrains:*", "org.jetbrains.kotlin:kotlin-stdlib"))
        assertTrue(LicenceIndex.matches("com.squareup.okio:*", "com.squareup.okio:okio-jvm"))
        assertFalse(LicenceIndex.matches("com.squareup.okio:*", "com.squareup.wire:wire-runtime"))
    }

    @Test
    fun `a module of a library of this project is listed by its exact name`() {
        assertTrue(LicenceIndex.matches("io.github.johnnycube:kube-kmp-core", "io.github.johnnycube:kube-kmp-core"))
        assertFalse(LicenceIndex.matches("io.github.johnnycube:kube-kmp-core", "io.github.johnnycube:kube-kmp-client"))
        assertFalse(LicenceIndex.matches("io.github.johnnycube:kube-kmp-*", "io.github.johnnycube:kube-kmp-core"))
    }

    @Test
    fun `a library without an entry, a stale pattern, a missing text and an unnamed text are each reported`() {
        val result = problems(
            modules = modules + "org.new:lib" - "net.zetetic:sqlcipher-android",
            texts =
            texts - "SQLCipher.txt" + ("Orphan.txt" to ByteArray(0)),
        )
        assertEquals(
            listOf(
                "Entry sqlcipher names SQLCipher.txt, which is in no licence folder.",
                "Entry sqlcipher covers net.zetetic:*, which no module of the release runtime classpath matches.",
                "No entry covers org.new:lib, which the release runtime classpath holds.",
                "Orphan.txt is in a licence folder and in no entry.",
            ),
            result,
        )
    }

    @Test
    fun `kube-kmp, SQLCipher and OkHttp must be listed`() {
        val without = entries.filter { it.id == "androidx" || it.id == "pock8s" }
        val missing = problems(
            without,
            setOf("androidx.core:core"),
            mapOf("Apache-2.0.txt" to ByteArray(0), "pock8s-NOTICE.txt" to app),
        ).filter {
            it.endsWith("is missing.")
        }
        assertEquals(LicenceIndex.REQUIRED.map { "Entry $it is missing." }, missing)
    }

    @Test
    fun `an id used twice is reported`() {
        assertTrue("Entry id kube-kmp is used twice." in problems(entries + entries[1]))
    }

    @Test
    fun `a library entry without a module and a group the screen does not know are reported`() {
        val broken = entries.map { if (it.id == "androidx") it.copy(modules = emptyList()) else it } +
            LicenceIndex.Entry("x", "other", listOf("MPL-2.0.txt"), emptyList())
        val result = problems(broken, modules - "androidx.core:core")
        assertTrue("Library entry androidx covers no module." in result, result.toString())
        assertTrue("Entry x is in the group other, which the screen does not know." in result, result.toString())
    }

    @Test
    fun `a notice must be named and equal the NOTICE it copies`() {
        assertEquals(
            listOf("pock8s-NOTICE.txt differs from its source."),
            problems(notices = notices + ("pock8s-NOTICE.txt" to "changed".toByteArray())),
        )
        assertEquals(
            listOf("The notice that kube-kmp-NOTICE.txt must equal is missing."),
            problems(notices = notices + ("kube-kmp-NOTICE.txt" to null)),
        )
        val unnamed = entries.map { if (it.id == "kube-kmp") it.copy(texts = listOf("Apache-2.0.txt")) else it }
        assertTrue("Entry kube-kmp does not name its notice kube-kmp-NOTICE.txt." in problems(unnamed))
    }

    @Test
    fun `the library's notice is the one in its jar, and a jar without one has none`() {
        fun jar(vararg files: Pair<String, ByteArray>): File = File.createTempFile("library", ".jar").apply {
            deleteOnExit()
            ZipOutputStream(outputStream()).use { zip ->
                files.forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
        }
        assertContentEquals(kube, LicenceIndex.jarNotice(jar("META-INF/NOTICE" to kube, "a/B.class" to byteArrayOf(1))))
        assertNull(LicenceIndex.jarNotice(jar("NOTICE" to kube, "META-INF/NOTICE.txt" to kube)))
    }
}
