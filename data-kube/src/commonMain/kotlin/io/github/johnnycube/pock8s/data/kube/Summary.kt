package io.github.johnnycube.pock8s.data.kube

import io.github.johnnycube.kubekmp.client.ListOptions
import io.github.johnnycube.kubekmp.core.GroupVersionResource
import io.github.johnnycube.kubekmp.core.KubeObject
import io.github.johnnycube.kubekmp.core.ResourceRef
import io.github.johnnycube.pock8s.domain.model.ClusterSummary
import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.HealthSample
import io.github.johnnycube.pock8s.domain.model.KubeFailure
import io.github.johnnycube.pock8s.domain.model.ObservedHealth
import io.github.johnnycube.pock8s.domain.model.Outcome
import io.github.johnnycube.pock8s.domain.port.SummaryPort
import kotlin.time.Instant

/**
 * The reads of Home across clusters: `/version` and one bounded page of a kind, as plain objects so health comes from
 * the same [HealthProjection] as the list rows. No watch, no Table, no discovery: the five resources are fixed parts
 * of every Kubernetes API, so a summary costs no request to find them.
 *
 * Nothing of an object leaves this class but its reference, its health input and one time; the page itself is
 * garbage when the call returns.
 */
internal class KubeSummaryPort(private val holder: ClientHolder, private val auth: AuthContext) : SummaryPort {
    override suspend fun serverVersion(): Outcome<String> = outcomeOf(null, auth) {
        ClusterSummary.versionOf(holder.get().serverVersion().gitVersion)
    }

    override suspend fun sample(kind: GroupKind, namespace: String?, limit: Int, notRunningOnly: Boolean): Outcome<HealthSample> {
        val resource = RESOURCES[kind] ?: return Outcome.Failure(KubeFailure.UnknownKind(kind.toString()))
        val scope = namespace.takeIf { resource.namespaced }
        val subject = RequestSubject("list", resource.resource.group, resource.resource.resource, scope)
        return outcomeOf(subject, auth) {
            val target = when {
                !resource.namespaced -> resource.clusterWide()
                scope == null -> resource.allNamespaces()
                else -> resource.inNamespace(scope)
            }
            val options = ListOptions(limit = limit, fieldSelector = NOT_RUNNING.takeIf { notRunningOnly && kind == GroupKind.POD })
            val page = holder.get().list(target, options)
            HealthSample(
                objects = page.items.map { ObservedHealth(Objects.ref(kind, it), HealthProjection.of(kind, it), since(kind, it)) },
                remaining = page.remainingItemCount,
                more = page.continueToken != null,
            )
        }
    }

    /**
     * Since when the object is as ready as it is: the last transition of the condition that says so, else the latest
     * transition of any condition. Not the creation time: a StatefulSet from last year that lost a replica a minute
     * ago is not a year-old problem, so an object without conditions has no time.
     */
    private fun since(kind: GroupKind, obj: KubeObject): Instant? {
        val readiness = READINESS[kind]?.let(obj::condition)?.lastTransitionTime?.let(Objects::instant)
        return readiness ?: obj.conditions.mapNotNull { it.lastTransitionTime?.let(Objects::instant) }.maxOrNull()
    }

    private companion object {
        /** Pending, Failed and Unknown: what is left when the two phases of a pod that is fine are taken away. */
        const val NOT_RUNNING = "status.phase!=Running,status.phase!=Succeeded"

        fun resource(group: String, plural: String, namespaced: Boolean = true) =
            ResourceRef(GroupVersionResource(group, "v1", plural), namespaced)

        val RESOURCES: Map<GroupKind, ResourceRef> = mapOf(
            GroupKind.NODE to resource("", "nodes", namespaced = false),
            GroupKind.POD to resource("", "pods"),
            GroupKind.DEPLOYMENT to resource("apps", "deployments"),
            GroupKind.STATEFUL_SET to resource("apps", "statefulsets"),
            GroupKind.DAEMON_SET to resource("apps", "daemonsets"),
        )

        val READINESS: Map<GroupKind, String> = mapOf(
            GroupKind.NODE to "Ready",
            GroupKind.POD to "Ready",
            GroupKind.DEPLOYMENT to "Available",
        )
    }
}
