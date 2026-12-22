package io.github.johnnycube.pock8s.feature.detail.manifest

import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveNamespaces
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveSessionRenewals
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveVaultState
import io.github.johnnycube.pock8s.domain.usecase.manifest.ApplyManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.ForceManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.LeaveFieldsToOwners
import io.github.johnnycube.pock8s.domain.usecase.manifest.PrepareManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.PreviewManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.ReadManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.RemoveServerFields
import io.github.johnnycube.pock8s.domain.usecase.manifest.SealManifest
import io.github.johnnycube.pock8s.domain.usecase.reveal.RequestSealedReveal
import io.github.johnnycube.pock8s.domain.usecase.reveal.RevealSealedValue
import io.github.johnnycube.pock8s.domain.usecase.write.RequestWriteWindow
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The apply screen's use cases are exactly the read side (A4a) and the manifest's own write path (A4b): a prepare, its
 * dry run, the forced dry run that takes nothing but a conflict, the leave, the apply through the guard and the write
 * window, and the sealing of a Secret's values at entry with their reveal (A6). No other write (no delete, no standard
 * action, no edit) and no function type, through which one could be handed in as a lambda.
 */
class ApplyUseCasesArchitectureTest {
    private val useCases = listOf(
        ReadManifest::class.java,
        RemoveServerFields::class.java,
        ObserveClusters::class.java,
        ObserveNamespaces::class.java,
        ObserveVaultState::class.java,
        ObserveSessionRenewals::class.java,
        PrepareManifest::class.java,
        PreviewManifest::class.java,
        ForceManifest::class.java,
        LeaveFieldsToOwners::class.java,
        ApplyManifest::class.java,
        RequestWriteWindow::class.java,
        SealManifest::class.java,
        RequestSealedReveal::class.java,
        RevealSealedValue::class.java,
    )

    @Test
    fun theApplyScreensUseCasesAreTheReadSideAndTheManifestsWritePathOnly() {
        val constructors = ApplyUseCases::class.java.constructors
        assertEquals(1, constructors.size)
        assertEquals(useCases, constructors.single().parameterTypes.toList())
        // Instance fields: the compiler's static stability marker is no dependency.
        val fields = ApplyUseCases::class.java.declaredFields
            .filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) }
            .map { it.type }
        assertEquals(useCases.toSet(), fields.toSet(), "no other field, no function type")
    }
}
