package io.github.johnnycube.pock8s.feature.events

import io.github.johnnycube.pock8s.ui.testing.assertShowsItsOwnTitle
import kotlin.test.Test

/** The focus goes to the title the screen shows, and the shell adds none of its own. */
class EventsTitleTest {
    @Test
    fun theEventsShowTheirOwnTitle() = assertShowsItsOwnTitle("Events") { EventsScreen(EventsFixtures.ready(), onIntent = {}) }
}
