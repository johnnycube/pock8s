package io.github.johnnycube.pock8s.domain.guard

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.johnnycube.pock8s.domain.model.ClusterId
import io.github.johnnycube.pock8s.domain.model.Endpoint
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.ManifestDocument
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.RevealFactory
import io.github.johnnycube.pock8s.domain.model.RevealPaths
import io.github.johnnycube.pock8s.domain.model.RevealedValue
import io.github.johnnycube.pock8s.domain.model.SealedValues
import io.github.johnnycube.pock8s.domain.port.ClusterRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The one authority that lets a screen show a Secret's values (backlog M4-12; M4-8
 * design 6.3). Admins with the cluster's credentials may read the values; the reveal only proves that the person holding
 * the phone is its owner, right now.
 *
 * It is the only maker of a [RevealGrant]: [open] redeems a proof of the platform's prompt for exactly
 * [ReauthPurpose.RevealSecretValues] of that cluster, Secret and uid, through the write window's own verifier (fresh,
 * once, within 30 seconds, and not across a trip to the background, which revokes it; never the app's unlock, an open
 * write window or an earlier reveal), and issues a grant in the window's lock epoch. The grant ends at the first of:
 * [duration] after the prompt passed (the proof's age counts, on the clock that counts deep sleep), the app locking or
 * going to the background (the epoch moves, as for the write window and the receipt), and [RevealGrant.end]
 * (Hide, or leaving the screen). The same on production and lab: a reveal is a read and needs no write window and no
 * typed name.
 *
 * It does not wait for a screen to end a reveal: for every grant it issues, a watcher on [scope] wipes the values read
 * under it the moment the epoch moves or the two minutes run out (checked at least every [END_CHECK]).
 *
 * It holds the one [RevealFactory] whose values the gateway accepts ([owns]); only the reveal's use case gets it, so no
 * value reaches a screen without the security log's line.
 *
 * The app has one, built by its graph; the gateway reads a value only on a grant this one issued ([RevealGrant.grantedBy]).
 * A second one, which only a test builds ([forTests]), issues grants the gateway refuses. The private constructor is
 * defence in depth, as for [WriteWindow].
 */
@SingleIn(AppScope::class)
@Inject
class SecretReveals private constructor(
    /** The app's one window: its verifier redeems the proofs and its lock epoch ends every reveal. */
    private val window: WriteWindow,
    /** Where the confirmed server of the cluster is read from when a grant is issued. */
    private val clusters: ClusterRepository,
    /** The graph's: elapsed realtime, which counts deep sleep. */
    private val timeSource: TimeSource.WithComparableMarks,
    /** Where the watchers that end reveals without a caller run: the app's scope. */
    private val scope: CoroutineScope,
    val duration: Duration = DEFAULT_DURATION,
) {
    private val factory = RevealFactory.create()

    /** The factory the reveal's use case hands the gateway; the only one whose values the gateway returns. */
    internal val valueFactory: RevealFactory get() = factory

    /**
     * A grant to show the values of [ref] (by [uid]) on [cluster], for a [proof] of the prompt for exactly that. Call it
     * right after the prompt returned: if the app locks or goes to the background in between, nothing opens.
     */
    internal suspend fun open(cluster: ClusterId, ref: ObjectRef, uid: String, proof: ReauthProof): RevealOpening {
        // Only a Secret is revealed: the purpose names one, and the gateway reads nothing else. A uid of a manifest's
        // sealed values opens only through [openSealed].
        if (ref.kind != GroupKind.SECRET || ref.namespace.isNullOrEmpty() || ref.name.isEmpty() || uid.isEmpty() ||
            uid.startsWith(SEALED_UID)
        ) {
            return RevealOpening.NotASecret
        }
        return opened(cluster, ref, uid, proof, sealed = null, numbers = emptyMap())
    }

    /**
     * A grant to show the sealed values of [document], a `v1` Secret of a manifest read on its cluster (M4-8 design 6.3,
     * step A6), for a [proof] of the prompt for exactly that Secret and this import: the purpose's uid is
     * [SEALED_UID] and the seal's nonce, which no object on a cluster has. The values come from the seal, never from
     * the cluster; the gateway reads nothing under such a grant ([RevealGrant.ofManifest]). The same ends as a Secret's
     * reveal, and the lock that drops the seal.
     */
    internal suspend fun openSealed(document: ManifestDocument, proof: ReauthProof): RevealOpening {
        val cluster = document.cluster ?: return RevealOpening.NotASecret
        val ref = document.target ?: return RevealOpening.NotASecret
        val sealed = document.sealed ?: return RevealOpening.NotASecret
        val numbers = document.sealedValues.filter { RevealPaths.encodingAt(ref.kind, it.path) != null }.associate { it.path to it.number }
        if (ref.kind != GroupKind.SECRET || document.apiVersion != "v1" || ref.namespace.isNullOrEmpty() || ref.name.isEmpty() ||
            numbers.isEmpty()
        ) {
            return RevealOpening.NotASecret
        }
        if (!sealed.holds()) return RevealOpening.Interrupted
        return opened(cluster, ref, sealedUid(sealed), proof, sealed, numbers)
    }

    private suspend fun opened(
        cluster: ClusterId,
        ref: ObjectRef,
        uid: String,
        proof: ReauthProof,
        sealed: SealedValues?,
        numbers: Map<ObjectPath, Int>,
    ): RevealOpening {
        val epoch = window.lockEpoch
        // The two minutes count from the prompt: the proof's age, read before it is spent, moves the end forward.
        val age = window.proofAge(proof) ?: return RevealOpening.ProofRejected
        val endsAt = timeSource.markNow() - age + duration
        if (!window.redeems(proof, ReauthPurpose.RevealSecretValues(cluster, ref, uid))) return RevealOpening.ProofRejected
        val config = clusters.find(cluster) ?: return RevealOpening.UnknownCluster
        val grant = with(RevealGrant) { issueGrant(cluster, ref, uid, ConfirmedServer.of(config.endpoint), epoch, endsAt, sealed, numbers) }
        // One check, after the grant exists: a lock or a trip to the background at any point since the epoch was read
        // (the redeem, the lookup) ends it, and a grant cannot hold after it.
        if (window.lockEpoch != epoch) {
            grant.end()
            return RevealOpening.Interrupted
        }
        if (!grant.holds()) {
            grant.end()
            return RevealOpening.ProofRejected
        }
        scope.launch { grant.awaitEnd() }
        return RevealOpening.Opened(grant)
    }

    /** Whether [factory] is this authority's own: the gateway returns values of no other (review of R1, L5). */
    fun owns(factory: RevealFactory): Boolean = factory === this.factory

    /** This authority's factory, for a test's gateway: values it makes are the ones a port of this authority accepts. */
    @SecondWriteAuthority
    fun factoryForTests(): RevealFactory = factory

    /** Whether grants count their two minutes on [timeSource]; for the app's graph test. */
    fun countsOn(timeSource: TimeSource): Boolean = this.timeSource === timeSource

    /**
     * Whether the watchers that end reveals without a caller run on [scope]; for the app's graph test, which checks that it
     * is the app's scope, alive as long as the process (review of R1, N3).
     */
    fun watchesOn(scope: CoroutineScope): Boolean = this.scope === scope

    /** Whether the app has neither locked nor gone to the background since [epoch]. */
    internal fun epochHolds(epoch: Long): Boolean = window.lockEpoch == epoch

    internal suspend fun awaitEpochMoved(epoch: Long) {
        window.lockEpochs.first { it != epoch }
    }

    /** Whether this authority redeems proofs and follows the lock of [window]; for the app's graph test. */
    fun checksWindow(window: WriteWindow): Boolean = this.window === window

    override fun toString(): String = "SecretReveals"

    companion object {
        /** The beginning of the purpose's uid for a manifest's sealed values: no object's uid on a cluster has it. */
        const val SEALED_UID: String = "sealed:"

        /** The uid a reveal of [sealed]'s values is asked and granted for. */
        fun sealedUid(sealed: SealedValues): String = SEALED_UID + sealed.nonce

        /** How long one verification shows one Secret's values. */
        val DEFAULT_DURATION: Duration = 2.minutes

        /** How soon a reveal that ran out is noticed by [RevealGrant.awaitEnd]; Hide, a lock and the background at once. */
        internal val END_CHECK: Duration = 1.seconds

        /**
         * A reveal authority of its own, for `domain-testing`'s `TestWriteAuthority` only. Its watchers run on [scope]; with
         * none, no watcher runs, and values are wiped when a caller asks or ends the grant.
         */
        @SecondWriteAuthority
        fun forTests(
            window: WriteWindow,
            clusters: ClusterRepository,
            timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
            duration: Duration = DEFAULT_DURATION,
            scope: CoroutineScope? = null,
        ): SecretReveals = SecretReveals(window, clusters, timeSource, scope ?: CoroutineScope(Job().apply { cancel() }), duration)
    }
}

/** What opening a reveal gave. */
sealed interface RevealOpening {
    class Opened(val grant: RevealGrant) : RevealOpening {
        override fun toString(): String = "Opened($grant)"
    }

    /** The proof was forged, used, stale, or for another cluster, Secret or uid. Prompt again. */
    data object ProofRejected : RevealOpening

    /** The app locked or went to the background while the proof was checked. Nothing is shown. */
    data object Interrupted : RevealOpening

    /** Only a Secret's values are revealed, by namespace, name and uid. */
    data object NotASecret : RevealOpening

    /** The cluster is no longer registered. */
    data object UnknownCluster : RevealOpening
}

/** Why a reveal ended ([RevealGrant.awaitEnd]). */
enum class RevealEnd {
    /** Hide, or the screen was left ([RevealGrant.end]). */
    HIDDEN,

    /** The app locked or went to the background. */
    LOCKED_OR_BACKGROUND,

    /** The two minutes ran out. */
    TIMED_OUT,
}

/**
 * Leave to show the values of one Secret on one cluster for a short while: what the gateway's `SecretValuePort` asks
 * for before it reads a value, and the only way to one (M4-12).
 *
 * Only [SecretReveals] makes one, after a fresh proof for exactly this cluster, Secret and uid. The gateway reads a value
 * only when the graph's authority issued it ([grantedBy]), it [holds], it [binds] the session's cluster and object, it
 * [reaches] the session's server, and the object it reads still has [uid]. Every value read under it
 * ([RevealedValue]) shows nothing once it stops holding, and is wiped when it ends.
 *
 * Not a data class: no `copy` makes one for another object or cluster, and no destructuring. The constructor is private
 * and the factory internal, as for [WriteTicket].
 */
class RevealGrant private constructor(
    val cluster: ClusterId,
    /** The Secret, by namespace and name. */
    val ref: ObjectRef,
    /** The Secret's uid as the screen read it: another object under the same name shows nothing. */
    val uid: String,
    /** The cluster's server as its registration named it when the grant was issued. */
    private val server: ConfirmedServer,
    private val authority: SecretReveals,
    private val lockEpoch: Long,
    /** On the authority's clock, which counts deep sleep in the app. */
    private val endsAt: ComparableTimeMark,
    /** A manifest's sealed values this grant shows (M4-8 A6), or null for a Secret on the cluster. */
    internal val sealed: SealedValues? = null,
    /** The token of each value of [sealed] this grant shows, by where it stands in the Secret. */
    internal val sealedNumbers: Map<ObjectPath, Int> = emptyMap(),
) {
    /**
     * Whether the grant shows a manifest's sealed values (M4-8 A6), which come from the seal, never from the cluster: the
     * gateway reads nothing under it.
     */
    val ofManifest: Boolean get() = sealed != null

    private val ended = MutableStateFlow(false)
    private val values = MutableStateFlow<List<RevealedValue>>(emptyList())

    /** What else was read under this grant and is wiped with its values: a Helm release's values (`RevealedHelmValues`). */
    private val wipers = MutableStateFlow<List<() -> Unit>>(emptyList())

    /** Serialises the one security-log line of this reveal (`RevealSecretValue`). */
    internal val recording: Mutex = Mutex()

    /** Whether the line of this reveal is in the security log; only under [recording]. */
    internal var recorded: Boolean = false

    /** Whether values may still be shown: not hidden, not timed out, and the app neither locked nor left since the grant. */
    fun holds(): Boolean = endReason() == null

    /** Why the reveal ended, or null while it [holds]. */
    fun endReason(): RevealEnd? = when {
        ended.value -> RevealEnd.HIDDEN
        !authority.epochHolds(lockEpoch) || sealed?.holds() == false -> RevealEnd.LOCKED_OR_BACKGROUND
        endsAt.hasPassedNow() -> RevealEnd.TIMED_OUT
        else -> null
    }

    /** What is left of the two minutes; zero once the reveal ended. */
    fun remaining(): Duration = if (holds()) (-endsAt.elapsedNow()).coerceAtLeast(Duration.ZERO) else Duration.ZERO

    /**
     * Ends the reveal: Hide, Hide all, or the screen was left. Every value read under it is wiped and shows nothing; showing
     * again needs a new verification. Always safe, also twice.
     */
    fun end() {
        ended.value = true
        wipeAll()
    }

    /**
     * Suspends while the reveal [holds] and says why it ended. Hide and the lock or the background end the wait at once; the
     * two minutes are noticed within a second. Every value read under the grant is wiped before it returns.
     */
    suspend fun awaitEnd(): RevealEnd {
        while (true) {
            endReason()?.let { reason ->
                wipeAll()
                return reason
            }
            val wait = minOf(remaining(), SecretReveals.END_CHECK).coerceAtLeast(MIN_WAIT)
            withTimeoutOrNull(wait) {
                merge(ended.filter { it }.map { }, flow { emit(authority.awaitEpochMoved(lockEpoch)) }).first()
            }
        }
    }

    /**
     * Whether [reveals] issued this grant, by identity: the gateway asks it of the authority the app's graph gave it. Named
     * apart from a write ticket's `issuedBy`, which the write channel's scan keeps to its adapters.
     */
    fun grantedBy(reveals: SecretReveals): Boolean = authority === reveals

    /**
     * Whether a session built for [endpoint] goes to the server the registration named when the grant was issued, with
     * the same trust: address, TLS server name, and how TLS is verified (the system roots, the kubeconfig's CA bundle, no
     * verification, plain HTTP), compared as the write channel compares a ticket's server. A registration whose server or
     * trust changed since reads nothing under it. The CA pin of trust on first use is left out, as for a ticket. A server
     * address that does not parse reaches nothing, also when the session's does not parse either (review of R1, N4).
     */
    fun reaches(endpoint: Endpoint): Boolean = server.address != null && server == ConfirmedServer.of(endpoint)

    /** Whether the grant is for [ref] on [cluster]. */
    fun binds(cluster: ClusterId, ref: ObjectRef): Boolean = this.cluster == cluster && this.ref == ref

    /** Keeps [value], read under this grant, to wipe it when the grant ends; wipes it at once when it has ended. */
    internal fun hold(value: RevealedValue) {
        values.update { it + value }
        if (!holds()) wipeAll()
    }

    /** Keeps [wipe], the wipe of something read under this grant other than a [RevealedValue]; runs it at once when it has ended. */
    internal fun holdWipe(wipe: () -> Unit) {
        wipers.update { it + wipe }
        if (!holds()) wipeAll()
    }

    private fun wipeAll() {
        val held = values.value
        values.update { it - held.toSet() }
        held.forEach { it.wipe() }
        val others = wipers.value
        wipers.update { it - others.toSet() }
        others.forEach { it() }
    }

    override fun toString(): String = "RevealGrant(${ref.label} in ${ref.namespace} on ${cluster.value})"

    internal companion object {
        /** Shortest wait of [awaitEnd]'s loop, so a value right at its end does not spin. */
        private val MIN_WAIT: Duration = 10.milliseconds

        /** A grant issued by the receiver, the authority that makes it: the issuer is no parameter a caller could fill in. */
        fun SecretReveals.issueGrant(
            cluster: ClusterId,
            ref: ObjectRef,
            uid: String,
            server: ConfirmedServer,
            lockEpoch: Long,
            endsAt: ComparableTimeMark,
            sealed: SealedValues? = null,
            sealedNumbers: Map<ObjectPath, Int> = emptyMap(),
        ): RevealGrant = RevealGrant(cluster, ref, uid, server, authority = this, lockEpoch, endsAt, sealed, sealedNumbers)
    }
}
