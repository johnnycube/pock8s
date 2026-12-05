package io.github.johnnycube.pock8s.navigation

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DrillStackTest {
    private val lab = ClusterId("lab")
    private val deployments = Route.ResourceList(lab, GroupKind.DEPLOYMENT, NamespaceScope.Named("shop"))
    private val pods = Route.ResourceList(lab, GroupKind.POD, NamespaceScope.Named("shop"), ownerUid = "rs-1")
    private val pod = Route.Detail(lab, ObjectRef(GroupKind.POD, "shop", "api-1"), DetailTab.CONTAINERS)

    @Test
    fun drillsAndPopsOneLevelAtATime() {
        val stack = DrillStack(deployments).push(pods).push(pod)
        assertEquals(3, stack.size)
        assertEquals(pod, stack.top)
        assertEquals(listOf(deployments, pods, pod), stack.routes)
        assertEquals(pods, stack.pop().top)
        assertEquals(deployments, stack.pop().pop().top)
    }

    @Test
    fun theRootIsNeverPopped() {
        val root = DrillStack(Route.Home)
        assertFalse(root.canPop)
        assertSame(root, root.pop())
        assertTrue(root.push(pods).canPop)
    }

    @Test
    fun replaceTopKeepsTheDepth() {
        val stack = DrillStack(deployments).push(pod)
        val yaml = pod.copy(tab = DetailTab.YAML)
        assertEquals(DrillStack(deployments, listOf(yaml)), stack.replaceTop(yaml))
        assertEquals(DrillStack(pods), DrillStack(deployments).replaceTop(pods))
    }

    @Test
    fun resetStartsOver() {
        assertEquals(DrillStack(Route.Clusters), DrillStack(deployments).push(pods).resetTo(Route.Clusters))
    }

    @Test
    fun survivesARoundTrip() {
        val stack = DrillStack(deployments).push(pods).push(pod)
        val json = Json.encodeToString(DrillStack.serializer(), stack)
        assertEquals(stack, Json.decodeFromString(DrillStack.serializer(), json))
    }
}
