package io.github.johnnycube.pock8s.feature.settings.licences

import io.github.johnnycube.pock8s.domain.testing.FakeLicenceTexts
import io.github.johnnycube.pock8s.domain.usecase.settings.ReadLicenceFile
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LicenceCatalogueTest {
    private val index = """
        {"version": 1, "entries": [
          {"id": "okhttp", "group": "libraries", "name": "OkHttp", "licence": "Apache License 2.0", "note": "HTTP.", "texts": ["Apache-2.0.txt", "MPL-2.0.txt"], "modules": ["com.squareup.okhttp3:*"]},
          {"id": "atkinson", "group": "fonts", "name": "Atkinson", "licence": "OFL", "texts": ["A-OFL.txt"]},
          {"id": "app", "group": "app", "name": "pock8s", "licence": "Apache License 2.0", "texts": ["Apache-2.0.txt", "NOTICE.txt"]}
        ]}
    """.trimIndent()

    @Test
    fun `the index is read with its texts and grouped in the order of the screen`() {
        val entries = LicenceCatalogue.parse(index)!!
        assertEquals(listOf("okhttp", "atkinson", "app"), entries.map { it.id })
        assertEquals(listOf("Apache-2.0.txt", "MPL-2.0.txt"), entries[0].texts)
        assertEquals("", entries[1].note)
        assertEquals(
            listOf(LicenceGroup.APP to listOf("app"), LicenceGroup.FONTS to listOf("atkinson"), LicenceGroup.LIBRARIES to listOf("okhttp")),
            LicenceCatalogue.sections(entries).map { it.group to it.entries.map { entry -> entry.id } },
        )
    }

    @Test
    fun `an index that is broken is not an index`() {
        assertNull(LicenceCatalogue.parse("not json"))
        assertNull(LicenceCatalogue.parse("{}"))
        assertNull(LicenceCatalogue.parse("""{"entries": [{"id": "x"}]}"""))
        assertNull(
            LicenceCatalogue.parse("""{"entries": [{"id": "x", "group": "other", "name": "X", "licence": "L", "texts": ["a.txt"]}]}"""),
        )
        assertNull(LicenceCatalogue.parse("""{"entries": [{"id": "x", "group": "fonts", "name": "X", "licence": "L", "texts": []}]}"""))
    }

    @Test
    fun `an entry cannot name a file outside the folder`() {
        val escaping = """{"entries": [{"id": "x", "group": "fonts", "name": "X", "licence": "L", "texts": ["../databases/vault.db"]}]}"""
        assertNull(LicenceCatalogue.parse(escaping))
        assertTrue(LicenceCatalogue.isPlainFileName("kube-kmp-NOTICE.txt"))
        listOf("", ".hidden", "a/b.txt", "..", "a b.txt", "a\\b.txt").forEach { assertFalse(LicenceCatalogue.isPlainFileName(it), it) }
    }

    @Test
    fun `a text that is missing is null instead of a failure`() = runTest {
        val catalogue =
            LicenceCatalogue(ReadLicenceFile(FakeLicenceTexts(mutableMapOf("index.json" to index, "Apache-2.0.txt" to "Apache"))))
        val okhttp = catalogue.entries()!!.first { it.id == "okhttp" }
        assertEquals(listOf(LicenceBody("Apache-2.0.txt", "Apache"), LicenceBody("MPL-2.0.txt", null)), catalogue.bodies(okhttp))
    }

    @Test
    fun `a package without an index has no entries`() = runTest {
        assertNull(LicenceCatalogue(ReadLicenceFile(FakeLicenceTexts())).entries())
    }
}
