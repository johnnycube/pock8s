package io.github.johnnycube.pock8s.domain.usecase.prometheus

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import io.github.johnnycube.pock8s.domain.model.SettingsWrite
import io.github.johnnycube.pock8s.domain.testing.FakeClusterRepository
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakePrometheusDecoder
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** What the user sets for the charts of a cluster. */
class PrometheusSettingsTest {
    private val cluster = Fixtures.cluster().id
    private val store = FakeClusterSettingsStore()
    private val sessions = FakeClusterSessions()
    private val endpoint = PrometheusEndpoint("monitoring", "prometheus", "web")

    private fun TestScope.detections() =
        PrometheusDetections(sessions, store, FakeClusterRepository(), FakePrometheusDecoder(), TestTime(), backgroundScope)

    @Test
    fun automaticUntilTheUserSaysOtherwiseAndTheEndpointStaysWhenItIsNotUsed() = runTest {
        val detections = detections()
        assertEquals(PrometheusSetting(), ObserveClusterSettings(store)(cluster).first().settings.prometheus)
        SavePrometheusEndpoint(store, detections)(cluster, endpoint)
        assertEquals(PrometheusSetting(PrometheusMode.CUSTOM, endpoint), store.prometheus(cluster))
        ChangePrometheusMode(store, detections)(cluster, PrometheusMode.OFF)
        assertEquals(PrometheusSetting(PrometheusMode.OFF, endpoint), store.prometheus(cluster))
    }

    @Test
    fun aChangeBringsAWarningPutAwayBackAndTheSameChoiceDoesNot() = runTest {
        val detections = detections()
        val dismiss = DismissPrometheusWarning(store, detections)
        dismiss(cluster, PrometheusWarning.SEVERAL)
        ChangePrometheusMode(store, detections)(cluster, PrometheusMode.AUTOMATIC)
        assertEquals(PrometheusWarning.SEVERAL, store.prometheus(cluster).dismissed)
        ChangePrometheusMode(store, detections)(cluster, PrometheusMode.OFF)
        assertEquals(null, store.prometheus(cluster).dismissed)
        dismiss(cluster, PrometheusWarning.NOT_INSTALLED)
        SavePrometheusEndpoint(store, detections)(cluster, endpoint)
        assertEquals(null, store.prometheus(cluster).dismissed)
        dismiss(cluster, PrometheusWarning.NOT_INSTALLED)
        dismiss(cluster, null)
        assertEquals(null, store.prometheus(cluster).dismissed)
    }

    @Test
    fun whatIsNoEndpointOrNoChoiceIsRefused() = runTest {
        val detections = detections()
        assertIs<Outcome.Failure>(SavePrometheusEndpoint(store, detections)(cluster, endpoint.copy(service = "Prom/../x")))
        assertIs<Outcome.Failure>(SavePrometheusEndpoint(store, detections)(cluster, endpoint.copy(pathPrefix = "/..")))
        assertIs<Outcome.Failure>(ChangePrometheusMode(store, detections)(cluster, PrometheusMode.UNREADABLE))
        assertEquals(emptyMap(), store.reads.value)
    }

    /** As every use case the cluster's settings start: a database that cannot be written is said, it does not end the app. */
    @Test
    fun whatCannotBeStoredIsAFailureTheScreenShows() = runTest {
        val detections = detections()
        store.failure = IllegalStateException("SQLITE_FULL")
        val shown = Outcome.Failure(KubeFailure.LocalData(saving = true))
        assertEquals(shown, ChangePrometheusMode(store, detections)(cluster, PrometheusMode.OFF))
        assertEquals(shown, SavePrometheusEndpoint(store, detections)(cluster, endpoint))
        assertEquals(shown, DismissPrometheusWarning(store, detections)(cluster, PrometheusWarning.SEVERAL))
        store.failure = null
        for (refusal in listOf(SettingsWrite.DAMAGED, SettingsWrite.CLUSTER_GONE)) {
            store.refuse = refusal
            assertIs<Outcome.Failure>(ChangePrometheusMode(store, detections)(cluster, PrometheusMode.OFF))
        }
        assertEquals(emptyMap(), store.reads.value)
    }
}
