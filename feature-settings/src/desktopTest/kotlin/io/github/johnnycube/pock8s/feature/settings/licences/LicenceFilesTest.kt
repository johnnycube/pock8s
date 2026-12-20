package io.github.johnnycube.pock8s.feature.settings.licences

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The real index and the real texts, as the screen reads them. The build holds the index against the classpath. */
class LicenceFilesTest {
    @Test
    fun `the index parses and lists kube-kmp, SQLCipher and OkHttp, the app first`() {
        val ids = LicenceFiles.entries.map { it.id }
        assertEquals(ids.distinct(), ids)
        listOf("kube-kmp", "sqlcipher", "okhttp").forEach { assertTrue(it in ids, "$it is not in the index") }
        assertEquals(LicenceGroup.APP, LicenceFiles.entries.first().group)
    }

    /** Every NOTICE opens from the screen; the app's is the root file, kube-kmp's the sibling's, and Apache-2.0.txt is LICENSE. */
    @Test
    fun `every notice is named and the copies equal their originals`() {
        val named = LicenceFiles.entries.flatMap { it.texts }.filter { it.endsWith("-NOTICE.txt") }
        assertTrue(named.containsAll(listOf("pock8s-NOTICE.txt", "kube-kmp-NOTICE.txt", "JakartaInject-NOTICE.txt")), named.toString())
        assertEquals(File("../NOTICE").readBytes().toList(), LicenceFiles.bytes("pock8s-NOTICE.txt"))
        assertEquals(File("../../kube-kmp/NOTICE").readBytes().toList(), LicenceFiles.bytes("kube-kmp-NOTICE.txt"))
        assertEquals(File("../LICENSE").readBytes().toList(), LicenceFiles.bytes("Apache-2.0.txt"))
    }

    @Test
    fun `the libraries name what they carry`() {
        assertTrue("MPL-2.0.txt" in LicenceFiles.entry("okhttp").texts)
        assertTrue("Public Suffix List" in LicenceFiles.entry("okhttp").note)
        assertTrue("LibTomCrypt" in LicenceFiles.entry("sqlcipher").note)
        assertEquals(
            listOf("SQLCipher-BSD-3-Clause.txt", "SQLCipherAndroid-BSD-3-Clause.txt", "Apache-2.0.txt"),
            LicenceFiles.entry("sqlcipher").texts,
            "the notice of its core, of its Android library and of the code of Android in it",
        )
        assertEquals(listOf("libyuv-BSD-3-Clause.txt"), LicenceFiles.entry("libyuv").texts)
        assertTrue("JakartaInject-NOTICE.txt" in LicenceFiles.entries.first { "jakarta" in it.id || "inject" in it.id }.texts)
    }

    @Test
    fun `every text of every entry is a file and no file is left out`() {
        val names = LicenceFiles.files.map { it.name }
        assertEquals(names.distinct(), names, "A name is in both licence folders")
        val named = LicenceFiles.entries.flatMap { it.texts }.toSet()
        assertEquals(emptySet(), named - names.toSet(), "Texts named by the index and not in the folders")
        assertEquals(emptySet(), names.toSet() - named - "index.json", "Files in the folders that no entry opens")
    }

    /** The screen sets the paragraphs again, but shows every word of every text, in order. */
    @Test
    fun `the screen shows every word of every text in order`() {
        LicenceFiles.files.filter { it.name != "index.json" }.forEach { file ->
            val shown = LicenceBlocks.of(file.readText()).joinToString(" ") { it.text }
            assertEquals(
                file.readText().split(Regex("\\s+")).filter { it.isNotEmpty() },
                shown.split(Regex("\\s+")).filter { it.isNotEmpty() },
                file.name,
            )
        }
    }
}
