package io.github.johnnycube.pock8s.app.platform

import io.github.johnnycube.pock8s.domain.testing.ShippedSources
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The app has one way to its own web pages: `AndroidWebBrowser`, which takes a `WebLink`, a fixed address (spec, "Links to
 * the web"; `OpenWebLinkTest` holds the list). The other files of the main code, Kotlin or Java, that may name a way to open
 * or to request an address are listed with what they open, and so are those that start an activity and those that name an
 * address of the author's or GitHub's. These are word lists over the sources, not a proof: a way under a name they lack, an
 * alias or reflection is left to review.
 */
class WebLinkArchitectureTest {
    @get:Rule
    val plants = TemporaryFolder()

    private val repository = File("..").canonicalFile

    private val ways = Regex(
        "ACTION_VIEW|ACTION_DEFAULT|ACTION_WEB_SEARCH|CATEGORY_APP_BROWSER|android\\.intent\\.action\\.(?:VIEW|WEB_SEARCH)|" +
            "parseUri|\\bUri\\.parse|\\btoUri\\(|UriHandler|openUri|LinkAnnotation\\.Url|UrlAnnotation|" +
            "URLSpan|Linkify|CustomTabsIntent|launchUrl|WebView|fromHtml|" +
            "\\bURL\\(|openConnection|URLConnection|openStream|DownloadManager|OkHttpClient|HttpClient\\b|Request\\.Builder",
    )
    private val starts = Regex("(?i)startActivit|startIntentSender|PendingIntent")
    private val addresses = Regex("https?://[^\\s\"]*(?:johanneskueber\\.com|github\\.com)")

    /** The Kotlin and Java files the app is made of: the build logic and the modules for tests are not in it. */
    private fun sources(root: File): List<File> = ShippedSources.files(root, setOf("kt", "java"))
        .filter { file -> NOT_IN_THE_APP.none { file.relativeTo(root).invariantSeparatorsPath.startsWith(it) } }
        .toList()

    private fun isComment(line: String): Boolean = line.startsWith("*") || line.startsWith("//") || line.startsWith("/*")

    /** The files whose code matches [pattern]: whole-line comments are left out, code behind a block comment is not. */
    private fun naming(pattern: Regex, sources: List<File> = sources(repository)): Set<String> = sources.filter { file ->
        file.readLines().map { it.replace(Regex("/\\*.*?\\*/"), "").trim() }.any { !isComment(it) && pattern.containsMatchIn(it) }
    }.map { it.name }.toSet()

    @Test
    fun `only the listed files name a way to open a web address`() {
        assertTrue(sources(repository).size > 100, "the sources are read")
        val listed = mapOf(
            "AndroidWebBrowser.kt" to "the app's own links, each a WebLink",
            "CustomTabsLoginBrowser.kt" to "the login page of a cluster's identity provider",
            "AddressOpener.kt" to "the address of a port-forward on the device itself",
            "LoginLinkActivity.kt" to "opens nothing: it takes the login's link that the browser hands back",
        )
        assertEquals(listed.keys, naming(ways))
    }

    @Test
    fun `only the listed files start an activity`() {
        val listed = mapOf(
            "AndroidWebBrowser.kt" to "the browser",
            "AndroidKubeconfigPickers.kt" to "the QR scanner",
            "LoginLinkActivity.kt" to "pock8s itself, after a login",
            "OpenClusterActivity.kt" to "pock8s itself, for another app's request",
            "ForwardNotifications.kt" to "pock8s itself and its service, from the notification",
            "AppSettingsPage.kt" to "pock8s's page in the system settings",
            "AndroidNotificationAccess.kt" to "pock8s's notifications in the system settings",
        )
        assertEquals(listed.keys, naming(starts))
    }

    @Test
    fun `only the links and the login's return name an address`() {
        assertEquals(setOf("WebLink.kt", "Auth.kt"), naming(addresses))
    }

    private fun plant(name: String, code: String, set: String = "main"): List<File> {
        val root = plants.newFolder()
        root.resolve("feature/src/$set/$name").apply { parentFile.mkdirs() }.writeText(code)
        return sources(root)
    }

    @Test
    fun `the ways are found`() {
        listOf(
            "startActivity(Intent(Intent.ACTION_VIEW, uri))",
            "val i = Intent(\"android.intent.action.VIEW\")",
            "val i = Intent.parseUri(\"https://example.com\", 0)",
            "val i = Intent(Intent.ACTION_DEFAULT, uri)",
            "val i = Intent().setData(Uri.parse(text))",
            "val i = Intent().setData(text.toUri())",
            "CustomTabsIntent.Builder().build().launchUrl(context, uri)",
            "URL(text).openConnection()",
            "val c = java.net.URL(text)",
            "LocalUriHandler.current.openUri(url)",
            "withLink(LinkAnnotation.Url(url)) { }",
            "/* a comment */ view.context.startActivity(Intent(Intent.ACTION_VIEW, uri))",
        ).forEach { code -> assertEquals(setOf("Plant.kt"), naming(ways, plant("Plant.kt", code)), code) }
    }

    @Test
    fun `a Java file is read and a start without a listed way is found`() {
        assertEquals(setOf("Plant.java"), naming(ways, plant("Plant.java", "context.startActivity(new Intent(Intent.ACTION_VIEW, uri));")))
        assertEquals(setOf("Plant.kt"), naming(starts, plant("Plant.kt", "context.startActivity(intent)")))
    }

    @Test
    fun `a comment and a test are no way`() {
        assertEquals(emptySet(), naming(ways, plant("Plant.kt", "/**\n * ACTION_VIEW\n */\n// openUri\nval a = 1")))
        assertTrue(plant("Plant.kt", "ACTION_VIEW", set = "desktopTest").isEmpty())
    }

    private companion object {
        val NOT_IN_THE_APP = listOf("build-logic/", "domain-testing/", "ui-testing/")
    }
}
