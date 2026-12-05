package io.github.johnnycube.pock8s.domain.usecase.browse

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HistoryType
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PickerHistory
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val lab = ClusterId("lab")

class ObserveHistoryTest {
    private val navigation = FakeNavigationStateStore()

    @Test
    fun combinesFavouritesAndTheLastTenRecents() = runTest {
        ObserveHistory(navigation)(lab, HistoryType.NAMESPACE).test {
            assertEquals(PickerHistory(), awaitItem())
            navigation.setFavourite(lab, HistoryType.NAMESPACE, "payments", favourite = true)
            assertEquals(PickerHistory(favourites = listOf("payments")), awaitItem())
            navigation.recentList(lab, HistoryType.NAMESPACE).value = (1..12).map { "ns-$it" }
            assertEquals(PickerHistory(listOf("payments"), (1..10).map { "ns-$it" }), awaitItem())
        }
    }

    @Test
    fun keepsTypesApart() = runTest {
        navigation.touchRecent(lab, HistoryType.KIND, "Pod")
        ObserveHistory(navigation)(lab, HistoryType.COMMAND).test {
            assertEquals(PickerHistory(), awaitItem())
        }
    }
}

class SetFavouriteTest {
    private val navigation = FakeNavigationStateStore()
    private val setFavourite = SetFavourite(navigation)

    @Test
    fun pinsAndUnpins() = runTest {
        assertEquals(Outcome.Success(Unit), setFavourite(lab, HistoryType.COMMAND, "po -l app=api", favourite = true))
        assertEquals(listOf("po -l app=api"), navigation.favouriteList(lab, HistoryType.COMMAND).value)
        assertEquals(Outcome.Success(Unit), setFavourite(lab, HistoryType.COMMAND, "po -l app=api", favourite = false))
        assertTrue(navigation.favouriteList(lab, HistoryType.COMMAND).value.isEmpty())
    }

    @Test
    fun refusesValuesThatCannotBeWhatTheyClaim() = runTest {
        assertEquals(
            Outcome.Failure(KubeFailure.InvalidName("Not_A_Namespace")),
            setFavourite(lab, HistoryType.NAMESPACE, "Not_A_Namespace", true),
        )
        assertTrue(setFavourite(lab, HistoryType.COMMAND, " ", true) is Outcome.Failure)
        assertTrue(setFavourite(lab, HistoryType.KIND, "x".repeat(300), true) is Outcome.Failure)
        assertTrue(navigation.favouriteList(lab, HistoryType.NAMESPACE).value.isEmpty())
    }
}

class RecordPaletteCommandTest {
    private val navigation = FakeNavigationStateStore()
    private val record = RecordPaletteCommand(navigation)

    @Test
    fun remembersTrimmedCommandsMostRecentFirst() = runTest {
        record(lab, "  po kube-system ")
        record(lab, ":deploy")
        record(lab, "po kube-system")
        assertEquals(listOf("po kube-system", ":deploy"), navigation.recentList(lab, HistoryType.COMMAND).value)
    }

    @Test
    fun ignoresBlankAndOverlongInput() = runTest {
        record(lab, "   ")
        record(lab, "x".repeat(RecordPaletteCommand.MAX_LENGTH + 1))
        assertTrue(navigation.recentList(lab, HistoryType.COMMAND).value.isEmpty())
    }
}
