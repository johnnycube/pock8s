package io.github.johnnycube.pock8s.feature.portforward

import androidx.compose.ui.platform.UriHandler
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Open on a phone without a browser closed the app: Compose's handler throws where no app takes the address. */
class AddressOpenerTest {
    private val opened = mutableListOf<String>()
    private var failure: RuntimeException? = IllegalArgumentException("Can't open it")
    private val opener = AddressOpener(
        object : UriHandler {
            override fun openUri(uri: String) {
                failure?.let { throw it }
                opened += uri
            }
        },
    )

    @Test
    fun anAddressNoAppOpensIsNamedUntilOneDoes() {
        opener.open(ADDRESS)
        assertEquals(ADDRESS, opener.unopened)
        failure = IllegalStateException("kept from pock8s")
        opener.open(ADDRESS)
        assertEquals(ADDRESS, opener.unopened)
        failure = null
        opener.open(ADDRESS)
        assertNull(opener.unopened)
        assertEquals(listOf(ADDRESS), opened)
    }

    private companion object {
        const val ADDRESS = "http://127.0.0.1:41873"
    }
}
