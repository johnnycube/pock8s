package io.github.johnnycube.pock8s.domain.usecase.access

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.EventsQuery
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindsState
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ListQuery
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.testing.AccessRoles
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.actAs
import io.github.johnnycube.pock8s.domain.usecase.resource.GetObjectYaml
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveEvents
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveKinds
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveObject
import io.github.johnnycube.pock8s.domain.usecase.resource.ObserveResourceList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Spec, "RBAC-aware UI", runtime 403: the denial shows inline and the cached permission is forgotten, so the next
 * check asks the server instead of repeating an answer the server has just contradicted.
 */
class RuntimeDenialTest {
    private val sessions = FakeClusterSessions()
    private val cluster = Fixtures.cluster().id
    private val session = sessions.session(cluster)
    private val check = CheckAccess(sessions)
    private val time = TestTime()
    private val listPods = AccessQuery("list", "", "pods")
    private val shop = NamespaceScope.Named("shop")

    /** The app believes the viewer may list pods; the cluster's role has shrunk to nothing since. */
    private suspend fun believeAllowedThenRevoke() {
        session.discovery.ready(Fixtures.catalog)
        session.actAs(AccessRoles.namespaceViewer, "shop")
        assertEquals(AccessAnswer.Allowed, check(cluster, "shop", listPods))
        session.access.rules["shop"] = AccessRoles.narrow.rules.copy(rules = emptyList())
        assertEquals(AccessAnswer.Allowed, check(cluster, "shop", listPods), "still the cached answer")
    }

    @Test
    fun aDeniedListForgetsTheNamespaceOnce() = runTest {
        believeAllowedThenRevoke()
        val forbidden = ListState.Forbidden(KubeFailure.Forbidden(listPods, "shop"))
        val identified = ListState.Forbidden(KubeFailure.Forbidden(listPods, "shop", AccessRoles.namespaceViewer.subject))
        val table = session.resources.table(GroupKind.POD, shop)
        ObserveResourceList(sessions, time)(cluster, ListQuery(GroupKind.POD, shop)).test {
            awaitItem()
            table.value = forbidden
            assertEquals(identified, awaitItem())
            assertIs<AccessAnswer.Denied>(check(cluster, "shop", listPods))
            assertEquals(2, session.access.rulesCalls)
        }
        assertEquals(1, session.accessCache.invalidations.value)
    }

    /**
     * The port reports a 403 without knowing who the credential is. The use cases add the subject, because the command
     * an admin checks the denial with has to ask for that subject, not for the admin.
     */
    @Test
    fun aDenialSaysWhomItWasMadeTo() = runTest {
        session.discovery.ready(Fixtures.catalog)
        session.actAs(AccessRoles.namespaceViewer, "shop")
        val viewer = AccessRoles.namespaceViewer.subject
        val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
        val getPod = KubeFailure.Forbidden(AccessQuery("get", "", "pods", name = "api-1"), "shop")
        val listEvents = KubeFailure.Forbidden(AccessQuery("list", "", "events"), "shop")
        session.resources.table(GroupKind.POD, shop).value = ListState.Forbidden(KubeFailure.Forbidden(listPods, "shop"))
        session.resources.obj(pod).value = ObjectState.Forbidden(getPod)
        session.events.stream(shop).value = EventsState.Forbidden(listEvents)

        val list = ObserveResourceList(sessions, time)(cluster, ListQuery(GroupKind.POD, shop)).first { it is ListState.Forbidden }
        val obj = ObserveObject(sessions, time)(cluster, pod).first { it is ObjectState.Forbidden }
        val events = ObserveEvents(sessions, time)(cluster, EventsQuery(shop)).first { it is EventsState.Forbidden }

        assertEquals(ListState.Forbidden(KubeFailure.Forbidden(listPods, "shop", viewer)), list)
        assertEquals(ObjectState.Forbidden(getPod.copy(subject = viewer)), obj)
        assertEquals(EventsState.Forbidden(listEvents.copy(subject = viewer)), events)

        // The server did not say who the credential is: the denial stays without a subject, and without a command.
        session.access.subject = null
        val unknown = ObserveResourceList(sessions, time)(cluster, ListQuery(GroupKind.POD, shop)).first { it is ListState.Forbidden }
        assertEquals(null, assertIs<ListState.Forbidden>(unknown).failure.subject)
    }

    @Test
    fun aDeniedObjectAndDeniedEventsForgetItToo() = runTest {
        believeAllowedThenRevoke()
        val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
        val getPod = AccessQuery("get", "", "pods", name = "api-1")
        session.resources.obj(pod).value = ObjectState.Forbidden(KubeFailure.Forbidden(getPod, "shop"))
        ObserveObject(sessions, time)(cluster, pod).test { assertIs<ObjectState.Forbidden>(awaitItem()) }
        assertEquals(1, session.accessCache.invalidations.value)

        session.events.stream(shop).value = EventsState.Forbidden(KubeFailure.Forbidden(AccessQuery("list", "", "events"), "shop"))
        ObserveEvents(sessions, time)(cluster, EventsQuery(shop)).test { assertIs<EventsState.Forbidden>(awaitItem()) }
        assertEquals(2, session.accessCache.invalidations.value)
    }

    @Test
    fun aDeniedYamlForgetsItAndOtherFailuresDoNot() = runTest {
        believeAllowedThenRevoke()
        val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
        val yaml = GetObjectYaml(sessions)
        yaml(cluster, pod)
        assertEquals(0, session.accessCache.invalidations.value, "not found is not a denial")
        session.resources.yamls[pod] = Outcome.Failure(KubeFailure.Forbidden(AccessQuery("get", "", "pods", name = "api-1"), "shop"))
        yaml(cluster, pod)
        assertEquals(1, session.accessCache.invalidations.value)
    }

    @Test
    fun aDenialAcrossAllNamespacesForgetsEveryNamespace() = runTest {
        believeAllowedThenRevoke()
        session.resources.table(GroupKind.POD, NamespaceScope.All).value = ListState.Forbidden(KubeFailure.Forbidden(listPods, null))
        ObserveResourceList(sessions, time)(cluster, ListQuery(GroupKind.POD, NamespaceScope.All)).test {
            assertIs<ListState.Forbidden>(awaitItem())
        }
        assertIs<AccessAnswer.Denied>(check(cluster, "shop", listPods))
    }

    /**
     * The other direction. The app holds a denial, the admin has granted the permission since, and the user opens the
     * restricted kind all the same: the list the server serves proves the denial stale, and the kind picker follows.
     */
    @Test
    fun aListTheServerServesForgetsTheDenialTheCacheHeld() = runTest {
        session.discovery.ready(Fixtures.catalog)
        session.actAs(AccessRoles.narrow, "shop")
        val listSecrets = AccessQuery("list", "", "secrets")
        assertIs<AccessAnswer.Denied>(check(cluster, "shop", listSecrets))
        // The same subject gets more; a new identity would have its own cache entries anyway.
        session.access.rules["shop"] = AccessRoles.clusterAdmin.rules
        assertIs<AccessAnswer.Denied>(check(cluster, "shop", listSecrets), "still the cached answer")
        val secrets = Fixtures.secrets.groupKind
        ObserveKinds(sessions)(cluster, shop).test {
            assertTrue(Fixtures.secrets in assertIs<KindsState.Ready>(awaitItem()).restricted)
            val list = ObserveResourceList(sessions, time)(cluster, ListQuery(secrets, shop))
            session.resources.table(secrets, shop).value = ListState.Ready(Fixtures.podTable())
            assertIs<ListState.Ready>(list.first { it is ListState.Ready })
            assertTrue(Fixtures.secrets in assertIs<KindsState.Ready>(awaitItem()).listable, "the lock is off")
        }
        assertEquals(AccessAnswer.Allowed, check(cluster, "shop", listSecrets))
    }

    @Test
    fun aListTheCacheAllowedInvalidatesNothing() = runTest {
        session.discovery.ready(Fixtures.catalog)
        session.actAs(AccessRoles.namespaceViewer, "shop")
        assertEquals(AccessAnswer.Allowed, check(cluster, "shop", listPods))
        val before = session.accessCache.invalidations.value
        session.resources.table(GroupKind.POD, shop).value = ListState.Ready(Fixtures.podTable(Fixtures.podRow("api-1")))
        ObserveResourceList(sessions, time)(cluster, ListQuery(GroupKind.POD, shop)).first { it is ListState.Ready }
        assertEquals(before, session.accessCache.invalidations.value)
        assertEquals(1, session.access.rulesCalls)
    }
}
