package io.github.johnnycube.pock8s.domain.usecase.prometheus

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DetectedService
import io.github.johnnycube.pock8s.domain.model.DetectionStatus
import io.github.johnnycube.pock8s.domain.model.FoundBy
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.NoAnswerReason
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.PrometheusAnswer
import io.github.johnnycube.pock8s.domain.model.PrometheusDecoding
import io.github.johnnycube.pock8s.domain.model.PrometheusDenial
import io.github.johnnycube.pock8s.domain.model.PrometheusDetection
import io.github.johnnycube.pock8s.domain.model.PrometheusEndpoint
import io.github.johnnycube.pock8s.domain.model.PrometheusLimits
import io.github.johnnycube.pock8s.domain.model.PrometheusMode
import io.github.johnnycube.pock8s.domain.model.PrometheusResultType
import io.github.johnnycube.pock8s.domain.model.PrometheusSetting
import io.github.johnnycube.pock8s.domain.model.ProxyProblem
import io.github.johnnycube.pock8s.domain.model.SessionRevisions
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.port.ClusterSettingsStore
import io.github.johnnycube.pock8s.domain.port.PrometheusDecoder
import io.github.johnnycube.pock8s.domain.rbac.AccessAnswer
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.usecase.identified
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/** The part of a setting that decides what is asked: a new one is a new detection, a warning put away is not. */
internal data class PrometheusChoice(val mode: PrometheusMode, val endpoint: PrometheusEndpoint?) {
    companion object {
        fun of(setting: PrometheusSetting): PrometheusChoice =
            PrometheusChoice(setting.mode, setting.endpoint.takeIf { setting.mode == PrometheusMode.CUSTOM })
    }
}

/**
 * Finds the Prometheus of a cluster and remembers the answer for the session, in memory only.
 *
 * - **Automatic** lists the Services of all namespaces by the labels of [PrometheusLimits.SELECTORS]. Where listing in all
 *   namespaces is denied it looks in the cluster's own namespace at most, and only when the permission cache says that it
 *   may; no other namespace is tried. Exactly one candidate is asked one probe that names nothing of the cluster
 *   ([PrometheusLimits.PROBE_QUERY]); several are never asked. A Service that does not select pods is no candidate: its
 *   author decides where it points.
 * - **Custom** lists nothing and probes the endpoint the user entered.
 * - **Off**, and a setting that cannot be read, sends nothing. The setting is read again before every request, and a change
 *   of it ends the detection that runs.
 *
 * One detection at a time per cluster; who comes later gets the same answer. An answer is kept until the session's
 * credentials change, a lock, a change of the setting or [look] with `again`; only a Prometheus that was found is kept for
 * that long. One that does not answer is probed again after [PrometheusLimits.RETRY_AFTER], and looked for again when its
 * Service or port is gone, at most every [PrometheusLimits.LOOK_AGAIN_AFTER]; an API server that could not be asked is asked
 * again after [PrometheusLimits.RETRY_AFTER]; nothing found, several, a denial and a 401 or 403 of a proxy in front of
 * Prometheus are kept for [PrometheusLimits.WARNING_KEPT_FOR]. Nothing here runs by a timer: only a screen
 * that shows charts, when it opens or reads again, or the button in the cluster's settings, asks.
 *
 * These times are the wall clock's ([Clock]) and not a monotonic source's: Android's stops in deep sleep, and ten minutes
 * would then be hours of a phone in a pocket. The price is a clock that is set. Set forward, or back beyond the time of an
 * answer, it asks once too early; set back by less, it keeps the answer longer by as much, which is less than the span.
 */
@Inject
@SingleIn(AppScope::class)
class PrometheusDetections(
    private val sessions: ClusterSessions,
    private val settings: ClusterSettingsStore,
    private val clusters: ClusterRepository,
    private val decoder: PrometheusDecoder,
    private val clock: Clock,
    scope: CoroutineScope,
) {
    /** [listedAt] is when the Services were listed last, null where they never were. */
    private data class Entry(
        val revision: Long,
        val choice: PrometheusChoice,
        val result: PrometheusDetection,
        val at: Instant,
        val listedAt: Instant?,
    )

    /** [charts] holds the revision of the session in which a cluster showed charts. */
    private data class Known(
        val entries: Map<ClusterId, Entry> = emptyMap(),
        val looking: Set<ClusterId> = emptySet(),
        val charts: Map<ClusterId, Long> = emptyMap(),
    )

    private val known = MutableStateFlow(Known())
    private val turns = HashMap<ClusterId, Mutex>()
    private val turnsLock = Mutex()

    init {
        scope.launch { sessions.revisions.collect(::prune) }
    }

    /** What is known of [cluster] for the setting it has now. Sends nothing. */
    fun status(cluster: ClusterId): Flow<DetectionStatus> = combine(
        known,
        settings.observe(cluster).map { PrometheusChoice.of(it.settings.prometheus) }.distinctUntilChanged(),
        sessions.revisions,
    ) { now, choice, revisions ->
        val entry = now.entries[cluster]?.takeIf { it.choice == choice && it.revision == revisions.of(cluster) }
        when {
            cluster in now.looking -> DetectionStatus.Looking
            entry != null -> DetectionStatus.Done(entry.result, afterCharts = now.charts[cluster] == entry.revision)
            else -> DetectionStatus.NotLooked
        }
    }.distinctUntilChanged()

    /**
     * The answer for [choice] on [session], from memory or by asking; [again] asks in any case. Null when the setting is no
     * longer [choice], also when it changed while this asked.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal suspend fun look(session: ClusterSession, choice: PrometheusChoice, again: Boolean = false): PrometheusDetection? {
        if (!choice.mode.reads) return null
        val cluster = session.clusterId
        return turnOf(cluster).withLock {
            val before = entry(cluster, choice)
            if (!again && before != null && !isDue(before)) return@withLock before.result
            settings.observe(cluster).map { PrometheusChoice.of(it.settings.prometheus) }.distinctUntilChanged()
                .transformLatest { emit(if (it == choice) ask(session, choice, before, again) else null) }
                .first()
        }
    }

    /** What a read of the charts told about the endpoint, so that the settings say the same as the charts. */
    internal fun record(cluster: ClusterId, choice: PrometheusChoice, result: PrometheusDetection) = known.update { now ->
        val entry = now.entries[cluster]?.takeIf { it.choice == choice } ?: return@update now
        now.copy(entries = now.entries + (cluster to entry.copy(result = result, at = clock.now())))
    }

    /** The charts of [cluster] were shown: a warning that follows in this session is news, whatever the user put away. */
    internal fun showedCharts(cluster: ClusterId) {
        val revision = sessions.revisions.value.of(cluster)
        known.update { if (it.charts[cluster] == revision) it else it.copy(charts = it.charts + (cluster to revision)) }
    }

    internal fun hadCharts(cluster: ClusterId): Boolean = known.value.charts[cluster] == sessions.revisions.value.of(cluster)

    /** Drops what is known of [cluster]: its setting changed. */
    internal fun forget(cluster: ClusterId) = known.update { it.copy(entries = it.entries - cluster, charts = it.charts - cluster) }

    private suspend fun ask(session: ClusterSession, choice: PrometheusChoice, before: Entry?, again: Boolean): PrometheusDetection? {
        val cluster = session.clusterId
        val revision = sessions.revisions.value.of(cluster)
        known.update { it.copy(looking = it.looking + cluster) }
        try {
            if (again) forgetDenial(session, before?.result)
            // The endpoint is known and only did not answer: the Services are not listed again for that.
            val silent = (before?.result as? PrometheusDetection.NoAnswer)?.takeIf { !again && !isGoneForLong(before) }
            var listedAt = before?.listedAt
            val result = withTimeoutOrNull(PrometheusLimits.DETECTION_TIMEOUT) {
                when {
                    choice.mode == PrometheusMode.CUSTOM -> custom(session, choice)
                    silent != null -> probe(session, choice, silent.endpoint, silent.how)
                    else -> {
                        listedAt = clock.now()
                        search(session, choice)
                    }
                }
            } ?: PrometheusDetection.Unknown(KubeFailure.Timeout)
            known.update { now ->
                if (sessions.revisions.value.of(cluster) != revision) return@update now
                now.copy(entries = now.entries + (cluster to Entry(revision, choice, result, clock.now(), listedAt)))
            }
            return result
        } catch (_: ChoiceChanged) {
            return null
        } finally {
            known.update { it.copy(looking = it.looking - cluster) }
        }
    }

    /** The user asks again because an admin may have granted the permission since: a kept denial must not answer for it. */
    private suspend fun forgetDenial(session: ClusterSession, before: PrometheusDetection?) {
        when (val denied = (before as? PrometheusDetection.NotAllowed)?.what) {
            null -> Unit
            is PrometheusDenial.ListServices -> session.accessCache.invalidate(null)
            is PrometheusDenial.Proxy -> session.accessCache.invalidate(denied.endpoint.namespace)
        }
    }

    private suspend fun custom(session: ClusterSession, choice: PrometheusChoice): PrometheusDetection {
        val endpoint = choice.endpoint?.takeIf { it.isValid } ?: return PrometheusDetection.NotSetUp
        return probe(session, choice, endpoint, FoundBy.CUSTOM)
    }

    private suspend fun search(session: ClusterSession, choice: PrometheusChoice): PrometheusDetection {
        val list = AccessQuery("list", "", SERVICES)
        val answer = session.accessCache.answer(null, list)
        val denied = if (answer is AccessAnswer.Denied) {
            KubeFailure.Forbidden(list, null, answer.missing.subject)
        } else {
            when (val found = candidates(session, choice, namespace = null)) {
                is Outcome.Success -> return decide(session, choice, found.value)
                is Outcome.Failure -> found.failure as? KubeFailure.Forbidden ?: return PrometheusDetection.Unknown(found.failure)
            }.also { session.accessCache.invalidate(null) }
        }
        val own = clusters.find(session.clusterId)?.defaultNamespace
        if (own != null && session.accessCache.answer(own, list) == AccessAnswer.Allowed) {
            val found = (candidates(session, choice, own) as? Outcome.Success)?.value.orEmpty()
            if (found.isNotEmpty()) return decide(session, choice, found)
        }
        return PrometheusDetection.NotAllowed(PrometheusDenial.ListServices(session.identified(denied)))
    }

    private suspend fun decide(
        session: ClusterSession,
        choice: PrometheusChoice,
        found: List<PrometheusDetection.Found>,
    ): PrometheusDetection = when (found.size) {
        0 -> PrometheusDetection.NotInstalled
        1 -> found.single().let { probe(session, choice, it.endpoint, it.how) }
        else -> PrometheusDetection.Ambiguous(
            found.take(PrometheusLimits.MAX_CANDIDATES),
            more = found.size > PrometheusLimits.MAX_CANDIDATES,
        )
    }

    /** The Services in [namespace], or in all, that are a Prometheus by their marks, by namespace and name. */
    private suspend fun candidates(
        session: ClusterSession,
        choice: PrometheusChoice,
        namespace: String?,
    ): Outcome<List<PrometheusDetection.Found>> {
        val found = LinkedHashMap<Pair<String, String>, PrometheusDetection.Found>()
        val services = HashMap<PrometheusEndpoint, DetectedService>()
        for (selector in PrometheusLimits.SELECTORS) {
            ensureChosen(session.clusterId, choice)
            when (val listed = session.prometheus.services(selector, namespace)) {
                is Outcome.Failure -> return listed
                is Outcome.Success -> for (service in listed.value) {
                    val key = service.namespace to service.name
                    if (key in found) continue
                    val candidate = candidateOf(service, selector) ?: continue
                    found[key] = candidate
                    services[candidate.endpoint] = service
                }
            }
        }
        // The operator's shared Service stands in front of the Prometheus that kube-prometheus-stack or kube-prometheus gives
        // a Service of its own, which is known by its selector: it asks for all the shared one asks for. A headless Service
        // stands in front of the same pods as its namesake. One Prometheus, one candidate. Any other install beside the
        // shared Service is another Prometheus.
        val own = found.values.filter {
            it.how == FoundBy.KUBE_PROMETHEUS_STACK || it.endpoint.service == PrometheusLimits.KUBE_PROMETHEUS_SERVICE
        }.mapNotNull { services[it.endpoint] }
        val single = found.values.filterNot { candidate ->
            val (inNamespace, name) = candidate.endpoint
            val service = services.getValue(candidate.endpoint)
            (candidate.how == FoundBy.PROMETHEUS_OPERATOR && own.any(service::covers)) ||
                (name.endsWith(HEADLESS) && (inNamespace to name.removeSuffix(HEADLESS)) in found)
        }
        return Outcome.Success(single.sortedWith(compareBy({ it.endpoint.namespace }, { it.endpoint.service })))
    }

    private suspend fun probe(
        session: ClusterSession,
        choice: PrometheusChoice,
        endpoint: PrometheusEndpoint,
        how: FoundBy,
    ): PrometheusDetection {
        val proxy = proxyQuery(endpoint)
        val access = session.accessCache.answer(endpoint.namespace, proxy)
        if (access is AccessAnswer.Denied) {
            return denied(session, endpoint, KubeFailure.Forbidden(proxy, endpoint.namespace, access.missing.subject))
        }
        ensureChosen(session.clusterId, choice)
        val why = when (val answer = session.prometheus.probe(endpoint, clock.now().epochSeconds)) {
            is PrometheusAnswer.Body -> if (isOne(answer)) return PrometheusDetection.Found(endpoint, how) else NoAnswerReason.NotPrometheus
            is PrometheusAnswer.Refused -> NoAnswerReason.NotPrometheus
            is PrometheusAnswer.NotReached -> NoAnswerReason.Proxy(answer.problem)
            is PrometheusAnswer.Rejected -> NoAnswerReason.Rejected(answer.code)
            is PrometheusAnswer.Failed -> {
                val failure = answer.failure as? KubeFailure.Forbidden ?: return PrometheusDetection.Unknown(answer.failure)
                session.accessCache.invalidate(endpoint.namespace)
                return denied(session, endpoint, failure)
            }
        }
        return PrometheusDetection.NoAnswer(endpoint, how, why)
    }

    /** One series with one sample of 1, as `vector(1)` is answered; an empty answer or another value is no Prometheus. */
    private fun isOne(answer: PrometheusAnswer.Body): Boolean {
        val decoded = decoder.decode(answer.payload, PrometheusResultType.VECTOR) as? PrometheusDecoding.Decoded
        return decoded?.series?.singleOrNull()?.singleOrNull()?.value == 1.0
    }

    /** Read again before each request: the user may have turned the charts off since the last one. */
    private suspend fun ensureChosen(cluster: ClusterId, choice: PrometheusChoice) {
        if (PrometheusChoice.of(settings.observe(cluster).first().settings.prometheus) != choice) throw ChoiceChanged()
    }

    private fun entry(cluster: ClusterId, choice: PrometheusChoice): Entry? {
        val revision = sessions.revisions.value.of(cluster)
        return known.value.entries[cluster]?.takeIf { it.choice == choice && it.revision == revision }
    }

    private fun isDue(entry: Entry): Boolean = when (entry.result) {
        is PrometheusDetection.NoAnswer -> {
            val refused = (entry.result.why as? NoAnswerReason.Rejected)?.refusesSignIn == true
            isGoneForLong(entry) || hasPassed(entry.at, if (refused) PrometheusLimits.WARNING_KEPT_FOR else PrometheusLimits.RETRY_AFTER)
        }
        is PrometheusDetection.Unknown -> hasPassed(entry.at, PrometheusLimits.RETRY_AFTER)
        PrometheusDetection.NotInstalled, is PrometheusDetection.NotAllowed, is PrometheusDetection.Ambiguous ->
            hasPassed(entry.at, PrometheusLimits.WARNING_KEPT_FOR)
        is PrometheusDetection.Found, PrometheusDetection.NotSetUp -> false
    }

    /** The Service or its port is gone, as after a reinstall under another name, and the last look is long enough ago. */
    private fun isGoneForLong(entry: Entry): Boolean {
        val why = (entry.result as? PrometheusDetection.NoAnswer)?.why as? NoAnswerReason.Proxy ?: return false
        val gone = why.problem == ProxyProblem.SERVICE_NOT_FOUND || why.problem == ProxyProblem.PORT_NOT_FOUND
        return gone && entry.listedAt != null && hasPassed(entry.listedAt, PrometheusLimits.LOOK_AGAIN_AFTER)
    }

    /** Also true for a clock that was set back, so that nothing waits for it. */
    private fun hasPassed(since: Instant, span: Duration): Boolean = (clock.now() - since).let { it >= span || it.isNegative() }

    private suspend fun turnOf(cluster: ClusterId): Mutex = turnsLock.withLock { turns.getOrPut(cluster) { Mutex() } }

    private fun prune(revisions: SessionRevisions) = known.update { now ->
        now.copy(
            entries = now.entries.filter { (cluster, entry) -> entry.revision == revisions.of(cluster) },
            charts = now.charts.filter { (cluster, revision) -> revision == revisions.of(cluster) },
        )
    }

    /** How many answers are kept, for the tests: what a lock drops is gone from memory, not only hidden. */
    internal val size: Int get() = known.value.entries.size

    private class ChoiceChanged : Exception()

    companion object {
        private const val SERVICES = "services"
        private const val HEADLESS = "-headless"

        /** The permission a read needs: `get` on `services/proxy` of the Service and port, as the path names them. */
        fun proxyQuery(endpoint: PrometheusEndpoint): AccessQuery =
            AccessQuery("get", "", SERVICES, "proxy", name = endpoint.proxyName)

        private suspend fun denied(session: ClusterSession, endpoint: PrometheusEndpoint, failure: KubeFailure.Forbidden) =
            PrometheusDetection.NotAllowed(PrometheusDenial.Proxy(endpoint, session.identified(failure)))

        /**
         * What Automatic would read of [service], found by [selector]: the first port named as in
         * [PrometheusLimits.PORT_NAMES], else one of the numbers of its kind, else the Service's only port. Null for a
         * Service with none of these, with a name the proxy refuses, or that selects no pods.
         */
        internal fun candidateOf(service: DetectedService, selector: String): PrometheusDetection.Found? {
            if (!service.selectsPods) return null
            val how = when (selector) {
                PrometheusLimits.STACK_SELECTOR -> FoundBy.KUBE_PROMETHEUS_STACK
                PrometheusLimits.GOVERNING_SELECTOR -> FoundBy.PROMETHEUS_OPERATOR
                else -> if (service.vmSingle) FoundBy.VM_SINGLE else FoundBy.PROMETHEUS_NAME
            }
            val numbers = if (how == FoundBy.VM_SINGLE) PrometheusLimits.VM_SINGLE_PORTS else PrometheusLimits.PROMETHEUS_PORTS
            val port = PrometheusLimits.PORT_NAMES.firstOrNull { name -> service.ports.any { it.name == name } }
                ?: numbers.firstOrNull { number -> service.ports.any { it.port == number } }?.toString()
                ?: service.ports.singleOrNull()?.let { it.name ?: it.port.toString() }
                ?: return null
            val endpoint = PrometheusEndpoint(service.namespace, service.name, port)
            return if (endpoint.isValid) PrometheusDetection.Found(endpoint, how) else null
        }
    }
}
