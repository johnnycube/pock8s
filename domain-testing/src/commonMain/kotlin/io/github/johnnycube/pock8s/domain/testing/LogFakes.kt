package io.github.johnnycube.pock8s.domain.testing

import io.github.johnnycube.pock8s.domain.model.FieldNode
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.LogEvent
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.domain.model.LogRequest
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.port.LogPort
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.time.Instant

/**
 * Scriptable log port. Every [stream] call is one [Connection] the test drives: open it, send lines, end it or fail it.
 * Nothing happens on its own, so a reconnect loop never spins in virtual time. [script] runs for each new connection,
 * which is how demo data and screenshots fill streams without a test driving them.
 */
class FakeLogPort : LogPort {
    class Connection(val source: LogSource, val request: LogRequest) {
        internal val events = Channel<LogEvent?>(Channel.UNLIMITED)

        /** True once the collector stopped, by cancellation or because the stream ended. */
        var closed: Boolean = false
            internal set

        fun open() {
            events.trySend(LogEvent.Opened)
        }

        fun line(text: String, timestamp: Instant? = null, truncated: Boolean = false) {
            events.trySend(LogEvent.Line(LogLine(source, timestamp, text, truncated)))
        }

        fun lines(vararg texts: String) = texts.forEach { line(it) }

        /** The server closed the stream: the container stopped, or a log without follow was read to its end. */
        fun end() {
            events.trySend(null)
        }

        fun fail(failure: LogFailure) {
            events.trySend(LogEvent.Failed(failure))
        }
    }

    private val all = mutableListOf<Connection>()

    /** Every connection in the order the follow opened them. */
    val connections: List<Connection> get() = all.toList()

    /** Runs for every new connection before it is read, for example to open it and send lines. */
    var script: (Connection) -> Unit = {}

    fun connections(source: LogSource): List<Connection> = all.filter { it.source == source }

    /** The newest connection of [source]. Fails when there is none, so a test cannot drive a stream that never opened. */
    fun latest(source: LogSource): Connection = connections(source).lastOrNull() ?: error("no connection for ${source.label}")

    /** Sources with a connection that is still being read. */
    val open: Set<LogSource> get() = all.filterNot { it.closed }.map { it.source }.toSet()

    override fun stream(source: LogSource, request: LogRequest): Flow<LogEvent> = flow {
        val connection = Connection(source, request)
        all += connection
        script(connection)
        try {
            for (event in connection.events) {
                if (event == null) break
                emit(event)
                if (event is LogEvent.Failed) break
            }
        } finally {
            connection.closed = true
        }
    }
}

/** Pods and workloads whose content the log follow reads: containers, statuses, selector and pod template. */
object LogFixtures {
    fun pod(
        name: String,
        namespace: String = "shop",
        containers: List<String> = listOf("api"),
        init: List<String> = emptyList(),
        restarts: Map<String, Int> = emptyMap(),
        phase: String = "Running",
        uid: String = "uid-$namespace-$name",
    ): ObjectDetail = ObjectDetail(
        ref = ObjectRef(GroupKind.POD, namespace, name),
        uid = uid,
        resourceVersion = "1",
        content = Fixtures.fields(
            "metadata" to Fixtures.fields("name" to Fixtures.text(name), "namespace" to Fixtures.text(namespace)),
            "spec" to podSpec(containers, init),
            "status" to Fixtures.fields(
                "phase" to Fixtures.text(phase),
                "initContainerStatuses" to statuses(init, restarts),
                "containerStatuses" to statuses(containers, restarts),
            ),
        ),
    )

    /** A workload selecting `app=<name>` whose pod template runs [containers]. */
    fun workload(
        name: String = "api",
        namespace: String = "shop",
        kind: GroupKind = GroupKind.DEPLOYMENT,
        containers: List<String> = listOf(name),
        init: List<String> = emptyList(),
    ): ObjectDetail = ObjectDetail(
        ref = ObjectRef(kind, namespace, name),
        uid = "uid-${kind.kind.lowercase()}-$name",
        resourceVersion = "1",
        content = Fixtures.fields(
            "metadata" to Fixtures.fields("name" to Fixtures.text(name), "namespace" to Fixtures.text(namespace)),
            "spec" to Fixtures.fields(
                "selector" to Fixtures.fields("matchLabels" to Fixtures.fields("app" to Fixtures.text(name))),
                "template" to Fixtures.fields("spec" to podSpec(containers, init)),
            ),
        ),
    )

    private fun podSpec(containers: List<String>, init: List<String>): FieldNode.Fields = Fixtures.fields(
        "initContainers" to FieldNode.Items(init.map { Fixtures.fields("name" to Fixtures.text(it)) }),
        "containers" to FieldNode.Items(containers.map { Fixtures.fields("name" to Fixtures.text(it)) }),
    )

    private fun statuses(names: List<String>, restarts: Map<String, Int>): FieldNode.Items = FieldNode.Items(
        names.map { Fixtures.fields("name" to Fixtures.text(it), "restartCount" to FieldNode.Numeric((restarts[it] ?: 0).toString())) },
    )
}
