package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.KubeClient
import io.github.johnnycube.kubekmp.client.LogOptions
import io.github.johnnycube.kubekmp.client.LogUnavailableReason
import io.github.johnnycube.kubekmp.client.logUnavailableReason
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeException
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LogEvent
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogSince
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.LogText
import io.github.johnnycube.pock8s.domain.port.LogPort
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import io.github.johnnycube.kubekmp.client.LogLine as KubeLogLine

/**
 * One container's log over the library's `KubeClient.logs`, as [LogPort] describes it: cold, timestamps always asked for
 * and moved into [LogLine.timestamp], lines cut at [LogLine.MAX_LENGTH], failures as the last event. Line text is passed
 * on and never logged, kept or put into an exception or a failure.
 *
 * Two answers of the API server need more than the library's flow tells:
 * - **Opened.** The flow says nothing when the server answers 200, only when lines come. Errors always arrive with the
 *   answer, before any line, so [LogEvent.Opened] is sent with the first line, at a clean end, or after [openedAfter]
 *   without a line or an error, so a quiet container reads "no lines yet" instead of "connecting" forever. A slow
 *   error after that still ends the stream as [LogEvent.Failed].
 * - **204 for an unscheduled pod.** A pod without a node answers with an empty log at once, also with `follow`. A
 *   followed stream that ends without a single line therefore reads the pod: without `spec.nodeName` it reports
 *   [LogFailure.WaitingToStart] with the scheduler's reason, so the follow waits with its growing pause and the screen
 *   says why, instead of reconnecting in silence. If the pod cannot be read, the stream simply ends.
 *
 * With [LogRequest.checkFirst] the pod is read before the stream is asked for ([proveConnection]).
 */
internal class KubeLogPort(
    private val holder: ClientHolder,
    private val auth: AuthContext,
    private val openedAfter: Duration = OPENED_AFTER,
) : LogPort {
    override fun stream(source: LogSource, request: LogRequest): Flow<LogEvent> = channelFlow {
        val subject = RequestSubject("get", "", "pods", source.namespace, source.pod, subresource = "log", ref = source.podRef)
        val opened = Opened(this)
        val timer = launch(start = CoroutineStart.LAZY) {
            delay(openedAfter)
            opened.send()
        }
        var lines = 0
        val ended: LogFailure? = try {
            val client = holder.get()
            if (request.checkFirst) proveConnection(client, source)
            timer.start()
            client.logs(PODS.obj(source.pod, source.namespace), options(source, request)).collect { line ->
                timer.cancel()
                opened.send()
                lines++
                send(LogEvent.Line(lineOf(source, line)))
            }
            if (lines == 0 && request.follow) unscheduled(client, source) else null
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            failure(error, source, subject, auth, request.previous)
        }
        timer.cancel()
        if (ended != null) send(LogEvent.Failed(ended)) else opened.send()
    }

    /** Sends [LogEvent.Opened] once, whoever comes first: the first line, the end of the stream or the timer. */
    private class Opened(private val out: ProducerScope<LogEvent>) {
        private val mutex = Mutex()
        private var sent = false

        suspend fun send() = mutex.withLock {
            if (!sent) {
                sent = true
                out.send(LogEvent.Opened)
            }
        }
    }

    /**
     * Reads the pod, which the server always answers, unlike the log of a quiet container, and which the library gives a time
     * limit. Any answer proves the connection, a denial too; whatever else fails, the log request says itself.
     */
    private suspend fun proveConnection(client: KubeClient, source: LogSource) {
        try {
            client.get(PODS.obj(source.pod, source.namespace))
        } catch (lost: KubeException.Transport) {
            throw lost
        } catch (_: KubeException) {
            // Answered, or an error the log request meets as well.
        }
    }

    /** The scheduler's reason when the pod has no node yet, as the 204 of an empty log means; null otherwise. */
    private suspend fun unscheduled(client: KubeClient, source: LogSource): LogFailure? {
        val pod = try {
            client.get(PODS.obj(source.pod, source.namespace))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            return null
        }
        if (!pod.string("spec", "nodeName").isNullOrEmpty()) return null
        val scheduled = pod.conditions.firstOrNull { it.type == "PodScheduled" && it.status != "True" }
        val reason = listOfNotNull(scheduled?.reason, scheduled?.message).filter { it.isNotBlank() }.joinToString(": ")
            .ifEmpty { pod.string("status", "phase").orEmpty() }
        return LogFailure.WaitingToStart(reason.take(MAX_REASON).ifEmpty { null })
    }

    companion object {
        private val PODS = ResourceRef(GroupVersionResource("", "v1", "pods"), namespaced = true)

        /** Long enough for an error answer on a slow mobile link, short enough that a quiet log does not look stuck. */
        val OPENED_AFTER: Duration = 2.seconds

        /** Server text in a waiting reason, shown on one card. */
        private const val MAX_REASON = 512

        /** The library's options: always with timestamps, and only one of the two `since` forms. */
        fun options(source: LogSource, request: LogRequest): LogOptions = LogOptions(
            container = source.container,
            follow = request.follow,
            previous = request.previous,
            tailLines = request.tailLines?.toLong(),
            sinceSeconds = (request.since as? LogSince.Ago)?.duration?.inWholeSeconds?.coerceAtLeast(1),
            sinceTime = (request.since as? LogSince.At)?.time,
            timestamps = true,
        )

        /** The domain's line: cut at [LogLine.MAX_LENGTH] characters without splitting a surrogate pair. */
        fun lineOf(source: LogSource, line: KubeLogLine): LogLine {
            val text = LogText.cut(line.text)
            return LogLine(source, line.timestamp, text, truncated = line.truncated || text.length < line.text.length)
        }

        /**
         * The library's failure in the words of [LogFailure]: the log states of a 400 by their reason, a 403 as the log
         * permission in the namespace, the rest through the one [KubeFailures] mapping.
         *
         * The kubelet's "unable to retrieve container logs" ([LogUnavailableReason.LOG_NOT_RETRIEVABLE]) depends on
         * [previous]: right after a crash the previous log is [LogFailure.PreviousNotAvailableYet] for at most about
         * 85 seconds, while for the current container the runtime lost the instance, with no end in sight
         * ([LogFailure.NotRetrievable]).
         *
         * The `when` keeps an `else`, as kube-kmp asks: a reason a newer library adds is the generic failure. With the
         * `else` Kotlin no longer checks it for missing entries; `LogPortTest` lists every reason instead.
         */
        suspend fun failure(
            error: Throwable,
            source: LogSource,
            subject: RequestSubject,
            auth: AuthContext = AuthContext.None,
            previous: Boolean = false,
        ): LogFailure {
            if (error is KubeException.Api) {
                when (error.logUnavailableReason) {
                    LogUnavailableReason.CONTAINER_NOT_STARTED -> return LogFailure.WaitingToStart(waitingReason(error.status.message))
                    LogUnavailableReason.NO_PREVIOUS_CONTAINER -> return LogFailure.NoPreviousContainer
                    LogUnavailableReason.UNKNOWN_CONTAINER -> return LogFailure.NotFound
                    LogUnavailableReason.LOG_NOT_RETRIEVABLE ->
                        return if (previous) LogFailure.PreviousNotAvailableYet else LogFailure.NotRetrievable
                    // CONTAINER_NAME_REQUIRED: the port always names the container, so a server that still asks fails
                    // like any other. Null: no log state. Anything else: a reason of a newer library, generic until known.
                    else -> Unit
                }
            }
            return when (val failure = KubeFailures.of(error, subject, auth)) {
                is KubeFailure.Forbidden -> LogFailure.Forbidden(KubeFailure.Forbidden(LogFailure.LOG_ACCESS, source.namespace))
                else -> LogFailure.of(failure)
            }
        }

        /** `container "c" in pod "p" is waiting to start: ContainerCreating` gives `ContainerCreating`. */
        private fun waitingReason(message: String?): String? =
            message?.substringAfter("is waiting to start: ", "")?.trim()?.take(MAX_REASON)?.ifEmpty { null }
    }
}
