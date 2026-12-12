package io.github.johnnycube.pock8s.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.w3c.dom.Element
import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Release hygiene rules that only the merged manifest can answer (security review, finding 24): libraries add
 * components and attributes the app's own manifest never shows, so the source manifest is not enough.
 */
object ReleaseManifestRules {
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private val componentTags = listOf("activity", "activity-alias", "service", "receiver", "provider")

    /**
     * Returns one line per broken rule:
     * - the application is not debuggable;
     * - every exported component is on [allowedExported], or guarded by a permission in [allowedGuardPermissions]
     *   that only the system holds (for example `android.permission.DUMP` on the profile installer receiver);
     * - every exported activity sets `android:taskAffinity=""`, so another app cannot place it in its task;
     * - only the components in [allowedBrowsable] have an intent filter with the `BROWSABLE` category, so no web page can
     *   start any other (the entry that opens a cluster for another app must never become a link).
     */
    fun violations(
        manifestXml: String,
        allowedExported: Set<String>,
        allowedGuardPermissions: Set<String>,
        allowedBrowsable: Set<String> = emptySet(),
    ): List<String> {
        val document = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder().parse(manifestXml.byteInputStream())
        val manifest = document.documentElement
        val packageName = manifest.getAttribute("package")
        val result = mutableListOf<String>()

        val application = manifest.getElementsByTagName("application").item(0) as Element?
        if (application?.getAttributeNS(ANDROID_NS, "debuggable") == "true") {
            result += "The release manifest is debuggable."
        }

        for (tag in componentTags) {
            val nodes = manifest.getElementsByTagName(tag)
            for (index in 0 until nodes.length) {
                val component = nodes.item(index) as Element
                val name = component.getAttributeNS(ANDROID_NS, "name").let { if (it.startsWith(".")) packageName + it else it }
                if (name !in allowedBrowsable && component.hasCategory(BROWSABLE)) {
                    result += "$tag $name takes BROWSABLE intents but is not on the allow-list for them."
                }
                if (component.getAttributeNS(ANDROID_NS, "exported") != "true") continue
                val permission = component.getAttributeNS(ANDROID_NS, "permission")
                if (name !in allowedExported && permission !in allowedGuardPermissions) {
                    result += "$tag $name is exported but not on the allow-list."
                }
                if (tag == "activity" && component.getAttributeNodeNS(ANDROID_NS, "taskAffinity")?.value != "") {
                    result += "Exported activity $name must set android:taskAffinity=\"\"."
                }
            }
        }
        return result
    }

    private const val BROWSABLE = "android.intent.category.BROWSABLE"

    private fun Element.hasCategory(category: String): Boolean {
        val categories = getElementsByTagName("category")
        return (0 until categories.length).any { (categories.item(it) as Element).getAttributeNS(ANDROID_NS, "name") == category }
    }
}

/** Runs [ReleaseManifestRules] on the merged manifest of a release variant and fails the build on a violation. */
@CacheableTask
abstract class VerifyReleaseManifest : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    /** Fully qualified class names of the components that may be exported. */
    @get:Input
    abstract val allowedExported: SetProperty<String>

    @get:Input
    abstract val allowedGuardPermissions: SetProperty<String>

    /** Fully qualified class names of the components that may take `BROWSABLE` intents, which web pages can send. */
    @get:Input
    abstract val allowedBrowsable: SetProperty<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        val violations = ReleaseManifestRules.violations(
            mergedManifest.get().asFile.readText(),
            allowedExported.get(),
            allowedGuardPermissions.get(),
            allowedBrowsable.get(),
        )
        val reportFile: File = report.get().asFile
        reportFile.parentFile.mkdirs()
        reportFile.writeText(violations.joinToString(separator = "\n", postfix = "\n").ifBlank { "OK\n" })
        if (violations.isNotEmpty()) {
            throw GradleException("Release manifest check failed:\n" + violations.joinToString(separator = "\n") { "  - $it" })
        }
    }
}
