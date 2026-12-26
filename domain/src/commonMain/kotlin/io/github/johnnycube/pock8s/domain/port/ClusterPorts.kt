package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.FieldLookup
import io.github.johnnycube.pock8s.domain.model.FieldPath
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HealthSample
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.LookupAnswer
import io.github.johnnycube.pock8s.domain.model.MaskingPolicy
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectPath
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.RolloutRevision
import io.github.johnnycube.pock8s.domain.model.Selectors
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

// Cluster-scoped ports. One instance per cluster session, bound in ClusterGraph (ClusterScope); none takes a
// ClusterId, because the session already is the cluster. Use cases reach them through `ClusterSession`.
//
// Flow contract for every port here: cold, never completes on its own, never throws except CancellationException.
// Every failure is a state of the flow's type, so a list can show "forbidden" or "unreachable" instead of an error.
// The adapter shares one upstream watch per distinct argument set within the session and stops it when the last
// collector leaves. None of these ports writes.
//
// The access review port of a session is `rbac.AccessReviewPort`, next to the cache and the guard rails that use it.
// Its calls are one-shot and throw on failure; `AccessCache` and `ObserveKinds` turn a failure into "unknown".

interface DiscoveryPort {
    /** Cached catalog first when there is one, then the refreshed one. */
    fun catalog(): Flow<DiscoveryState>

    /**
     * The catalog for a call that needs it once, waiting for the first answer. A connection that failed a moment ago is
     * answered with that failure, so the steps of one action do not each wait for the cluster; any other failure is asked
     * again. Never [DiscoveryState.Loading]. A flow that a screen collects uses [catalog], whose new collection always asks.
     */
    suspend fun current(): DiscoveryState = catalog().first { it !is DiscoveryState.Loading }

    /** Re-reads discovery, for example after a CRD was installed. */
    suspend fun refresh()
}

interface ResourcePort {
    /**
     * Live Table of [type] (`kubectl get -w` with `includeObject=Object`, slimmed on receipt). [scope] is already
     * effective: [NamespaceScope.ClusterWide] for cluster-scoped types. Rows carry health computed with
     * `HealthRules` from a `HealthInput` the adapter projects from each included object.
     *
     * [keep] names the subtrees a descriptor reads: each row then carries them in [ResourceRow.kept] (with `apiVersion`
     * and `kind`, [KeptFields]), or [ResourceRow.keptTooLarge]. A Secret's rows never keep anything, whatever [keep] says,
     * and a Secret is listed with metadata only, whose annotations the adapter drops before it keeps a row.
     */
    fun watchTable(
        type: ResourceType,
        scope: NamespaceScope,
        selectors: Selectors = Selectors.None,
        keep: Set<ObjectPath> = emptySet(),
    ): Flow<ListState>

    /**
     * Lists [type] again now, for a table that [watchTable] refreshes at an interval because discovery lists no `watch`
     * for it ([ListState.Ready.refreshEvery]): the user asked. Does nothing for a watched table, which is current anyway,
     * or when no such table is open.
     */
    fun refresh(type: ResourceType, scope: NamespaceScope, selectors: Selectors = Selectors.None) = Unit

    /** Live object for the detail view. The use case applies `SecretMasking` on top of the adapter's own masking. */
    fun observe(ref: ObjectRef): Flow<ObjectState>

    /**
     * The object as YAML text for the viewer, with [masking] applied before the text is produced. YAML lives in the
     * adapter; the domain decides what is masked.
     */
    suspend fun yaml(ref: ObjectRef, masking: MaskingPolicy): Outcome<String>

    /** `status.selector` of the object's scale subresource. How an unknown CRD drills to its pods. Null if none. */
    suspend fun scaleSelector(ref: ObjectRef): Outcome<String?>

    /**
     * The rollout history of the Deployment [deployment]: the ReplicaSets in its namespace that it controls (by uid) and
     * that carry a revision, newest first. A read, for the undo's choice; the undo itself reads the ReplicaSet again.
     */
    suspend fun rolloutHistory(deployment: ObjectRef): Outcome<List<RolloutRevision>>

    /**
     * Whether each of [targets] exists, by name (a detail's relations): one Table list with `includeObject=None` per
     * kind and namespace, whose rows carry their cells and no object, the names taken from the name column; never a
     * GET, never an object's metadata or annotations, so no value of a Secret enters memory. An answer that
     * is no Table, or larger than `RelationLimits.MAX_READ_BYTES`, is not parsed. A cluster-scoped kind is looked up
     * without the namespace; a namespaced one without a namespace is [LookupAnswer.Unreadable], as is a name that is no
     * Kubernetes name. At most `RelationLimits.MAX_TARGETS` targets in `RelationLimits.MAX_READS` reads; the others are
     * [LookupAnswer.NotLooked]. Answers are kept for a short while per session, so a detail opened again does not read
     * again at once. Never throws but CancellationException.
     */
    suspend fun lookup(targets: List<ObjectRef>): Map<ObjectRef, LookupAnswer>
}

interface EventPort {
    /** Events of [scope], or of one object when [involved] is set. Newest first. */
    fun watch(scope: NamespaceScope, involved: ObjectRef? = null): Flow<EventsState>
}

/**
 * One-shot reads for Home across clusters. No watch: Home must not hold a connection open on every cluster. Every call
 * is one request, bounded by its `limit`.
 */
interface SummaryPort {
    /** `GET /version`: the cheapest request that proves the cluster answers with these credentials' connection. */
    suspend fun serverVersion(): Outcome<String>

    /**
     * One page of [kind] with what health evaluation needs, in [namespace] or cluster-wide when it is null. Never
     * follows the continue token. [notRunningOnly] is for pods: only those whose phase is neither Running nor
     * Succeeded, which is how a large cluster's pending and failed pods are found without reading all its pods.
     * Fails with `Forbidden` naming the list permission when the cluster refuses, and with `UnknownKind` for a kind
     * Home has no rule for.
     */
    suspend fun sample(kind: GroupKind, namespace: String?, limit: Int, notRunningOnly: Boolean = false): Outcome<HealthSample>
}

interface SchemaPort {
    /**
     * What the server's OpenAPI v3 schema says about the field at [path] of [kind], in the version the session shows
     * objects of that kind in. The schema document of the group version is fetched when the first field is asked for,
     * kept by its hash and never read again for the next field.
     *
     * A cluster without schemas, a kind without one and a field the schema does not name are answers
     * ([FieldLookup]), not failures; a failure is a request that did not get through.
     */
    suspend fun field(kind: GroupKind, path: FieldPath): Outcome<FieldLookup>
}
