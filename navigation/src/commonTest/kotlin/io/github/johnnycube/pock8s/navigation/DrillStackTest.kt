package io.github.johnnycube.pock8s.navigation

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListFilter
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

    /**
     * The owner's rule: Back on a list that a tapped label filtered drops the filter and stays on the list; the
     * next Back goes where it went before.
     */
    @Test
    fun backOnAListFilteredByATappedLabelDropsTheFilterFirst() {
        val filtered = deployments.copy(labelFilter = "team=shop")
        val stack = DrillStack(deployments).push(pod).push(filtered)

        val unfiltered = stack.back()
        assertEquals(DrillStack(deployments, listOf(pod, deployments)), unfiltered, "same list, same depth, no filter")
        assertEquals(DrillStack(deployments, listOf(pod)), unfiltered.back(), "then Back pops as before")
    }

    /**
     * On a tablet the detail sits in the list's pane as a selection, not on the stack, so a label tapped there pushes the
     * filtered list right onto the same list unfiltered. Back then pops: replacing would leave the same list twice, and
     * the next Back would change nothing on screen.
     */
    @Test
    fun backOnAFilterPushedOntoTheSameListPops() {
        val filtered = deployments.copy(labelFilter = "team=shop")
        assertEquals(DrillStack(deployments), DrillStack(deployments).push(filtered).back())
        // Another list below is not the same list: the filtered one is replaced in place.
        assertEquals(DrillStack(pods, listOf(deployments)), DrillStack(pods).push(filtered).back())
    }

    /** The chip of a filtered list beside a detail drops the filter where the list is, and keeps the detail above it. */
    @Test
    fun aFilterIsDroppedWhereTheListIsAndWhatIsAboveStays() {
        val filtered = deployments.copy(labelFilter = "team=shop")
        assertEquals(DrillStack(pods, listOf(deployments, pod)), DrillStack(pods).push(filtered).push(pod).withoutLabelFilter(filtered))
        assertEquals(DrillStack(deployments, listOf(pod)), DrillStack(deployments).push(filtered).push(pod).withoutLabelFilter(filtered))
        assertEquals(DrillStack(deployments, listOf(pod)), DrillStack(filtered).push(pod).withoutLabelFilter(filtered))

        val unrelated = DrillStack(pods).push(pod)
        assertSame(unrelated, unrelated.withoutLabelFilter(filtered), "a list the stack does not hold changes nothing")
    }

    @Test
    fun aFilteredRootListCanGoBackOnceAndThenLeavesItToTheShell() {
        val stack = DrillStack(deployments.copy(labelFilter = "team=shop"))
        assertFalse(stack.canPop)
        assertTrue(stack.canGoBack)

        val cleared = stack.back()
        assertEquals(DrillStack(deployments), cleared)
        assertFalse(cleared.canGoBack)
        assertSame(cleared, cleared.back())
    }

    @Test
    fun backIsPopForEveryOtherRoute() {
        val stack = DrillStack(deployments).push(pods).push(pod)
        assertEquals(stack.pop(), stack.back())
        // A selector that came with a drill (the pods of a Deployment) is the list itself, not a filter on it.
        val selected = DrillStack(deployments).push(pods.copy(filter = ListFilter.Label("app=api")))
        assertEquals(DrillStack(deployments), selected.back())
    }

    @Test
    fun resetStartsOver() {
        assertEquals(DrillStack(Route.Clusters), DrillStack(deployments).push(pods).resetTo(Route.Clusters))
    }

    @Test
    fun survivesARoundTrip() {
        val stack = DrillStack(deployments).push(pods).push(pod).push(deployments.copy(labelFilter = "team=shop"))
        val json = Json.encodeToString(DrillStack.serializer(), stack)
        assertEquals(stack, Json.decodeFromString(DrillStack.serializer(), json))
    }
}
