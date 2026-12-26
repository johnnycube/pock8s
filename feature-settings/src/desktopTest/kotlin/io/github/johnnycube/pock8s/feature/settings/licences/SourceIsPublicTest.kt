package io.github.johnnycube.pock8s.feature.settings.licences

import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Where the source is stands in the Licences screen's intro, in the README and on the website, with one address, and none
 * of them speaks of a private repository. Gradle runs a test in its module's directory.
 */
class SourceIsPublicTest {
    private val address = "github.com/johnnycube/pock8s"

    private fun text(path: String): String = File("..", path).readText()

    @Test
    fun `the Licences screen names the address of the source after the licence`() {
        val intro = text("feature-settings/src/commonMain/composeResources/values/strings.xml")
            .substringAfter("<string name=\"licences_intro\">")
            .substringBefore("</string>")

        assertContains(intro, "pock8s is licensed under the Apache License 2.0. Its source is on GitHub, at $address.")
    }

    @Test
    fun `the website links to the source in its menu, its footer and its licence pages`() {
        val config = text("site/hugo.yaml")

        assertContains(config, Regex("(?m)^  sourcePublic: true$"))
        assertContains(config, Regex("(?m)^  repoURL: https://$address$"))
        assertContains(config, Regex("(?m)^ {4}- \\{ name: GitHub, .*url: \"https://$address\""))
        assertContains(text("site/content/licences.md"), "The source is on [GitHub](https://$address).")
        assertContains(text("site/content/docs/app-licences.md"), "[GitHub](https://$address)")
    }

    @Test
    fun `no public text says that the repository is private`() {
        val pages = File("../site/content").walk().filter { it.extension == "md" }.toList()
        // The notes of the releases before 1.0.0 stay as they were written.
        val notes = File("../docs/releases").listFiles().orEmpty().filter { it.name.matches(Regex("unreleased\\.md|v[1-9].*\\.md")) }
        val files = pages + notes + listOf("README.md", "SECURITY.md", "CONTRIBUTING.md").map { File("..", it) }

        assertTrue(notes.isNotEmpty(), "No release notes found in docs/releases")
        assertEquals(emptyList(), files.filter { saysPrivate(it.readText()) }.map { it.path })
    }

    @Test
    fun `sentences that call the source private are found`() {
        listOf(
            "this repository, which stays private until\nthe source is published",
            "The source is not public yet.",
            "The repository is not yet public.",
            "The repository is still private.",
            "Obtainium needs a GitHub token.",
        ).forEach { assertTrue(saysPrivate(it), it) }
        assertFalse(saysPrivate("The source is public. Obtainium needs no GitHub token."))
    }

    private val untrue = Regex(
        "(repository|source)[^.]{0,40} (is|stays) (still )?(private|not (yet )?public)|once the (repository|source) is public|" +
            "source will be published|needs a GitHub token",
    )

    private fun saysPrivate(text: String): Boolean = untrue.containsMatchIn(text.replace(Regex("\\s+"), " "))
}
