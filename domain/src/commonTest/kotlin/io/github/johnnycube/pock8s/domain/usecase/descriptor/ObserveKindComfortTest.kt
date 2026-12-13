package io.github.johnnycube.pock8s.domain.usecase.descriptor

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.descriptor.ComfortCatalog
import io.github.johnnycube.pock8s.domain.descriptor.ComfortEntry
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.FakeDescriptorRuntime
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ObserveKindComfortTest {
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id
    private val session = sessions.session(cluster)
    private val widget = Fixtures.widgets.groupKind
    private val entry = ComfortEntry(widget, "widget", DescriptorOrigin.BUILT_IN, "pack-0")
    private val runtime = FakeDescriptorRuntime(ComfortCatalog(listOf(entry)))
    private val observe = ObserveKindComfort(sessions, runtime)

    @Test
    fun aServedKindGetsItsDescriptor() = runTest {
        session.discovery.ready(Fixtures.catalog)
        assertEquals(KindComfort.Applied(entry), observe(cluster, widget).first())
    }

    @Test
    fun thePreferredVersionDecidesAMismatch() = runTest {
        // The fixtures serve widgets in v1 (preferred) and v1beta1.
        runtime.publish(ComfortCatalog(listOf(entry.copy(versions = setOf("v1beta1")))))
        session.discovery.ready(Fixtures.catalog)
        assertEquals(KindComfort.Mismatch(entry.copy(versions = setOf("v1beta1")), "v1"), observe(cluster, widget).first())
    }

    @Test
    fun aKindTheClusterDoesNotServeIsGeneric() = runTest {
        session.discovery.ready(KindCatalog(listOf(Fixtures.pods)))
        assertEquals(KindComfort.None, observe(cluster, widget).first())
        assertEquals(KindComfort.None, observe(cluster, GroupKind("example.com", "Gadget")).first())
    }

    @Test
    fun nothingWhileDiscoveryLoadsThenTheVerdict() = runTest {
        observe(cluster, widget).test {
            expectNoEvents()
            session.discovery.ready(Fixtures.catalog)
            assertEquals(KindComfort.Applied(entry), awaitItem())
            // A new catalog follows at once: an import or a removal.
            runtime.publish(ComfortCatalog.Empty)
            assertEquals(KindComfort.None, awaitItem())
        }
    }

    @Test
    fun aFailedDiscoveryOrSessionIsGeneric() = runTest {
        session.discovery.state.value = DiscoveryState.Failed(KubeFailure.Unauthorized)
        assertEquals(KindComfort.None, observe(cluster, widget).first())
        val other = Fixtures.cluster(id = "other").id
        sessions.failures[other] = KubeFailure.Unauthorized
        assertEquals(KindComfort.None, observe(other, widget).first())
    }
}
