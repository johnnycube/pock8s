package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.informer.InformerOptions
import io.github.johnnycube.kubekmp.client.informer.informer
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.pock8s.domain.model.EventType
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KubeEvent
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.port.EventPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Events from `core/v1`, which every server serves and which carries the counts and timestamps kubectl shows. The
 * `events.k8s.io` API holds the same objects; reading one of the two is enough.
 *
 * Events of one object are narrowed by field selector on the server and filtered again here, because the kind's group
 * is not selectable and a selector the server ignores must not show another object's events.
 */
internal class KubeEventPort(
    private val holder: ClientHolder,
    private val clock: Clock,
    private val auth: AuthContext,
    scope: CoroutineScope,
    private val informerOptions: InformerOptions = InformerOptions(),
) : EventPort {
    private data class Key(val scope: NamespaceScope, val involved: ObjectRef?)

    private val shared = SharedFlows<Key, EventsState>(scope)

    override fun watch(scope: NamespaceScope, involved: ObjectRef?): Flow<EventsState> =
        shared.get(Key(scope, involved), stale = ::isStale) { states(scope, involved) }

    /** [Phases.isStale] for events; a lost connection without an event to keep counts as one without data. */
    private fun isStale(state: EventsState): Boolean =
        state is EventsState.Failed || (state is EventsState.Unreachable && state.stale.isEmpty())

    private fun states(scope: NamespaceScope, involved: ObjectRef?): Flow<EventsState> = flow {
        val namespace = involved?.namespace ?: (scope as? NamespaceScope.Named)?.name.takeIf { involved == null }
        val subject = RequestSubject("list", "", "events", namespace)
        val phases = try {
            val client = holder.get()
            val target = if (namespace != null) EVENTS.inNamespace(namespace) else EVENTS.allNamespaces()
            val selector = involved?.let { "involvedObject.kind=${it.kind.kind},involvedObject.name=${it.name}" }
            val options = informerOptions.selecting(fieldSelector = selector)
            Phases.of(client.informer(target, options).snapshots, clock, subject, auth, options)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Phases.failed(KubeFailures.of(error, subject, auth))
        }
        emitAll(
            phases.map { phase ->
                when (phase) {
                    is Phase.Syncing -> EventsState.Syncing
                    is Phase.Ready -> EventsState.Ready(events(phase.snapshot.items, involved))
                    is Phase.Unreachable -> {
                        val stale = phase.stale?.let { events(it.items, involved) }.orEmpty()
                        EventsState.Unreachable(stale, phase.since, phase.cause)
                    }
                    is Phase.Forbidden -> EventsState.Forbidden(phase.failure)
                    is Phase.Failed -> EventsState.Failed(phase.failure)
                }
            },
        )
    }

    companion object {
        private val EVENTS = ResourceRef(GroupVersionResource("", "v1", "events"), namespaced = true)

        /** Newest first; events of other objects than [involved] are dropped. */
        fun events(items: List<KubeObject>, involved: ObjectRef?): List<KubeEvent> = items
            .mapNotNull(::event)
            .filter { involved == null || it.involved == involved }
            .sortedWith(compareByDescending<KubeEvent, Instant?>(nullsFirst()) { it.lastSeen ?: it.firstSeen })

        fun event(obj: KubeObject): KubeEvent? {
            val kind = obj.string("involvedObject", "kind") ?: return null
            val name = obj.string("involvedObject", "name") ?: return null
            val apiVersion = obj.string("involvedObject", "apiVersion")?.takeIf { it.isNotEmpty() } ?: "v1"
            val eventTime = obj.string("eventTime")?.let(Objects::instant)
            val first = obj.string("firstTimestamp")?.let(Objects::instant) ?: eventTime
            val last = obj.string("lastTimestamp")?.let(Objects::instant)
                ?: obj.string("series", "lastObservedTime")?.let(Objects::instant)
                ?: eventTime ?: first
            return KubeEvent(
                key = obj.uid ?: "${obj.namespace.orEmpty()}/${obj.name.orEmpty()}",
                involved = ObjectRef(
                    GroupKind.fromApiVersion(apiVersion, kind),
                    obj.string("involvedObject", "namespace")?.takeIf { it.isNotEmpty() },
                    name,
                ),
                type = when (obj.string("type")) {
                    "Normal" -> EventType.NORMAL
                    "Warning" -> EventType.WARNING
                    else -> EventType.OTHER
                },
                reason = obj.string("reason").orEmpty(),
                message = obj.string("message").orEmpty(),
                count = (obj.long("count") ?: obj.long("series", "count") ?: 1L).toInt(),
                firstSeen = first,
                lastSeen = last,
                source = obj.string("source", "component")?.takeIf { it.isNotEmpty() }
                    ?: obj.string("reportingComponent")?.takeIf { it.isNotEmpty() },
            )
        }
    }
}
