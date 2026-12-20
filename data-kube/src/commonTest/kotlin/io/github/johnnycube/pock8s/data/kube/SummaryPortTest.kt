package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.ServerVersion
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HealthSample
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.SummaryPort
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.status.HealthRules
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.status.HealthVerdict
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.domain.testing.TestTime
import io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/** What Home reads from a cluster (backlog M7-1): one bounded request per call, and the health the lists compute. */
class SummaryPortTest {
    private val pods = GroupVersionResource("", "v1", "pods")
    private val nodes = GroupVersionResource("", "v1", "nodes")
    private val deployments = GroupVersionResource("apps", "v1", "deployments")

    private fun TestScope.port(client: FakeKubeClient): SummaryPort = KubeClusterSession(
        ClusterId("lab"),
        ClientHolder { client },
        ApiDocumentCache.None,
        TestTime(),
        AuthContext.None,
        CoroutineScope(backgroundScope.coroutineContext),
        KubeWriteChannels.forTests(TestWriteAuthority().guard),
        masking = KubeFixtures.editMasking(),
    ).summary

    private fun obj(json: String) = KubeObject(Json.parseToJsonElement(json).jsonObject)

    private fun crashing(name: String, namespace: String = "team-a") = obj(
        """
        {"apiVersion":"v1","kind":"Pod","metadata":{"name":"$name","namespace":"$namespace"},
         "status":{"phase":"Running",
           "conditions":[{"type":"PodScheduled","status":"True","lastTransitionTime":"2026-12-01T08:00:00Z"},
                         {"type":"Ready","status":"False","lastTransitionTime":"2026-12-05T09:58:00Z"}],
           "containerStatuses":[{"name":"app","ready":false,"restartCount":12,
             "state":{"waiting":{"reason":"CrashLoopBackOff"}}}]}}
        """,
    )

    private suspend fun SummaryPort.sampleOf(kind: GroupKind, namespace: String? = null, limit: Int = 500): HealthSample =
        (sample(kind, namespace, limit) as Outcome.Success).value

    /** The one text of a cluster that Home keeps and shows in a table cell: 64 characters, never half a character. */
    @Test
    fun aLongVersionIsCutAtACharacterBoundary() = runTest {
        val emoji = "\uD83D\uDE00"
        val client = FakeKubeClient().apply { version = ServerVersion("1", "31", "v" + "1".repeat(62) + emoji + "tail") }

        val shown = (port(client).serverVersion() as Outcome.Success).value

        assertEquals("v" + "1".repeat(62) + emoji, shown, "64 code points, the surrogate pair whole")
        val short = FakeKubeClient().apply { version = ServerVersion("1", "31", "v" + "1".repeat(62) + "x" + emoji) }
        assertEquals("v" + "1".repeat(62) + "x", (port(short).serverVersion() as Outcome.Success).value)
    }

    @Test
    fun theVersionIsOneSmallRequest() = runTest {
        val client = FakeKubeClient()
        assertEquals(Outcome.Success("v1.31.0"), port(client).serverVersion())
        assertEquals(listOf(Verb.SERVER_VERSION), client.calls.map { it.verb })

        val away = FakeKubeClient().apply { failNext(Verb.SERVER_VERSION, KubeFixtures.unreachable()) }
        assertEquals(Outcome.Failure(KubeFailure.Unreachable()), port(away).serverVersion())
    }

    @Test
    fun aPodIsJudgedAsItsListJudgesItAndDatedByItsReadiness() = runTest {
        val client = FakeKubeClient().apply { put(pods, KubeFixtures.pod("web-1"), crashing("web-2")) }

        val sample = port(client).sampleOf(GroupKind.POD)

        assertEquals(listOf("web-1", "web-2").map { ObjectRef(GroupKind.POD, "team-a", it) }, sample.objects.map { it.ref })
        assertEquals(
            listOf(HealthVerdict(HealthState.HEALTHY, "Running"), HealthVerdict(HealthState.FAILED, "CrashLoopBackOff")),
            sample.objects.map { HealthRules.evaluate(it.input) },
        )
        assertEquals(
            client.objects(pods).map { Objects.health(GroupKind.POD, it) },
            sample.objects.map { HealthRules.evaluate(it.input) },
            "the same projection as the list rows",
        )
        assertEquals(Instant.parse("2026-12-05T09:58:00Z"), sample.objects[1].since)
        assertEquals(null, sample.objects[0].since, "a condition without a transition time dates nothing")
        assertEquals(listOf(false, null), listOf<Any?>(sample.more, sample.remaining))
    }

    @Test
    fun aListIsOnePageAndSaysWhatItLeftOut() = runTest {
        val client = FakeKubeClient().apply { put(pods, *(1..7).map { KubeFixtures.pod("web-$it") }.toTypedArray()) }

        val sample = port(client).sampleOf(GroupKind.POD, limit = 3)

        assertEquals(3, sample.objects.size)
        assertEquals(listOf<Any?>(true, 4L), listOf(sample.more, sample.remaining))
        val call = client.calls.single()
        assertEquals(Verb.LIST, call.verb)
        assertEquals("/api/v1/pods?limit=3", call.path, "all namespaces, bounded, and the continue token is never followed")
    }

    @Test
    fun aNamespaceNarrowsNamespacedKindsOnly() = runTest {
        val client = FakeKubeClient().apply {
            put(pods, KubeFixtures.pod("web-1", namespace = "team-a"), KubeFixtures.pod("db-1", namespace = "team-b"))
            put(
                nodes,
                obj(
                    """{"apiVersion":"v1","kind":"Node","metadata":{"name":"n1"},"spec":{"unschedulable":true},
                "status":{"conditions":[{"type":"Ready","status":"True","lastTransitionTime":"2026-12-01T00:00:00Z"}]}}""",
                ),
            )
        }
        val port = port(client)

        assertEquals(listOf("db-1"), port.sampleOf(GroupKind.POD, namespace = "team-b").objects.map { it.ref.name })
        val node = port.sampleOf(GroupKind.NODE, namespace = "team-b").objects.single()

        assertEquals(ObjectRef(GroupKind.NODE, null, "n1"), node.ref)
        assertEquals(HealthVerdict(HealthState.SUSPENDED, "SchedulingDisabled"), HealthRules.evaluate(node.input))
        assertEquals(Instant.parse("2026-12-01T00:00:00Z"), node.since)
        assertEquals(listOf("/api/v1/namespaces/team-b/pods?limit=500", "/api/v1/nodes?limit=500"), client.calls.map { it.path })
    }

    @Test
    fun podsThatAreNotRunningAreAskedForWithAFieldSelector() = runTest {
        val client = FakeKubeClient()
        port(client).sample(GroupKind.POD, null, 500, notRunningOnly = true)
        port(client).sample(GroupKind.DEPLOYMENT, null, 500, notRunningOnly = true)
        val paths = client.calls.map { it.path }
        assertTrue("fieldSelector=status.phase%21%3DRunning%2Cstatus.phase%21%3DSucceeded" in paths[0], paths[0])
        assertEquals("/apis/apps/v1/deployments?limit=500", paths[1], "only pods have a phase")
    }

    @Test
    fun aWorkloadCarriesItsReplicasAndItsAvailability() = runTest {
        val client = FakeKubeClient().apply {
            put(
                deployments,
                obj(
                    """{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"api","namespace":"shop","generation":3},
                "spec":{"replicas":3},
                "status":{"observedGeneration":3,"readyReplicas":1,"updatedReplicas":3,"availableReplicas":1,
                  "conditions":[{"type":"Available","status":"False","reason":"MinimumReplicasUnavailable",
                                 "lastTransitionTime":"2026-12-05T09:00:00Z"},
                                {"type":"Progressing","status":"True","lastTransitionTime":"2026-12-05T09:30:00Z"}]}}""",
                ),
            )
        }
        val deployment = port(client).sampleOf(GroupKind.DEPLOYMENT).objects.single()
        assertEquals(HealthVerdict(HealthState.PROGRESSING, "1/3 ready"), HealthRules.evaluate(deployment.input))
        assertEquals(Instant.parse("2026-12-05T09:00:00Z"), deployment.since, "since it is not available, not since the last rollout step")
    }

    @Test
    fun aRefusedListNamesThePermissionAndOtherFailuresKeepTheirKind() = runTest {
        val refusing = FakeKubeClient().apply { failNext(Verb.LIST, KubeFixtures.apiError(403, "Forbidden")) }
        assertEquals(
            Outcome.Failure(KubeFailure.Forbidden(AccessQuery("list", "apps", "statefulsets"), null)),
            port(refusing).sample(GroupKind.STATEFUL_SET, null, 500),
        )
        val refusingInNamespace = FakeKubeClient().apply { failNext(Verb.LIST, KubeFixtures.apiError(403, "Forbidden")) }
        assertEquals(
            Outcome.Failure(KubeFailure.Forbidden(AccessQuery("list", "", "pods"), "shop")),
            port(refusingInNamespace).sample(GroupKind.POD, "shop", 500),
        )
        val away = FakeKubeClient().apply { failNext(Verb.LIST, KubeFixtures.unreachable()) }
        assertEquals(Outcome.Failure(KubeFailure.Unreachable()), port(away).sample(GroupKind.DAEMON_SET, null, 500))
    }

    @Test
    fun aKindHomeHasNoRuleForIsNotRequested() = runTest {
        val client = FakeKubeClient()
        assertEquals(Outcome.Failure(KubeFailure.UnknownKind("Secret")), port(client).sample(GroupKind("", "Secret"), null, 500))
        assertTrue(client.calls.isEmpty())
    }
}
