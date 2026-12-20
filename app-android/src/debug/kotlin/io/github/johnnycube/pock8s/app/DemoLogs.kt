package io.github.johnnycube.pock8s.app

import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogSince
import io.github.johnnycube.pock8s.domain.testing.FakeLogPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Debug builds only: what the log viewer shows for the demo pods of [DemoNamespace].
 *
 * - `api-…-x2k4q`, healthy, has two containers: `proxy` writes web server access lines and keeps writing while the log
 *   is followed; `api` writes JSON lines (the line sheet pretty-prints them) and one ANSI-coloured line.
 * - `api-…-9mzt1` crash-loops: its log ends at the crash, the previous container's log ends with "database
 *   unreachable", and a reconnect finds the container waiting in back-off.
 * - `worker-…`, Pending, has no node, so it waits with the scheduler's reason, as `data-kube` reports the 204.
 *
 * Containers without a restart have no previous log. Nothing here reaches a real cluster.
 */
internal object DemoLogs {
    /** Live lines stop by themselves when the follow closes the connection. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private const val TAIL = 40

    fun script(connection: FakeLogPort.Connection) {
        val pod = connection.source.pod
        val container = connection.source.container
        val reconnect = connection.request.since is LogSince.At
        when {
            pod.startsWith("worker-") -> connection.fail(LogFailure.WaitingToStart(UNSCHEDULABLE))
            pod == CRASHING && container == "api" -> crashing(connection, reconnect)
            connection.request.previous -> connection.fail(LogFailure.NoPreviousContainer)
            container == "proxy" -> proxy(connection, reconnect)
            container == "api" -> api(connection, reconnect)
            else -> connection.fail(LogFailure.NotFound)
        }
    }

    private fun crashing(connection: FakeLogPort.Connection, reconnect: Boolean) {
        val now = Clock.System.now()
        when {
            connection.request.previous -> {
                connection.open()
                val start = now - 6.seconds * 60
                startup(start).forEach { (at, text) -> connection.line(text, at) }
                connection.line("ERROR connect to db.payments.svc:5432 failed: connection refused (attempt 3/3)", start + 9.seconds)
                connection.line("FATAL database unreachable, exiting", start + 9.seconds + 2.milliseconds)
                connection.end()
            }
            reconnect -> connection.fail(LogFailure.WaitingToStart("CrashLoopBackOff: back-off 5m0s restarting failed container"))
            else -> {
                connection.open()
                startup(now - 40.seconds).forEach { (at, text) -> connection.line(text, at) }
                connection.line("WARN  db.payments.svc:5432 not answering, retrying in 3s", now - 37.seconds)
                connection.end()
            }
        }
    }

    private fun startup(at: Instant): List<Pair<Instant, String>> = listOf(
        at to "INFO  starting api 1.4.2 (commit 9f3c2e1)",
        at + 200.milliseconds to "INFO  loading configuration from /etc/api/config.yaml",
        at + 400.milliseconds to "INFO  connecting to postgres://db.payments.svc:5432/orders",
    )

    private fun proxy(connection: FakeLogPort.Connection, reconnect: Boolean) {
        val now = Clock.System.now()
        connection.open()
        if (!reconnect) {
            val count = connection.request.tailLines?.coerceAtMost(TAIL) ?: TAIL
            (count downTo 1).forEach { index -> connection.line(access(index), now - (index * 3).seconds) }
        }
        live(connection) { index -> access(index) }
    }

    private fun api(connection: FakeLogPort.Connection, reconnect: Boolean) {
        val now = Clock.System.now()
        connection.open()
        if (!reconnect) {
            startup(now - 2.seconds * 86_400).forEach { (at, text) -> connection.line(text, at) }
            connection.line(
                "\u001B[32mINFO\u001B[0m  cache warmed: \u001B[1m1 204\u001B[0m keys in \u001B[33m412ms\u001B[0m",
                now - 120.seconds,
            )
            JSON.forEachIndexed { index, text -> connection.line(text, now - (90 - index * 9).seconds) }
        }
        live(connection, every = 4.seconds) { index -> JSON[index % JSON.size] }
    }

    /** One new line every [every] while the connection is read, stamped with the time it is sent. */
    private fun live(connection: FakeLogPort.Connection, every: Duration = 1500.milliseconds, text: (Int) -> String) {
        if (!connection.request.follow) return connection.end()
        scope.launch {
            var index = 0
            while (!connection.closed) {
                delay(every)
                if (!connection.closed) connection.line(text(index++), Clock.System.now())
            }
        }
    }

    private fun access(index: Int): String {
        val path = PATHS[index % PATHS.size]
        val status = if (index % 17 == 0) 404 else 200
        val bytes = 512 + (index * 37) % 4096
        val client = "10.42.0.${10 + index % 5}"
        val agent = if (path == "/healthz") "kube-probe/1.31" else "Mozilla/5.0 (Android 16; Mobile)"
        return "$client - - \"GET $path HTTP/1.1\" $status $bytes \"-\" \"$agent\" rt=0.0${index % 9}${index % 7}"
    }

    private const val CRASHING = "api-7d9f8-9mzt1"

    private const val UNSCHEDULABLE = "Unschedulable: 0/3 nodes are available: 3 Insufficient cpu."

    private val PATHS = listOf("/", "/healthz", "/api/v1/products?page=2", "/api/v1/cart", "/static/app.3f9c.js", "/api/v1/orders")

    private val JSON = listOf(
        """{"level":"info","ts":"2026-12-06T10:00:01Z","msg":"order created","order":"o-88121","customer":"c-4410","total":42.5}""",
        """{"level":"info","ts":"2026-12-06T10:00:04Z","msg":"payment authorised","order":"o-88121","provider":"stripe","ms":231}""",
        """{"level":"warn","ts":"2026-12-06T10:00:09Z","msg":"slow query","table":"orders","ms":1840,"query":"SELECT * FROM orders WHERE customer = $1"}""",
        """{"level":"info","ts":"2026-12-06T10:00:12Z","msg":"cache refresh","keys":1204,"evicted":17}""",
        """{"level":"error","ts":"2026-12-06T10:00:15Z","msg":"upstream timeout","upstream":"inventory","retry":true,"attempt":2}""",
    )
}
