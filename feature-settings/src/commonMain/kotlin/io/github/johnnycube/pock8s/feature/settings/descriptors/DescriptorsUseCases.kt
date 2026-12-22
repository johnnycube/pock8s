package io.github.johnnycube.pock8s.feature.settings.descriptors

import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveVaultState
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ImportDescriptorFile
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ObserveUserDescriptors
import io.github.johnnycube.pock8s.domain.usecase.descriptor.RemoveDescriptor
import io.github.johnnycube.pock8s.domain.usecase.descriptor.ReviewStoredDescriptor
import io.github.johnnycube.pock8s.domain.usecase.descriptor.TrustDescriptor
import io.github.johnnycube.pock8s.navigation.Navigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlin.coroutines.CoroutineContext

/**
 * The use cases of Settings › Descriptors, provided by the app graph; the navigator per call. [computation] reads and
 * checks a file (up to 256 KiB of YAML), off the main thread.
 */
class DescriptorsUseCases(
    val observeUserDescriptors: ObserveUserDescriptors,
    val importDescriptorFile: ImportDescriptorFile,
    val reviewStoredDescriptor: ReviewStoredDescriptor,
    val trustDescriptor: TrustDescriptor,
    val removeDescriptor: RemoveDescriptor,
    val observeVaultState: ObserveVaultState,
    val computation: CoroutineContext = Dispatchers.Default,
) {
    fun viewModel(
        navigator: Navigator,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    ): DescriptorsViewModel = DescriptorsViewModel(this, navigator, scope)
}
