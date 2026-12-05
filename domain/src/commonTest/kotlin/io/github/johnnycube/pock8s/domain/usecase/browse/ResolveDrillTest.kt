package io.github.johnnycube.pock8s.domain.usecase.browse

import io.github.johnnycube.pock8s.domain.drill.DrillTarget
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.ContextChange
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceRow
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.RowKey
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ResolveDrillTest {
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id
    private val resources = sessions.session(cluster).resources
    private val drill = ResolveDrill(sessions)

    private fun row(ref: ObjectRef, uid: String? = "uid-${ref.name}") =
        ResourceRow(RowKey.of(uid, ref), ref, uid, listOf(CellValue.Text(ref.name)), HealthVerdict(HealthState.HEALTHY))

    private suspend fun drillInto(type: ResourceType, detail: ObjectDetail) = run {
        resources.obj(detail.ref).value = ObjectState.Ready(detail)
        drill(cluster, type, row(detail.ref))
    }

    private fun pods(selector: String, namespace: String = "shop") =
        Outcome.Success(
            DrillResolution.Navigate(
                NavTarget.ResourceList(cluster, GroupKind.POD, NamespaceScope.Named(namespace), ListFilter.Label(selector)),
            ),
        )

    @Test
    fun workloadsAndServicesDrillToTheirPods() = runTest {
        assertEquals(pods("app=api,tier in (web)"), drillInto(Fixtures.deployments, Fixtures.deploymentDetail()))
        assertEquals(pods("app=api"), drillInto(Fixtures.services, Fixtures.serviceDetail()))
    }

    @Test
    fun unknownCrdsWithScaleUseTheScaleSelector() = runTest {
        val ref = Fixtures.widgetDetail().ref
        resources.scaleSelectors[ref] = Outcome.Success("app=blue")
        assertEquals(pods("app=blue"), drill(cluster, Fixtures.widgets, row(ref)))
        resources.scaleSelectors[ref] = Outcome.Success(null)
        assertEquals(Outcome.Success(DrillResolution.Navigate(NavTarget.Detail(cluster, ref))), drill(cluster, Fixtures.widgets, row(ref)))
    }

    @Test
    fun nodesCronJobsPodsAndNamespaces() = runTest {
        val node = ObjectRef(GroupKind.NODE, null, "node-1")
        assertEquals(
            Outcome.Success(
                DrillResolution.Navigate(
                    NavTarget.ResourceList(cluster, GroupKind.POD, NamespaceScope.All, fieldSelector = "spec.nodeName=node-1"),
                ),
            ),
            drill(cluster, Fixtures.nodes, row(node)),
        )
        val cron = ObjectRef(GroupKind.CRON_JOB, "shop", "nightly")
        assertEquals(
            Outcome.Success(
                DrillResolution.Navigate(
                    NavTarget.ResourceList(cluster, GroupKind.JOB, NamespaceScope.Named("shop"), ownerUid = "uid-nightly"),
                ),
            ),
            drill(cluster, Fixtures.cronJobs, row(cron)),
        )
        val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
        assertEquals(
            Outcome.Success(DrillResolution.Navigate(NavTarget.Detail(cluster, pod, DetailTab.CONTAINERS))),
            drill(cluster, Fixtures.pods, row(pod)),
        )
        val ns = ObjectRef(GroupKind.NAMESPACE, null, "payments")
        assertEquals(
            Outcome.Success(DrillResolution.ChangeContext(ContextChange(namespace = NamespaceScope.Named("payments")))),
            drill(cluster, Fixtures.namespaces, row(ns)),
        )
    }

    @Test
    fun aDescriptorTargetWinsAndEverythingElseOpensTheDetail() = runTest {
        val secret = ObjectRef(GroupKind.SECRET, "shop", "db")
        assertEquals(
            Outcome.Success(DrillResolution.Navigate(NavTarget.Detail(cluster, secret))),
            drill(cluster, Fixtures.secrets, row(secret)),
        )
        val widget = Fixtures.widgetDetail().ref
        assertEquals(
            Outcome.Success(DrillResolution.Navigate(NavTarget.Detail(cluster, widget, DetailTab.CONTAINERS))),
            drill(cluster, Fixtures.widgets, row(widget), DrillTarget.Containers),
        )
    }

    @Test
    fun aDeletedObjectOrClosedGateIsReported() = runTest {
        val ref = Fixtures.deploymentDetail().ref
        resources.obj(ref).value = ObjectState.Deleted(null)
        assertEquals(Outcome.Failure(KubeFailure.NotFound(ref)), drill(cluster, Fixtures.deployments, row(ref)))
        sessions.failures[cluster] = KubeFailure.VaultLocked
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), drill(cluster, Fixtures.deployments, row(ref)))
    }
}
