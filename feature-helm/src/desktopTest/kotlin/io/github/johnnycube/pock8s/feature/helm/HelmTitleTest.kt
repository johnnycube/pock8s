package io.github.johnnycube.pock8s.feature.helm

import io.github.johnnycube.pock8s.ui.testing.assertShowsItsOwnTitle
import kotlin.test.Test

/** The focus goes to the title the screen shows, and the shell adds none of its own. */
class HelmTitleTest {
    @Test
    fun theReleasesShowTheirOwnTitle() = assertShowsItsOwnTitle("Helm releases") { HelmListScreen(HelmScreens.list(), onIntent = {}) }
}
