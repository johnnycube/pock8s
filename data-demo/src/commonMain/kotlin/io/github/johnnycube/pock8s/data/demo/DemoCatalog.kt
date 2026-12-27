package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.ResourceType

/** The kinds the demo serves. No Secret: there is nothing secret in the demo, and no CRD. */
internal object DemoCatalog {
    private val everything = setOf("create", "delete", "deletecollection", "get", "list", "patch", "update", "watch")

    val kinds: KindCatalog = KindCatalog(
        listOf(
            type(GroupKind.NAMESPACE, "namespaces", listOf("ns"), setOf("finalize", "status"), namespaced = false),
            type(GroupKind.NODE, "nodes", listOf("no"), setOf("proxy", "status"), namespaced = false),
            type(GroupKind.POD, "pods", listOf("po"), setOf("eviction", "exec", "log", "portforward", "status"), all = true),
            type(GroupKind.SERVICE, "services", listOf("svc"), setOf("proxy", "status"), all = true),
            type(GroupKind.CONFIG_MAP, "configmaps", listOf("cm")),
            type(GroupKind.EVENT, "events", listOf("ev")),
            type(GroupKind.DEPLOYMENT, "deployments", listOf("deploy"), setOf("scale", "status"), all = true),
            type(GroupKind.REPLICA_SET, "replicasets", listOf("rs"), setOf("scale", "status"), all = true),
        ),
    )

    private fun type(
        kind: GroupKind,
        plural: String,
        shortNames: List<String>,
        subresources: Set<String> = emptySet(),
        namespaced: Boolean = true,
        all: Boolean = false,
    ) = ResourceType(
        gvk = GroupVersionKind(kind, "v1"),
        plural = plural,
        namespaced = namespaced,
        verbs = everything,
        singular = kind.kind.lowercase(),
        shortNames = shortNames,
        categories = if (all) listOf("all") else emptyList(),
        subresources = subresources,
    )
}
