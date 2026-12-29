package io.github.johnnycube.pock8s.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.unit.dp
import io.github.johnnycube.pock8s.domain.usecase.descriptor.UserDescriptors
import io.github.johnnycube.pock8s.feature.settings.descriptors.DescriptorsSamples
import io.github.johnnycube.pock8s.feature.settings.descriptors.DescriptorsScreen
import io.github.johnnycube.pock8s.feature.settings.descriptors.DescriptorsState
import io.github.johnnycube.pock8s.feature.settings.licences.LicenceTextScreen
import io.github.johnnycube.pock8s.feature.settings.licences.LicencesScreen
import io.github.johnnycube.pock8s.feature.settings.licences.sampleList
import io.github.johnnycube.pock8s.feature.settings.licences.sampleText
import io.github.johnnycube.pock8s.ui.testing.assertRoomForTheTaskbar
import kotlin.test.Test

/** The end of each page of the settings scrolls clear of a tablet's floating taskbar. */
class SettingsEndTest {
    private fun assertRoom(page: @Composable () -> Unit) = assertRoomForTheTaskbar(hasScrollAction(), margin = 32.dp, page)

    @Test
    fun theSettings() = assertRoom { SettingsScreen(SettingsState(), onIntent = {}) }

    @Test
    fun theDescriptors() {
        val files = List(3) { DescriptorsSamples.files }.flatten()
        assertRoom { DescriptorsScreen(DescriptorsState(UserDescriptors.Listed(files)), onIntent = {}, onImport = {}) }
    }

    @Test
    fun theLicences() = assertRoom { LicencesScreen(sampleList(), onIntent = {}) }

    @Test
    fun aLicenceText() = assertRoom { LicenceTextScreen(sampleText("okhttp"), onIntent = {}) }
}
