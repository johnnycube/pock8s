package io.github.johnnycube.pock8s.buildlogic

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class LicencesTest {
    private val entries = listOf(
        LicenceIndex.Entry("slf4j", "libraries", emptyList(), listOf("org.slf4j:*"), licence = "MIT License"),
        LicenceIndex.Entry(
            "okhttp",
            "libraries",
            emptyList(),
            listOf("com.squareup.okhttp3:*"),
            licence = "Apache License 2.0; List: Mozilla Public License 2.0",
        ),
    )

    @Test
    fun `a library under the licence of its entry passes`() {
        val poms =
            mapOf("org.slf4j:slf4j-api" to listOf("MIT"), "com.squareup.okhttp3:okhttp" to listOf("Apache-2.0"))
        assertEquals(emptyList(), LicenceIndex.licenceProblems(entries, poms))
    }

    @Test
    fun `an entry with several licences has the SPDX name of each, and an unknown one has none`() {
        assertEquals(
            listOf("BSD-3-Clause", "Apache-2.0"),
            Licences.ids("BSD 3-Clause License; Android's database code: Apache License 2.0"),
        )
        assertEquals(listOf("CC-BY-4.0", "OFL-1.1"), Licences.ids("CC BY 4.0 (icons), SIL OFL 1.1 (font)"))
        assertEquals(listOf("OFL-1.1", "MIT"), Licences.ids("SIL OFL 1.1 and MIT"))
        assertEquals(null, Licences.ids("MIT License; the rest: Some Licence"))
    }

    @Test
    fun `code of another project in a library needs an entry of its own`() {
        val camera = LicenceIndex.Entry("androidx", "libraries", emptyList(), listOf("androidx.*:*"), licence = "Apache License 2.0")
        val yuv =
            LicenceIndex.Entry("libyuv", "libraries", emptyList(), listOf("androidx.camera:camera-core"), licence = "BSD 3-Clause License")
        val poms = mapOf("androidx.camera:camera-core" to listOf("Apache-2.0", "BSD-3-Clause"))
        assertEquals(emptyList(), LicenceIndex.licenceProblems(listOf(camera, yuv), poms))
        assertEquals(
            listOf("androidx.camera:camera-core is under the BSD 3-Clause License, its entry androidx says Apache License 2.0."),
            LicenceIndex.licenceProblems(listOf(camera), poms),
        )
    }

    @Test
    fun `a licence that pock8s does not allow, another one than the entry says and none at all are each reported`() {
        val poms = mapOf(
            "com.squareup.okhttp3:okhttp" to listOf("GPL-3.0"),
            "org.slf4j:slf4j-api" to listOf("Apache-2.0"),
            "org.slf4j:slf4j-ext" to emptyList(),
        )
        assertEquals(
            listOf(
                "com.squareup.okhttp3:okhttp is under \"GPL-3.0\", which build-logic's Licences does not allow.",
                "org.slf4j:slf4j-api is under the Apache License 2.0, its entry slf4j says MIT License.",
                "The POM of org.slf4j:slf4j-ext names no licence.",
            ),
            LicenceIndex.licenceProblems(entries, poms),
        )
    }

    @Test
    fun `a POM gives its own licences and its parent, not those of what it depends on`() {
        val pom = File.createTempFile("licences", ".pom")
        try {
            pom.writeText(
                """
                <project>
                  <parent><groupId>g</groupId><artifactId>p</artifactId><version>1</version></parent>
                  <licenses><license><name> Apache-2.0 </name></license></licenses>
                  <profiles><profile><licenses><license><name>Other</name></license></licenses></profile></profiles>
                </project>
                """.trimIndent(),
            )
            assertEquals(listOf("Apache-2.0") to Triple("g", "p", "1"), Licences.read(pom))
        } finally {
            pom.delete()
        }
    }
}
