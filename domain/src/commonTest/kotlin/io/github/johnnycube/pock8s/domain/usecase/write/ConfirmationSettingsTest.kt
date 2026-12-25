package io.github.johnnycube.pock8s.domain.usecase.write

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.HoldAnswer
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.SettingsWrite
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ConfirmationSettingsTest {
    private val prod = ClusterId("prod")
    private val store = FakeClusterSettingsStore()
    private val change = ChangeHoldAnswer(store)

    @Test
    fun theAnswerIsStoredForThisClusterAndLeavesTheChartsAlone() = runTest {
        val off = PrometheusSetting(PrometheusMode.OFF)
        store.setPrometheus(prod, off)
        assertEquals(Outcome.Success(Unit), change(prod, HoldAnswer.TYPE))
        assertEquals(HoldAnswer.TYPE, store.holdAnswer(prod))
        assertEquals(off, store.reads.value.getValue(prod).settings.prometheus)
        assertEquals(HoldAnswer.HOLD, store.holdAnswer(ClusterId("other")))
        assertEquals(Outcome.Success(Unit), change(prod, HoldAnswer.HOLD))
        assertEquals(HoldAnswer.HOLD, store.holdAnswer(prod))
    }

    @Test
    fun whatIsNoAnswerAndADamagedDocumentAreRefused() = runTest {
        assertIs<Outcome.Failure>(change(prod, HoldAnswer.UNREADABLE))
        assertEquals(HoldAnswer.HOLD, store.holdAnswer(prod))
        store.refuse = SettingsWrite.DAMAGED
        assertIs<KubeFailure.Unexpected>(assertIs<Outcome.Failure>(change(prod, HoldAnswer.TYPE)).failure)
        store.refuse = null
        store.failure = IllegalStateException("the database is gone")
        assertEquals(Outcome.Failure(KubeFailure.LocalData(saving = true)), change(prod, HoldAnswer.TYPE))
    }
}
