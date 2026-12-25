package io.github.johnnycube.pock8s.feature.portforward

import io.github.johnnycube.pock8s.ui.testing.assertShowsItsOwnTitle
import kotlin.test.Test

/** The focus goes to the title the screen shows, and the shell adds none of its own. */
class ActivityTitleTest {
    @Test
    fun theActivityShowsItsOwnTitle() = assertShowsItsOwnTitle("Activity") {
        ActivityScreen(ActivityScreenState(emptyList()), onIntent = {})
    }
}
