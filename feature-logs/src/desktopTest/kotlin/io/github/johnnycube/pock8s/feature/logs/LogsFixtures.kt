package io.github.johnnycube.pock8s.feature.logs

import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.IdentityId
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LogFailure
import io.github.johnnycube.pock8s.domain.model.LogLine
import io.github.johnnycube.pock8s.domain.model.LogMarker
import io.github.johnnycube.pock8s.domain.model.LogPhase
import io.github.johnnycube.pock8s.domain.model.LogSource
import io.github.johnnycube.pock8s.domain.model.LogTarget
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.rbac.AccessSubject
import io.github.johnnycube.pock8s.domain.testing.Fixtures
import io.github.johnnycube.pock8s.ui.testing.ScreenshotMatrix
import io.github.johnnycube.pock8s.ui.testing.ScreenshotSize
import io.github.johnnycube.pock8s.ui.testing.ScreenshotTheme
import io.github.johnnycube.pock8s.ui.testing.ScreenshotVariant
import kotlin.time.Duration.Companion.milliseconds

internal val compactLight = ScreenshotVariant(ScreenshotSize.COMPACT, ScreenshotTheme.LIGHT)
internal val mediumLight = ScreenshotVariant(ScreenshotSize.MEDIUM, ScreenshotTheme.LIGHT)
internal val expandedLight = ScreenshotVariant(ScreenshotSize.EXPANDED, ScreenshotTheme.LIGHT)

/** A UI test in a window of [variant]'s size; `RecreationTester` must own `setContent`, so tests theme it themselves. */
@OptIn(ExperimentalTestApi::class)
internal fun uiTest(variant: ScreenshotVariant, block: DesktopComposeUiTest.() -> Unit) = runDesktopComposeUiTest(
    width = variant.size.width,
    height = variant.size.height,
    testTimeout = ScreenshotMatrix.TEST_TIMEOUT,
    block = block,
)

/**
 * Screen states as the ViewModel builds them: a deployment with three pods of an order service, one of them with an
 * Envoy sidecar. ASCII only, so every glyph is in the bundled fonts.
 */
internal object LogsFixtures {
    private val deployment = ObjectRef(GroupKind.DEPLOYMENT, "shop", "orders")
    private val pod = ObjectRef(GroupKind.POD, "shop", "orders-7d9c8-x2k4q")
    val workload: LogTarget = LogTarget.Workload(deployment)
    val container: LogTarget = LogTarget.Container(pod, "orders")

    val a = LogSource("shop", "orders-7d9c8-x2k4q", "orders")
    val b = LogSource("shop", "orders-7d9c8-m5n7p", "orders")
    val c = LogSource("shop", "orders-7d9c8-r8s2t", "orders")
    val sidecar = LogSource("shop", "orders-7d9c8-x2k4q", "envoy")

    /** The order service's sources: pod A with the app and its sidecar, pods B and C with the app. */
    fun sources(
        a: SourceCondition = SourceCondition.STREAMING,
        b: SourceCondition = SourceCondition.STREAMING,
        c: SourceCondition = SourceCondition.STREAMING,
        failure: LogFailure? = null,
    ): List<SourceItem> {
        val labels = SourceTags.labels(listOf(this.a, sidecar, this.b, this.c))
        fun item(source: LogSource, pod: Int, container: Int, colour: Int, condition: SourceCondition, failure: LogFailure? = null) =
            SourceItem(source, SourceStyle(SourceTags.tag(pod, container), colour), labels.getValue(source), condition, failure = failure)
        return listOf(
            item(this.a, 0, 0, 0, a),
            item(sidecar, 0, 1, 1, SourceCondition.STREAMING),
            item(this.b, 1, 0, 2, b, failure),
            item(this.c, 2, 0, 3, c),
        )
    }

    private val texts = listOf(
        a to "INFO  [http] GET /api/orders?page=2 200 12ms",
        b to """{"level":"info","ts":"2026-12-05T10:15:31Z","msg":"order created","order":"A-1042","items":3}""",
        sidecar to "[2026-12-05T10:15:31.204Z] \"GET /api/orders HTTP/1.1\" 200 - 0 1874 13 12 \"10.42.0.17\"",
        c to "WARN  [pool] connection pool at 80% (16/20), waiting for a free connection",
        a to "ERROR [orders] payment declined: card_expired order=A-1043 customer=c-88121",
        a to "    at io.example.orders.Checkout.pay(Checkout.kt:88)",
        a to "    at io.example.orders.Checkout.submit(Checkout.kt:41)",
        b to """{"level":"warn","ts":"2026-12-05T10:15:32Z","msg":"slow query","table":"orders","ms":812}""",
        c to "INFO  [kafka] committed offset 88412 for partition orders-3",
        sidecar to "[2026-12-05T10:15:32.511Z] \"POST /api/orders HTTP/1.1\" 201 - 412 96 31 30 \"10.42.0.17\"",
        b to "INFO  [http] POST /api/orders 201 31ms",
        a to "DEBUG [cache] miss for key orders:customer:c-88121:recent, loading from the database and warming the cache",
        c to "INFO  [http] GET /healthz 200 1ms",
    )

    /** A merged buffer with a pod joining and a restart, oldest first. */
    fun rows(count: Int = 40, sources: List<SourceItem> = sources()): List<LogRow> {
        val styles = sources.associate { it.source to it.style }
        val rows = mutableListOf<LogRow>()
        var seq = 1_000L
        repeat(count) { index ->
            if (index == 6) rows += LogRow.Marker(seq++, LogMarker.PodAdded, null, c.pod, Fixtures.Now, null)
            if (index == 17) rows += LogRow.Marker(seq++, LogMarker.ContainerRestarted(3), b, null, Fixtures.Now, styles[b])
            val (source, text) = texts[index % texts.size]
            val time = Fixtures.Now + (index * 137).milliseconds
            rows += LogRow.Line(seq++, LogLine(source, time, text), styles[source])
        }
        return rows
    }

    fun lines(
        rows: List<LogRow> = rows(),
        sources: List<SourceItem> = sources(),
        filter: String = "",
        timestamps: Boolean = false,
        wrap: Boolean? = null,
        following: Boolean = true,
        newLines: Int = 0,
        notice: LogsNotice? = null,
        maxSources: Int = 12,
        selected: LogRow.Line? = null,
        sourcesOpen: Boolean = false,
    ) = LogsScreenState(
        cluster = "LAB",
        target = workload,
        timestamps = timestamps,
        wrap = wrap,
        filter = filter,
        following = following,
        phase = LogPhase.Following,
        sources = sources,
        rows = rows,
        shownLines = rows.count { it is LogRow.Line },
        newLines = newLines,
        maxSources = maxSources,
        selected = selected,
        sourcesOpen = sourcesOpen,
        notice = notice,
    )

    /** One container: no tags, the header names the container. */
    fun single(timestamps: Boolean = false): LogsScreenState {
        val source = LogSource("shop", pod.name, "orders")
        val only = listOf(SourceItem(source, SourceStyle("A1", 0), "orders", SourceCondition.STREAMING))
        val style = only.first().style
        val rows = rows(24).filterIsInstance<LogRow.Line>().mapIndexed { index, row ->
            // One line carries a control character, which the untrusted renderer shows as its code point.
            val line = if (index == 8) LogLine(source, null, BELL_LINE) else row.line.copy(source = source)
            LogRow.Line(row.key, line, style)
        }
        return LogsScreenState(
            cluster = "LAB",
            target = container,
            timestamps = timestamps,
            phase = LogPhase.Following,
            sources = only,
            rows = rows,
            shownLines = rows.size,
        )
    }

    private const val BELL_LINE = "level=info msg=\"listening\" addr=:8080 note=\"bell\u0007\""

    fun filtered(): LogsScreenState {
        val all = rows()
        val matching = all.filter { it is LogRow.Line && it.line.text.contains("orders", ignoreCase = true) }
        return lines(rows = matching, filter = "orders", timestamps = true).copy(shownLines = all.count { it is LogRow.Line })
    }

    fun paused(): LogsScreenState = lines(following = false, newLines = 12)

    fun overCap(): LogsScreenState {
        val pods = (0 until 15).map { index -> LogSource("shop", "orders-7d9c8-p${index.toString().padStart(2, '0')}", "orders") }
        val labels = SourceTags.labels(pods)
        val many = pods.mapIndexed { index, source ->
            val condition = if (index < 12) SourceCondition.STREAMING else SourceCondition.OVER_CAP
            SourceItem(source, SourceStyle(SourceTags.tag(index, 0), index), labels.getValue(source), condition)
        }
        val styles = many.associate { it.source to it.style }
        val rows = (0 until 40).map { index ->
            val source = many[index % 12].source
            LogRow.Line(2_000L + index, LogLine(source, Fixtures.Now, texts[index % texts.size].second), styles[source])
        }
        return lines(rows = rows, sources = many, notice = LogsNotice.CapReached)
    }

    fun sourcesSheet(): LogsScreenState = overCap().copy(sourcesOpen = true, notice = null)

    fun lineSheet(): LogsScreenState {
        val rows = rows()
        val json = rows.filterIsInstance<LogRow.Line>().first { it.line.text.startsWith("{") }
        return lines(rows = rows, selected = json)
    }

    fun stopped(): LogsScreenState {
        val denied = LogFailure.Forbidden(KubeFailure.Forbidden(LogFailure.LOG_ACCESS, "shop", Fixtures.ada))
        val sources = sources(b = SourceCondition.FAILED, failure = denied)
        return lines(rows = rows(sources = sources).filterNot { it is LogRow.Line && it.line.source == b }, sources = sources)
    }

    /** One source dropped its connection and reconnects on its own while the others stream. */
    fun reconnecting(): LogsScreenState = lines(sources = sources(a = SourceCondition.RECONNECTING))

    private fun empty(
        phase: LogPhase = LogPhase.Following,
        sources: List<SourceItem> = sources(),
        target: LogTarget = workload,
        previous: Boolean = false,
    ) =
        LogsScreenState(cluster = "LAB", target = target, previous = previous, phase = phase, sources = sources)

    fun loading(): LogsScreenState = empty(LogPhase.Resolving, sources = emptyList())

    fun noLines(): LogsScreenState = empty()

    fun noSources(): LogsScreenState = empty(sources = emptyList())

    /** Lines in the buffer, none of them matching the filter. */
    fun filteredEmpty(): LogsScreenState =
        lines(rows = emptyList(), filter = "no such text").copy(shownLines = rows().count { it is LogRow.Line })

    /** Every source ended without a line. */
    fun emptyLog(): LogsScreenState = empty(sources = sources().map { it.copy(condition = SourceCondition.COMPLETE) })

    /** The user hid every source. */
    fun allHidden(): LogsScreenState = empty(sources = sources().map { it.copy(condition = SourceCondition.HIDDEN) })

    private fun singleSource(condition: SourceCondition, failure: LogFailure?) =
        listOf(SourceItem(LogSource("shop", pod.name, "orders"), SourceStyle("A1", 0), "orders", condition, failure = failure))

    fun waiting(): LogsScreenState = empty(
        sources = singleSource(SourceCondition.WAITING, LogFailure.WaitingToStart("ContainerCreating")),
        target = container,
    )

    fun forbidden(subject: AccessSubject? = Fixtures.ada): LogsScreenState {
        val denied = LogFailure.Forbidden(KubeFailure.Forbidden(LogFailure.LOG_ACCESS, "shop", subject))
        return empty(sources = singleSource(SourceCondition.FAILED, denied), target = container)
    }

    fun noPrevious(): LogsScreenState = empty(
        sources = singleSource(SourceCondition.NO_PREVIOUS, LogFailure.NoPreviousContainer),
        target = container,
        previous = true,
    )

    /** The previous logs of a pod: one of its containers crashed, another one never did. */
    fun noPreviousBesideLines(): LogsScreenState {
        val sources = sources(b = SourceCondition.NO_PREVIOUS, failure = LogFailure.NoPreviousContainer)
            .map { if (it.source == b) it else it.copy(condition = SourceCondition.COMPLETE) }
        val rows = rows(sources = sources).filter { it is LogRow.Line && it.line.source != b }
        return lines(rows = rows, sources = sources).copy(previous = true)
    }

    /** Right after a crash: the follow still asks for the previous log on its own, or [retrying] false after its bound. */
    fun previousNotYet(retrying: Boolean = true): LogsScreenState = empty(
        sources = singleSource(if (retrying) SourceCondition.NOT_YET else SourceCondition.FAILED, LogFailure.PreviousNotAvailableYet),
        target = container,
        previous = true,
    )

    /** The runtime lost the current container, and the follow's few attempts are spent. */
    fun notRetrievable(): LogsScreenState =
        empty(sources = singleSource(SourceCondition.FAILED, LogFailure.NotRetrievable), target = container)

    fun connectionLost(): LogsScreenState = empty(LogPhase.Failed(LogFailure.ConnectionLost(KubeFailure.Timeout)), sources = emptyList())

    /** The cluster's OIDC login expired: the screen offers the login, since a retry would fail the same way. */
    fun loginRequired(): LogsScreenState = empty(
        sources = singleSource(SourceCondition.FAILED, LogFailure.Other(KubeFailure.LoginRequired(IdentityId("ada")))),
        target = container,
    )

    fun failed(): LogsScreenState = empty(
        LogPhase.Failed(LogFailure.Other(KubeFailure.Server(500, "etcdserver: request timed out"))),
        sources = emptyList(),
    )
}
