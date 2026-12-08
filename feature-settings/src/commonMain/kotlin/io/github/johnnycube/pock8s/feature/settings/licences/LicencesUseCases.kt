package io.github.johnnycube.pock8s.feature.settings.licences

import io.github.johnnycube.pock8s.domain.usecase.settings.ReadLicenceFile
import io.github.johnnycube.pock8s.navigation.Navigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** The use case of the Licences screens, provided by the app graph; the navigator and the route's id per call. */
class LicencesUseCases(readLicenceFile: ReadLicenceFile) {
    private val catalogue = LicenceCatalogue(readLicenceFile)

    fun viewModel(
        navigator: Navigator,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): LicencesViewModel = LicencesViewModel(catalogue, navigator, scope)

    fun textViewModel(
        id: String,
        navigator: Navigator,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): LicenceTextViewModel = LicenceTextViewModel(id, catalogue, navigator, scope)
}
