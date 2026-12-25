package io.github.johnnycube.pock8s.feature.detail

import io.github.johnnycube.pock8s.feature.detail.edit.EditFixtures
import io.github.johnnycube.pock8s.feature.detail.manifest.ApplyFixtures
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.assertShowsItsOwnTitle
import kotlin.test.Test

/** The focus goes to the title the screen shows, and the shell adds none of its own. */
class ManifestTitlesTest {
    @Test
    fun aDetailShowsItsOwnTitle() {
        val live = DetailFixtures.describedDeployment()
        assertShowsItsOwnTitle(live.viewModel.state.value.ref.label) { live.Screen(ScreenshotSize.COMPACT) }
        assertShowsItsOwnTitle("deployment/api") { DetailFixtures.Screen(DetailFixtures.loading(), ScreenshotSize.COMPACT) }
    }

    @Test
    fun anEditShowsItsOwnTitle() {
        val live = EditFixtures.editing()
        assertShowsItsOwnTitle("Edit ${live.viewModel.state.value.ref.label}") { live.Screen() }
    }

    @Test
    fun anApplyShowsItsOwnTitle() {
        val live = ApplyFixtures.three()
        assertShowsItsOwnTitle("Apply a manifest") { live.Screen() }
    }
}
