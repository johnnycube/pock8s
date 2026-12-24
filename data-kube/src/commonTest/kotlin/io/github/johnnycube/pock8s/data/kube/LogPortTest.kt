package io.github.johnnycube.pock8s.data.kube

import app.cash.turbine.test
import io.github.johnnycube.kubekmp.client.LogUnavailableReason
import io.github.johnnycube.kubekmp.client.logUnavailableReason
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.kubekmp.core.TransportFailure
import io.github.johnnycube.kubekmp.testing.FakeKubeClient
import io.github.johnnycube.kubekmp.testing.FakeLogErrors
import io.github.johnnycube.kubekmp.testing.Verb
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LogEvent
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogSince
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.port.LogPort
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import io.github.johnnycube.kubekmp.client.LogLine as KubeLogLine

/** The log port of a session over `KubeClient.logs` (backlog M5-1), against the library's fake client. */
class LogPortTest {
    private val source = LogSource("shop", "web-1", "nginx")
    private val pod = PODS.obj("web-1", "shop")
    private val t0 = Instant.parse("2026-12-06T10:00:00.123456789Z")

    private fun port(client: FakeKubeClient): LogPort = KubeLogPort(ClientHolder { client }, AuthContext.None)

    @Test
    fun linesKeepTheServersOrderWithTheTimestampMovedIntoTheLine() = runTest {
        val client = FakeKubeClient()
        client.setLogs(pod, listOf(KubeLogLine("GET / 200", t0), KubeLogLine("GET /cart 200", t0 + 1.seconds)), container = "nginx")
        port(client).stream(source, LogRequest(follow = false, tailLines = 10, since = LogSince.Ago(5.minutes))).test {
            assertEquals(LogEvent.Opened, awaitItem())
            assertEquals(LogEvent.Line(LogLine(source, t0, "GET / 200")), awaitItem())
            assertEquals(LogEvent.Line(LogLine(source, t0 + 1.seconds, "GET /cart 200")), awaitItem())
            awaitComplete()
        }
        val options = client.openedLogStreams.single().options
        assertEquals("nginx", options.container)
        assertTrue(options.timestamps, "timestamps are always asked for, the follow needs them to reconnect")
        assertFalse(options.follow)
        assertEquals(10L, options.tailLines)
        assertEquals(300L, options.sinceSeconds)
        assertNull(options.sinceTime)
    }

    @Test
    fun aReconnectAsksFromTheLastLineWithFollowAndPrevious() = runTest {
        val client = FakeKubeClient()
        val job = launch { port(client).stream(source, LogRequest(follow = true, previous = true, since = LogSince.At(t0))).collect {} }
        val stream = client.awaitLogStream { it.pod == pod }
        assertTrue(stream.options.follow)
        assertTrue(stream.options.previous)
        assertEquals(t0, stream.options.sinceTime)
        assertNull(stream.options.sinceSeconds)
        assertNull(stream.options.tailLines)
        job.cancel()
        runCurrent()
        assertFalse(stream.isActive, "cancelling the collection closes the stream")
    }

    @Test
    fun aLongLineIsCutAtTheDomainsLengthWithoutSplittingACharacter() {
        val long = KubeLogPort.lineOf(source, KubeLogLine("x".repeat(LogLine.MAX_LENGTH + 10), t0))
        assertEquals(LogLine.MAX_LENGTH, long.text.length)
        assertTrue(long.truncated)
        val emoji = "a".repeat(LogLine.MAX_LENGTH - 1) + "😀" + "tail"
        val cut = KubeLogPort.lineOf(source, KubeLogLine(emoji, t0))
        assertEquals(LogLine.MAX_LENGTH - 1, cut.text.length)
        assertTrue(cut.truncated)
        val alreadyCut = KubeLogPort.lineOf(source, KubeLogLine("short", null, truncated = true))
        assertEquals(LogLine(source, null, "short", truncated = true), alreadyCut)
    }

    @Test
    fun theServersAnswersBecomeTheLogFailures() = runTest {
        suspend fun failureOf(error: Throwable, previous: Boolean = false): LogFailure {
            val client = FakeKubeClient().apply { failLogs(pod, error, previous = previous) }
            var last: LogEvent? = null
            port(client).stream(source, LogRequest(follow = !previous, previous = previous)).collect { last = it }
            return assertIs<LogEvent.Failed>(last).failure
        }
        assertEquals(
            LogFailure.Forbidden(KubeFailure.Forbidden(LogFailure.LOG_ACCESS, "shop")),
            failureOf(KubeFixtures.apiError(403, "Forbidden", "pods \"web-1\" is forbidden")),
        )
        assertEquals(LogFailure.WaitingToStart("ContainerCreating"), failureOf(FakeLogErrors.containerNotStarted("web-1", "nginx")))
        assertEquals(
            LogFailure.WaitingToStart("PodInitializing"),
            failureOf(FakeLogErrors.containerNotStarted("web-1", "nginx", "PodInitializing")),
        )
        assertEquals(LogFailure.NoPreviousContainer, failureOf(FakeLogErrors.noPreviousContainer("web-1", "nginx"), previous = true))
        assertEquals(LogFailure.NotFound, failureOf(FakeLogErrors.unknownContainer("web-1", "nginx")))
        assertEquals(LogFailure.NotFound, failureOf(FakeLogErrors.podNotFound("web-1")))
        assertEquals(LogFailure.ConnectionLost(KubeFailure.Unreachable()), failureOf(KubeFixtures.unreachable()))
        assertEquals(LogFailure.Other(KubeFailure.Server(500, "boom")), failureOf(KubeFixtures.apiError(500, message = "boom")))
        assertEquals(LogFailure.Other(KubeFailure.Unauthorized), failureOf(KubeFixtures.apiError(401)))
    }

    /** The kubelet's "unable to retrieve container logs" answer, which the library fails as a 400 before any line. */
    @Test
    fun aLogTheNodeCannotHandOutIsNotAvailableYetForThePreviousContainer() = runTest {
        val previous = FakeKubeClient().apply { failLogs(pod, FakeLogErrors.logNotRetrievable(), container = "nginx", previous = true) }
        port(previous).stream(source, LogRequest(follow = false, previous = true)).test {
            assertEquals(LogEvent.Failed(LogFailure.PreviousNotAvailableYet), awaitItem())
            awaitComplete()
        }
        // The current container: the runtime lost the instance the kubelet names, and nothing says when that passes.
        val current = FakeKubeClient()
        port(current).stream(source, LogRequest(follow = true)).test {
            current.awaitLogStream().fail(FakeLogErrors.logNotRetrievable("cri-o://0123456789abcdef"))
            assertEquals(LogEvent.Failed(LogFailure.NotRetrievable), awaitItem())
            awaitComplete()
        }
    }

    /**
     * Every reason the library knows has a deliberate mapping. The mapping keeps an `else` branch, as kube-kmp asks, so a
     * reason added by a newer library becomes the generic failure instead of breaking the build or the app; Kotlin then
     * no longer checks the `when` for missing entries, and this test does it instead: a new entry fails here until it
     * gets its row.
     */
    @Test
    fun everyLogReasonIsMappedOnPurposeAndUnknownOnesAreGeneric() = runTest {
        val subject = RequestSubject("get", "", "pods", "shop", "web-1", subresource = "log")
        val examples = mapOf(
            LogUnavailableReason.CONTAINER_NOT_STARTED to FakeLogErrors.containerNotStarted("web-1", "nginx"),
            LogUnavailableReason.NO_PREVIOUS_CONTAINER to FakeLogErrors.noPreviousContainer("web-1", "nginx"),
            LogUnavailableReason.CONTAINER_NAME_REQUIRED to FakeLogErrors.containerNameRequired("web-1", listOf("nginx", "sidecar")),
            LogUnavailableReason.UNKNOWN_CONTAINER to FakeLogErrors.unknownContainer("web-1", "nginx"),
            LogUnavailableReason.LOG_NOT_RETRIEVABLE to FakeLogErrors.logNotRetrievable(),
        )
        examples.forEach { (reason, error) -> assertEquals(reason, error.logUnavailableReason) }
        suspend fun failureOf(reason: LogUnavailableReason, previous: Boolean): LogFailure =
            KubeLogPort.failure(examples.getValue(reason), source, subject, previous = previous)
        val generic = LogFailure.Other(KubeFailures.of(examples.getValue(LogUnavailableReason.CONTAINER_NAME_REQUIRED), subject))
        val expected = mapOf(
            LogUnavailableReason.CONTAINER_NOT_STARTED to listOf(LogFailure.WaitingToStart("ContainerCreating")),
            LogUnavailableReason.NO_PREVIOUS_CONTAINER to listOf(LogFailure.NoPreviousContainer),
            // The port always names the container; should a server still ask, it is an error like any other.
            LogUnavailableReason.CONTAINER_NAME_REQUIRED to listOf(generic),
            LogUnavailableReason.UNKNOWN_CONTAINER to listOf(LogFailure.NotFound),
            LogUnavailableReason.LOG_NOT_RETRIEVABLE to listOf(LogFailure.NotRetrievable, LogFailure.PreviousNotAvailableYet),
        )
        assertEquals(LogUnavailableReason.entries.toSet(), expected.keys, "a new reason needs a decision here and in KubeLogPort.failure")
        for ((reason, failures) in expected) {
            assertEquals(failures.first(), failureOf(reason, previous = false), "$reason, current")
            assertEquals(failures.last(), failureOf(reason, previous = true), "$reason, previous")
        }
        // A 400 the library does not know, as a reason of a newer library would look to this mapping today.
        val unknown = KubeFixtures.apiError(400, "BadRequest", "something new")
        assertNull(unknown.logUnavailableReason)
        assertEquals(LogFailure.Other(KubeFailures.of(unknown, subject)), KubeLogPort.failure(unknown, source, subject, previous = true))
    }

    @Test
    fun aDroppedConnectionIsTheLastEventAfterTheLinesAndCarriesNoLogContent() = runTest {
        val client = FakeKubeClient()
        port(client).stream(source, LogRequest(follow = true)).test {
            val stream = client.awaitLogStream()
            stream.send(KubeLogLine("password=hunter2", t0))
            assertEquals(LogEvent.Opened, awaitItem())
            assertEquals("password=hunter2", assertIs<LogEvent.Line>(awaitItem()).line.text)
            stream.fail(KubeException.Transport(TransportFailure.ConnectionLost))
            val failed = assertIs<LogEvent.Failed>(awaitItem())
            assertEquals(LogFailure.ConnectionLost(KubeFailure.Unreachable("connection lost")), failed.failure)
            assertFalse("hunter2" in failed.toString())
            awaitComplete()
        }
    }

    @Test
    fun aQuietFollowedLogCountsAsOpenedAfterAWhile() = runTest {
        val client = FakeKubeClient()
        port(client).stream(source, LogRequest(follow = true)).test {
            client.awaitLogStream()
            advanceTimeBy(KubeLogPort.OPENED_AFTER - 1.seconds)
            expectNoEvents()
            advanceTimeBy(2.seconds)
            assertEquals(LogEvent.Opened, awaitItem())
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** A followed log has no time limit in the library, a read of the pod has one: it says whether the connection is dead. */
    @Test
    fun aStreamAfterAQuietOneIsAskedForOnlyOverAConnectionThatAnswers() = runTest {
        val dead = FakeKubeClient().apply { failNext(Verb.GET, KubeException.Transport(TransportFailure.ConnectionLost)) }
        port(dead).stream(source, LogRequest(follow = true, checkFirst = true)).test {
            assertEquals(LogEvent.Failed(LogFailure.ConnectionLost(KubeFailure.Unreachable("connection lost"))), awaitItem())
            awaitComplete()
        }
        assertTrue(dead.openedLogStreams.isEmpty(), "no log request over a dead connection")

        // No pod in the fake: its 404 is an answer, as a 403 is, and the log speaks for itself.
        val alive = FakeKubeClient()
        port(alive).stream(source, LogRequest(follow = true, checkFirst = true)).test {
            alive.awaitLogStream().send(KubeLogLine("hello", t0))
            assertEquals(LogEvent.Opened, awaitItem())
            assertEquals("hello", assertIs<LogEvent.Line>(awaitItem()).line.text)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun theEmptyLogOfAnUnscheduledPodSaysItWaitsWithTheSchedulersReason() = runTest {
        val client = FakeKubeClient()
        client.put(PODS.resource, podJson(node = null))
        port(client).stream(source, LogRequest(follow = true)).test {
            // The 204: the server ends the stream at once, without a line.
            client.awaitLogStream().close()
            val failure = assertIs<LogEvent.Failed>(awaitItem()).failure
            assertEquals(
                LogFailure.WaitingToStart("Unschedulable: 0/1 nodes are available: 1 node(s) didn't match Pod's node affinity/selector."),
                failure,
            )
            awaitComplete()
        }
    }

    @Test
    fun theEmptyEndOfAScheduledPodIsAnOrdinaryEnd() = runTest {
        val client = FakeKubeClient()
        client.put(PODS.resource, podJson(node = "k3d-agent-0"))
        port(client).stream(source, LogRequest(follow = true)).test {
            client.awaitLogStream().close()
            assertEquals(LogEvent.Opened, awaitItem())
            awaitComplete()
        }
        // A pod that cannot be read: the stream just ends, the follow decides what comes next.
        val unreadable = FakeKubeClient()
        port(unreadable).stream(source, LogRequest(follow = true)).test {
            unreadable.awaitLogStream().close()
            assertEquals(LogEvent.Opened, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun aSessionServesItsLogsThroughThisPort() {
        val session = KubeClusterSession(
            io.github.johnnycube.pock8s.domain.model.ClusterId("c"),
            ClientHolder { FakeKubeClient() },
            object : ApiDocumentCache {
                override suspend fun get(cluster: io.github.johnnycube.pock8s.domain.model.ClusterId, path: String): ApiDocument? = null

                override suspend fun put(
                    cluster: io.github.johnnycube.pock8s.domain.model.ClusterId,
                    path: String,
                    etag: String?,
                    body: ByteArray,
                ) = Unit
            },
            io.github.johnnycube.pock8s.domain.testing.TestTime(),
            AuthContext.None,
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Job()),
            io.github.johnnycube.pock8s.data.kube.writes.KubeWriteChannels.forTests(
                io.github.johnnycube.pock8s.domain.testing.TestWriteAuthority().guard,
            ),
            masking = KubeFixtures.editMasking(),
        )
        assertIs<KubeLogPort>(session.logs)
        session.close()
    }

    private fun podJson(node: String?): KubeObject = KubeObject(
        Json.parseToJsonElement(
            """
            {"apiVersion":"v1","kind":"Pod","metadata":{"name":"web-1","namespace":"shop","uid":"u1","resourceVersion":"1"},
             "spec":{${node?.let { "\"nodeName\":\"$it\"," } ?: ""}"containers":[{"name":"nginx"}]},
             "status":{"phase":"Pending","conditions":[{"type":"PodScheduled","status":"False","reason":"Unschedulable",
               "message":"0/1 nodes are available: 1 node(s) didn't match Pod's node affinity/selector."}]}}
            """.trimIndent(),
        ).jsonObject,
    )

    private companion object {
        val PODS = ResourceRef(GroupVersionResource("", "v1", "pods"), namespaced = true)
    }
}
