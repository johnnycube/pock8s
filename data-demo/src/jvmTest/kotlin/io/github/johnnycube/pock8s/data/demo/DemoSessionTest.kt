package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.action.OfferedActions
import io.github.johnnycube.pock8s.domain.action.StandardAction
import io.github.johnnycube.pock8s.domain.model.CellValue
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.KubeFailureException
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.ResourceTable
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.status.HealthRules
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSummaryStore
import io.github.johnnycube.pock8s.domain.testing.FakeNavigationStateStore
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.usecase.home.RefreshClusterSummaries
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class DemoSessionTest {
    @Test
    fun everyListOfEveryKindInEveryScopeAnswersAtOnce() = runTest {
        val session = DemoKit(this).session()
        val scopes = listOf(NamespaceScope.All, NamespaceScope.ClusterWide, SHOP, NamespaceScope.Named("no-such-namespace"))
        for (type in KINDS) {
            for (scope in scopes) {
                val state = session.resources.watchTable(type, scope).first()
                val table = assertIs<ListState.Ready>(state, "${type.kind} $scope").table
                assertTrue(table.rows.all { it.cells.size == table.columns.size })
                assertEquals(table.rows.size, table.rows.map { it.key }.toSet().size, "rows of one key")
                if (scope == NamespaceScope.All) assertTrue(table.rows.isNotEmpty(), type.kind)
                if (type.namespaced && scope is NamespaceScope.Named) assertTrue(table.rows.all { it.ref.namespace == scope.name })
            }
        }
        assertEquals(0, testScheduler.currentTime, "nothing waited")
        assertTrue(session.table(GroupKind.POD, NamespaceScope.Named("no-such-namespace")).rows.isEmpty())
    }

    @Test
    fun aKindTheDemoDoesNotServeIsSaidToBeUnknown() = runTest {
        val session = DemoKit(this).session()
        val secrets = Fixtures.pods.copy(gvk = Fixtures.gvk("", "v1", "Secret"), plural = "secrets")
        val unknown = KubeFailure.UnknownKind("Secret")
        assertEquals(ListState.Failed(unknown), session.resources.watchTable(secrets, SHOP).first())
        val secret = ObjectRef(GroupKind.SECRET, "shop", "db")
        assertEquals(ObjectState.Failed(unknown), session.resources.observe(secret).first())
        assertEquals(unknown, session.names.names(GroupKind.SECRET, null, 10).failureOrNull())
        val catalog = assertIs<DiscoveryState.Ready>(session.discovery.current()).catalog
        assertNull(catalog.find(GroupKind.SECRET))
    }

    /** Row, detail and YAML of every object say the same, and each owner is an object of the demo. */
    @Test
    fun everyRowOpensToADetailAndAYamlThatAgreeWithIt() = runTest {
        val session = DemoKit(this).session()
        for (type in KINDS) {
            for (row in session.table(type.groupKind).rows) {
                val detail = assertIs<ObjectState.Ready>(session.resources.observe(row.ref).first(), "${row.ref}").detail
                assertEquals(row.uid, detail.uid)
                assertEquals(row.health, detail.health, "${row.ref}")
                assertEquals(row.labels, detail.labels)
                assertEquals(row.createdAt, detail.createdAt)
                assertEquals(FieldNode.Text(row.ref.name), detail.content.at("metadata", "name"))
                val yaml = session.resources.yaml(row.ref, SecretMasking.policyFor(type.groupKind)).value()
                assertTrue(yaml.startsWith("apiVersion: ${type.gvk.apiVersion}\nkind: ${type.kind}\nmetadata:\n"), yaml)
                assertTrue("uid: ${detail.uid}" in yaml || "uid: \"${detail.uid}\"" in yaml)
                for (owner in detail.owners) {
                    assertEquals(owner.uid, assertIs<ObjectState.Ready>(session.resources.observe(owner.ref).first()).detail.uid)
                }
            }
        }
        assertIs<ObjectState.Deleted>(session.resources.observe(API.copy(name = "gone")).first())
        val gone = API.copy(name = "gone")
        assertEquals(KubeFailure.NotFound(gone), session.resources.yaml(gone, SecretMasking.policyFor(gone.kind)).failureOrNull())
    }

    /** What Home reads with the app's own use case: one pod crashes, its Deployment is short of a replica, and no kind is a gap. */
    @Test
    fun homeShowsOneCrashingPodAndOneDeploymentShortOfAReplica() = runTest {
        val kit = DemoKit(this)
        val refresh =
            RefreshClusterSummaries(kit.sessions, kit.clusters, FakeNavigationStateStore(), FakeClusterSummaryStore(), kit.clock, kit.time)
        val summary = refresh(listOf(ClusterId.DEMO)).first().outcome.value()
        assertEquals(emptyList(), summary.gaps)
        assertEquals(DemoWorld.VERSION, summary.serverVersion)
        assertEquals(3, summary.nodes?.ready)
        assertEquals(listOf(CRASHING_POD, API), summary.attention.map { it.ref })
        assertEquals(HealthState.FAILED, summary.attention.first().verdict.state)
        assertEquals("CrashLoopBackOff", summary.attention.first().verdict.reason)
        val pods = kit.session().summary.sample(GroupKind.POD, null, 500).value().objects
        val rows = kit.session().table(GroupKind.POD).rows
        assertEquals(rows.map { it.ref to it.health }, pods.map { it.ref to HealthRules.evaluate(it.input) })
    }

    @Test
    fun aSampleKeepsToItsLimitAndSaysWhatItLeftOut() = runTest {
        val summary = DemoKit(this).session().summary
        val page = summary.sample(GroupKind.POD, null, 3).value()
        assertEquals(Triple(3, 5L, true), Triple(page.objects.size, page.remaining, page.more))
        assertTrue(summary.sample(GroupKind.POD, null, 500, notRunningOnly = true).value().objects.isEmpty())
        assertIs<KubeFailure.UnknownKind>(summary.sample(GroupKind.JOB, null, 500).failureOrNull())
    }

    @Test
    fun selectorsFindWhatAWorkloadAServiceAndANodeHave() = runTest {
        val session = DemoKit(this).session()
        val selector = assertNotNull(session.resources.scaleSelector(API).value())
        val api = session.table(GroupKind.POD, SHOP, Selectors(labels = selector)).rows
        assertEquals(setOf(HEALTHY_API_POD, CRASHING_POD), api.map { it.ref }.toSet())
        assertNull(session.resources.scaleSelector(CRASHING_POD).value(), "a pod has no scale")
        fun labels(text: String) = Selectors(labels = text)
        assertEquals(api.size, session.table(GroupKind.POD, SHOP, labels("app in (api,none),pod-template-hash,!canary")).rows.size)
        assertEquals(4, session.table(GroupKind.POD, SHOP, labels("app!=api")).rows.size)
        assertEquals(0, session.table(GroupKind.POD, SHOP, labels("app>3")).rows.size)
        val nodes = session.table(GroupKind.NODE).rows.map { it.ref.name }
        val byNode = nodes.sumOf { session.table(GroupKind.POD, selectors = Selectors(fields = "spec.nodeName=$it")).rows.size }
        assertEquals(session.table(GroupKind.POD).rows.size, byNode)
        val elsewhere = Selectors(fields = "metadata.namespace!=shop,status.phase==Running")
        assertEquals(setOf("kube-system"), session.table(GroupKind.POD, selectors = elsewhere).rows.map { it.ref.namespace }.toSet())
        for (wrong in listOf(labels("app in"), Selectors(fields = "nonsense"))) {
            assertIs<ListState.Failed>(session.resources.watchTable(typeOf(GroupKind.POD), SHOP, wrong).first())
        }
    }

    /** The log follow of a workload reads the phase from the row. */
    @Test
    fun aListKeepsWhatADescriptorAsksFor() = runTest {
        val phase = ObjectPath(listOf(ObjectPath.Step.Key("status"), ObjectPath.Step.Key("phase")))
        val session = DemoKit(this).session()
        val state = session.resources.watchTable(typeOf(GroupKind.POD), SHOP, keep = setOf(phase)).first()
        val rows = assertIs<ListState.Ready>(state).table.rows
        assertEquals(setOf<FieldNode?>(FieldNode.Text("Running")), rows.map { it.kept?.at("status", "phase") }.toSet())
        assertTrue(session.table(GroupKind.POD).rows.all { it.kept == null })
    }

    @Test
    fun agesAreWrittenAsTheServerDoesAndRunOn() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        fun ages(table: ResourceTable) = table.rows.associate { it.ref.name to table.cell(it, "Age").display }
        assertEquals("25m", ages(session.table(GroupKind.DEPLOYMENT, SHOP))["worker"])
        testScheduler.advanceTimeBy(5.minutes)
        val table = session.table(GroupKind.DEPLOYMENT, SHOP)
        assertEquals("30m", ages(table)["worker"])
        val worker = table.rows.single { it.ref.name == "worker" }
        assertEquals(30.minutes, worker.since.getValue(table.columnIndex("Age")).elapsedNow())
        val pods = session.table(GroupKind.POD, SHOP)
        val crashing = pods.rows.single { it.ref == CRASHING_POD }
        assertEquals(CellValue.Text("15 (60s ago)"), pods.cell(crashing, "Restarts"))
        assertTrue(pods.columnIndex("Restarts") in crashing.since)
    }

    @Test
    fun eventsAreOfAnObjectANamespaceOrAll() = runTest {
        val session = DemoKit(this).session()
        suspend fun events(scope: NamespaceScope, of: ObjectRef? = null) =
            assertIs<EventsState.Ready>(session.events.watch(scope, of).first()).events
        val crash = events(SHOP, CRASHING_POD)
        assertEquals(listOf("BackOff", "Pulled"), crash.map { it.reason })
        val shop = events(SHOP)
        assertTrue(shop.size > crash.size && shop.containsAll(crash))
        assertEquals(shop.sortedByDescending { it.lastSeen }, shop)
        assertEquals(shop, events(NamespaceScope.All))
        assertTrue(events(NamespaceScope.Named("kube-system")).isEmpty(), "older than a server keeps them")
        assertEquals(shop.size, session.table(GroupKind.EVENT).rows.size)
    }

    /** The web front had an update, so there is a revision to go back to; the api runs its first one. */
    @Test
    fun theRevisionsHaveTheirImagesAndTheirReasons() = runTest {
        val session = DemoKit(this).session()
        val revision = session.resources.rolloutHistory(API).value().single()
        assertTrue(revision.current)
        assertEquals("api-7f6d5c9b84", revision.replicaSet)
        assertEquals(2, revision.images.size)
        val (now, before) = session.resources.rolloutHistory(API.copy(name = "web")).value()
        assertEquals(listOf(2L to true, 1L to false), listOf(now, before).map { it.revision to it.current })
        val image = "registry.demo.pock8s.invalid/web"
        assertEquals(listOf(listOf("$image:2.8.1"), listOf("$image:2.8.0")), listOf(now, before).map { it.images })
        assertEquals(listOf<String?>("Update web to 2.8.1", "Install web 2.8.0"), listOf(now, before).map { it.changeCause })
        val web = session.table(GroupKind.POD, SHOP, Selectors(labels = "app=web")).rows
        assertTrue(web.all { checkNotNull(it.createdAt) >= checkNotNull(now.createdAt) }, "no pod is older than its ReplicaSet")
    }

    /**
     * Home says since when an object is not well, not how old it is: the api is two days old and short of a replica since its pod began
     * to crash. The Deployment's condition, the pod's events and its restarts tell the same.
     */
    @Test
    fun theApiIsShortOfAReplicaSinceItsPodCrashes() = runTest {
        val kit = DemoKit(this)
        val summary = kit.session().summary
        val since = summary.sample(GroupKind.DEPLOYMENT, "shop", 10).value().objects.single { it.ref == API }.since
        val events = assertIs<EventsState.Ready>(kit.session().events.watch(SHOP, CRASHING_POD).first()).events
        assertEquals(since, events.first { it.reason == "BackOff" }.firstSeen)
        val pod = DemoWorld(kit.clock).now().find(CRASHING_POD) as DemoPod
        val run = assertIs<DemoRun.Crashing>(pod.run)
        assertEquals(since, run.began)
        // The back-off was shorter at first, so there were more restarts than its longest pause has room for.
        val atLongest = ((run.lastStart - run.began) / DemoRun.CRASHES_EVERY).toInt()
        assertTrue(run.restarts in atLongest..atLongest + 4, "${run.restarts} restarts, $atLongest at least")
        assertTrue(pod.meta.createdAt < run.began)
    }

    @Test
    fun lookupsNamesAndSchemas() = runTest {
        val session = DemoKit(this).session()
        val node = ObjectRef(GroupKind.NODE, "shop", "demo-node-1")
        val nowhere = API.copy(namespace = null)
        val secret = ObjectRef(GroupKind.SECRET, "shop", "db")
        val answers = session.resources.lookup(listOf(API, node, nowhere, secret))
        assertEquals(
            listOf(LookupAnswer.Found, LookupAnswer.Found, LookupAnswer.Unreadable),
            listOf(API, node, nowhere).map { answers[it] },
        )
        // Of the Secrets the account may read those of Helm's releases only, and is told so of every other.
        val forbidden = assertIs<LookupAnswer.Forbidden>(answers[secret]).failure
        assertEquals("get" to "secrets", forbidden.query.verb to forbidden.query.resource)
        val stored = ObjectRef(GroupKind.SECRET, "shop", "sh.helm.release.v1.shop.v1")
        val elsewhere = stored.copy(namespace = "default")
        val helm = session.resources.lookup(listOf(stored, elsewhere))
        assertEquals(mapOf(stored to LookupAnswer.Found, elsewhere to LookupAnswer.NotFound), helm)
        val page = session.names.names(GroupKind.POD, "shop", 2).value()
        assertEquals(Triple(2, 4L, true), Triple(page.refs.size, page.remaining, page.more))
        assertEquals(3, session.names.names(GroupKind.NODE, "shop", 10).value().refs.size, "a node is in no namespace")
        assertEquals(4, session.names.cached(setOf(GroupKind.DEPLOYMENT, GroupKind.SECRET)).size)
        assertIs<FieldLookup.Unavailable>(session.schema.field(GroupKind.POD, FieldPath("spec")).value())
    }

    /** Through the app's own permission cache: what the demo will show is offered, everything else is greyed out with its reason. */
    @Test
    fun theAccountMayDoWhatTheDemoShowsAndNothingElse() = runTest {
        val session = DemoKit(this).session()
        suspend fun allowed(query: AccessQuery) = session.accessCache.answer("shop", query) == AccessAnswer.Allowed
        val onDeployment = OfferedActions.of(typeOf(GroupKind.DEPLOYMENT), "api").filter { allowed(it.permission) }.map { it.action }
        assertEquals(DEPLOYMENT_ACTIONS, onDeployment.toSet())
        val onPod = OfferedActions.of(typeOf(GroupKind.POD), "p").filter { allowed(it.permission) }.map { it.action }
        assertEquals(listOf(StandardAction.DELETE), onPod)
        for (type in KINDS.filterNot { it.groupKind in setOf(GroupKind.DEPLOYMENT, GroupKind.POD) }) {
            assertEquals(emptyList(), OfferedActions.of(type, "x").filter { allowed(it.permission) }, type.kind)
        }
        assertTrue(ActionPermissions.shell(HEALTHY_API_POD).all { allowed(it) }, "a shell")
        assertTrue(ActionPermissions.forwarding(HEALTHY_API_POD).all { allowed(it) }, "a port-forward")
        assertTrue(allowed(ActionPermissions.logs(HEALTHY_API_POD)) && allowed(ActionPermissions.logs(API)))
        for (type in KINDS) {
            for (verb in type.verbs) {
                val may = verb in setOf("get", "list", "watch") || (type.kind == "Pod" && verb == "delete") ||
                    (type.kind == "Deployment" && verb == "patch")
                assertEquals(may, allowed(AccessQuery(verb, type.group, type.plural)), "$verb ${type.plural}")
                assertEquals(may, session.access.canI(null, AccessQuery(verb, type.group, type.plural)), "$verb ${type.plural}, everywhere")
            }
        }
        val denied = assertIs<AccessAnswer.Denied>(session.accessCache.answer("shop", AccessQuery("update", "apps", "deployments")))
        assertEquals("demo-user", denied.missing.subject?.username)
        assertTrue(!allowed(AccessQuery("create", "", "pods", "eviction")) && !allowed(AccessQuery("get", "", "secrets")))
        val renew = AccessQuery("patch", "cert-manager.io", "certificates", "status")
        assertTrue(allowed(renew) && !allowed(AccessQuery("patch", "cert-manager.io", "certificaterequests", "status")))
    }

    /** The whole of the account's rules, so that a right more or less is a decision and never a side effect. */
    @Test
    fun theAccountHasExactlyTheseRights() = runTest {
        val rules = DemoKit(this).session().access.rules("shop")
        val read = setOf("get", "list", "watch")
        assertEquals(
            listOf(
                Triple(setOf("create"), setOf("authorization.k8s.io"), setOf("selfsubjectaccessreviews", "selfsubjectrulesreviews")),
                Triple(setOf("create"), setOf("authentication.k8s.io"), setOf("selfsubjectreviews")),
                Triple(read, setOf(""), setOf("configmaps", "events", "namespaces", "nodes", "pods", "services")),
                Triple(read, setOf("apps"), setOf("deployments", "replicasets")),
                Triple(read, setOf("cert-manager.io"), setOf("certificaterequests", "certificates", "clusterissuers", "issuers")),
                Triple(setOf("get", "list"), setOf("metrics.k8s.io"), setOf("nodes", "pods")),
                Triple(setOf("list"), setOf(""), setOf("secrets")),
                Triple(setOf("get"), setOf(""), setOf("secrets")),
                Triple(setOf("get"), setOf(""), setOf("pods/log")),
                Triple(setOf("get", "create"), setOf(""), setOf("pods/exec")),
                Triple(setOf("get", "create"), setOf(""), setOf("pods/portforward")),
                Triple(setOf("delete"), setOf(""), setOf("pods")),
                Triple(setOf("patch"), setOf("apps"), setOf("deployments")),
                Triple(setOf("get", "patch"), setOf("apps"), setOf("deployments/scale")),
                Triple(setOf("patch"), setOf("cert-manager.io"), setOf("certificates/status")),
            ),
            rules.rules.map { Triple(it.verbs, it.apiGroups, it.resources) },
        )
        // Reading a Secret is limited to those the demo's Helm releases are kept in.
        val named = rules.rules.filter { it.resourceNames.isNotEmpty() }
        val stored = listOf("cluster-dns.v1", "shop.v1", "shop.v2", "shop.v3").map { "sh.helm.release.v1.$it" }.toSet()
        assertEquals(listOf(setOf("get") to stored), named.map { it.verbs to it.resourceNames })
        assertFalse(rules.incomplete)
    }

    /** The times of the pod that crashes follow the clock: it is always between two runs, however long the app has been open. */
    @Test
    fun theCrashingPodGoesOnCrashing() = runTest {
        val kit = DemoKit(this)
        val session = kit.session()
        val restarts = mutableListOf<String>()
        val watching = backgroundScope.launch {
            session.resources.watchTable(typeOf(GroupKind.POD), SHOP).collect { state ->
                val table = assertIs<ListState.Ready>(state).table
                restarts += table.cell(table.rows.single { it.ref == CRASHING_POD }, "Restarts").display
            }
        }
        testScheduler.advanceTimeBy(16.minutes)
        assertEquals(listOf("14 (72s ago)", "15 (0s ago)", "16 (0s ago)", "17 (0s ago)"), restarts)
        watching.cancel()
        testScheduler.advanceTimeBy(6.hours)
        val events = assertIs<EventsState.Ready>(session.events.watch(SHOP, CRASHING_POD).first()).events
        assertEquals(listOf("BackOff", "Pulled"), events.map { it.reason })
        assertTrue(checkNotNull(events.first().lastSeen) > kit.clock.now() - 15.seconds, "a back-off is told about all the time")
        assertTrue(checkNotNull(events.last().lastSeen) > kit.clock.now() - 11.minutes)
        assertEquals(DemoWorld.CRASHING_FOR + 6.hours + 16.minutes, kit.clock.now() - checkNotNull(events.first().firstSeen))
        val all = assertIs<EventsState.Ready>(session.events.watch(SHOP).first()).events
        assertEquals(events.toSet(), all.toSet(), "the others are too old")
    }

    @Test
    fun aClosedSessionSaysSoToEveryReader() = runTest {
        val kit = DemoKit(this)
        val session = kit.factory.create(kit.row)
        val lists = mutableListOf<ListState>()
        val details = mutableListOf<ObjectState>()
        val watching = listOf(
            launch { session.resources.watchTable(typeOf(GroupKind.POD), SHOP).collect { lists += it } },
            launch { session.resources.observe(API).collect { details += it } },
        )
        runCurrent()
        session.close()
        runCurrent()
        assertEquals(ListState.Failed(KubeFailure.SessionClosed), lists.last())
        assertEquals(ObjectState.Failed(KubeFailure.SessionClosed), details.last())
        assertTrue(watching.all { it.isActive }, "a watch never ends by itself")
        watching.forEach { it.cancel() }
        assertEquals(EventsState.Failed(KubeFailure.SessionClosed), session.events.watch(SHOP).first())
        assertEquals(DiscoveryState.Failed(KubeFailure.SessionClosed), session.discovery.current())
        assertEquals(KubeFailure.SessionClosed, session.summary.sample(GroupKind.POD, null, 1).failureOrNull())
        assertEquals(mapOf(API to LookupAnswer.Failed(KubeFailure.SessionClosed)), session.resources.lookup(listOf(API)))
        assertTrue(session.names.cached(setOf(GroupKind.POD)).isEmpty())
        assertFailsWith<KubeFailureException> { session.access.rules("shop") }
        assertEquals(1, session.logs.stream(LogSource("shop", HEALTHY_API_POD.name, "api"), FOLLOW).toList().size)
    }

    private companion object {
        val FOLLOW = LogRequest(follow = true)
        val DEPLOYMENT_ACTIONS = setOf(
            StandardAction.SCALE,
            StandardAction.RESTART,
            StandardAction.PAUSE_ROLLOUT,
            StandardAction.RESUME_ROLLOUT,
            StandardAction.UNDO_ROLLOUT,
            StandardAction.EDIT_LABELS,
            StandardAction.EDIT_ANNOTATIONS,
        )
    }
}
