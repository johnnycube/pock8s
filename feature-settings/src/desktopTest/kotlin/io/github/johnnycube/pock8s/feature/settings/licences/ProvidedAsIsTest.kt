package io.github.johnnycube.pock8s.feature.settings.licences

import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertTrue

/**
 * That pock8s is provided as is stands beside every licence and where the security is the subject, in the words poctos
 * uses: the Licences screen's intro, the README, SECURITY.md, the website's warning and its security, licences and
 * licences-in-the-app pages. A change in one place alone fails. Gradle runs a test in its module's directory.
 */
class ProvidedAsIsTest {
    private val asIs = "pock8s is provided as is, without warranty. It is developed with the best intentions and with security in " +
        "mind, but no guarantees are given."

    /** The text of a file with its line breaks, the quote marks of a Markdown alert included, as single spaces. */
    private fun plain(path: String): String = File(path).readText().replace(Regex("\\s*\n(>\\s*)?"), " ")

    @Test
    fun `the Licences screen says it before the list`() {
        val strings = File("src/commonMain/composeResources/values/strings.xml").readText()
        val intro = strings.substringAfter("<string name=\"licences_intro\">").substringBefore("</string>")

        assertContains(intro, asIs)
        assertTrue(intro.indexOf("Apache License 2.0") < intro.indexOf(asIs), intro)
    }

    @Test
    fun `the README, SECURITY_md and the website say it in the same words`() {
        val files = listOf(
            "../README.md",
            "../SECURITY.md",
            "../site/content/security.md",
            "../site/content/licences.md",
            "../site/hugo.yaml",
        )
        for (path in files) {
            assertContains(plain(path), asIs, message = path)
        }
    }

    /** The guide's page on the screen says it beside the licence, as poctos's does. */
    @Test
    fun `the guide's page on the Licences screen says it beside the licence`() {
        val page = plain("../site/content/docs/app-licences.md")

        assertContains(page, "pock8s is licensed under the Apache License 2.0")
        assertContains(page, "It is provided as is, without warranty.")
    }
}
