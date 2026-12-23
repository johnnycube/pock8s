package io.github.johnnycube.pock8s.domain.usecase.prometheus

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetectedService
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusSource
import io.github.johnnycube.pock8s.domain.model.ServicePortInfo
import io.github.johnnycube.pock8s.domain.port.PrometheusSettingsStore
import io.github.johnnycube.pock8s.domain.testing.FakePrometheusSettingsStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** The opt-in and the choice of the Service (M7-4). */
class PrometheusSettingsTest {
    private val cluster = Fixtures.cluster().id
    private val store = FakePrometheusSettingsStore()
    private val source = PrometheusSource("monitoring", "prometheus", "web")

    @Test
    fun offByDefaultAndTurningItOffForgetsTheChoice() = runTest {
        assertEquals(PrometheusSetting.Off, ObservePrometheusSetting(store)(cluster).first())
        ChangePrometheusEnabled(store)(cluster, true)
        assertEquals(PrometheusSetting(true), store.observe(cluster).first())
        ChoosePrometheusSource(store)(cluster, source)
        assertEquals(PrometheusSetting(true, source), store.observe(cluster).first())
        ChangePrometheusEnabled(store)(cluster, true)
        assertEquals(source, store.observe(cluster).first().source, "turning on what is on keeps the choice")
        ChangePrometheusEnabled(store)(cluster, false)
        ChangePrometheusEnabled(store)(cluster, true)
        assertNull(store.observe(cluster).first().source)
    }

    @Test
    fun aChoiceNeedsTheChartsOnAndAValidService() = runTest {
        assertIs<Outcome.Failure>(ChoosePrometheusSource(store)(cluster, source))
        assertEquals(PrometheusSetting.Off, store.observe(cluster).first(), "a stale screen cannot turn them on")
        ChangePrometheusEnabled(store)(cluster, true)
        assertIs<Outcome.Failure>(ChoosePrometheusSource(store)(cluster, PrometheusSource("monitoring", "Prom/../x", "web")))
        assertIs<Outcome.Failure>(ChoosePrometheusSource(store)(cluster, PrometheusSource("monitoring", "prometheus", "0")))
        assertNull(store.observe(cluster).first().source)
    }

    /** As every use case the cluster's settings start: a database that cannot be written is said, it does not end the app. */
    @Test
    fun aDatabaseThatCannotBeWrittenIsAFailureTheScreenShows() = runTest {
        val broken = object : PrometheusSettingsStore by store {
            override suspend fun save(cluster: ClusterId, setting: PrometheusSetting) = throw IllegalStateException("SQLITE_FULL")
        }
        val shown = Outcome.Failure(KubeFailure.LocalData(saving = true))
        assertEquals(shown, ChangePrometheusEnabled(broken)(cluster, true))
        ChangePrometheusEnabled(store)(cluster, true)
        assertEquals(shown, ChoosePrometheusSource(broken)(cluster, source))
    }

    @Test
    fun theDetectionPrefersTheWebPortThen9090ThenTheOnlyPort() {
        fun of(vararg ports: ServicePortInfo) = ObservePrometheus.sourceOf(DetectedService("m", "p", ports.toList()))?.port
        assertEquals("web", of(ServicePortInfo("reloader-web", 8080), ServicePortInfo("web", 9090)))
        assertEquals("http-web", of(ServicePortInfo("http", 80), ServicePortInfo("http-web", 9090)))
        assertEquals("9090", of(ServicePortInfo(null, 9090), ServicePortInfo("grpc", 10901)))
        assertEquals("8080", of(ServicePortInfo(null, 8080)))
        assertEquals("metrics", of(ServicePortInfo("metrics", 8080)))
        assertNull(of(ServicePortInfo("a", 1), ServicePortInfo("b", 2)))
        assertNull(of())
    }
}
