package io.github.johnnycube.pock8s.domain.usecase.descriptor

import dev.zacsweers.metro.Inject
import io.github.johnnycube.pock8s.domain.descriptor.ComfortReading
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorOrigin
import io.github.johnnycube.pock8s.domain.descriptor.DescriptorRuntime
import io.github.johnnycube.pock8s.domain.descriptor.KindComfort
import io.github.johnnycube.pock8s.domain.descriptor.RelationReading
import io.github.johnnycube.pock8s.domain.descriptor.RelationRef
import io.github.johnnycube.pock8s.domain.descriptor.SectionReading
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.DescribedRelation
import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.NotLookedUp
import io.github.johnnycube.pock8s.domain.model.ObjectDetail
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.RelationLimits
import io.github.johnnycube.pock8s.domain.model.RelationState
import io.github.johnnycube.pock8s.domain.model.RelationTarget
import io.github.johnnycube.pock8s.domain.port.ClusterSession
import io.github.johnnycube.pock8s.domain.port.ClusterSessions
import io.github.johnnycube.pock8s.domain.rbac.ActionPermissions
import io.github.johnnycube.pock8s.domain.rbac.CallPermission
import io.github.johnnycube.pock8s.domain.rbac.MissingPermission
import io.github.johnnycube.pock8s.domain.status.HealthState
import io.github.johnnycube.pock8s.domain.usecase.flowIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What a descriptor adds to one object's detail (0.5 design, section 4). [comfort] says which descriptor is at work, or
 * why none is: a broken or mismatched one leaves the generic detail, and the screen shows the banner. [sections] and
 * [relations] are empty unless it is applied. Section values, relation names and a not-allowed kind are untrusted text.
 */
data class DescribedObject(
    val comfort: KindComfort = KindComfort.None,
    val sections: List<SectionReading> = emptyList(),
    val relations: List<DescribedRelation> = emptyList(),
    /** The descriptor could not read the object (past its node budget, or it failed): its values are not shown. */
    val unread: Boolean = false,
    /**
     * A built-in pack's actions whose `when` holds on the object now, in the pack's order, each with the permission its
     * one call needs (0.5 step A4b); empty for an imported descriptor, whose actions never run, and for an unread object.
     */
    val actions: List<DescribedAction> = emptyList(),
    /** The pack the [actions] come from, as the app names it (`flux pack`); null without actions. */
    val pack: String? = null,
    /** The state a rule of the descriptor gave, as the list's row shows it (`HealthVerdict.judgedBy`); null when none did. */
    val health: HealthState? = null,
)

/**
 * A pack's action as the detail may offer it: [id] and [label] are the pack's, reviewed data of the APK. [permission] is
 * what its call needs on this object ([ActionPermissions.declared]); the detail offers the action only once it is allowed.
 */
data class DescribedAction(val id: String, val label: String, val permission: CallPermission)

/**
 * A detail's descriptor (backlog M6-2): the object read by [DescriptorRuntime.readObject] as it changes, and its
 * relations looked up by name through [io.github.johnnycube.pock8s.domain.port.ResourcePort.lookup], metadata only.
 *
 * The caps hold here, whatever the descriptor and the object say ([RelationPlan]): 16 relations, 50 targets shown, 8
 * reads per object; a target past the reads is [RelationState.Cut], one past the targets counted, not shown. A target
 * is looked up in the scope its kind has on the cluster (discovery): without a namespace for a cluster-scoped kind, and
 * not at all for a namespaced kind named without one.
 *
 * No bursts: a lookup runs again only when the set of targets changes (not on an update of the object, nor when only a
 * relation's count does), and at most once per three seconds; a set that changed meanwhile is looked up after it, only the
 * latest. Two answers are asked for again (review M23), they alone, after 5 seconds and then less and less often, at most
 * once a minute, and what they said stays shown until another answer comes: a lookup that failed for a reason that passes
 * ([mayPass]), and a target that was not there. The missing one waits for the object to change, as it does when its
 * controller made the target, or for the minute to pass, since anyone else may have made it. After such a quiet minute the
 * next change is asked for within seconds again.
 * The gateway keeps its answers for a short while per session, so a detail opened again reads nothing at once.
 * The readings are worked out where the flow is collected: the detail collects it on its computation dispatcher.
 */
@Inject
class ObserveDescribedObject(
    private val sessions: ClusterSessions,
    private val runtime: DescriptorRuntime,
) {
    private data class Setup(val comfort: KindComfort, val version: String?, val catalog: KindCatalog?)

    /** An object as the descriptor read it. Without its revision, so that an update which changes nothing here is none. */
    private data class Read(val ref: ObjectRef, val reading: ComfortReading, val plan: RelationPlan)

    /** What to look up, and the object's [revision] it was read from: the two always come together. */
    private data class Asks(val targets: Set<ObjectRef>, val revision: String?)

    /** The answers so far for the targets of [asked]; a target of the plan without one is still looked up. */
    private data class Answered(val asked: Set<ObjectRef>, val answers: Map<ObjectRef, LookupAnswer>)

    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(cluster: ClusterId, kind: GroupKind, details: Flow<ObjectDetail?>): Flow<DescribedObject> =
        sessions.flowIn(cluster, { DescribedObject() }) { session ->
            combine(session.discovery.catalog(), runtime.catalog) { discovery, catalog ->
                val kinds = (discovery as? DiscoveryState.Ready)?.catalog
                val type = kinds?.find(kind)
                if (type == null) {
                    Setup(KindComfort.None, null, kinds)
                } else {
                    Setup(catalog.comfortFor(type.groupKind, type.gvk.version), type.gvk.version, kinds)
                }
            }.distinctUntilChanged().flatMapLatest { setup -> described(session, kind, setup, details) }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun described(session: ClusterSession, kind: GroupKind, setup: Setup, details: Flow<ObjectDetail?>): Flow<DescribedObject> {
        val version = setup.version
        if (setup.comfort !is KindComfort.Applied || version == null) return flowOf(DescribedObject(setup.comfort))
        return channelFlow {
            val reads = details.filterNotNull()
                .map { detail ->
                    val reading = runtime.readObject(kind, version, detail.content)
                    Read(detail.ref, reading, RelationPlan.of(reading.relations, setup.catalog)) to detail.resourceVersion
                }
                .shareIn(this, SharingStarted.Eagerly, replay = 1)
            val asks = reads.map { (read, revision) -> Asks(read.plan.lookups.toSet(), revision) }.stateIn(this)
            combine(reads.map { (read, _) -> read }.distinctUntilChanged(), answers(session, asks)) { read, done ->
                described(setup, read.ref, read.reading, read.plan.relations(done.answers))
            }.collect { send(it) }
        }
    }

    /**
     * The answers for the latest set of targets, in rounds. What is known of the targets that stay is shown while the new
     * ones are looked up; a failure or a missing target is kept and shown until the same target answers otherwise.
     */
    private fun answers(session: ClusterSession, asks: StateFlow<Asks>): Flow<Answered> = flow {
        var known: Map<ObjectRef, LookupAnswer> = emptyMap()
        var ask = asks.value
        var askedAt = ask.revision
        while (true) {
            val asked = ask.targets
            known = known.filterKeys { it in asked }
            emit(Answered(asked, known))
            if (asked.any { it !in known }) {
                askedAt = ask.revision
                known = identified(session, session.resources.lookup(asked.toList()))
                emit(Answered(asked, known))
                delay(LOOKUP_PAUSE)
            }
            var pause = FIRST_RETRY
            while (withTimeoutOrNull(pause) { asks.first { it.targets != asked } } == null) {
                val open = known.filterValues { it.mayChange() }.keys
                val now = asks.worthAsking(asked, askedAt, known, LONGEST_RETRY - pause)
                if (now.targets != asked) break
                // A quiet minute ends a busy time: the next change is asked for soon, not after the wait the last ones built up.
                val quiet = now.revision == askedAt && known.values.none { it is LookupAnswer.Failed && it.mayChange() }
                askedAt = now.revision
                known = known + identified(session, session.resources.lookup(open.toList()))
                emit(Answered(asked, known))
                delay(LOOKUP_PAUSE)
                pause = if (quiet) FIRST_RETRY else minOf(pause * 2, LONGEST_RETRY)
            }
            ask = asks.value
        }
    }.distinctUntilChanged()

    /**
     * Waits until there is something to ask: other targets than [asked], or one of [known] to ask for again. That is at
     * once for a failure that may pass; for a missing target when the object is no longer the one of [askedAt], and
     * after [atMost] without a change.
     */
    private suspend fun StateFlow<Asks>.worthAsking(
        asked: Set<ObjectRef>,
        askedAt: String?,
        known: Map<ObjectRef, LookupAnswer>,
        atMost: Duration,
    ): Asks {
        val failed = known.values.any { it is LookupAnswer.Failed && it.mayChange() }
        val missing = LookupAnswer.NotFound in known.values
        return withTimeoutOrNull(if (missing) atMost else Duration.INFINITE) {
            first { it.targets != asked || failed || (missing && it.revision != askedAt) }
        } ?: value
    }

    /**
     * A forbidden lookup with whom it was refused to, asked of the session once: the gateway's 403 does not know, and the
     * command the detail offers to copy must answer for the user, not for the admin who pastes it.
     */
    private suspend fun identified(session: ClusterSession, answers: Map<ObjectRef, LookupAnswer>): Map<ObjectRef, LookupAnswer> {
        if (answers.values.none { it is LookupAnswer.Forbidden && it.failure.subject == null }) return answers
        val subject = session.access.subject() ?: return answers
        return answers.mapValues { (_, answer) ->
            if (answer is LookupAnswer.Forbidden && answer.failure.subject == null) {
                LookupAnswer.Forbidden(answer.failure.copy(subject = subject))
            } else {
                answer
            }
        }
    }

    private fun described(setup: Setup, ref: ObjectRef, reading: ComfortReading, relations: List<DescribedRelation>) =
        if (reading.overBudget) {
            DescribedObject(setup.comfort, unread = true)
        } else {
            val actions = offered(setup, ref, reading)
            DescribedObject(
                setup.comfort,
                reading.sections,
                relations,
                actions = actions,
                pack = (setup.comfort as? KindComfort.Applied)?.entry?.source?.takeIf { actions.isNotEmpty() },
                health = reading.health,
            )
        }

    /**
     * The built-in actions the reading offers on [ref] now, each with its permission. An imported descriptor's actions
     * are none: they are view-only, whatever the runtime said. One whose target the cluster does not serve is left out.
     */
    private fun offered(setup: Setup, ref: ObjectRef, reading: ComfortReading): List<DescribedAction> {
        val entry = (setup.comfort as? KindComfort.Applied)?.entry ?: return emptyList()
        val kinds = setup.catalog ?: return emptyList()
        if (entry.origin != DescriptorOrigin.BUILT_IN) return emptyList()
        return entry.actions.filter { it.id in reading.actionIds }.mapNotNull { action ->
            ActionPermissions.declared(action.call, ref, kinds)?.let { DescribedAction(action.id, action.label, it) }
        }
    }
}

/**
 * The relations of one reading within the caps (0.5 design, section 4). Targets are taken in the object's order until
 * [RelationLimits.MAX_TARGETS]; those past it are counted in the relation's total, not shown. Each kind and namespace is
 * one read; the first [RelationLimits.MAX_READS] of them are looked up, the targets of any other are [RelationState.Cut].
 * A target named twice is one lookup. A not-allowed or unreadable entry costs no read and is shown as it is.
 */
internal class RelationPlan private constructor(private val rows: List<PlannedRelation>, val lookups: List<ObjectRef>) {
    private data class PlannedRelation(val name: String, val targets: List<Pair<ObjectRef?, RelationState?>>, val total: Int)

    /** The rows with [answers] in place; a target without an answer yet is [RelationState.Resolving]. */
    fun relations(answers: Map<ObjectRef, LookupAnswer>): List<DescribedRelation> = rows.map { row ->
        DescribedRelation(
            row.name,
            row.targets.map { (ref, fixed) ->
                RelationTarget(ref, fixed ?: ref?.let { answers[it] }?.let(::stateOf) ?: RelationState.Resolving)
            },
            row.total,
        )
    }

    override fun equals(other: Any?): Boolean = other is RelationPlan && other.rows == rows

    override fun hashCode(): Int = rows.hashCode()

    companion object {
        fun of(readings: List<RelationReading>, kinds: KindCatalog? = null): RelationPlan {
            var shown = 0
            val reads = LinkedHashSet<Pair<GroupKind, String?>>()
            val lookups = LinkedHashSet<ObjectRef>()
            val rows = readings.take(RelationLimits.MAX_RELATIONS).map { reading ->
                val room = (RelationLimits.MAX_TARGETS - shown).coerceAtLeast(0)
                val taken = reading.refs.take(room)
                shown += taken.size
                val targets = taken.map { ref ->
                    when (ref) {
                        is RelationRef.NotAllowed -> null to RelationState.NotAllowed(ref.kind)
                        RelationRef.Unreadable -> null to RelationState.Unreadable
                        is RelationRef.Target -> {
                            // The kind's scope on this cluster; a kind it does not serve is asked as named, and is not there.
                            val namespaced = kinds?.find(ref.kind)?.namespaced
                            val target = ObjectRef(ref.kind, ref.namespace.takeIf { namespaced != false }, ref.name)
                            val read = target.kind to target.namespace
                            if (namespaced == true && target.namespace == null) {
                                null to RelationState.Unreadable
                            } else if (read in reads || reads.size < RelationLimits.MAX_READS) {
                                reads += read
                                lookups += target
                                target to null
                            } else {
                                target to RelationState.Cut(NotLookedUp.READS)
                            }
                        }
                    }
                }
                PlannedRelation(reading.name, targets, maxOf(reading.total, reading.refs.size))
            }
            return RelationPlan(rows, lookups.toList())
        }

        private fun stateOf(answer: LookupAnswer): RelationState = when (answer) {
            LookupAnswer.Found -> RelationState.Found
            LookupAnswer.NotFound -> RelationState.Missing
            is LookupAnswer.Forbidden ->
                RelationState.Forbidden(MissingPermission(answer.failure.query, answer.failure.namespace, answer.failure.subject))
            is LookupAnswer.Failed -> RelationState.Unreachable(answer.failure)
            is LookupAnswer.NotLooked -> RelationState.Cut(answer.why)
            LookupAnswer.Unreadable -> RelationState.Unreadable
        }
    }
}

/** Whether the target is worth asking for again: not there yet, or a failure that passes. */
private fun LookupAnswer.mayChange(): Boolean = this == LookupAnswer.NotFound || (this is LookupAnswer.Failed && failure.mayPass())

/** Whether the same question may get an answer a little later: the connection, a busy or a broken server, a renewed sign-in. */
private fun KubeFailure.mayPass(): Boolean = when (this) {
    is KubeFailure.Unreachable, KubeFailure.Timeout, is KubeFailure.TooManyRequests, KubeFailure.SignInRenewed -> true
    is KubeFailure.Server -> code >= SERVER_ERROR
    else -> false
}

private const val SERVER_ERROR = 500

/** The least time between two lookups of one detail: the reads of its relations come in rounds, never in bursts. */
private val LOOKUP_PAUSE: Duration = 3.seconds

/** How long a lookup waits to be asked again: at first, on top of [LOOKUP_PAUSE], and at most. */
private val FIRST_RETRY: Duration = 5.seconds
private val LONGEST_RETRY: Duration = 60.seconds
