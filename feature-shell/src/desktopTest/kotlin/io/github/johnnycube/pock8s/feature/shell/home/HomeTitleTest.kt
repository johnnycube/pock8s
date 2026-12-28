package io.github.johnnycube.pock8s.feature.shell.home

import io.github.johnnycube.pock8s.ui.testing.assertShowsItsOwnTitle
import kotlin.test.Test

/** The focus goes to the first heading the screen shows, and the shell adds none of its own. */
class HomeTitleTest {
    @Test
    fun homeShowsItsOwnTitle() {
        val shell = HomeSamples.shell(null)
        assertShowsItsOwnTitle("Needs attention · 7") { HomeScreen(shell.clusters, shell.ready, onIntent = {}, home = HomeSamples.mixed) }
    }

    /** Where the focus goes when the last cluster was removed. */
    @Test
    fun anEmptyHomeShowsItsOwnTitle() = assertShowsItsOwnTitle("No clusters yet") { HomeScreen(emptyList(), true, onIntent = {}) }
}
