package io.github.johnnycube.pock8s.feature.settings

import io.github.johnnycube.pock8s.feature.settings.descriptors.DescriptorsScreen
import io.github.johnnycube.pock8s.feature.settings.descriptors.DescriptorsState
import io.github.johnnycube.pock8s.feature.settings.licences.LicenceTextScreen
import io.github.johnnycube.pock8s.feature.settings.licences.LicenceTextState
import io.github.johnnycube.pock8s.feature.settings.licences.LicencesScreen
import io.github.johnnycube.pock8s.feature.settings.licences.LicencesState
import io.github.johnnycube.pock8s.ui.testing.assertShowsItsOwnTitle
import kotlin.test.Test

/** The focus goes to the title the screen shows, and the shell adds none of its own. */
class SettingsTitlesTest {
    @Test
    fun theSettingsShowTheirOwnTitle() = assertShowsItsOwnTitle("Settings") { SettingsScreen(SettingsState(), onIntent = {}) }

    @Test
    fun theLicencesShowTheirOwnTitle() = assertShowsItsOwnTitle("Licences") { LicencesScreen(LicencesState(), onIntent = {}) }

    @Test
    fun aLicenceTextShowsItsOwnTitle() =
        assertShowsItsOwnTitle("Licences") { LicenceTextScreen(LicenceTextState.Loading, onIntent = {}) }

    @Test
    fun theDescriptorsShowTheirOwnTitle() =
        assertShowsItsOwnTitle("Descriptors") { DescriptorsScreen(DescriptorsState(), onIntent = {}, onImport = {}) }
}
