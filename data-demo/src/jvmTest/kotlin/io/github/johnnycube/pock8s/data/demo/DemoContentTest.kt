package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlin.test.Test
import kotlin.test.assertEquals

/** An object's status follows from the state alone, so whatever changes in it shows everywhere. */
class DemoContentTest {
    private val time = TestTime()
    private val start = DemoWorld(time).now()

    private fun DemoState.with(change: (DemoObject) -> DemoObject) = DemoState(objects.map(change))

    private fun DemoState.content(of: DemoObject) = DemoContent(this, checkNotNull(find(of.ref)))

    private fun DemoState.cells(kind: GroupKind, name: String): List<String> {
        val table = DemoTables(time, time).table(typeOf(kind), list(kind, "shop"), this, emptySet())
        return table.rows.single { it.ref.name == name }.cells.map { it.display }
    }

    @Test
    fun aDeploymentCountsThePodsItHas() {
        val healed = start.with { if (it.ref == CRASHING_POD) (it as DemoPod).copy(run = DemoRun.Running(time.now())) else it }
        val api = checkNotNull(healed.find(API))
        assertEquals(HealthState.HEALTHY, healed.content(api).health.state)
        assertEquals("2/2", healed.cells(GroupKind.DEPLOYMENT, "api")[1])
        assertEquals(FieldNode.Numeric("2"), healed.content(api).whole().at("status", "readyReplicas"))
    }

    @Test
    fun aStartingPodIsPendingEverywhere() {
        val starting = start.with { if (it.ref == HEALTHY_API_POD) (it as DemoPod).copy(run = DemoRun.Starting(time.now())) else it }
        val content = starting.content(checkNotNull(starting.find(HEALTHY_API_POD)))
        assertEquals(HealthState.PROGRESSING, content.health.state)
        assertEquals(FieldNode.Text("Pending"), content.whole().at("status", "phase"))
        assertEquals(listOf("0/2", "ContainerCreating", "0"), starting.cells(GroupKind.POD, HEALTHY_API_POD.name).slice(1..3))
        assertEquals("0/2", starting.cells(GroupKind.DEPLOYMENT, "api")[1])
    }

    @Test
    fun aPausedDeploymentIsSuspended() {
        val paused = start.with { if (it.ref == API) (it as DemoDeployment).copy(paused = true) else it }
        val content = paused.content(checkNotNull(paused.find(API)))
        assertEquals(HealthState.SUSPENDED, content.health.state)
        assertEquals(FieldNode.Bool(true), content.whole().at("spec", "paused"))
    }

    /** A uid is what rows, owners and selections are told apart by. */
    @Test
    fun everyObjectHasAUidAndANameOfItsOwn() {
        assertEquals(start.objects.size, start.objects.map { it.meta.uid }.toSet().size)
        assertEquals(start.objects.size, start.objects.map { it.ref }.toSet().size)
    }

    /** Written as the owner's kind is served, which is no given for a kind of the core group. */
    @Test
    fun anOwnerIsWrittenWithTheApiVersionOfItsKind() {
        val pod = checkNotNull(start.find(HEALTHY_API_POD)) as DemoPod
        fun ownerOf(owner: ObjectRef): FieldNode? {
            val owned = pod.copy(meta = pod.meta.copy(owner = owner))
            val owners = DemoContent(start, owned).whole().at("metadata", "ownerReferences")
            return ((owners as FieldNode.Items).values.single() as FieldNode.Fields).at("apiVersion")
        }
        assertEquals(FieldNode.Text("apps/v1"), ownerOf(checkNotNull(pod.meta.owner)))
        assertEquals(FieldNode.Text("v1"), ownerOf(ObjectRef(GroupKind.NODE, null, "demo-node-1")))
    }
}
