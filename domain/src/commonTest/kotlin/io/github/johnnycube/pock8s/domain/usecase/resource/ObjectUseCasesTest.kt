package io.github.johnnycube.pock8s.domain.usecase.resource

import app.cash.turbine.test
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsQuery
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.FieldDescription
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.FieldPosition
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.SchemaUnavailable
import io.github.johnnycube.pock8s.domain.model.SecretMasking
import io.github.johnnycube.pock8s.domain.testing.FakeClusterSessions
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.minutes

private val cluster = Fixtures.cluster().id

class ObserveObjectTest {
    private val time = TestTime()
    private val sessions = FakeClusterSessions()
    private val resources = sessions.session(cluster).resources
    private val observe = ObserveObject(sessions, time)

    @Test
    fun secretsArriveMasked() = runTest {
        val secret = Fixtures.secretDetail()
        resources.obj(secret.ref).value = ObjectState.Ready(secret)
        observe(cluster, secret.ref).test {
            val shown = assertIs<ObjectState.Ready>(awaitItem()).detail
            assertEquals(FieldNode.Masked("hunter2".length), shown.content.at("data", "password"))
            assertEquals(SecretMasking.mask(secret), shown)
        }
    }

    @Test
    fun deletionAndConnectionLossKeepTheLastKnownObject() = runTest {
        val deployment = Fixtures.deploymentDetail()
        val state = resources.obj(deployment.ref)
        state.value = ObjectState.Ready(deployment)
        observe(cluster, deployment.ref).test {
            awaitItem()
            state.value = ObjectState.Failed(KubeFailure.Timeout)
            assertEquals(ObjectState.Unreachable(deployment, time.now(), KubeFailure.Timeout, reconnecting = false), awaitItem())
            state.value = ObjectState.Unreachable(null, time.now(), KubeFailure.Timeout)
            assertEquals(ObjectState.Unreachable(deployment, time.now(), KubeFailure.Timeout, reconnecting = true), awaitItem())
            state.value = ObjectState.Deleted(null)
            assertEquals(ObjectState.Deleted(deployment), awaitItem())
            state.value = ObjectState.Failed(KubeFailure.Server(500, "boom"))
            assertEquals(ObjectState.Failed(KubeFailure.Server(500, "boom")), awaitItem())
        }
    }
}

class GetObjectYamlTest {
    @Test
    fun asksTheAdapterToMaskByKind() = runTest {
        val sessions = FakeClusterSessions()
        val resources = sessions.session(cluster).resources
        val secret = ObjectRef(GroupKind.SECRET, "shop", "db")
        resources.yamls[secret] = Outcome.Success("data:\n  password: ***\n")
        assertEquals(Outcome.Success("data:\n  password: ***\n"), GetObjectYaml(sessions)(cluster, secret))
        val config = ObjectRef(GroupKind.CONFIG_MAP, "shop", "app")
        GetObjectYaml(sessions)(cluster, config)
        assertEquals(
            listOf(SecretMasking.policyFor(GroupKind.SECRET), SecretMasking.policyFor(GroupKind.CONFIG_MAP)),
            resources.yamlMasking,
        )
        sessions.failures[cluster] = KubeFailure.VaultLocked
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), GetObjectYaml(sessions)(cluster, secret))
    }
}

class ObserveEventsTest {
    private val time = TestTime()
    private val sessions = FakeClusterSessions()
    private val events = sessions.session(cluster).events
    private val observe = ObserveEvents(sessions, time)
    private val shop = NamespaceScope.Named("shop")
    private val old = Fixtures.event("Pulled", lastSeen = Fixtures.Now - 5.minutes)
    private val warning = Fixtures.event("BackOff", type = EventType.WARNING)

    @Test
    fun newestFirstAndWarningsOnlyOnRequest() = runTest {
        events.stream(shop).value = EventsState.Ready(listOf(old, warning))
        observe(cluster, EventsQuery(shop)).test {
            assertEquals(EventsState.Ready(listOf(warning, old)), awaitItem())
        }
        observe(cluster, EventsQuery(shop, warningsOnly = true)).test {
            assertEquals(EventsState.Ready(listOf(warning)), awaitItem())
        }
    }

    @Test
    fun eventsOfOneObjectAndStaleEventsWhenOffline() = runTest {
        val pod = ObjectRef(GroupKind.POD, "shop", "api-1")
        val stream = events.stream(shop, pod)
        stream.value = EventsState.Ready(listOf(warning))
        observe(cluster, EventsQuery(shop, pod)).test {
            awaitItem()
            stream.value = EventsState.Failed(KubeFailure.Unreachable(null))
            assertEquals(
                EventsState.Unreachable(listOf(warning), time.now(), KubeFailure.Unreachable(null), reconnecting = false),
                awaitItem(),
            )
            stream.value = EventsState.Unreachable(emptyList(), time.now(), KubeFailure.Unreachable(null))
            assertEquals(
                EventsState.Unreachable(listOf(warning), time.now(), KubeFailure.Unreachable(null), reconnecting = true),
                awaitItem(),
            )
        }
    }
}

class DescribeFieldTest {
    private val sessions = FakeClusterSessions()
    private val schema = sessions.session(cluster).schema
    private val describe = DescribeField(sessions)
    private val replicas = FieldDescription(
        gvk = Fixtures.deployments.gvk,
        path = FieldPath("spec", "replicas"),
        position = FieldPosition.PROPERTY,
        type = "integer",
        description = "Number of desired pods.",
    )

    @Test
    fun asksTheSessionsSchemaForTheField() = runTest {
        schema.describe(replicas)

        assertEquals(Outcome.Success(FieldLookup.Described(replicas)), describe(cluster, GroupKind.DEPLOYMENT, replicas.path))
        assertEquals(listOf(GroupKind.DEPLOYMENT to replicas.path), schema.asked)
    }

    /** What a cluster cannot tell is an answer the screen words, not a failure. */
    @Test
    fun aMissingFieldAndAMissingSchemaAreAnswers() = runTest {
        schema.describe(replicas)
        val unknown = describe(cluster, GroupKind.DEPLOYMENT, FieldPath("spec", "madeUp"))
        assertEquals(Outcome.Success(FieldLookup.NotInSchema(Fixtures.deployments.gvk, FieldPath("spec"), false)), unknown)

        val pod = describe(cluster, GroupKind.POD, FieldPath("spec"))
        assertEquals(Outcome.Success(FieldLookup.Unavailable(SchemaUnavailable.NotPublished(Fixtures.pods.gvk))), pod)

        schema.unavailable = SchemaUnavailable.Forbidden("/openapi/v3")
        assertEquals(
            Outcome.Success(FieldLookup.Unavailable(SchemaUnavailable.Forbidden("/openapi/v3"))),
            describe(cluster, GroupKind.DEPLOYMENT, replicas.path),
        )
    }

    @Test
    fun aSessionThatCannotOpenFailsBeforeAnythingIsAsked() = runTest {
        sessions.failures[cluster] = KubeFailure.VaultLocked
        assertEquals(Outcome.Failure(KubeFailure.VaultLocked), describe(cluster, GroupKind.DEPLOYMENT, replicas.path))
        assertEquals(emptyList(), schema.asked)
    }
}
