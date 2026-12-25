package io.github.johnnycube.pock8s.domain.usecase.settings

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.RowSize
import io.github.johnnycube.pock8s.domain.testing.FakeAppSettingsStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ChangeRowSizeTest {
    private val store = FakeAppSettingsStore()

    @Test
    fun `rows and keys are compact until chosen otherwise and the choice is stored and observed`() = runTest {
        assertEquals(RowSize.COMPACT, ObserveAppSettings(store)().value.rowSize)
        listOf(RowSize.LARGE, RowSize.COMPACT).forEach { size ->
            assertEquals(Outcome.Success(Unit), ChangeRowSize(store)(size))
            assertEquals(size, ObserveAppSettings(store)().value.rowSize)
        }
    }

    @Test
    fun `a size the store cannot save is reported`() = runTest {
        store.failure = KubeFailure.Unexpected("settings file not writable")
        assertEquals(Outcome.Failure(KubeFailure.Unexpected("settings file not writable")), ChangeRowSize(store)(RowSize.LARGE))
        assertEquals(RowSize.COMPACT, store.settings.value.rowSize)
    }
}
