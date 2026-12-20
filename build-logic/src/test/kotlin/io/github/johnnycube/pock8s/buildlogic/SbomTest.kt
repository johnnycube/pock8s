package io.github.johnnycube.pock8s.buildlogic

import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SbomTest {
    private val index = listOf(
        LicenceIndex.Entry("pock8s", "app", emptyList(), emptyList(), "pock8s", "Apache License 2.0"),
        LicenceIndex.Entry("mono", "fonts", emptyList(), emptyList(), "Atkinson Mono", "SIL OFL 1.1 and MIT"),
        LicenceIndex.Entry("sqlcipher", "libraries", emptyList(), listOf("net.zetetic:*"), "SQLCipher", "BSD 3-Clause License"),
        LicenceIndex.Entry(
            "kube-kmp",
            "libraries",
            emptyList(),
            listOf("io.github.johnnycube:kube-kmp-client"),
            "kube-kmp",
            "Apache License 2.0",
        ),
        LicenceIndex.Entry(
            "protocol-files",
            "protocol",
            emptyList(),
            emptyList(),
            "Protocol files",
            "Mozilla Public License 2.0",
        ),
    )
    private val libraries = listOf(
        ShippedLibrary("io.github.johnnycube:kube-kmp-client", "0.5.0", null, listOf("net.zetetic:sqlcipher-android")),
        ShippedLibrary("net.zetetic:sqlcipher-android", "4.21.0", "ab12", emptyList()),
    )

    @Suppress("UNCHECKED_CAST")
    private fun document() =
        JsonSlurper().parseText(
            Sbom.document("1.2.3", libraries, listOf("io.github.johnnycube:kube-kmp-client"), index),
        ) as Map<String, Any>

    @Test
    fun `the list names every library with version, sum and licence, and what the index has beside them`() {
        val components = (document()["components"] as List<*>).map { it as Map<*, *> }
        assertEquals(listOf("kube-kmp-client", "sqlcipher-android", "Atkinson Mono", "Protocol files"), components.map { it["name"] })
        val cipher = components[1]
        assertEquals("pkg:maven/net.zetetic/sqlcipher-android@4.21.0", cipher["purl"])
        assertEquals(listOf(mapOf("alg" to "SHA-256", "content" to "ab12")), cipher["hashes"])
        assertEquals(listOf(mapOf("license" to mapOf("id" to "BSD-3-Clause"))), cipher["licenses"])
        // Built from source: there is no file to take the sum of.
        assertFalse("hashes" in components[0])
        assertEquals(listOf("OFL-1.1", "MIT").map { mapOf("license" to mapOf("id" to it)) }, components[2]["licenses"])
    }

    @Test
    fun `the list is that of the app's version and says what leads to what`() {
        val document = document()
        val app = (document["metadata"] as Map<*, *>)["component"] as Map<*, *>
        assertEquals("1.2.3", app["version"])
        val dependencies = (document["dependencies"] as List<*>).map { it as Map<*, *> }.associate { it["ref"] to it["dependsOn"] }
        assertEquals(
            listOf("pkg:maven/io.github.johnnycube/kube-kmp-client@0.5.0", "licence-index:mono", "licence-index:protocol-files"),
            dependencies[app["bom-ref"]],
        )
        assertEquals(
            listOf("pkg:maven/net.zetetic/sqlcipher-android@4.21.0"),
            dependencies["pkg:maven/io.github.johnnycube/kube-kmp-client@0.5.0"],
        )
    }

    @Test
    fun `the versions an APK names are read, those of the coroutines too`() {
        val apk = File.createTempFile("sbom", ".apk")
        try {
            ZipOutputStream(apk.outputStream()).use { zip ->
                mapOf(
                    "META-INF/androidx.core_core-ktx.version" to "1.18.0\n",
                    "META-INF/kotlinx_coroutines_core.version" to "1.11.0",
                    "META-INF/LICENSE.md" to "a text",
                    "classes.dex" to "code",
                ).forEach { (name, text) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
            }
            assertEquals(
                mapOf("androidx.core:core-ktx" to "1.18.0", "org.jetbrains.kotlinx:kotlinx-coroutines-core" to "1.11.0"),
                Sbom.versionsIn(apk),
            )
        } finally {
            apk.delete()
        }
    }

    @Test
    fun `what is in a native library is inside its library, with a version where one is known`() {
        val sqlcipher = NativeParts.components("net.zetetic:sqlcipher-android", "pkg:maven/net.zetetic/sqlcipher-android@4.21.0")
        assertEquals(listOf("sqlite", "libtomcrypt", "libunwind", "libcxxabi"), sqlcipher.map { it["name"] })
        assertEquals(listOf(mapOf("license" to mapOf("id" to "blessing"))), sqlcipher[0]["licenses"])
        assertEquals(listOf(mapOf("expression" to "Apache-2.0 WITH LLVM-exception")), sqlcipher[2]["licenses"])
        assertFalse("cpe" in sqlcipher[2])
        assertEquals("cpe:2.3:a:sqlite:sqlite:${sqlcipher[0]["version"]}:*:*:*:*:*:*:*", sqlcipher[0]["cpe"])
        val yuv = NativeParts.components("androidx.camera:camera-core", "camera").single()
        assertEquals("pkg:generic/libyuv", yuv["purl"])
        assertFalse("version" in yuv || "cpe" in yuv)
        assertEquals(emptyList(), NativeParts.components("org.bouncycastle:bcprov", "castle"))
    }

    @Test
    fun `another version in a native library, an unknown library and a missing one are each reported`() {
        val (sqlite, crypt, clang) = NativeParts.PARTS.mapNotNull { it.version }
        val llvm = NativeParts.PARTS.mapNotNull { it.mark }.map { it + "and more" } + "Android clang version $clang (https://x)"
        fun cipher(vararg texts: String, runtime: List<String> = llvm) =
            (texts.toList() + runtime).joinToString("\u0000", "\u0000", "\u0000").toByteArray()
        val apk = listOf("libimage_processing_util_jni.so", "libsurface_util_jni.so", "libandroidx.graphics.path.so")
            .associate { "lib/x86/$it" to ByteArray(0) } + ("lib/x86/libsqlcipher.so" to cipher(sqlite, crypt, "4.21.0"))
        assertEquals(emptyList(), NativeParts.problems(apk))
        assertEquals(
            listOf("lib/arm64-v8a/libsqlcipher.so holds sqlite [3.99.0], NativeParts says $sqlite."),
            NativeParts.problems(apk + ("lib/arm64-v8a/libsqlcipher.so" to cipher("3.99.0", crypt))),
        )
        assertEquals(1, NativeParts.problems(apk + ("lib/x86/libsqlcipher.so" to cipher(crypt))).size)
        assertEquals(1, NativeParts.problems(apk + ("lib/x86/libnew.so" to ByteArray(0))).size)
        assertEquals(1, NativeParts.problems(apk - "lib/x86/libsurface_util_jni.so").size)
        assertEquals(
            listOf("lib/x86/libsqlcipher.so holds no libunwind any more, which NativeParts names."),
            NativeParts.problems(apk + ("lib/x86/libsqlcipher.so" to cipher(sqlite, crypt, runtime = llvm.drop(1)))),
        )
        assertEquals(
            listOf("lib/x86/libsurface_util_jni.so holds libunwind, which NativeParts does not say."),
            NativeParts.problems(apk + ("lib/x86/libsurface_util_jni.so" to llvm.first().toByteArray())),
        )
        val newer = llvm.dropLast(1) + "clang version 99.0.1 (x)"
        assertEquals(2, NativeParts.problems(apk + ("lib/x86/libsqlcipher.so" to cipher(sqlite, crypt, runtime = newer))).size)
    }

    @Test
    fun `a library with code of another project has the licences of both entries`() {
        val both =
            index + LicenceIndex.Entry("other", "libraries", emptyList(), listOf("net.zetetic:*"), "Other", "Apache License 2.0")
        val text = Sbom.document("1.2.3", libraries, emptyList(), both)
        val cipher = ((JsonSlurper().parseText(text) as Map<*, *>)["components"] as List<*>).map { it as Map<*, *> }[1]
        assertEquals(listOf("BSD-3-Clause", "Apache-2.0").map { mapOf("license" to mapOf("id" to it)) }, cipher["licenses"])
    }

    @Test
    fun `a file that a build file names by its path is refused`() {
        Sbom.refuse(emptyList())
        assertTrue("x.jar" in assertFailsWith<GradleException> { Sbom.refuse(listOf("x.jar")) }.message.orEmpty())
    }

    @Test
    fun `a library that the APK names and the list lacks, or has in another version, is reported`() {
        assertEquals(emptyList(), Sbom.problems(mapOf("net.zetetic:sqlcipher-android" to "4.21.0"), libraries))
        assertEquals(
            listOf("The APK holds a:b, which the list lacks.", "The APK holds net.zetetic:sqlcipher-android 4.20.0, the list 4.21.0."),
            Sbom.problems(mapOf("net.zetetic:sqlcipher-android" to "4.20.0", "a:b" to "1"), libraries),
        )
        // As androidx.arch.core:core-runtime 2.2.0 says it.
        assertEquals(emptyList(), Sbom.problems(mapOf("net.zetetic:sqlcipher-android" to "task 'x' property 'version'"), libraries))
        assertEquals(1, Sbom.problems(emptyMap(), libraries).size)
    }
}
