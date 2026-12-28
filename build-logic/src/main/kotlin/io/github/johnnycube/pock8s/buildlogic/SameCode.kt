package io.github.johnnycube.pock8s.buildlogic

import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.w3c.dom.Element
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The minified check build exists to run the release build's code where a release build cannot run, on an emulator
 * (docs/RELEASING.md, "The minified check"). That only proves something while both hold the same code, so the build
 * compares the two APKs file by file: dex, native libraries, resource files, assets and the rest.
 *
 * Three things differ by design and are left out: the manifest (application id, `android:debuggable`), the resource
 * table (the app's name) and `META-INF` (the signature and the build's own metadata). For the first two the check
 * looks at what goes into them instead: what `src/minified` adds, [ownSourceProblems], that `src/release`, which the
 * minified build does not have, holds nothing, [releaseSourceProblems], and the build types' manifest placeholders and
 * generated resource values, [valueProblems].
 */
object SameCode {
    /** The SHA-256 of every compared file of [apk], by its name in the APK; those of `META-INF` only [withMetadata]. */
    fun digests(apk: File, withMetadata: Boolean = false): Map<String, String> = ZipFile(apk).use { zip ->
        zip.entries().asSequence()
            .filter { !it.isDirectory && it.name !in DIFFERENT_BY_DESIGN && (withMetadata || !it.name.startsWith("META-INF/")) }
            .associate { entry ->
                val digest = MessageDigest.getInstance("SHA-256").digest(zip.getInputStream(entry).use { it.readBytes() })
                entry.name to digest.joinToString("") { "%02x".format(it) }
            }
    }

    /** One line per file that [other] lacks, adds or holds with other content; empty when the code is the same. */
    fun differences(release: Map<String, String>, other: Map<String, String>): List<String> {
        if (release.keys.none(DEX::matches)) return listOf("The release APK holds no dex file.")
        return (release.keys + other.keys).sorted().mapNotNull { name ->
            when {
                name !in other -> "$name is missing."
                name !in release -> "$name is not in the release APK."
                release[name] != other[name] -> "$name differs from the release APK."
                else -> null
            }
        }
    }

    /**
     * One line per file of [sources], the minified build's own source set, that is not one of [OWN_SOURCES] or says
     * something else. The manifest and the resource table are left out of the comparison whole, so what `src/minified`
     * adds to them would pass it unseen: a permission, an attribute, a value the code reads. The comparison only
     * stands while that directory holds what is known here.
     */
    fun ownSourceProblems(sources: File): List<String> =
        sources.walkTopDown().filter { it.isFile }.map { it.relativeTo(sources).invariantSeparatorsPath to it }.sortedBy { it.first }
            .mapNotNull { (path, file) ->
                val expected = OWN_SOURCES[path]
                when {
                    expected == null ->
                        "src/minified/$path is not a file the minified build may add (${OWN_SOURCES.keys.joinToString()}): " +
                            "the manifest and the resource table are not compared with the release APK."
                    shape(file.readText()) != shape(expected) ->
                        "src/minified/$path may only say $expected: the manifest and the resource table are not compared with " +
                            "the release APK. A change there starts in SameCode.OWN_SOURCES, with the reason."
                    else -> null
                }
            }.toList()

    /**
     * One line per file of [sources], the release build type's own source set. The minified build does not read it, so a
     * manifest or a resource there would reach the release APK alone, into the manifest and the resource table that the
     * comparison leaves out. The app needs no code of release's own, so the folder need not be there.
     */
    fun releaseSourceProblems(sources: File): List<String> =
        sources.walkTopDown().filter { it.isFile }.map { it.relativeTo(sources).invariantSeparatorsPath }
            .sorted()
            .map { "src/release/$it would reach the release APK alone: the minified build does not read src/release. Use src/main." }
            .toList()

    /**
     * One line per manifest placeholder or generated resource value that the minified build type sets otherwise than
     * release, adds or lacks. Both go into the manifest and the resource table, which the comparison leaves out. The
     * keys name what they are, "manifest placeholder <name>" or "resource value <type>/<name>".
     */
    fun valueProblems(release: Map<String, String>, minified: Map<String, String>): List<String> =
        (release.keys + minified.keys).sorted().mapNotNull { key ->
            val ours = minified[key]
            val theirs = release[key]
            when {
                ours == theirs -> null
                ours == null -> "The minified build type does not set $key, release sets it to \"$theirs\"."
                theirs == null -> "The minified build type sets $key to \"$ours\", release does not."
                else -> "The minified build type sets $key to \"$ours\", release to \"$theirs\"."
            }
        }

    /**
     * The APKs the last build wrote into [directory], as AGP's `output-metadata.json` there names them. The folder keeps
     * APKs of earlier builds: `releaseApk` writes `app-android-release.apk`, every other build
     * `app-android-release-unsigned.apk`, and neither removes the other.
     */
    fun builtApks(directory: File): List<File> {
        val metadata = File(directory, "output-metadata.json")
        check(metadata.isFile) { "$directory holds no output-metadata.json, so which APK the build wrote is unknown." }
        val elements = (JsonSlurper().parseText(metadata.readText()) as? Map<*, *>)?.get("elements") as? List<*>
        val apks = elements.orEmpty().mapNotNull { (it as? Map<*, *>)?.get("outputFile") as? String }.map { File(directory, it) }
        check(apks.isNotEmpty()) { "$metadata names no APK." }
        apks.firstOrNull { !it.isFile }?.let { error("$metadata names ${it.name}, which is not there.") }
        return apks.sortedBy { it.name }
    }

    /** Elements, attributes and text of [xml], without comments, layout and namespace declarations; null if it is not XML. */
    private fun shape(xml: String): String? {
        fun shape(element: Element): String {
            val attributes = (0 until element.attributes.length).map { element.attributes.item(it) }
                .filter { it.namespaceURI != XMLConstants.XMLNS_ATTRIBUTE_NS_URI }
                .map { "{${it.namespaceURI.orEmpty()}}${it.localName}=${it.nodeValue}" }.sorted()
            val children = (0 until element.childNodes.length).map { element.childNodes.item(it) }.filterIsInstance<Element>().map(::shape)
            val text = if (children.isEmpty()) element.textContent.trim() else ""
            return "{${element.namespaceURI.orEmpty()}}${element.localName}$attributes($text$children)"
        }
        return try {
            val builder = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }.newDocumentBuilder()
            // The default handler prints to the build's error output before it throws.
            builder.setErrorHandler(object : DefaultHandler() {
                override fun error(e: SAXParseException) = throw e
                override fun fatalError(e: SAXParseException) = throw e
            })
            shape(builder.parse(xml.trim().byteInputStream()).documentElement)
        } catch (_: SAXException) {
            null
        }
    }

    /** What `app-android/src/minified` holds, file by file: the debuggable flag and the launcher name, nothing else. */
    val OWN_SOURCES = mapOf(
        "AndroidManifest.xml" to
            "<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\" xmlns:tools=\"http://schemas.android.com/tools\">" +
            "<application android:debuggable=\"true\" tools:ignore=\"HardcodedDebugMode\" /></manifest>",
        "res/values/strings.xml" to "<resources><string name=\"app_name\">pock8s minified</string></resources>",
    )

    private val DIFFERENT_BY_DESIGN = setOf("AndroidManifest.xml", "resources.arsc")
    private val DEX = Regex("classes\\d*\\.dex")
}

/** Fails unless the APK the minified check build wrote holds exactly the files of the release APK built with it. */
@CacheableTask
abstract class VerifySameCode : DefaultTask() {
    /** The directory the release variant's APK is built into, with AGP's output-metadata.json. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val releaseApk: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val minifiedApk: DirectoryProperty

    /** `src/minified`: what the minified build adds to the release sources. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val minifiedSources: DirectoryProperty

    /** `src/release`: the release build type's own sources. There are none, and the folder may be absent (hence no `InputDirectory`). */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val releaseSources: DirectoryProperty

    /** Release's manifest placeholders and generated resource values, keyed as [SameCode.valueProblems] reads them. */
    @get:Input
    abstract val releaseValues: MapProperty<String, String>

    @get:Input
    abstract val minifiedValues: MapProperty<String, String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        fun apks(directory: DirectoryProperty): List<File> = try {
            SameCode.builtApks(directory.get().asFile)
        } catch (e: IllegalStateException) {
            throw GradleException(e.message.orEmpty(), e)
        }

        val problems = SameCode.ownSourceProblems(minifiedSources.get().asFile) +
            SameCode.releaseSourceProblems(releaseSources.get().asFile) +
            SameCode.valueProblems(releaseValues.get(), minifiedValues.get()) + apks(releaseApk).flatMap { release ->
                val expected = SameCode.digests(release)
                apks(minifiedApk).flatMap { minified ->
                    SameCode.differences(expected, SameCode.digests(minified)).map { "${minified.name} against ${release.name}: $it" }
                }
            }
        val reportFile = report.get().asFile
        reportFile.parentFile.mkdirs()
        reportFile.writeText(problems.joinToString(separator = "\n", postfix = "\n").ifBlank { "OK\n" })
        if (problems.isNotEmpty()) {
            throw GradleException(
                "The minified build is not the release build's code (docs/RELEASING.md, \"The minified check\"):\n" +
                    problems.joinToString(separator = "\n") { "  - $it" },
            )
        }
    }
}
