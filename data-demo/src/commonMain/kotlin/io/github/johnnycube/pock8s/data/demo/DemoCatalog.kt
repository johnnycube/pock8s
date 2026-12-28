package io.github.johnnycube.pock8s.data.demo

import io.github.johnnycube.pock8s.domain.model.GroupKind
import io.github.johnnycube.pock8s.domain.model.GroupVersionKind
import io.github.johnnycube.pock8s.domain.model.KindCatalog
import io.github.johnnycube.pock8s.domain.model.MetricsLimits
import io.github.johnnycube.pock8s.domain.model.ResourceType

/**
 * The kinds the demo serves, those of metrics-server and cert-manager among them. No Secret and no CRD: the Secrets that Helm and
 * cert-manager keep are there only as far as the demo's account may see them ([DemoAccess]).
 */
internal object DemoCatalog {
    private val everything = setOf("create", "delete", "deletecollection", "get", "list", "patch", "update", "watch")

    /** metrics-server measures when it is asked: there is nothing to watch. */
    private val measured = setOf("get", "list")

    private const val CERT_MANAGER = "cert-manager.io"
    val CERTIFICATE = GroupKind(CERT_MANAGER, "Certificate")
    val CERTIFICATE_REQUEST = GroupKind(CERT_MANAGER, "CertificateRequest")
    val ISSUER = GroupKind(CERT_MANAGER, "Issuer")
    val CLUSTER_ISSUER = GroupKind(CERT_MANAGER, "ClusterIssuer")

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
            type(CERTIFICATE, "certificates", listOf("cert", "certs"), setOf("status")),
            type(CERTIFICATE_REQUEST, "certificaterequests", listOf("cr", "crs"), setOf("status")),
            type(ISSUER, "issuers", emptyList(), setOf("status")),
            type(CLUSTER_ISSUER, "clusterissuers", emptyList(), setOf("status"), namespaced = false),
            type(MetricsLimits.NODE_METRICS, "nodes", emptyList(), namespaced = false, version = MetricsLimits.VERSION, verbs = measured),
            type(MetricsLimits.POD_METRICS, "pods", emptyList(), version = MetricsLimits.VERSION, verbs = measured),
        ),
    )

    private fun type(
        kind: GroupKind,
        plural: String,
        shortNames: List<String>,
        subresources: Set<String> = emptySet(),
        namespaced: Boolean = true,
        all: Boolean = false,
        version: String = "v1",
        verbs: Set<String> = everything,
    ) = ResourceType(
        gvk = GroupVersionKind(kind, version),
        plural = plural,
        namespaced = namespaced,
        verbs = verbs,
        singular = kind.kind.lowercase(),
        shortNames = shortNames,
        categories = if (all) listOf("all") else emptyList(),
        subresources = subresources,
    )
}
