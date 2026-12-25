package io.github.johnnycube.pock8s.data.db

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.ClusterSettingsRead
import io.github.johnnycube.pock8s.domain.model.ConfirmationSetting
import io.github.johnnycube.pock8s.domain.model.HoldAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.PrometheusWarning
import io.github.johnnycube.pock8s.domain.model.SettingsWrite
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals

/** One settings document per cluster in the database. */
class ClusterSettingsStoreTest {
    private val db = TestDatabase(EmptyCoroutineContext)
    private val clusters = SqlClusterRepository(db.database, EmptyCoroutineContext)
    private val store = SqlClusterSettingsStore(db.database, EmptyCoroutineContext)
    private val lab = Fixtures.cluster()
    private val endpoint = PrometheusEndpoint("monitoring", "prometheus", "web")

    private suspend fun change(change: (PrometheusSetting) -> PrometheusSetting): SettingsWrite =
        store.update(lab.id) { it.copy(prometheus = change(it.prometheus)) }

    private fun stored(): String? = db.database.clusterSettingsQueries.selectClusterSettings(lab.id.value).executeAsOneOrNull()

    private fun write(document: String) = db.database.clusterSettingsQueries.upsertClusterSettings(lab.id.value, document)

    @Test
    fun `no document until something is set, and a change that changes nothing writes nothing`() = runTest {
        clusters.save(lab)
        store.observe(lab.id).test {
            assertEquals(ClusterSettingsRead(), awaitItem())
            assertEquals(SettingsWrite.SAVED, change { it })
            assertEquals(0, db.rows("cluster_settings"))
            change { it.copy(mode = PrometheusMode.CUSTOM, endpoint = endpoint) }
            assertEquals(PrometheusSetting(PrometheusMode.CUSTOM, endpoint), awaitItem().settings.prometheus)
        }
    }

    /** Two screens change two settings at once: neither writes back what it read before the other wrote. */
    @Test
    fun `two changes at once both stay and so does what the app does not know`() = runTest {
        clusters.save(lab)
        repeat(20) {
            write("""{"alerts":{"on":true},"version":2}""")
            withContext(Dispatchers.Default) {
                launch { change { it.copy(mode = PrometheusMode.OFF) } }
                launch { change { it.copy(dismissed = PrometheusWarning.SEVERAL) } }
            }
            assertEquals("""{"alerts":{"on":true},"metrics":{"dismissedWarning":"several","mode":"off"},"version":2}""", stored())
        }
    }

    @Test
    fun `a damaged document sends nothing and is never written over`() = runTest {
        clusters.save(lab)
        write("{broken")
        assertEquals(ClusterSettingsRead.Damaged, store.observe(lab.id).first())
        assertEquals(SettingsWrite.DAMAGED, change { it.copy(mode = PrometheusMode.AUTOMATIC) })
        assertEquals("{broken", stored())
    }

    @Test
    fun `the hold answer is stored beside the charts and a damaged document reads as unreadable and takes no change`() = runTest {
        clusters.save(lab)
        change { it.copy(mode = PrometheusMode.OFF) }
        val type = ConfirmationSetting(HoldAnswer.TYPE)
        assertEquals(SettingsWrite.SAVED, store.update(lab.id) { it.copy(confirmation = type) })
        assertEquals("""{"confirmation":{"hold":"type"},"metrics":{"mode":"off"},"version":1}""", stored())
        assertEquals(type, store.observe(lab.id).first().settings.confirmation)
        write("{broken")
        assertEquals(HoldAnswer.UNREADABLE, store.observe(lab.id).first().settings.confirmation.hold)
        assertEquals(SettingsWrite.DAMAGED, store.update(lab.id) { it.copy(confirmation = type) })
        assertEquals("{broken", stored())
    }

    /** A newer app's members may fill the document: the change is refused by name, and what is stored still reads. */
    @Test
    fun `a change without room is refused and nothing is written`() = runTest {
        clusters.save(lab)
        val head = """{"notes":""""
        // Two UTF-16 units each, one character for SQLite: its CHECK alone would let twice as much through.
        for (filler in listOf("x", "\uD83D\uDE80")) {
            val full = head + filler.repeat((65_530 - head.length) / filler.length) + "\"}"
            write(full)
            assertEquals(SettingsWrite.TOO_LARGE, change { it.copy(mode = PrometheusMode.OFF) })
            assertEquals(full, stored())
            assertEquals(ClusterSettingsRead(), store.observe(lab.id).first())
        }
    }

    /** Turning the charts off adds six: the section, its member and the version, each a name and a value. */
    @Test
    fun `a change that would hold too many values is refused and nothing is written`() = runTest {
        clusters.save(lab)
        fun document(values: Int) = """{"notes":[${List(values - 3) { "1" }.joinToString(",")}]}"""
        val full = document(4_091)
        write(full)
        assertEquals(SettingsWrite.TOO_LARGE, change { it.copy(mode = PrometheusMode.OFF) })
        assertEquals(full, stored())
        assertEquals(ClusterSettingsRead(), store.observe(lab.id).first())
        write(document(4_090))
        assertEquals(SettingsWrite.SAVED, change { it.copy(mode = PrometheusMode.OFF) })
        assertEquals(PrometheusMode.OFF, store.observe(lab.id).first().settings.prometheus.mode)
    }

    /** The app's own members nest three deep, so only a document that came from elsewhere can be too deep. */
    @Test
    fun `a document that nests too deep takes no change and one at the limit does`() = runTest {
        clusters.save(lab)
        fun document(depth: Int) = """{"notes":${"[".repeat(depth - 1)}${"]".repeat(depth - 1)}}"""
        write(document(17))
        assertEquals(SettingsWrite.DAMAGED, change { it.copy(mode = PrometheusMode.OFF) })
        assertEquals(document(17), stored())
        write(document(16))
        assertEquals(SettingsWrite.SAVED, change { it.copy(mode = PrometheusMode.CUSTOM, endpoint = endpoint) })
        assertEquals(endpoint, store.observe(lab.id).first().settings.prometheus.endpoint)
    }

    @Test
    fun `the document goes with its cluster and none is kept for a cluster that is gone`() = runTest {
        clusters.save(lab)
        change { it.copy(mode = PrometheusMode.OFF) }
        assertEquals(1, db.rows("cluster_settings"))
        clusters.remove(lab.id)
        assertEquals(0, db.rows("cluster_settings"))
        assertEquals(SettingsWrite.CLUSTER_GONE, change { it.copy(mode = PrometheusMode.OFF) })
        assertEquals(SettingsWrite.CLUSTER_GONE, store.update(ClusterId("never-there")) { it })
        assertEquals(0, db.rows("cluster_settings"))
    }
}
