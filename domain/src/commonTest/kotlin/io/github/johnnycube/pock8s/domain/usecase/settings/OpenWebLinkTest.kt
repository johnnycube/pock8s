package io.github.johnnycube.pock8s.domain.usecase.settings

import io.github.johnnycube.pock8s.domain.model.WebLink
import io.github.johnnycube.pock8s.domain.testing.FakeWebBrowser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OpenWebLinkTest {
    private val browser = FakeWebBrowser()
    private var unlocked = true
    private val open = OpenWebLink(browser) { unlocked }

    /** The allow-list of the app's links to the web. A new address needs a decision, not only a line. */
    @Test
    fun theAppLinksToThisAddressAndNoOther() {
        assertEquals(listOf("https://pock8s.johanneskueber.com/privacy/"), WebLink.entries.map { it.url })
    }

    @Test
    fun theAddressShownIsTheOneOpenedWithoutItsScheme() {
        WebLink.entries.forEach { assertEquals(it.url, "https://" + it.address) }
    }

    @Test
    fun theBrowserGetsTheLinkAndTheAnswerSaysWhetherThereIsOne() {
        assertEquals(true, open(WebLink.PRIVACY))
        assertEquals(listOf(WebLink.PRIVACY), browser.opened.toList())
        browser.installed = false
        assertEquals(false, open(WebLink.PRIVACY))
        assertEquals(listOf(WebLink.PRIVACY), browser.opened.toList())
    }

    @Test
    fun nothingIsOpenedWhileLocked() {
        unlocked = false
        assertNull(open(WebLink.PRIVACY))
        assertEquals(emptyList(), browser.opened.toList())
    }
}
