package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LogEvent
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogSince
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.port.LogPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * What the demo's containers print. The line a container writes at a moment follows from when it started, so every reader sees the
 * same log, a reconnect continues it, and a follow gets the next line when it is due.
 *
 * A container in back-off has the log of its last run and of the one before; both end with the reason it stopped.
 */
internal class DemoLogs(private val world: DemoWorld, private val clock: Clock, private val closed: StateFlow<Boolean>) : LogPort {
    override fun stream(source: LogSource, request: LogRequest): Flow<LogEvent> = flow {
        val pod = world.now().find(source.podRef) as? DemoPod
        val container = pod?.containers?.firstOrNull { it.name == source.container }
        when {
            closed.value -> emit(LOST)
            pod == null || container == null -> emit(LogEvent.Failed(LogFailure.NotFound))
            pod.run is DemoRun.Crashing && !pod.runs(container) -> crashed(source, request, pod.run)
            request.previous -> emit(LogEvent.Failed(LogFailure.NoPreviousContainer))
            pod.run is DemoRun.Starting -> emit(LogEvent.Failed(LogFailure.WaitingToStart(DemoContent.CREATING)))
            else -> running(source, request, if (pod.run is DemoRun.Running) pod.run.since else pod.meta.createdAt)
        }
    }

    private suspend fun FlowCollector<LogEvent>.crashed(source: LogSource, request: LogRequest, run: DemoRun.Crashing) {
        // Whoever comes back to a container in back-off learns that it waits, not its old lines again.
        if (!request.previous && request.since is LogSince.At) {
            return emit(LogEvent.Failed(LogFailure.WaitingToStart("${DemoContent.CRASH_LOOP}: ${DemoContent.BACK_OFF}")))
        }
        val start = if (request.previous) run.lastStart - DemoRun.CRASHES_EVERY else run.lastStart
        emit(LogEvent.Opened)
        val lines = CRASH.map { (after, text) -> LogLine(source, start + after, text) }
        lines.filter { it.isWanted(request) }.takeLast(request.tailLines ?: lines.size).forEach { emit(LogEvent.Line(it)) }
    }

    private suspend fun FlowCollector<LogEvent>.running(source: LogSource, request: LogRequest, start: Instant) {
        val script = DemoScript.of(source.container)
        fun line(index: Long): LogLine {
            val at = start + script.every * index.toDouble()
            return LogLine(source, at, script.text(index, at))
        }
        emit(LogEvent.Opened)
        var next = ((clock.now() - start) / script.every).toLong().coerceAtLeast(-1) + 1
        val count = (request.tailLines?.toLong() ?: MOST_LINES).coerceIn(0, MOST_LINES)
        for (index in (next - count).coerceAtLeast(0) until next) {
            line(index).takeIf { it.isWanted(request) }?.let { emit(LogEvent.Line(it)) }
        }
        while (request.follow) {
            val due = line(next)
            // A clock that is set back makes the next line due far away; it comes after one interval all the same.
            val wait = (checkNotNull(due.timestamp) - clock.now()).coerceIn(SHORTEST_PAUSE, script.every)
            when (withTimeoutOrNull(wait) { ending(source).first { it != Ending.NONE } }) {
                Ending.SESSION_CLOSED -> return emit(LOST)
                Ending.CONTAINER_STOPPED -> return
                else -> emit(LogEvent.Line(due))
            }
            next++
        }
    }

    private enum class Ending { NONE, SESSION_CLOSED, CONTAINER_STOPPED }

    /** What ends the follow of a running container of [source]: the session, or the pod that goes or no longer runs it. */
    private fun ending(source: LogSource): Flow<Ending> {
        val ref = source.podRef
        return combine(closed, world.states()) { isClosed, state ->
            val pod = state.find(ref) as? DemoPod
            when {
                isClosed -> Ending.SESSION_CLOSED
                pod == null || pod.containers.none { it.name == source.container && pod.runs(it) } -> Ending.CONTAINER_STOPPED
                else -> Ending.NONE
            }
        }
    }

    private fun LogLine.isWanted(request: LogRequest): Boolean {
        val at = timestamp ?: return true
        return when (val since = request.since) {
            null -> true
            is LogSince.Ago -> at >= clock.now() - since.duration
            is LogSince.At -> at >= since.time.wholeSeconds()
        }
    }

    private companion object {
        /** The most lines of the past one request gets, as a node keeps only the newest log files. */
        const val MOST_LINES = 2_000L

        /** Between two lines at least, also after a clock was set forward and many are due. */
        val SHORTEST_PAUSE = 100.milliseconds
        val LOST = LogEvent.Failed(LogFailure.ConnectionLost(KubeFailure.SessionClosed))

        /** The damage is in the pod's own volume: a restart of the container keeps it, and a new pod starts without it. */
        val CRASH = listOf(
            0.milliseconds to "INFO  starting api 1.4.2",
            200.milliseconds to "INFO  loading configuration from /etc/api/config.yaml",
            400.milliseconds to "INFO  connected to database at db.demo.pock8s.invalid:5432",
            450.milliseconds to "INFO  opening product cache in /var/cache/api",
            3400.milliseconds to "WARN  products.idx: checksum does not match, reading it again in 3s",
            6400.milliseconds to "ERROR products.idx is damaged (attempt 3/3)",
            6402.milliseconds to "FATAL product cache unusable, exiting",
        )
    }
}

/** What a container that runs prints: a line at its start and then one [every] so often. */
private class DemoScript(val every: Duration, private val first: String, private val then: (Long, Instant) -> String) {
    fun text(index: Long, at: Instant): String = if (index == 0L) first else then(index, at)

    companion object {
        fun of(container: String): DemoScript = when (container) {
            "api" -> DemoScript(4.seconds, "INFO  starting api 1.4.2", ::api)
            "worker" -> DemoScript(5.seconds, "INFO  worker ready, 4 jobs at a time", ::worker)
            "dns" -> DemoScript(20.seconds, "INFO  serving zone cluster.local on :5353") { index, _ ->
                "INFO  ${200 + index % 90} answers, 0 errors"
            }
            else -> DemoScript(1500.milliseconds, "listening on :8080") { index, _ -> access(index) }
        }

        /** JSON, which the viewer lays out for reading, and now and then a line with terminal colours. */
        private fun api(index: Long, at: Instant): String {
            val order = 88_000 + index / 6
            val line = when (index % 6) {
                0L -> return "\u001B[32mINFO\u001B[0m  cache warmed: \u001B[1m1204\u001B[0m keys in \u001B[33m412ms\u001B[0m"
                1L -> """"level":"info","msg":"order created","order":"o-$order","total":42.5"""
                2L -> """"level":"info","msg":"payment authorised","order":"o-$order","ms":${180 + index % 70}"""
                3L -> """"level":"warn","msg":"slow query","table":"orders","ms":1840"""
                4L -> """"level":"info","msg":"cache refresh","keys":1204,"evicted":17"""
                else -> """"level":"error","msg":"upstream timeout","upstream":"inventory","retry":true,"attempt":2"""
            }
            return """{"ts":"$at",$line}"""
        }

        private fun worker(index: Long, at: Instant): String {
            val job = 4_000 + index / 2
            val took = "${1 + index % 4}.${at.epochSeconds % 10}s"
            return if (index % 2 == 0L) "INFO  job $job started: send receipt" else "INFO  job $job done in $took"
        }

        private fun access(index: Long): String {
            val path = PATHS[(index % PATHS.size).toInt()]
            val status = if (index % 17 == 0L) 404 else 200
            val agent = if (path == "/healthz") "kube-probe/1.36" else "demo-browser/1.0"
            val bytes = 512 + index * 37 % 4096
            // Pods have the addresses up to 250 ([DemoChanges]).
            return "198.51.100.${251 + index % 4} - - \"GET $path HTTP/1.1\" $status $bytes \"-\" \"$agent\" rt=0.0${index % 9}"
        }

        private val PATHS = listOf("/", "/healthz", "/api/v1/products?page=2", "/api/v1/cart", "/static/app.js", "/api/v1/orders")
    }
}
