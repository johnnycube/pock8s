package io.github.johnnycube.pock8s.navigation

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LabelSelector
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
    private val teamShop = LabelSelector.of("team=shop")
    private val typed = LabelSelector.of("env in (prod,staging),!canary")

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

    /** What stays is the stack and, for a list filtered in place, the unfiltered list Back returns to (M4-1 A5). */
    @Test
    fun theKeptRoutesAreTheStackAndTheListsBackReturnsTo() {
        val stack = DrillStack(deployments).push(pod)
        assertEquals(setOf(deployments, pod), stack.kept)
        assertEquals(setOf(deployments), stack.pop().kept, "a popped route is not kept")

        val filteredInPlace = DrillStack(pods, listOf(deployments, pod)).withLabelFilter(deployments, teamShop)
        val filtered = deployments.copy(labelFilter = teamShop)
        assertEquals(DrillStack(pods, listOf(filtered, pod)), filteredInPlace)
        assertEquals(setOf(pods, filtered, pod, deployments), filteredInPlace.kept, "the unfiltered list stays for Back")
        assertTrue(filteredInPlace.back().back().routes.all { it in filteredInPlace.kept })
    }

    /**
     * The owner's rule: Back on a list that a tapped label filtered drops the filter and stays on the list; the
     * next Back goes where it went before.
     */
    @Test
    fun backOnAListFilteredByATappedLabelDropsTheFilterFirst() {
        val filtered = deployments.copy(labelFilter = teamShop)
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
        val filtered = deployments.copy(labelFilter = teamShop)
        assertEquals(DrillStack(deployments), DrillStack(deployments).push(filtered).back())
        // Another list below is not the same list: the filtered one is replaced in place.
        assertEquals(DrillStack(pods, listOf(deployments)), DrillStack(pods).push(filtered).back())
    }

    /** The chip of a filtered list beside a detail drops the filter where the list is, and keeps the detail above it. */
    @Test
    fun aFilterIsDroppedWhereTheListIsAndWhatIsAboveStays() {
        val filtered = deployments.copy(labelFilter = teamShop)
        assertEquals(DrillStack(pods, listOf(deployments, pod)), DrillStack(pods).push(filtered).push(pod).withoutLabelFilter(filtered))
        assertEquals(DrillStack(deployments, listOf(pod)), DrillStack(deployments).push(filtered).push(pod).withoutLabelFilter(filtered))
        assertEquals(DrillStack(deployments, listOf(pod)), DrillStack(filtered).push(pod).withoutLabelFilter(filtered))

        val unrelated = DrillStack(pods).push(pod)
        assertSame(unrelated, unrelated.withoutLabelFilter(filtered), "a list the stack does not hold changes nothing")
    }

    /**
     * A selector typed for the list on top filters it as a label tapped in its own pane does. It is pushed, so the
     * first Back shows the list unfiltered again, where it was scrolled to.
     */
    @Test
    fun aTypedSelectorIsPushedOntoTheListOnTop() {
        val stack = DrillStack(pods).push(deployments).withLabelFilter(deployments, typed)
        assertEquals(DrillStack(pods, listOf(deployments, deployments.copy(labelFilter = typed))), stack)
        assertEquals(DrillStack(pods, listOf(deployments)), stack.back())
    }

    /** A list has one label filter: a second one replaces the first, so one Back still clears it, wherever it came from. */
    @Test
    fun aSecondSelectorReplacesTheFirst() {
        val tapped = deployments.copy(labelFilter = teamShop)
        val retyped = DrillStack(deployments).push(tapped).withLabelFilter(tapped, typed)
        assertEquals(DrillStack(deployments, listOf(deployments.copy(labelFilter = typed))), retyped)
        assertEquals(DrillStack(deployments), retyped.back())

        val root = DrillStack(tapped).withLabelFilter(tapped, typed)
        assertEquals(DrillStack(deployments.copy(labelFilter = typed)), root)
        assertEquals(DrillStack(deployments), root.back())
    }

    /** Beside a detail the list is filtered where it is and the detail stays, as its chip unfilters it there. */
    @Test
    fun aSelectorForAListBelowTheTopFiltersItInPlace() {
        val stack = DrillStack(deployments).push(pod)
        assertEquals(DrillStack(deployments.copy(labelFilter = typed), listOf(pod)), stack.withLabelFilter(deployments, typed))

        val filtered = DrillStack(deployments).push(deployments.copy(labelFilter = teamShop))
        assertSame(filtered, filtered.withLabelFilter(deployments.copy(labelFilter = teamShop), teamShop), "the same filter again")
        assertEquals(DrillStack(deployments), filtered.withLabelFilter(deployments.copy(labelFilter = teamShop), null), "null drops it")
        assertSame(stack, stack.withLabelFilter(pods, typed), "a list the stack does not hold changes nothing")
    }

    @Test
    fun aFilteredRootListCanGoBackOnceAndThenLeavesItToTheShell() {
        val stack = DrillStack(deployments.copy(labelFilter = teamShop))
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
        val stack = DrillStack(deployments).push(pods).push(pod).push(deployments.copy(labelFilter = teamShop))
        val json = Json.encodeToString(DrillStack.serializer(), stack)
        assertEquals(stack, Json.decodeFromString(DrillStack.serializer(), json))
    }
}
