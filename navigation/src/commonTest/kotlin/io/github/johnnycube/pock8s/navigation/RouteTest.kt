package io.github.johnnycube.pock8s.navigation

import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetailTab
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ListFilter
import io.github.johnnycube.pock8s.domain.model.LogOptions
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.NavTarget
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.minutes

class RouteTest {
    private val json = Json
    private val lab = ClusterId("lab")
    private val widget = GroupKind("example.com", "Widget")

    private fun roundTrip(route: Route): Route = json.decodeFromString(Route.serializer(), json.encodeToString(Route.serializer(), route))

    private val everyRoute: List<Route> = listOf(
        Route.Home,
        Route.Clusters,
        Route.ImportCluster,
        Route.Settings,
        Route.Lock,
        Route.Activity,
        Route.ResourceList(lab, GroupKind.POD, NamespaceScope.All),
        Route.ResourceList(lab, GroupKind.DEPLOYMENT, NamespaceScope.Named("shop"), ListFilter.Text("api", inverse = true)),
        Route.ResourceList(lab, GroupKind.NODE, NamespaceScope.ClusterWide, ListFilter.Label("app=api")),
        Route.ResourceList(lab, GroupKind.POD, NamespaceScope.All, fieldSelector = "spec.nodeName=n1", ownerUid = "uid-1"),
        Route.ResourceList(lab, GroupKind.DEPLOYMENT, NamespaceScope.Named("shop"), labelFilter = "team=shop"),
        Route.Detail(lab, ObjectRef(widget, "shop", "w1"), DetailTab.YAML),
        Route.Detail(lab, ObjectRef(GroupKind.NODE, null, "n1")),
        Route.Events(lab, NamespaceScope.Named("shop")),
        Route.Logs(lab, LogTarget.Container(ObjectRef(GroupKind.POD, "shop", "api-1"), "api")),
        Route.Logs(lab, LogTarget.Pod(ObjectRef(GroupKind.POD, "shop", "api-1"), includeInit = true), LogOptions(previous = true)),
        Route.Logs(
            lab,
            LogTarget.Workload(ObjectRef(GroupKind.DEPLOYMENT, "shop", "api")),
            LogOptions(timestamps = true, tailLines = null, since = 15.minutes),
        ),
        Route.ClusterSettings(lab),
        Route.ServerTrust(lab),
        Route.ClusterLogin(lab),
    )

    @Test
    fun everyRouteSurvivesARoundTrip() {
        everyRoute.forEach { assertEquals(it, roundTrip(it), it.toString()) }
    }

    @Test
    fun aSavedCoreGroupNormalisesOnRestore() {
        val saved = """{"type":"list","cluster":"lab","kind":{"group":"core","kind":"Pod"},"scope":{"type":"all"}}"""
        val route = json.decodeFromString(Route.serializer(), saved)
        assertEquals(Route.ResourceList(lab, GroupKind.POD, NamespaceScope.All), route)
    }

    @Test
    fun anUnknownTabFallsBackToTheOverview() {
        val saved = """{"type":"detail","cluster":"lab","ref":{"kind":{"group":"","kind":"Pod"},"name":"p"},"tab":"LOGS"}"""
        val restored = json.decodeFromString(Route.serializer(), saved)
        assertEquals(Route.Detail(lab, ObjectRef(GroupKind.POD, null, "p"), DetailTab.OVERVIEW), restored)
    }

    /** The saved form of a logs route names the target and the options and nothing else, so no line can reach disk. */
    @Test
    fun aLogsRouteSavesTheTargetAndOptionsOnly() {
        val route = Route.Logs(lab, LogTarget.Container(ObjectRef(GroupKind.POD, "shop", "api-1"), "api"), LogOptions(since = 5.minutes))
        val saved = json.parseToJsonElement(json.encodeToString(Route.serializer(), route)).jsonObject
        assertEquals(setOf("type", "cluster", "target", "options"), saved.keys)
        assertEquals(setOf("type", "pod", "container"), saved.getValue("target").jsonObject.keys)
        assertEquals(mapOf("sinceSeconds" to JsonPrimitive(300)), saved.getValue("options").jsonObject.toMap())
    }

    @Test
    fun clusterRoutesCarryTheirCluster() {
        everyRoute.filterIsInstance<ClusterRoute>().forEach { assertEquals(lab, it.cluster) }
        assertEquals(14, everyRoute.filterIsInstance<ClusterRoute>().size)
    }

    @Test
    fun everyNavTargetMapsToItsRoute() {
        val ref = ObjectRef(widget, "shop", "w1")
        val cases = listOf(
            NavTarget.Home to Route.Home,
            NavTarget.Clusters to Route.Clusters,
            NavTarget.ImportCluster to Route.ImportCluster,
            NavTarget.Settings to Route.Settings,
            NavTarget.Activity to Route.Activity,
            NavTarget.ResourceList(lab, GroupKind.POD, NamespaceScope.All, ListFilter.Label("a=b"), "spec.nodeName=n1", "uid") to
                Route.ResourceList(lab, GroupKind.POD, NamespaceScope.All, ListFilter.Label("a=b"), "spec.nodeName=n1", "uid"),
            NavTarget.Detail(lab, ref, DetailTab.CONTAINERS) to Route.Detail(lab, ref, DetailTab.CONTAINERS),
            NavTarget.Events(lab, NamespaceScope.Named("shop")) to Route.Events(lab, NamespaceScope.Named("shop")),
            NavTarget.Logs(lab, LogTarget.Workload(ref), LogOptions(previous = true)) to
                Route.Logs(lab, LogTarget.Workload(ref), LogOptions(previous = true)),
        )
        cases.forEach { (target, route) -> assertEquals(route, Route.from(target)) }
        assertIs<Route.Detail>(Route.from(NavTarget.Detail(lab, ref)))
    }
}
