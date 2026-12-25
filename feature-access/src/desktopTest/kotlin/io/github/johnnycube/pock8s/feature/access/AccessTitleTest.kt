package io.github.johnnycube.pock8s.feature.access

import io.github.johnnycube.pock8s.ui.testing.assertShowsItsOwnTitle
import kotlin.test.Test

/** The focus goes to the title the screen shows, and the shell adds none of its own. */
class AccessTitleTest {
    @Test
    fun theRulesShowTheirOwnTitle() = assertShowsItsOwnTitle("My access") { AccessScreen(AccessFixtures.incomplete(), onIntent = {}) }
}
