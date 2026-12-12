package io.github.johnnycube.pock8s.feature.detail.manifest

import io.github.johnnycube.pock8s.domain.usecase.browse.ObserveNamespaces
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveClusters
import io.github.johnnycube.pock8s.domain.usecase.cluster.ObserveVaultState
import io.github.johnnycube.pock8s.domain.usecase.manifest.ReadManifest
import io.github.johnnycube.pock8s.domain.usecase.manifest.RemoveServerFields
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Step A4a reads and checks a manifest and sends nothing: the screen's use cases are the read side only. No use case of
 * the write path (the write window, the guard, a prepare, a dry run, an apply) and no function type, through which one
 * could be handed in as a lambda. A4b widens this list on purpose, with its review.
 */
class ApplyUseCasesArchitectureTest {
    private val readSide = listOf(
        ReadManifest::class.java,
        RemoveServerFields::class.java,
        ObserveClusters::class.java,
        ObserveNamespaces::class.java,
        ObserveVaultState::class.java,
    )

    @Test
    fun theApplyScreensUseCasesAreTheReadSideOnly() {
        val constructors = ApplyUseCases::class.java.constructors
        assertEquals(1, constructors.size)
        assertEquals(readSide, constructors.single().parameterTypes.toList())
        // Instance fields: the compiler's static stability marker is no dependency.
        val fields = ApplyUseCases::class.java.declaredFields
            .filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) }
            .map { it.type }
        assertEquals(readSide.toSet(), fields.toSet(), "no other field, no function type")
    }
}
