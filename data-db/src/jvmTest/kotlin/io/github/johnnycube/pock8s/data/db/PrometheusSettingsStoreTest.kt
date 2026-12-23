package io.github.johnnycube.pock8s.data.db

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusSource
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Backlog M7-4: the per-cluster opt-in of the Prometheus charts, off by default, and the Service chosen. */
class PrometheusSettingsStoreTest {
    private val db = TestDatabase(EmptyCoroutineContext)
    private val clusters = SqlClusterRepository(db.database, EmptyCoroutineContext)
    private val store = SqlPrometheusSettingsStore(db.database, EmptyCoroutineContext)
    private val lab = Fixtures.cluster()
    private val source = PrometheusSource("monitoring", "prometheus-operated", "web")

    @Test
    fun `off by default, on with and without a choice, and off again removes the row`() = runTest {
        clusters.save(lab)
        store.observe(lab.id).test {
            assertEquals(PrometheusSetting.Off, awaitItem())
            store.save(lab.id, PrometheusSetting(enabled = true))
            assertEquals(PrometheusSetting(enabled = true), awaitItem())
            store.save(lab.id, PrometheusSetting(enabled = true, source = source))
            assertEquals(PrometheusSetting(enabled = true, source = source), awaitItem())
            store.save(lab.id, PrometheusSetting(enabled = false, source = source))
            assertEquals(PrometheusSetting.Off, awaitItem())
        }
        assertEquals(0, db.rows("prometheus_source"))
    }

    @Test
    fun `the setting goes with its cluster and none is kept for a cluster that is gone`() = runTest {
        clusters.save(lab)
        store.save(lab.id, PrometheusSetting(true, source))
        clusters.remove(lab.id)
        assertEquals(0, db.rows("prometheus_source"))
        store.save(ClusterId("never-there"), PrometheusSetting(true))
        assertEquals(0, db.rows("prometheus_source"))
    }

    @Test
    fun `an invalid Service is never stored or read back as a choice`() = runTest {
        clusters.save(lab)
        store.save(lab.id, PrometheusSetting(true, PrometheusSource("monitoring", "Prom:9090", "web")))
        assertEquals(PrometheusSetting(true), store.observe(lab.id).first())
        // Written past the store, as by hand: read as on without a choice, so it is never sent.
        db.driver.execute(null, "UPDATE prometheus_source SET namespace = 'a/b', service = 'p', port = 'web'", 0)
        assertEquals(PrometheusSetting(true), store.observe(lab.id).first())
        assertFailsWith<Exception> {
            db.driver.execute(null, "UPDATE prometheus_source SET namespace = 'm', service = NULL, port = 'web'", 0)
        }
    }
}
