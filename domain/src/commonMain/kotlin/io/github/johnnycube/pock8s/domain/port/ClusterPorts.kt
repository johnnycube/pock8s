package io.github.johnnycube.pock8s.domain.port

import io.github.johnnycube.pock8s.domain.model.DiscoveryState
import io.github.johnnycube.pock8s.domain.model.EventsState
import io.github.johnnycube.pock8s.domain.model.FieldSchema
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.ListState
import io.github.johnnycube.pock8s.domain.model.MaskingPolicy
import io.github.johnnycube.pock8s.domain.model.NamespaceScope
import io.github.johnnycube.pock8s.domain.model.ObjectRef
import io.github.johnnycube.pock8s.domain.model.ObjectState
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.model.ResourceType
import io.github.johnnycube.pock8s.domain.model.Selectors
import io.github.johnnycube.pock8s.domain.rbac.AccessQuery
import io.github.johnnycube.pock8s.domain.rbac.AccessRules
import kotlinx.coroutines.flow.Flow

// Cluster-scoped ports. One instance per cluster session, bound in ClusterGraph (ClusterScope); none takes a
// ClusterId, because the session already is the cluster. Use cases reach them through `ClusterSession`.
//
// Flow contract for every port here: cold, never completes on its own, never throws except CancellationException.
// Every failure is a state of the flow's type, so a list can show "forbidden" or "unreachable" instead of an error.
// The adapter shares one upstream watch per distinct argument set within the session and stops it when the last
// collector leaves. None of these ports writes.

interface DiscoveryPort {
    /** Cached catalog first when there is one, then the refreshed one. */
    fun catalog(): Flow<DiscoveryState>

    /** Re-reads discovery, for example after a CRD was installed. */
    suspend fun refresh()
}

interface ResourcePort {
    /**
     * Live Table of [type] (`kubectl get -w` with `includeObject=Object`, slimmed on receipt). [scope] is already
     * effective: [NamespaceScope.ClusterWide] for cluster-scoped types. Rows carry health computed with
     * `HealthRules` from a `HealthInput` the adapter projects from each included object.
     */
    fun watchTable(type: ResourceType, scope: NamespaceScope, selectors: Selectors = Selectors.None): Flow<ListState>

    /** Live object for the detail view. The use case applies `SecretMasking` on top of the adapter's own masking. */
    fun observe(ref: ObjectRef): Flow<ObjectState>

    /**
     * The object as YAML text for the viewer, with [masking] applied before the text is produced. YAML lives in the
     * adapter (A20); the domain decides what is masked.
     */
    suspend fun yaml(ref: ObjectRef, masking: MaskingPolicy): Outcome<String>

    /** `status.selector` of the object's scale subresource. How an unknown CRD drills to its pods. Null if none. */
    suspend fun scaleSelector(ref: ObjectRef): Outcome<String?>
}

interface EventPort {
    /** Events of [scope], or of one object when [involved] is set. Newest first. */
    fun watch(scope: NamespaceScope, involved: ObjectRef? = null): Flow<EventsState>
}

/**
 * Access reviews against this cluster. Throws on failure (callers treat a failed review as unknown, never as
 * denied); a `CancellationException` always propagates.
 */
interface AccessReviewPort {
    /** One `SelfSubjectRulesReview` for the namespace. */
    suspend fun rules(namespace: String): AccessRules

    /** One `SelfSubjectAccessReview` for a precise question. A null [namespace] asks about cluster scope. */
    suspend fun canI(namespace: String?, query: AccessQuery): Boolean
}

interface SchemaPort {
    /** OpenAPI v3 schema of the kind, fetched on demand and cached by hash. Null when the server publishes none. */
    suspend fun schema(gvk: GroupVersionKind): Outcome<FieldSchema?>
}
